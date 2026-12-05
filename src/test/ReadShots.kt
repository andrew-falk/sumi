package sumi

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.*
import org.jetbrains.skia.EncodedImageFormat
import sumi.ui.App
import java.io.File
import java.nio.file.Files

/** Проверка читалки на живом сайте: gradlew shots -Pentry=sumi.ReadShotsKt */
fun main(args: Array<String>) = runBlocking {
    val out = File(args[0]).apply { mkdirs() }
    val ui = CoroutineScope(coroutineContext + SupervisorJob())
    val state = AppState(ui, Settings(null).apply { folder = Files.createTempDirectory("sumi-read").toFile(); motion = false })
    val scene = ImageComposeScene(1320, 810, Density(1f), ui.coroutineContext) { App(state) }
    var now = 0L
    suspend fun frames(ms: Int) { repeat((ms / 50).coerceAtLeast(1)) { now += 50_000_000; scene.render(now).close(); delay(4) } }
    suspend fun until(what: String, limit: Int = 40_000, test: () -> Boolean) { val t = System.currentTimeMillis(); while (!test()) { frames(50); delay(60); if (System.currentTimeMillis() - t > limit) { println("НЕ ДОЖДАЛИСЬ: $what (${state.error} ${state.detailsError} ${state.reader?.error})"); return } } }
    fun shot(name: String) { now += 16_000_000; scene.render(now).use { File(out, "$name.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
    var clock = 1000L
    fun mouse(t: PointerEventType, x: Float, y: Float) = scene.sendPointerEvent(t, Offset(x, y), timeMillis = clock, button = if (t == PointerEventType.Move) null else PointerButton.Primary, buttons = PointerButtons(isPrimaryPressed = t == PointerEventType.Press))
    fun press(x: Float, y: Float) { mouse(PointerEventType.Move, x, y); mouse(PointerEventType.Press, x, y); mouse(PointerEventType.Release, x, y) }
    fun where() = state.reader?.let { r -> "${spoken(r.chapters[r.part])} ${(r.here as? PageItem)?.let { "${it.number}/${it.total}" } ?: "конец главы"}, глубина ${"%.3f".format(r.depth)}, элементов ${r.items.size}" }
    suspend fun wheel(d: Float, n: Int) = repeat(n) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(660f, 400f), scrollDelta = Offset(0f, d)); frames(150) }

    until("каталог") { state.items.isNotEmpty() }
    state.query = "поднятие уровня начиная"; state.search()
    until("поиск") { state.items.isNotEmpty() && !state.loading }
    state.open(state.items.first()); until("главы") { state.detailsReady || state.detailsError != null }
    delay(1500); frames(800); shot("r1-details")
    press(520f, 350f); frames(50); clock += 150; press(520f, 350f); frames(50)
    println("двойной щелчок: ${state.reader != null}")
    frames(200); shot("r2-reveal")
    until("страницы") { (state.reader?.ratios?.size ?: 0) >= 3 }
    delay(1200); frames(900); shot("r3-strip"); println(where())
    wheel(6f, 6); delay(1500); frames(500); shot("r4-scrolled"); println(where())
    val before = state.reader!!.depth
    for (w in listOf(1200, 560, 800)) { state.settings.stripWidth = w; frames(400); println("ширина $w: ${where()} (было ${"%.3f".format(before)})") }
    state.closeReader(); frames(400); val saved = state.settings.place(state.opened!!.id)!!; println("сохранено $saved")
    press(180f, 551f); frames(300); until("возврат") { state.reader?.items?.isNotEmpty() == true }; frames(300); delay(2500); frames(600); println("продолжили: ${where()}"); shot("r4-resumed")
    val r = state.reader!!
    val end = r.items.indexOfFirst { it is EndItem }
    r.open(r.part, end - 1, 0.985f); until("конец главы") { r.items.isNotEmpty() }; delay(2500); frames(900); println("у конца: ${where()}"); shot("r5-next")
    wheel(6f, 10); delay(1500); frames(500); println("дальше: ${where()}"); shot("r6-after")
    // Обычная манга по страницам
    state.closeReader(); frames(300); state.close(); state.query = "ван пис"; state.search(); until("поиск") { state.items.isNotEmpty() && !state.loading }
    state.open(state.items.first()); until("главы") { state.detailsReady || state.detailsError != null }; frames(400)
    state.settings.strip = false
    press(520f, 400f); frames(50); clock += 150; press(520f, 400f); frames(200)
    until("страницы") { (state.reader?.ratios?.size ?: 0) >= 3 }; delay(1500); frames(600); mouse(PointerEventType.Move, 600f, 300f); frames(50); mouse(PointerEventType.Move, 640f, 320f); frames(250); shot("r7-pages"); println(where())
    press(1000f, 500f); frames(300); delay(900); frames(300); println("после щелчка справа: ${where()}")
    press(200f, 500f); frames(300); println("после щелчка слева: ${where()}")
    wheel(1f, 1); delay(300); wheel(1f, 1); println("после колеса: ${where()}")
    state.closeReader(); frames(700); shot("r8-back")
    println("место: ${state.settings.place(state.opened!!.id)}")
    state.settings.folder.deleteRecursively()
    System.exit(0)
}
