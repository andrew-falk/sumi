package sumi.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.openDirectoryPicker
import kotlinx.coroutines.launch
import sumi.*
import java.awt.Desktop
import java.io.File
import java.net.URI

fun browse(url: String) { runCatching { Desktop.getDesktop().browse(URI(url)) } }
fun reveal(dir: File) { runCatching { var d: File? = dir; while (d != null && !d.exists()) d = d.parentFile; Desktop.getDesktop().open(d) } }

@Composable
fun FolderButton(state: AppState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    Press({
        scope.launch {
            val start = state.settings.folder.takeIf { it.exists() } ?: File(System.getProperty("user.home"))
            runCatching { FileKit.openDirectoryPicker(directory = PlatformFile(start)) }.getOrNull()?.let { state.settings.folder = it.file }
        }
    }, modifier, "Выбрать папку для загрузок") {
        Glyph(Glyph.Folder, 18.dp, Muted)
        Label(state.settings.folder.path, Modifier.weight(1f, fill = false), size = 14.sp, color = Muted)
    }
}

@Composable
fun Options(state: AppState) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.width(380.dp).shadow(30.dp, shape).clip(shape).background(Sheet).border(1.dp, Line, shape).padding(12.dp)) {
        Label("Куда сохранять", Modifier.padding(10.dp, 8.dp, 10.dp, 2.dp), weight = 500)
        FolderButton(state)
        Switch("Превращать WebP в PNG", "Чтобы картинки открывались в любом видеоредакторе", state.settings.webpToPng) { state.settings.webpToPng = it }
        Switch("Живой фон", "Выключите, если компьютер слабый", state.settings.motion) { state.settings.motion = it }
        Switch("Отклик трекпада", if (Haptics.available) "Лёгкая вибрация при прокрутке и выборе" else "Работает только на Mac с трекпадом", state.settings.haptics) { state.settings.haptics = it }
        QuietButton("Журнал ошибок", { if (Log.file.exists()) runCatching { Desktop.getDesktop().open(Log.file) } else state.notice = "Ошибок пока не было" }, modifier = Modifier.padding(10.dp, 6.dp, 10.dp, 4.dp))
    }
}

/** Ярлык загрузок. */
@Composable
fun DockButton(downloads: List<Download>, modifier: Modifier, onClick: () -> Unit) {
    val active = downloads.firstOrNull { !it.finished }
    val shown = active ?: downloads.last()
    Press(onClick, modifier, "Загрузки", color = Color(0xC41B1819), hover = Color(0xFF2C2829), shape = RoundedCornerShape(14.dp), padding = PaddingValues(6.dp, 5.dp, 14.dp, 5.dp)) {
        InkCover(shown.manga, shown.progress, active != null, Modifier.size(24.dp, 34.dp).clip(RoundedCornerShape(5.dp)))
        Label(if (active != null) "${(active.progress * 100).toInt()}%" else if (downloads.any { it.failed > 0 }) "Есть ошибки" else "Готово", weight = 600)
    }
}

@Composable
fun Panel(state: AppState, downloads: List<Download>) = Column(
    Modifier.fillMaxHeight().width(480.dp).background(Sheet).pointerInput(Unit) { detectTapGestures { } }.padding(26.dp, 18.dp, 18.dp, 0.dp),
) {
    Row(Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Headline("Загрузки", 28.sp, Modifier.weight(1f))
        IconButton(Glyph.Close, "Закрыть", { state.panel = false })
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(24.dp), contentPadding = PaddingValues(end = 8.dp, bottom = 26.dp)) {
        items(downloads.reversed(), key = { it.id }) { d -> Box(Modifier.animateItem()) { DownloadRow(state, d) } }
    }
}

@Composable
private fun DownloadRow(state: AppState, d: Download) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
    Box {
        InkCover(d.manga, d.progress, !d.finished, Modifier.size(124.dp, 180.dp).clip(RoundedCornerShape(9.dp)))
        if (d.ready == d.chapters.size) Stamp(Modifier.align(Alignment.BottomEnd).offset(10.dp, 8.dp))
    }
    Column(Modifier.weight(1f)) {
        Label(d.manga.title, size = 17.sp, weight = 600, lines = 2)
        Label("${d.ready} из ${plural(d.chapters.size, "главы", "глав", "глав")} · ${d.format.title}", Modifier.padding(top = 4.dp), size = 14.sp, color = Muted)
        val now = d.current
        val failed = d.chapters.firstOrNull { it.status == Status.FAILED }
        val line = when {
            now?.status == Status.SAVING -> "${now.name}: сохраняю"
            now != null && now.total > 0 -> "${now.name}: страница ${now.done} из ${now.total}"
            now != null -> "${now.name}: открываю"
            !d.finished -> "Ждёт очереди"
            failed != null -> "Не скачалось: ${chaptersWord(d.failed)}. ${failed.name}: ${failed.error}"
            d.ready < d.chapters.size -> "Остановлено"
            else -> null
        }
        if (line != null) Label(line, Modifier.padding(top = 8.dp), size = 14.sp, color = if (d.finished && failed != null) Color(0xFFFF9C8A) else Paper, lines = 4)
        FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            if (d.ready > 0) QuietButton("Читать", {
                val ready = d.chapters.filter { it.status == Status.DONE }
                state.read(d.manga, ready.map { it.chapter }, ready.associate { it.chapter.id to it.name }, d.dir, 0)
            }, Glyph.Book)
            if (d.ready > 0) QuietButton("Открыть папку", { reveal(d.dir) }, Glyph.Folder)
            if (!d.finished) QuietButton("Остановить", { state.downloader.cancel(d.id) })
            else {
                if (d.ready < d.chapters.size) QuietButton("Повторить", { state.downloader.retry(d.id) }, Glyph.Retry)
                QuietButton("Убрать", { state.downloader.remove(d.id) })
            }
        }
    }
}

/** Красная печать, как подпись художника на готовой работе. */
@Composable
private fun Stamp(modifier: Modifier) {
    val hit = remember { Animatable(0f) }
    LaunchedEffect(Unit) { hit.animateTo(1f, tween(240, easing = OutQuint)) }
    Box(modifier.graphicsLayer { val s = 1.5f - hit.value * 0.5f; scaleX = s; scaleY = s; alpha = hit.value; rotationZ = -9f }
        .clip(RoundedCornerShape(7.dp)).background(Seal).padding(3.dp).border(1.5.dp, Paper, RoundedCornerShape(5.dp)).padding(9.dp, 5.dp)) {
        Headline("Готово", 13.sp)
    }
}
