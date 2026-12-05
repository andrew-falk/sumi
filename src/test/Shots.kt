package sumi

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.*
import org.jetbrains.skia.EncodedImageFormat
import sumi.ui.App
import java.io.File
import java.nio.file.Files

/** Проходит по программе без окна на живых сайтах и снимает экраны. */
fun main(args: Array<String>) = runBlocking {
    val out = File(args[0]).apply { mkdirs() }
    val temp = Files.createTempDirectory("sumi-shots").toFile()
    val ui = CoroutineScope(coroutineContext + SupervisorJob())
    val settings = Settings(null).apply { folder = temp }
    val slow = object : PageLoader by SitePages { override suspend fun bytes(page: org.koitharu.kotatsu.parsers.model.MangaPage) = SitePages.bytes(page).also { delay(400) } }
    val state = AppState(ui, settings, Downloader(CoroutineScope(SupervisorJob() + Dispatchers.Default), slow))
    var w = 1320; var h = 810
    var scene = ImageComposeScene(w, h, Density(1f), ui.coroutineContext) { App(state) }
    var now = 0L
    suspend fun frames(ms: Int) { repeat((ms / 50).coerceAtLeast(1)) { now += 50_000_000; scene.render(now).close(); delay(4) } }
    suspend fun until(what: String, limit: Int = 60_000, test: () -> Boolean) { val t = System.currentTimeMillis(); while (!test()) { frames(100); if (System.currentTimeMillis() - t > limit) { println("НЕ ДОЖДАЛИСЬ: $what, ошибка: ${state.error} ${state.detailsError}"); return } } }
    fun shot(name: String) { now += 16_000_000; scene.render(now).use { File(out, "$name.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }; println("снимок $name") }
    fun mouse(t: PointerEventType, x: Float, y: Float) = scene.sendPointerEvent(t, Offset(x, y), button = if (t == PointerEventType.Move) null else PointerButton.Primary,
        buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = t == PointerEventType.Press || dragging))
    suspend fun click(x: Float, y: Float) { mouse(PointerEventType.Move, x, y); frames(50); mouse(PointerEventType.Press, x, y); frames(60); mouse(PointerEventType.Release, x, y); frames(50) }

    frames(300); shot("0-start")
    until("каталог") { state.items.isNotEmpty() }
    delay(2500); state.dealt = false; frames(250); shot("0-deal")
    delay(5000); frames(1500); shot("1-home")
    repeat(3) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(800f, 400f), scrollDelta = Offset(0f, 1f)); frames(90) }
    shot("2-moving"); delay(2500); frames(1500); mouse(PointerEventType.Move, 930f, 300f); frames(700); shot("3-home-hover")
    click(850f, 400f); frames(60); shot("4-transition"); println("открыт: ${state.opened?.title}")
    until("главы") { state.detailsReady || state.detailsError != null }
    frames(800); shot("5-details")
    // Выделение мышью: первые пять номеров
    val y = args.getOrNull(1)?.toFloat() ?: 324f
    mouse(PointerEventType.Move, 385f, y); frames(40); mouse(PointerEventType.Press, 385f, y); dragging = true
    for (x in 400..520 step 10) { mouse(PointerEventType.Move, x.toFloat(), y); frames(16) }
    dragging = false; mouse(PointerEventType.Release, 520f, y); frames(300); shot("6-picked")
    click(554f, 762f); frames(300)
    click(1180f, 762f); frames(220); shot("6-flight"); frames(600); shot("6-dock")
    println("формат ${settings.format}, в очереди ${state.downloader.downloads.value.map { it.chapters.size }}")
    if (state.downloader.downloads.value.isNotEmpty()) {
        state.panel = true
        until("половина загрузки", 90_000) { state.downloader.downloads.value.first().let { it.progress > 0.4f || it.finished } }
        frames(200); shot("7-downloading")
        until("конец загрузки", 180_000) { state.downloader.downloads.value.first().finished }
        frames(800); shot("8-done")
        state.downloader.downloads.value.first().chapters.forEach { println("${it.name} ${it.status} ${it.total} стр. ${it.error ?: ""}") }
        temp.walk().filter { it.isFile }.forEach { println("${it.name} ${it.length() / 1024} КБ") }
        state.panel = false
    }
    state.close(); state.query = "поднятие уровня"; state.search(); until("поиск") { !state.loading }
    delay(4000); frames(1500); shot("9-search")
    state.options = true; frames(400); shot("10-options"); state.options = false
    state.query = ""; state.search(); until("каталог") { state.items.isNotEmpty() }
    scene.close(); w = 1100; h = 670
    scene = ImageComposeScene(w, h, Density(1f), ui.coroutineContext) { App(state) }
    delay(3000); frames(1500); shot("11-small")
    state.items.firstOrNull()?.let { state.open(it); until("главы") { state.detailsReady || state.detailsError != null }; frames(1200); shot("12-small-details") }
    temp.deleteRecursively()
    System.exit(0)
}
private var dragging = false
