package sumi

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.*
import org.koitharu.kotatsu.parsers.model.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.*

class ReadingTest {
    private val root: File = Files.createTempDirectory("sumi-read").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val manga = Manga(1, "Тест", emptySet(), "/", "/", 0f, null, null, emptySet(), null, emptySet(), source = MangaParserSource.DESUME)

    @AfterTest fun clean() { scope.cancel(); root.deleteRecursively() }

    private fun picture(h: Int) = Surface.makeRasterN32Premul(80, h).use { s -> s.canvas.clear(Color.RED); s.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, 90)!!.bytes }
    private val site = object : PageLoader {
        override suspend fun pages(chapter: MangaChapter) = if (chapter.id == 3L) throw IOException("закрыта") else (1..3).map { MangaPage(it.toLong(), "$it", null, chapter.source) }
        override suspend fun bytes(page: MangaPage) = picture(100 * page.id.toInt())
    }
    private val offline = object : PageLoader {
        override suspend fun pages(chapter: MangaChapter) = throw IOException("нет сети")
        override suspend fun bytes(page: MangaPage) = throw IOException("нет сети")
    }
    private suspend fun wait(test: () -> Boolean) = withTimeout(8000) { while (!test()) delay(10) }

    @Test fun `downloaded chapters open without network in every format`() = runBlocking {
        for (format in Format.entries) {
            val c = chapter(1, 1f)
            val dir = File(root, format.name)
            val d = Downloader(scope, site, retryDelay = 1)
            d.enqueue(manga, listOf(c), chapterNames(listOf(c)), dir, format, true)
            withTimeout(10_000) { d.downloads.first { it.single().finished } }
            val pages = readable(c, dir, "Глава 001", offline)
            assertEquals(listOf(100, 200, 300), pages.map { p -> Image.makeFromEncoded(p.load()).height }, format.name)
        }
    }

    @Test fun `next chapter continues the strip and a closed one is reported`() = runBlocking {
        val list = listOf(chapter(1, 1f), chapter(2, 2f), chapter(3, 3f))
        val r = Reader(manga, list, chapterNames(list), root, 0, 2, scope, site)
        wait { r.items.size == 4 }
        assertEquals(2, r.at)
        wait { r.more(); r.items.size == 8 }
        assertEquals(8, r.items.map { it.key }.distinct().size)
        wait { r.more(); r.nextError != null }
        assertEquals(8, r.items.size)
        r.close()
    }

    @Test fun `long strips are cut into pieces without losing rows`() {
        val t = Tiles.of(Picture(picture(5000), 62.5f))
        assertEquals(listOf(2048, 2048, 904), t.parts.map { it.height })
        t.close()
    }
}
