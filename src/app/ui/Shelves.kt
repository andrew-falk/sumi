package sumi.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import sumi.*

fun volume(bytes: Long) = when {
    bytes >= 1L shl 30 -> "%.1f ГБ".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "${bytes shr 20} МБ"
    else -> "${(bytes shr 10).coerceAtLeast(1)} КБ"
}.replace('.', ',')

/** Всё скачанное: открывается и читается без интернета. */
@Composable
fun LibraryScreen(state: AppState, shared: Shared, grid: LazyGridState) = Column(Modifier.fillMaxSize()) {
    val all = state.shelves
    var filter by remember { mutableStateOf("") }
    val list = remember(all, filter) { all.orEmpty().filter { filter.isBlank() || it.manga.title.contains(filter.trim(), true) } }
    LaunchedEffect(list.firstOrNull()?.manga?.id) { list.firstOrNull()?.let { Covers.load(it.manga)?.let { c -> state.ink = c.ink } } }

    Row(Modifier.fillMaxWidth().padding(44.dp, 4.dp, 44.dp, 18.dp), Arrangement.spacedBy(14.dp), Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Headline("Библиотека", 44.sp)
            if (!all.isNullOrEmpty()) Label(
                listOf(plural(all.size, "тайтл", "тайтла", "тайтлов"), chaptersWord(all.sumOf { it.chapters.size }), volume(all.sumOf { it.bytes })).joinToString(" · "),
                Modifier.padding(top = 6.dp), size = 16.sp, color = Muted,
            )
        }
        if ((all?.size ?: 0) > 6) Row(Modifier.width(240.dp).height(44.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xC41B1819)).padding(horizontal = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Glyph(Glyph.Search, 18.dp, Muted)
            BasicTextField(filter, { filter = it }, Modifier.weight(1f), singleLine = true, textStyle = type(15.sp), cursorBrush = SolidColor(Paper)) { field ->
                Box(contentAlignment = Alignment.CenterStart) { if (filter.isEmpty()) Label("Найти в библиотеке", color = Muted); field() }
            }
        }
        QuietButton("Открыть папку", { reveal(state.settings.folder) }, Glyph.Folder)
    }
    if (state.offline) Row(Modifier.padding(horizontal = 44.dp).padding(bottom = 16.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x1FF3EDE1)).padding(14.dp, 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFFFB454)))
        Label("Нет связи с сайтами. Всё, что здесь, читается без интернета", size = 14.sp)
        Press({ state.reload() }, padding = PaddingValues(10.dp, 4.dp), color = Color(0x1FF3EDE1)) { Label("Проверить связь", size = 13.sp, weight = 600) }
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        when {
            all == null -> Unit
            all.isEmpty() -> Message("Здесь появится всё, что вы скачаете. Читать можно будет без интернета", "Найти мангу") { state.goHome() }
            list.isEmpty() -> Label("В библиотеке нет «${filter.trim()}»", Modifier.align(Alignment.Center), size = 18.sp, color = Muted)
            else -> LazyVerticalGrid(
                GridCells.Adaptive(176.dp), Modifier.fillMaxSize(), grid, PaddingValues(44.dp, 6.dp, 44.dp, 60.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                itemsIndexed(list, key = { _, s -> s.dir.path }) { i, s -> ShelfCard(state, shared, s, i, grid) }
            }
        }
    }
}

@Composable
private fun ShelfCard(state: AppState, shared: Shared, s: Shelf, i: Int, grid: LazyGridState) {
    val enter = remember { Animatable(if (i < 24 && grid.firstVisibleItemIndex == 0) 0f else 1f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(300, (i * 28).coerceAtMost(400), OutQuint)) }
    // Место чтения переживает закрытие книги, поэтому перечитываем его, когда читалка закрылась
    val place = remember(s.manga.id, state.reader == null) { state.settings.place(s.manga.id) }
    val at = s.chapters.indexOfFirst { it.chapter.id == place?.chapter }
    val shape = RoundedCornerShape(9.dp)
    Column(Modifier.graphicsLayer { alpha = enter.value; translationY = (1 - enter.value) * 26.dp.toPx() }) {
        Box(shared.cover(s.manga.id).tilt(10f).fillMaxWidth().aspectRatio(0.69f).clip(shape).pointerHoverIcon(PointerIcon.Hand)
            .clickable(null, null, onClickLabel = s.manga.title) { Covers.cached(s.manga)?.let { state.ink = it.ink }; state.openShelf(s) }) {
            CoverImage(s.manga, Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xD90B0A0B)).padding(8.dp, 4.dp)) {
                Label(chaptersWord(s.chapters.size), size = 13.sp, weight = 600)
            }
            if (at >= 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x66000000))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((at + 1f) / s.chapters.size).background(Paper))
            }
        }
        Label(s.manga.title, Modifier.padding(top = 11.dp), weight = 500, lines = 2)
        Label(
            if (at >= 0) "Продолжить с главы ${s.chapters[at].chapter.numberString() ?: "0"}" else s.chapters.map { it.format.title }.distinct().joinToString(" · ") + " · " + volume(s.bytes),
            Modifier.padding(top = 2.dp), size = 13.sp, color = if (at >= 0) Paper else Muted,
        )
    }
}

/** Вопрос перед тем, как убрать файлы. */
@Composable
fun AskDialog(ask: Ask, onClose: () -> Unit) = Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(null, null) { onClose() }, Alignment.Center) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.width(440.dp).clip(shape).background(Sheet).border(1.dp, Line, shape).clickable(null, null) { }.padding(28.dp), Arrangement.spacedBy(10.dp)) {
        Label(ask.text, size = 19.sp, weight = 600, lines = 3)
        Label("Вернуть можно из корзины Windows", color = Muted)
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
            QuietButton("Отмена", onClose)
            DangerButton(ask.yes, { onClose(); ask.action() }, Glyph.Trash)
        }
    }
}
