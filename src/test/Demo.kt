package sumi

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import okhttp3.Interceptor
import org.jetbrains.skia.EncodedImageFormat
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.model.*
import sumi.ui.App
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.nio.file.Files

/**
 * Скриншоты для README: gradlew shots -Pentry=sumi.DemoKt -Pout=папка
 * Вместо сайта работает учебный сервер. В папке: titles.txt («Название|1 если завершена»), c0.jpg…, p1…p4.jpg, strip.jpg
 */
fun main(args: Array<String>) = runBlocking {
    val art = File(args[0])
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x -> val b = File(art, x.requestURI.path.substringBefore('-').trim('/') + ".jpg").readBytes(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }
        executor = java.util.concurrent.Executors.newCachedThreadPool(); start()
    }
    val host = "http://127.0.0.1:${server.address.port}"
    val source = sites[0].source
    val shelf = File(art, "titles.txt").readLines().map { it.split('|') }.mapIndexed { i, (t, done) ->
        Manga(i + 1L, t, emptySet(), "/$i", "https://example.org/$i", 0f, null, "$host/c$i", emptySet(), if (done == "1") MangaState.FINISHED else MangaState.ONGOING, emptySet(), source = source)
    }
    val about = "Школьник Юдзи Итадори проглатывает палец короля проклятий, чтобы спасти друзей, и попадает в школу магов. Теперь ему нужно собрать остальные."
    val parser = Proxy.newProxyInstance(MangaParser::class.java.classLoader, arrayOf(MangaParser::class.java)) { _, m, a ->
        when (m.name) {
            "getAvailableSortOrders" -> setOf(SortOrder.POPULARITY)
            "getDomain" -> "example.org"
            "getSource" -> source
            "intercept" -> (a!![0] as Interceptor.Chain).let { it.proceed(it.request()) }
            "getList" -> if (a!![0] == 0) shelf.let { l -> if ((a[2] as MangaListFilter).query == null) l else l.sortedBy { (it.id * 5) % 13 } } else emptyList<Manga>()
            "getDetails" -> (a!![0] as Manga).let { b -> b.copy(description = about, chapters = (1..271).map { MangaChapter(b.id * 1000 + it, null, it.toFloat(), 0, "/$it", null, 0, null, source) }) }
            "getPages" -> (a!![0] as MangaChapter).let { c -> if (c.number == 1f) listOf(MangaPage(1, "$host/strip", null, source)) else (0 until 24).map { MangaPage(it.toLong(), "$host/p${it % 4 + 1}-$it", null, source) } }
            "getPageUrl" -> (a!![0] as MangaPage).url
            "hashCode" -> 1
            else -> error(m.name)
        }
    }
    @Suppress("UNCHECKED_CAST")
    val instances = Sources::class.java.getDeclaredField("instances").apply { isAccessible = true }.get(Sources) as MutableMap<String, Any>
    instances[source.name] = parser

    val temp = Files.createTempDirectory("sumi-demo").toFile()
    val ui = CoroutineScope(coroutineContext + SupervisorJob())
    val slow = object : PageLoader by SitePages { override suspend fun bytes(page: MangaPage) = SitePages.bytes(page).also { delay(500) } }
    val state = AppState(ui, Settings(null).apply { folder = File("D:/Манга") }, Downloader(CoroutineScope(SupervisorJob() + Dispatchers.Default), slow))
    val k = 1.5f
    var now = 0L
    fun stage() = ImageComposeScene((1320 * k).toInt(), (810 * k).toInt(), Density(k), ui.coroutineContext) { App(state) }
    state.reload(); while (state.items.isEmpty()) delay(50)
    state.focus = 1
    var scene = stage()
    suspend fun frames(ms: Int) { repeat((ms / 50).coerceAtLeast(1)) { now += 50_000_000; scene.render(now).close(); delay(4) } }
    suspend fun until(what: String, test: () -> Boolean) { repeat(500) { if (test()) return; frames(50); delay(20) }; println("НЕ ДОЖДАЛИСЬ: $what") }
    fun shot(name: String) { now += 16_000_000; scene.render(now).use { File(art, "$name.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }; println(name) }
    fun mouse(t: PointerEventType, x: Float, y: Float, down: Boolean = t == PointerEventType.Press) = scene.sendPointerEvent(t, Offset(x * k, y * k), button = if (t == PointerEventType.Move) null else PointerButton.Primary, buttons = PointerButtons(isPrimaryPressed = down))

    frames(200); delay(2000); frames(1300); mouse(PointerEventType.Move, 900f, 300f); frames(700); shot("home")
    state.query = "магия"; state.search(); until("поиск") { state.items.isNotEmpty() }; delay(1000); frames(1200); mouse(PointerEventType.Move, 500f, 300f); frames(600); shot("search")
    state.open(shelf[0]); until("главы") { state.detailsReady }; frames(1300)
    mouse(PointerEventType.Move, 390f, 290f); frames(50); mouse(PointerEventType.Press, 390f, 290f)
    for (i in 1..12) { mouse(PointerEventType.Move, 390f + 40 * i, 290f + 8 * i, true); frames(50) }
    mouse(PointerEventType.Release, 870f, 386f); frames(400); shot("chapters")
    fun get(i: Int, n: Int, f: Format) = shelf[i].let { b -> val c = (2..n + 1).map { MangaChapter(b.id * 1000 + it, null, it.toFloat(), 0, "/$it", null, 0, null, source) }; state.downloader.enqueue(b, c, chapterNames(c), File(temp, b.title.take(9)), f, true) }
    get(2, 1, Format.CBZ); until("первая загрузка") { state.downloader.downloads.value.all { it.finished } }
    get(0, 4, Format.PDF); get(3, 12, Format.FOLDER); state.panel = true
    until("половина") { state.downloader.downloads.value[1].progress > 0.5f }; frames(450); shot("downloads")
    state.downloader.downloads.value.forEach { state.downloader.cancel(it.id) }
    state.panel = false; frames(300)
    state.read(shelf[1], state.opened!!.chapters!!, chapterNames(state.opened!!.chapters!!), temp, 0, 0, 0.375f)
    until("страница") { (state.reader?.ratios?.size ?: 0) > 0 }; delay(1500); frames(1500); mouse(PointerEventType.Move, 600f, 300f); frames(50); mouse(PointerEventType.Move, 640f, 320f); frames(400); shot("reader")
    temp.deleteRecursively(); System.exit(0)
}
