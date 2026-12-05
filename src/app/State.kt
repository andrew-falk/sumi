package sumi

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import org.koitharu.kotatsu.parsers.model.*
import sumi.ui.Ink
import sumi.ui.plural
import java.io.File
import java.util.prefs.Preferences

class Site(val id: String, val title: String) {
    val source: ParserMangaSource get() = Sources.parsers.findSource(id)!!
}

/** Сайты, с которых проверена загрузка страниц. */
val sites = listOf(
    Site("MANGALIB", "MangaLib"), Site("REMANGA", "ReManga"), Site("READMANGA_RU", "ReadManga"), Site("MANGABUFF", "MangaBuff"),
    Site("DESUME", "Desu"), Site("WAMANGA", "WaManga"), Site("TOMILOLIB", "TomiloLib"), Site("SENKURO", "Senkuro"),
)

fun siteTitle(source: MangaSource) = sites.firstOrNull { it.id == source.name }?.title ?: source.name

/** На чём остановились. [depth] от 0 до 1: страница манхвы бывает высотой в тридцать экранов. */
data class Place(val chapter: Long, val page: Int, val depth: Float)

class Settings(private val store: Preferences? = Preferences.userRoot().node("sumi")) {
    private fun <T> saved(key: String, first: T, write: (T) -> String) = mutableStateOf(first) to { v: T -> store?.put(key, write(v)); Unit }

    private val folderState = saved("folder", File(store?.get("folder", null) ?: "${System.getProperty("user.home")}/Downloads/Sumi")) { f: File -> f.path }
    private val pngState = saved("png", store?.get("png", "true") != "false") { b: Boolean -> "$b" }
    private val hapticsState = saved("haptics", store?.get("haptics", "true") != "false") { b: Boolean -> "$b" }
    private val motionState = saved("motion", store?.get("motion", "true") != "false") { b: Boolean -> "$b" }
    private val formatState = saved("format", Format.entries.firstOrNull { it.name == store?.get("format", "") } ?: Format.FOLDER) { f: Format -> f.name }
    private val siteState = saved("site", sites.firstOrNull { it.id == store?.get("site", "") } ?: sites[0]) { s: Site -> s.id }

    private val stripState = saved("strip", store?.get("strip", "true") != "false") { b: Boolean -> "$b" }
    private val widthState = saved("width", store?.getInt("width", 800) ?: 800) { w: Int -> "$w" }
    private val places = HashMap<Long, Place>()

    fun place(manga: Long): Place? = places[manga] ?: store?.get("read.$manga", null)?.split(':')?.let {
        Place(it[0].toLongOrNull() ?: return null, it.getOrNull(1)?.toIntOrNull() ?: 0, it.getOrNull(2)?.toFloatOrNull() ?: 0f)
    }

    fun keepPlace(manga: Long, place: Place) {
        places[manga] = place
        store?.put("read.$manga", "${place.chapter}:${place.page}:${place.depth}")
    }

    private val rootsState = mutableStateOf(store?.get("roots", "")?.split('\n')?.filter { it.isNotBlank() }?.mapTo(LinkedHashSet()) { File(it) } ?: LinkedHashSet())

    /** Все папки, куда когда-либо скачивались главы: библиотека ищет в каждой. */
    val roots: Set<File> get() = rootsState.value + folder

    fun addRoot(dir: File) {
        if (dir in rootsState.value) return
        rootsState.value = LinkedHashSet(rootsState.value + dir)
        store?.put("roots", rootsState.value.joinToString("\n") { it.path })
    }

    var strip: Boolean by delegate(stripState)
    var stripWidth: Int by delegate(widthState)
    var folder: File by delegate(folderState)
    var webpToPng: Boolean by delegate(pngState)
    var motion: Boolean by delegate(motionState)
    var haptics: Boolean by delegate(hapticsState)
    var format: Format by delegate(formatState)
    var site: Site by delegate(siteState)

    private fun <T> delegate(p: Pair<androidx.compose.runtime.MutableState<T>, (T) -> Unit>) = object : kotlin.properties.ReadWriteProperty<Any?, T> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = p.first.value
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: T) { p.first.value = value; p.second(value) }
    }
}

/** Вопрос перед необратимым шагом. */
class Ask(val text: String, val yes: String, val action: () -> Unit)

class AppState(private val scope: CoroutineScope, val settings: Settings = Settings(), val downloader: Downloader = Downloader(CoroutineScope(SupervisorJob() + Dispatchers.Default))) {
    var query by mutableStateOf("")
    var searched by mutableStateOf("")
        private set
    var items by mutableStateOf<List<Manga>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var focus by mutableStateOf(0)
    var dealt = false
    var ink by mutableStateOf(Ink.Default)

    var opened by mutableStateOf<Manga?>(null)
        private set
    var detailsReady by mutableStateOf(false)
        private set
    var detailsError by mutableStateOf<String?>(null)
        private set

    var library by mutableStateOf(false)
    var shelves by mutableStateOf<List<Shelf>?>(null)
        private set
    var shelf by mutableStateOf<Shelf?>(null)
        private set
    var offline by mutableStateOf(false)
        private set
    var ask by mutableStateOf<Ask?>(null)
    var notice by mutableStateOf<String?>(null)

    var panel by mutableStateOf(false)
    var options by mutableStateOf(false)

    var reader by mutableStateOf<Reader?>(null)
        private set
    var fullscreen by mutableStateOf(false)

    fun read(manga: Manga, chapters: List<MangaChapter>, names: Map<Long, String>, dir: File, index: Int, page: Int = 0, depth: Float = 0f) {
        reader?.close()
        panel = false
        reader = Reader(manga, chapters, names, dir, index, page, scope, depth = depth)
    }

    fun closeReader() {
        fullscreen = false
        reader?.let { r -> r.place?.let { settings.keepPlace(r.manga.id, it) } }
        reader?.close()
        reader = null
    }

    private var scanJob: Job? = null

    init {
        refreshLibrary()
        scope.launch {
            var seen = 0
            downloader.downloads.collect { list ->
                list.filter { it.ready > 0 }.forEach { settings.addRoot(it.dir.parentFile) }
                val ready = list.sumOf { it.ready }
                if (ready != seen) { seen = ready; refreshLibrary() }
            }
        }
    }

    fun refreshLibrary() {
        scanJob?.cancel()
        scanJob = scope.launch {
            val found = Library.scan(settings.roots)
            shelves = found
            shelf?.let { open -> found.firstOrNull { it.dir == open.dir }?.let(::openShelf) ?: close() }
        }
    }

    fun showLibrary() {
        close()
        library = true
        refreshLibrary()
    }

    fun goHome() {
        close()
        library = false
    }

    fun openShelf(s: Shelf) {
        detailsJob?.cancel()
        shelf = s
        opened = s.manga
        detailsError = null
        detailsReady = true
    }

    /** Главы уходят в корзину Windows, а не стираются: их можно вернуть. */
    fun forget(s: Shelf, chapters: List<LocalChapter>) {
        if (chapters.isEmpty()) return
        val all = chapters.size == s.chapters.size
        ask = Ask(
            if (all) "Убрать «${s.manga.title}» в корзину целиком?" else "Убрать в корзину ${plural(chapters.size, "главу", "главы", "глав")}?",
            "В корзину",
        ) {
            scope.launch {
                try {
                    Library.forget(s, chapters)
                    notice = if (all) "Тайтл в корзине Windows" else "${plural(chapters.size, "глава", "главы", "глав")} в корзине Windows"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    notice = explain(e)
                }
                refreshLibrary()
            }
        }
    }

    private var listJob: Job? = null
    private var detailsJob: Job? = null
    private var offset = 0
    private var ended = false

    fun choose(site: Site) {
        settings.site = site
        library = false
        close()
        reload()
    }

    fun search() {
        val text = query.trim()
        if (text.startsWith("http://") || text.startsWith("https://")) return openLink(text)
        if (text == searched && items.isNotEmpty()) return
        searched = text
        library = false
        close()
        reload()
    }

    fun reload() {
        items = emptyList(); offset = 0; ended = false; focus = 0; error = null
        listJob?.cancel()
        loading = false
        more()
    }

    fun more() {
        if (loading || ended) return
        loading = true
        listJob = scope.launch {
            try {
                val parser = Sources.parser(settings.site.source)
                val order = SortOrder.POPULARITY.takeIf { it in parser.availableSortOrders } ?: parser.availableSortOrders.first()
                val page = parser.getList(offset, order, if (searched.isEmpty()) MangaListFilter.EMPTY else MangaListFilter(query = searched))
                offset += page.size
                val known = items.mapTo(HashSet()) { it.id }
                val fresh = page.filter { it.id !in known && (searched.isNotEmpty() || it.contentRating != ContentRating.ADULT) }.distinctBy { it.id }
                ended = page.isEmpty() || page.none { it.id !in known }
                items = items + fresh
                offline = false
                loading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.write("каталог ${settings.site.title}, с $offset", e)
                if (items.isEmpty()) error = explain(e) else ended = true
                offline = isNetwork(e)
                loading = false
            }
        }
    }

    private fun openLink(link: String) {
        listJob?.cancel()
        loading = true; error = null
        listJob = scope.launch {
            try {
                val manga = withContext(Dispatchers.Default) { Sources.resolveLink(link) }
                if (manga != null) open(manga) else error = "Эту ссылку открыть не получилось. Поддерживаются: ${sites.joinToString { it.title }}"
                query = searched
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = explain(e)
            }
            loading = false
        }
    }

    fun open(manga: Manga) {
        shelf = null
        opened = manga
        loadDetails()
    }

    fun loadDetails() {
        val manga = opened ?: return
        detailsReady = false; detailsError = null
        detailsJob?.cancel()
        detailsJob = scope.launch {
            try {
                val full = Sources.parser(manga.source).getDetails(manga)
                // Обложка из списка уже на экране, менять её на лету не нужно
                opened = full.copy(id = manga.id, coverUrl = manga.coverUrl ?: full.coverUrl, largeCoverUrl = manga.largeCoverUrl ?: full.largeCoverUrl)
                detailsReady = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.write("главы «${manga.title}»", e)
                detailsError = explain(e)
            }
        }
    }

    fun close() {
        detailsJob?.cancel()
        shelf = null
        opened = null
    }
}
