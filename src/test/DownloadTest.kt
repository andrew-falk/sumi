package sumi

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.apache.pdfbox.Loader
import org.jetbrains.skia.*
import org.koitharu.kotatsu.parsers.exception.AuthRequiredException
import org.koitharu.kotatsu.parsers.model.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import kotlin.test.*

private fun picture(format: EncodedImageFormat, w: Int = 80, h: Int = 200): ByteArray {
    val s = Surface.makeRasterN32Premul(w, h)
    s.canvas.clear(Color.RED)
    return s.makeImageSnapshot().encodeToData(format, 90)!!.bytes
}

private class FakeSite(val pages: Int = 3, val data: (Int) -> ByteArray = { picture(EncodedImageFormat.JPEG) }) : PageLoader {
    val requests = AtomicInteger()
    override suspend fun pages(chapter: MangaChapter) = (1..pages).map { MangaPage(it.toLong(), "$it", null, chapter.source) }
    override suspend fun bytes(page: MangaPage): ByteArray { requests.incrementAndGet(); return data(page.id.toInt()) }
}

class DownloadTest {
    private val root: File = Files.createTempDirectory("sumi").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val manga = Manga(1, "Тест: манхва", emptySet(), "/", "/", 0f, null, null, emptySet(), null, emptySet(), source = MangaParserSource.DESUME)

    @AfterTest fun clean() { scope.cancel(); root.deleteRecursively() }

    private fun run(site: PageLoader, format: Format = Format.FOLDER, vararg chapters: MangaChapter = arrayOf(chapter(1, 1f)), png: Boolean = true): Download = runBlocking {
        val d = Downloader(scope, site, retryDelay = 1)
        d.enqueue(manga, chapters.toList(), chapterNames(chapters.toList()), File(root, safeName(manga.title)), format, png)
        withTimeout(20_000) { d.downloads.first { it.isNotEmpty() && it.all { x -> x.finished } }.single() }
    }
    private fun files(): List<String> = root.walk().filter { it.isFile && !it.name.startsWith(".") }.map { it.relativeTo(root).invariantSeparatorsPath }.sorted().toList()

    @Test fun `folder has ordered pages and no leftovers`() {
        run(FakeSite())
        assertEquals((1..3).map { "Тест манхва/Глава 001/00$it.jpg" }, files())
    }

    @Test fun `webp becomes png only when asked`() {
        val webp = FakeSite(1) { picture(EncodedImageFormat.WEBP) }
        run(webp, chapters = arrayOf(chapter(1, 1f)))
        run(webp, chapters = arrayOf(chapter(2, 2f)), png = false)
        assertEquals(listOf("Тест манхва/Глава 001/001.png", "Тест манхва/Глава 002/001.webp"), files())
    }

    @Test fun `cbz keeps every page`() {
        run(FakeSite(12), Format.CBZ)
        ZipFile(File(root, "Тест манхва/Глава 001.cbz")).use { z ->
            assertEquals((1..12).map { "%03d.jpg".format(it) }, z.entries().toList().map { it.name })
        }
    }

    @Test fun `pdf pages share a width and fit the format limit`() {
        val site = FakeSite(3) { picture(if (it == 2) EncodedImageFormat.WEBP else EncodedImageFormat.JPEG, 100 * it, if (it == 3) 12000 else 300) }
        run(site, Format.PDF)
        Loader.loadPDF(File(root, "Тест манхва/Глава 001.pdf")).use { pdf ->
            assertEquals(3, pdf.numberOfPages)
            assertEquals(1, pdf.pages.map { (it.mediaBox.width * 10).toInt() }.distinct().size)
            assertTrue(pdf.pages.all { it.mediaBox.height <= 14400f })
            assertEquals(40f, pdf.getPage(2).mediaBox.let { it.height / it.width }, 0.1f)
        }
    }

    @Test fun `a failed picture is retried and then resumed`() {
        var broken = true
        val site = FakeSite(3) { if (it == 3 && broken) throw IOException("обрыв") else picture(EncodedImageFormat.JPEG) }
        val first = run(site)
        assertEquals(Status.FAILED, first.chapters.single().status)
        assertEquals(2 + 3, site.requests.get())
        assertFalse(File(root, "Тест манхва/Глава 001").exists())
        broken = false
        assertEquals(Status.DONE, run(site).chapters.single().status)
        assertEquals(2 + 3 + 1, site.requests.get())
        run(site)
        assertEquals(2 + 3 + 1, site.requests.get(), "готовая глава не качается заново")
    }

    @Test fun `one closed chapter does not stop the rest`() {
        val site = object : PageLoader by FakeSite() {
            val real = FakeSite()
            override suspend fun pages(chapter: MangaChapter) =
                if (chapter.id == 1L) throw AuthRequiredException(chapter.source) else real.pages(chapter)
        }
        val result = run(site, Format.FOLDER, chapter(1, 1f), chapter(2, 2f))
        assertEquals(listOf(Status.FAILED, Status.DONE), result.chapters.map { it.status })
        assertEquals("Глава открывается только после входа на сайт", result.chapters[0].error)
    }

    @Test fun `a web page instead of a picture is an error`() {
        val result = run(FakeSite(1) { "<html>нет</html>".toByteArray() })
        assertEquals(Status.FAILED, result.chapters.single().status)
    }

    @Test fun `cancel stops and keeps the queue usable`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val site = object : PageLoader by FakeSite() {
            override suspend fun bytes(page: MangaPage): ByteArray { gate.complete(Unit); awaitCancellation() }
        }
        val d = Downloader(scope, site, retryDelay = 1)
        val ch = listOf(chapter(1, 1f), chapter(2, 2f))
        d.enqueue(manga, ch, chapterNames(ch), File(root, "a"), Format.FOLDER, true)
        withTimeout(5000) { gate.await() }
        d.cancel(d.downloads.value.single().id)
        val end = withTimeout(5000) { d.downloads.first { it.single().finished } }.single()
        assertEquals(listOf(Status.CANCELLED, Status.CANCELLED), end.chapters.map { it.status })
    }
}
