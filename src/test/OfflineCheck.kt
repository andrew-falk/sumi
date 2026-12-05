package sumi

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.Interceptor
import org.jetbrains.skia.EncodedImageFormat
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.model.*
import sumi.ui.App
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.nio.file.Files

/** Скачивает несколько тайтлов, отключает сеть и проверяет библиотеку: gradlew shots -Pentry=sumi.OfflineCheckKt -Pout=папка-с-картинками */
fun main(args: Array<String>) = runBlocking {
    val art = File(args[0])
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x -> val b = File(art, x.requestURI.path.substringBefore('-').trim('/') + ".jpg").readBytes(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }
        executor = java.util.concurrent.Executors.newCachedThreadPool(); start()
    }
    val host = "http://127.0.0.1:${server.address.port}"
    val source = sites[0].source
    val shelf = File(art, "titles.txt").readLines().map { it.split('|') }.mapIndexed { i, (t, done) ->
        Manga(i + 1L, t, emptySet(), "/$i", "https://example.org/$i", 0f, null, "$host/c$i", emptySet(), if (done == "1") MangaState.FINISHED else MangaState.ONGOING, emptySet(), description = "Описание тайтла «$t».", source = source)
    }
    var online = true
    val parser = Proxy.newProxyInstance(MangaParser::class.java.classLoader, arrayOf(MangaParser::class.java)) { _, m, a ->
        if (!online && m.name in setOf("getList", "getDetails", "getPages")) throw UnknownHostException("example.org")
        when (m.name) {
            "getAvailableSortOrders" -> setOf(SortOrder.POPULARITY)
            "getDomain" -> "example.org"
            "getSource" -> source
            "intercept" -> (a!![0] as Interceptor.Chain).let { it.proceed(it.request()) }
            "getPages" -> (a!![0] as MangaChapter).let { c -> if (c.number == 1f) listOf(MangaPage(1, "$host/strip", null, source)) else (0 until 6).map { MangaPage(it.toLong(), "$host/p${it % 4 + 1}-$it", null, source) } }
            "getPageUrl" -> (a!![0] as MangaPage).url
            "hashCode" -> 1
            else -> error(m.name)
        }
    }
    @Suppress("UNCHECKED_CAST")
    (Sources::class.java.getDeclaredField("instances").apply { isAccessible = true }.get(Sources) as MutableMap<String, Any>)[source.name] = parser

    val root = Files.createTempDirectory("sumi-offline").toFile()
    val bin = Files.createTempDirectory("sumi-bin").toFile()
    Library.trash = { f -> f.renameTo(File(bin, f.name)) }
    val loader = Downloader(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    fun get(i: Int, numbers: IntRange, f: Format) = shelf[i].let { b ->
        val c = numbers.map { MangaChapter(b.id * 1000 + it, null, it.toFloat(), 0, "/$it", null, 0, null, source) }
        loader.enqueue(b, c, chapterNames(c), File(root, safeName(b.title)), f, true)
    }
    get(0, 1..6, Format.FOLDER); get(1, 1..3, Format.FOLDER); get(2, 2..4, Format.CBZ); get(3, 2..5, Format.PDF); get(4, 2..9, Format.FOLDER); get(6, 2..3, Format.CBZ)
    withTimeout(180_000) { loader.downloads.first { l -> l.size == 6 && l.all { it.finished } } }.forEach { d -> println("${d.manga.title}: ${d.ready} из ${d.chapters.size}") }
    // Папка, скачанная до появления библиотеки
    File(root, "Старая папка/Глава 84").apply { mkdirs(); (1..4).forEach { n -> File(art, "p$n.jpg").copyTo(File(this, "%03d.jpg".format(n))) } }

    online = false; server.stop(0)
    val ui = CoroutineScope(coroutineContext + SupervisorJob())
    val state = AppState(ui, Settings(null).apply { folder = root })
    val k = 1.5f
    val scene = ImageComposeScene((1320 * k).toInt(), (810 * k).toInt(), Density(k), ui.coroutineContext) { App(state) }
    var now = 0L; var clock = 1000L
    suspend fun frames(ms: Int) { repeat((ms / 50).coerceAtLeast(1)) { now += 50_000_000; scene.render(now).close(); delay(4) } }
    suspend fun until(what: String, test: () -> Boolean) { val t = System.currentTimeMillis(); while (!test()) { if (System.currentTimeMillis() - t > 60_000) { println("НЕ ДОЖДАЛИСЬ: $what (offline=${state.offline}, error=${state.error}, библиотека=${state.library}, тайтлов=${state.shelves?.size})"); return }; frames(50); delay(20) } }
    fun shot(name: String) { now += 16_000_000; scene.render(now).use { File(art, "$name.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }; println("снимок $name") }
    fun mouse(t: PointerEventType, x: Float, y: Float) = scene.sendPointerEvent(t, Offset(x * k, y * k), timeMillis = clock, button = if (t == PointerEventType.Move) null else PointerButton.Primary, buttons = PointerButtons(isPrimaryPressed = t == PointerEventType.Press))
    fun press(x: Float, y: Float) { mouse(PointerEventType.Move, x, y); mouse(PointerEventType.Press, x, y); mouse(PointerEventType.Release, x, y) }

    until("библиотека без сети") { state.library && !state.shelves.isNullOrEmpty() }
    println("без сети: offline=${state.offline}, библиотека открылась сама=${state.library}, тайтлов ${state.shelves?.size}: " + state.shelves!!.joinToString { "${it.manga.title} ${it.chapters.size} (${it.chapters.map { c -> c.format }.distinct().joinToString("/")})" })
    delay(1500); frames(1500); shot("off-library")
    val first = state.shelves!!.first { it.manga.title == shelf[0].title }
    state.openShelf(first); frames(1200); shot("off-title")
    press(390f, 256f); frames(50); clock += 150; press(390f, 256f); frames(200)
    until("страницы") { (state.reader?.ratios?.size ?: 0) > 0 }; delay(1200); frames(1000); println("читаю: ${state.reader?.let { r -> spoken(r.chapters[r.part]) + " " + ((r.here as? PageItem)?.let { "${it.number}/${it.total}" }) + " ошибка=" + r.error }}"); shot("off-reading")
    state.closeReader(); frames(400)
    state.forget(first, first.chapters.takeLast(2)); frames(300); shot("off-ask")
    state.ask!!.action(); state.ask = null
    until("удаление") { state.shelves?.firstOrNull { it.dir == first.dir }?.chapters?.size == 4 }; frames(500); shot("off-removed")
    println("после удаления глав: ${state.shelves!!.first { it.dir == first.dir }.chapters.map { it.name }}, в корзине: ${bin.list()!!.toList()}")
    val old = state.shelves!!.first { it.manga.title == "Старая папка" }
    println("старая папка: ${old.chapters.map { it.name to it.chapter.number }}, обложка=${old.manga.coverUrl != null}")
    root.deleteRecursively(); bin.deleteRecursively(); System.exit(0)
}
