package sumi

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.*
import org.koitharu.kotatsu.parsers.model.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class LibraryTest {
    private val root: File = Files.createTempDirectory("sumi-lib").toFile()
    private val bin: File = Files.createTempDirectory("sumi-bin").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val manga = Manga(77, "Тест: манхва", emptySet(), "/t", "https://example.org/t", 0f, null, "https://example.org/c.jpg", emptySet(), MangaState.ONGOING, emptySet(), description = "Описание", source = MangaParserSource.DESUME)

    private fun picture(h: Int = 200) = Surface.makeRasterN32Premul(80, h).use { s -> s.canvas.clear(Color.RED); s.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, 90)!!.bytes }
    private val site = object : PageLoader {
        override suspend fun pages(chapter: MangaChapter) = (1..2).map { MangaPage(it.toLong(), "$it", null, chapter.source) }
        override suspend fun bytes(page: MangaPage) = picture()
    }

    @BeforeTest fun setUp() { Library.coverBytes = { picture(300) }; Library.trash = { f -> f.renameTo(File(bin, f.name + System.nanoTime())) } }
    @AfterTest fun clean() { scope.cancel(); root.deleteRecursively(); bin.deleteRecursively() }

    private fun download(format: Format, vararg ch: MangaChapter) = runBlocking {
        val d = Downloader(scope, site, retryDelay = 1)
        d.enqueue(manga, ch.toList(), chapterNames(ch.toList()), File(root, safeName(manga.title)), format, true)
        withTimeout(10_000) { d.downloads.first { it.isNotEmpty() && it.all { x -> x.finished } } }
    }

    @Test fun `downloaded chapters are found again with everything needed offline`() = runBlocking {
        download(Format.PDF, chapter(1, 1f), chapter(2, 2f))
        download(Format.CBZ, chapter(3, 3f))
        val s = Library.scan(listOf(root)).single()
        assertEquals("Тест: манхва", s.manga.title)
        assertEquals(77L, s.manga.id, "место чтения общее с сайтом")
        assertEquals("Описание", s.manga.description)
        assertTrue(s.online)
        assertEquals(listOf("Глава 001" to Format.PDF, "Глава 002" to Format.PDF, "Глава 003" to Format.CBZ), s.chapters.map { it.name to it.format })
        assertTrue(File(java.net.URI(s.manga.coverUrl!!)).length() > 0)
        val offline = object : PageLoader { override suspend fun pages(chapter: MangaChapter) = error("нет сети"); override suspend fun bytes(page: MangaPage) = error("нет сети") }
        assertEquals(2, readable(s.chapters[2].chapter, s.dir, s.chapters[2].name, offline).size)
    }

    @Test fun `chapters downloaded before the library also appear`() = runBlocking {
        val dir = File(root, "Старый тайтл").apply { mkdirs() }
        File(dir, "Глава 3").mkdirs(); File(dir, "Глава 3/001.jpg").writeBytes(picture())
        val pages = listOf(File(root, "p1.jpg").apply { writeBytes(picture(900)) })
        writeCbz(pages, File(dir, "Глава 1.cbz"))
        File(dir, "Том 2 Глава 10,5.pdf").writeText("pdf")
        File(dir, "заметки.txt").writeText("не глава")
        val s = Library.scan(listOf(root)).single { it.dir == dir.canonicalFile }
        assertFalse(s.online)
        assertEquals(listOf("Глава 1", "Глава 3", "Том 2 Глава 10,5"), s.chapters.map { it.name })
        assertEquals(listOf(1f, 3f, 10.5f), s.chapters.map { it.chapter.number })
        assertEquals(2, s.chapters.last().chapter.volume)
        assertNotNull(s.manga.coverUrl, "обложка из первой страницы")
        Unit
    }

    @Test fun `deleted files disappear and removal goes to the bin`() = runBlocking {
        download(Format.FOLDER, chapter(1, 1f), chapter(2, 2f), chapter(3, 3f))
        var s = Library.scan(listOf(root)).single()
        File(s.dir, "Глава 003").deleteRecursively()
        s = Library.scan(listOf(root)).single()
        assertEquals(listOf("Глава 001", "Глава 002"), s.chapters.map { it.name })
        Library.forget(s, listOf(s.chapters[0]))
        s = Library.scan(listOf(root)).single()
        assertEquals(listOf("Глава 002"), s.chapters.map { it.name })
        assertTrue(bin.list()!!.any { it.startsWith("Глава 001") })
        Library.forget(s, s.chapters)
        assertTrue(Library.scan(listOf(root)).isEmpty())
        assertFalse(s.dir.exists(), "пустая папка тайтла тоже в корзине")
    }
}
