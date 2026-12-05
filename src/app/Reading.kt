package sumi

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.jetbrains.skia.*
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

class PageRef(val key: String, val load: suspend () -> ByteArray)

/** Скачанная глава читается с диска, остальные прямо с сайта. */
suspend fun readable(chapter: MangaChapter, dir: File, name: String, loader: PageLoader = SitePages): List<PageRef> = withContext(Dispatchers.IO) {
    val folder = File(dir, name)
    val cbz = File(dir, "$name.cbz")
    val pdf = File(dir, "$name.pdf")
    val loads: List<suspend () -> ByteArray> = when {
        chapter.source == LocalSource && !folder.isDirectory && !cbz.isFile && !pdf.isFile -> throw IOException("Глава удалена с диска")
        folder.isDirectory -> folder.listFiles().orEmpty().filter { it.isFile }
            .sortedWith(compareBy({ it.nameWithoutExtension.length }, { it.name })).map { f -> suspend { f.readBytes() } }
        cbz.isFile -> ZipFile(cbz).use { z -> z.entries().toList().map { it.name } }
            .map { e -> suspend { ZipFile(cbz).use { z -> z.getInputStream(z.getEntry(e)).readBytes() } } }
        pdf.isFile -> List(Loader.loadPDF(pdf).use { it.numberOfPages }) { i -> suspend { pdfPicture(pdf, i) } }
        else -> loader.pages(chapter).map { p -> suspend { loader.bytes(p) } }
    }
    if (loads.isEmpty()) throw IOException("В этой главе нет страниц")
    loads.mapIndexed { i, load -> PageRef("${chapter.id}:$i", load) }
}

/** В наших PDF на каждой странице лежит ровно один JPEG. */
private fun pdfPicture(file: File, page: Int): ByteArray = Loader.loadPDF(file).use { pdf ->
    val r = pdf.getPage(page).resources
    r.xObjectNames.firstNotNullOf { r.getXObject(it) as? PDImageXObject }.cosObject.createRawInputStream().use { it.readBytes() }
}

class Picture(val data: ByteArray, val ratio: Float)

/** Держит рядом с читателем уже загруженные страницы, но не больше [LIMIT] байт. */
class PageStore(private val scope: CoroutineScope, private val onSize: (String, Float) -> Unit) {
    private val gate = Semaphore(4)
    private val jobs = LinkedHashMap<String, Deferred<Picture>>(64, 0.75f, true)

    @Synchronized
    fun get(ref: PageRef): Deferred<Picture> {
        jobs[ref.key]?.let { if (!it.isCancelled) return it }
        val job = scope.async { gate.withPermit { fetch(ref) } }
        jobs[ref.key] = job
        var total = 0L
        val old = jobs.entries.reversed().filter { (_, j) -> j.isCompleted && !j.isCancelled && run { total += j.getCompleted().data.size; total > LIMIT } }.map { it.key }
        old.forEach(jobs::remove)
        return job
    }

    private suspend fun fetch(ref: PageRef): Picture {
        var tries = 0
        while (true) try {
            val data = ref.load()
            if (pictureType(data) == "avif") throw IOException("Страница в формате AVIF, показать её не получится")
            val ratio = Image.makeFromEncoded(data).use { it.height.toFloat() / it.width }
            onSize(ref.key, ratio)
            return Picture(data, ratio)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (++tries > 2 || e is SiteProtectedException) throw e
            delay(1000L * tries)
        } catch (e: IllegalArgumentException) {
            throw IOException("Страница повреждена", e)
        }
    }

    private companion object { const val LIMIT = 220L shl 20 }
}

/** Раскодированная страница. Длинные ленты манхвы режутся на куски, которые видеокарта точно примет. */
class Tiles(val width: Int, val height: Int, private val bitmaps: List<Bitmap>) : AutoCloseable {
    val parts: List<ImageBitmap> = bitmaps.drop(1).map { it.asComposeImageBitmap() }
    var open = true
        private set
    override fun close() { if (open) { open = false; bitmaps.forEach { it.close() } } }

    companion object {
        const val STEP = 2048
        private const val WIDEST = 1800

        fun of(picture: Picture): Tiles = Image.makeFromEncoded(picture.data).use { src ->
            val k = minOf(1f, WIDEST.toFloat() / src.width)
            val w = (src.width * k).toInt().coerceAtLeast(1)
            val h = (src.height * k).toInt().coerceAtLeast(1)
            val whole = Bitmap()
            whole.allocPixels(ImageInfo.makeN32Premul(w, h))
            if (!src.scalePixels(whole.peekPixels()!!, FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), false)) throw IOException("Страница повреждена")
            whole.setImmutable()
            Tiles(w, h, listOf(whole) + (0 until h step STEP).map { y ->
                Bitmap().also { whole.extractSubset(it, IRect.makeLTRB(0, y, w, minOf(h, y + STEP))); it.setImmutable() }
            })
        }
    }
}

sealed interface ReadItem { val part: Int; val key: String }
class PageItem(override val part: Int, val number: Int, val total: Int, val ref: PageRef) : ReadItem { override val key get() = ref.key }
class EndItem(override val part: Int) : ReadItem { override val key get() = "end:$part" }

fun spoken(c: MangaChapter) = "Глава ${c.numberString() ?: "0"}"

/** Открытая книга: главы подгружаются одна за другой, пока читатель листает. */
class Reader(
    val manga: Manga, val chapters: List<MangaChapter>, private val names: Map<Long, String>, private val dir: File,
    start: Int, page: Int, scope: CoroutineScope, private val loader: PageLoader = SitePages, depth: Float = 0f,
) {
    private val life = SupervisorJob(scope.coroutineContext[Job])
    private val own = CoroutineScope(scope.coroutineContext + life)
    val ratios = mutableStateMapOf<String, Float>()
    val store = PageStore(CoroutineScope(Dispatchers.IO + life)) { key, ratio -> ratios[key] = ratio }

    var items by mutableStateOf<List<ReadItem>>(emptyList())
        private set
    var at by mutableIntStateOf(0)
    /** Какая доля текущей страницы уже выше середины окна. */
    var depth by mutableFloatStateOf(0f)
    var session by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var nextError by mutableStateOf<String?>(null)
        private set
    private var target by mutableIntStateOf(start)
    private var last = start
    private var job: Job? = null

    val here: ReadItem? get() = items.getOrNull(at)
    val place: Place? get() = (here as? PageItem)?.let { Place(chapters[it.part].id, it.number - 1, depth) }
    val part: Int get() = here?.part ?: target

    /** Глава нарисована лентой: почти все страницы намного выше своей ширины. */
    val tall: Boolean by derivedStateOf { ratios.size > 0 && ratios.values.count { it > 2.4f } * 2 > ratios.size }

    init { open(start, page, depth) }

    fun open(index: Int, page: Int = 0, depth: Float = 0f) {
        if (index !in chapters.indices) return
        job?.cancel()
        items = emptyList(); error = null; nextError = null; target = index
        job = own.launch {
            try {
                val list = load(index)
                last = index
                at = page.coerceIn(0, list.size - 2)
                this@Reader.depth = depth
                items = list
                session++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = explain(e)
            }
        }
    }

    fun more(retry: Boolean = false) {
        if (job?.isActive == true || last + 1 !in chapters.indices || (nextError != null && !retry)) return
        nextError = null
        job = own.launch {
            try {
                items = items + load(last + 1)
                last++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                nextError = explain(e)
            }
        }
    }

    fun close() = life.cancel()

    private suspend fun load(index: Int): List<ReadItem> {
        val c = chapters[index]
        val pages = readable(c, dir, names.getValue(c.id), loader)
        return pages.mapIndexed { i, ref -> PageItem(index, i + 1, pages.size, ref) } + EndItem(index)
    }
}
