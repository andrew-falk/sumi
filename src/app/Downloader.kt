package sumi

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.atomic.AtomicLong

interface PageLoader {
    suspend fun pages(chapter: MangaChapter): List<MangaPage>
    suspend fun bytes(page: MangaPage): ByteArray
}

object SitePages : PageLoader {
    override suspend fun pages(chapter: MangaChapter) = Sources.parser(chapter.source).getPages(chapter)
    override suspend fun bytes(page: MangaPage) = Sources.pageBytes(page)
}

enum class Status { WAITING, LOADING, SAVING, DONE, FAILED, CANCELLED }

data class ChapterState(
    val chapter: MangaChapter, val name: String, val status: Status = Status.WAITING,
    val done: Int = 0, val total: Int = 0, val error: String? = null,
)

data class Download(
    val id: Long, val manga: Manga, val dir: File, val format: Format, val webpToPng: Boolean, val chapters: List<ChapterState>,
) {
    val finished get() = chapters.all { it.status == Status.DONE || it.status == Status.FAILED || it.status == Status.CANCELLED }
    val ready get() = chapters.count { it.status == Status.DONE }
    val failed get() = chapters.count { it.status == Status.FAILED }
    val current get() = chapters.firstOrNull { it.status == Status.LOADING || it.status == Status.SAVING }
    val progress: Float get() = chapters.sumOf { c ->
        when (c.status) {
            Status.DONE -> 1.0
            Status.SAVING -> 0.98
            Status.LOADING -> if (c.total == 0) 0.0 else c.done * 0.95 / c.total
            else -> 0.0
        }
    }.toFloat() / chapters.size
}

class Downloader(
    private val scope: CoroutineScope, private val loader: PageLoader = SitePages, private val retryDelay: Long = 1500,
    private val onSaved: suspend (Download, ChapterState) -> Unit = Library::record,
) {
    private val state = MutableStateFlow<List<Download>>(emptyList())
    val downloads: StateFlow<List<Download>> = state.asStateFlow()

    private val ids = AtomicLong()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var running: Pair<Long, Job>? = null

    init {
        scope.launch {
            for (signal in wake) {
                while (true) {
                    val download = state.value.firstOrNull { d -> d.chapters.any { it.status == Status.WAITING } } ?: break
                    val next = download.chapters.first { it.status == Status.WAITING }
                    val job = scope.launch(start = CoroutineStart.LAZY) { process(download, next) }
                    running = download.id to job
                    job.start()
                    job.join()
                    running = null
                    // Отмена могла прийти между выбором главы и запуском
                    change(download.id, next.chapter.id) { if (it.status == Status.WAITING || it.status == Status.LOADING || it.status == Status.SAVING) it.copy(status = Status.CANCELLED) else it }
                }
            }
        }
    }

    fun enqueue(manga: Manga, chapters: List<MangaChapter>, names: Map<Long, String>, dir: File, format: Format, webpToPng: Boolean) {
        val items = chapters.map { ChapterState(it, names.getValue(it.id)) }
        if (items.isEmpty()) return
        state.update { it + Download(ids.incrementAndGet(), manga, dir, format, webpToPng, items) }
        wake.trySend(Unit)
    }

    fun cancel(id: Long) {
        edit(id) { d -> d.copy(chapters = d.chapters.map { if (it.status == Status.WAITING) it.copy(status = Status.CANCELLED) else it }) }
        running?.takeIf { it.first == id }?.second?.cancel()
    }

    fun retry(id: Long) {
        edit(id) { d -> d.copy(chapters = d.chapters.map {
            if (it.status == Status.FAILED || it.status == Status.CANCELLED) it.copy(status = Status.WAITING, error = null, done = 0) else it
        }) }
        wake.trySend(Unit)
    }

    fun remove(id: Long) = state.update { list -> list.filterNot { it.id == id && it.finished } }

    private suspend fun process(download: Download, item: ChapterState) {
        val set = { f: (ChapterState) -> ChapterState -> change(download.id, item.chapter.id, f) }
        try {
            val target = File(download.dir, item.name + download.format.extension)
            if (!target.exists()) {
                set { it.copy(status = Status.LOADING) }
                withContext(Dispatchers.IO) { save(download, item, target, set) }
            }
            // Сначала запись в библиотеку: кто дождётся «готово», уже найдёт главу там
            runCatching { onSaved(download, item) }
            set { it.copy(status = Status.DONE) }
        } catch (e: CancellationException) {
            set { it.copy(status = Status.CANCELLED) }
            throw e
        } catch (e: Throwable) {
            Log.write("загрузка «${download.manga.title}» ${item.name}", e)
            set { it.copy(status = Status.FAILED, error = explain(e)) }
        }
    }

    private suspend fun save(download: Download, item: ChapterState, target: File, set: ((ChapterState) -> ChapterState) -> Unit) {
        val pages = attempt { loader.pages(item.chapter) }
        if (pages.isEmpty()) throw IOException("В этой главе нет страниц")
        // Пока глава не готова целиком, она лежит в скрытой от глаз папке и докачивается оттуда
        val part = File(download.dir, ".${item.name}.part")
        Files.createDirectories(part.toPath())
        val have = part.listFiles().orEmpty().filter { it.extension != "tmp" && it.length() > 0 }.associateBy { it.nameWithoutExtension }
        set { it.copy(total = pages.size, done = have.size.coerceAtMost(pages.size)) }
        val gate = Semaphore(4)
        val files = coroutineScope {
            pages.mapIndexed { i, page ->
                async {
                    val name = "%03d".format(i + 1)
                    have[name] ?: gate.withPermit {
                        attempt { store(part, name, loader.bytes(page)) }.also { set { c -> c.copy(done = c.done + 1) } }
                    }
                }
            }.awaitAll()
        }
        set { it.copy(status = Status.SAVING) }
        val ready = if (download.format != Format.PDF && download.webpToPng) {
            files.map { currentCoroutineContext().ensureActive(); if (it.extension == "webp") toPng(it) else it }
        } else {
            files
        }
        if (download.format == Format.FOLDER) {
            part.listFiles().orEmpty().filter { it !in ready }.forEach(File::delete)
            Files.move(part.toPath(), target.toPath())
            return
        }
        val temp = File(download.dir, ".${item.name}.tmp")
        if (download.format == Format.CBZ) writeCbz(ready, temp) else writePdf(ready, temp)
        Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING)
        part.deleteRecursively()
    }

    private fun store(dir: File, name: String, data: ByteArray): File {
        val file = File(dir, "$name.${pictureType(data)}")
        val temp = File(dir, "$name.tmp").apply { writeBytes(data) }
        Files.move(temp.toPath(), file.toPath(), REPLACE_EXISTING)
        return file
    }

    private suspend fun <T> attempt(block: suspend () -> T): T {
        repeat(2) { n ->
            try {
                return block()
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // Вход, защита и удалённая глава сами не пройдут
                if (e is SiteProtectedException || e is org.koitharu.kotatsu.parsers.exception.AuthRequiredException || e is org.koitharu.kotatsu.parsers.exception.NotFoundException) throw e
                delay(retryDelay * (n * 2 + 1))
            }
        }
        return block()
    }

    private fun edit(id: Long, f: (Download) -> Download) = state.update { list -> list.map { if (it.id == id) f(it) else it } }
    private fun change(id: Long, chapter: Long, f: (ChapterState) -> ChapterState) =
        edit(id) { d -> d.copy(chapters = d.chapters.map { if (it.chapter.id == chapter) f(it) else it }) }
}
