package sumi.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import sumi.*
import java.io.File
import java.text.DateFormat
import java.util.*

fun plural(n: Int, one: String, few: String, many: String) = "$n " + when {
    n % 100 in 11..14 -> many
    n % 10 == 1 -> one
    n % 10 in 2..4 -> few
    else -> many
}
fun chaptersWord(n: Int) = plural(n, "глава", "главы", "глав")

@Composable
fun Details(state: AppState, manga: Manga, shared: Shared, shelf: Shelf?, onDownload: (Manga, Rect) -> Unit) {
    var coverAt by remember { mutableStateOf(Rect.Zero) }
    // Скачанный тайтл уже лежит в своей папке одним списком, переводы там не делятся
    val variants = remember(manga.chapters, shelf) { if (shelf != null) listOf(Translation(manga.title, manga.chapters.orEmpty(), false)) else translations(manga.chapters.orEmpty()) }
    var branch by remember(variants) { mutableStateOf(variants.firstOrNull()) }
    val dirOf = { b: Translation -> shelf?.dir ?: File(state.settings.folder, b.folder(manga)) }
    val namesOf = { b: Translation -> shelf?.names ?: chapterNames(b.chapters) }
    val read = { index: Int, page: Int, depth: Float -> branch?.let { state.read(manga, it.chapters, namesOf(it), dirOf(it), index, page, depth) }; Unit }
    Row(Modifier.fillMaxSize().padding(start = 44.dp, end = 44.dp, top = 6.dp)) {
        Column(Modifier.width(272.dp)) {
            val shape = RoundedCornerShape(10.dp)
            Box(shared.cover(manga.id).tilt().onGloballyPositioned { coverAt = it.boundsInRoot() }.fillMaxWidth().aspectRatio(0.69f).shadow(36.dp, shape).clip(shape)) {
                CoverImage(manga, Modifier.fillMaxSize())
            }
            val where = if (shelf == null) siteTitle(manga.source) else listOfNotNull("Скачано", siteTitle(manga.source).takeIf { shelf.online }).joinToString(" с ")
            Label(listOf(where, facts(manga)).filter { it.isNotEmpty() }.joinToString(" · "), Modifier.padding(top = 18.dp), color = Muted, lines = 2)
            val chapters = branch?.chapters.orEmpty()
            if (state.detailsReady && chapters.isNotEmpty()) {
                val place = remember(manga.id, state.reader == null) { state.settings.place(manga.id) }
                val at = chapters.indexOfFirst { it.id == place?.chapter }
                MainButton(if (at >= 0) "Продолжить с главы ${chapters[at].numberString() ?: "0"}" else "Читать", { if (at >= 0) read(at, place!!.page, place.depth) else read(0, 0, 0f) }, Modifier.padding(top = 16.dp).fillMaxWidth(), Glyph.Book)
            }
            Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                if (shelf != null) QuietButton("Папка", { reveal(shelf.dir) }, Glyph.Folder)
                if (manga.publicUrl.startsWith("http")) QuietButton("На сайте", { browse(manga.publicUrl) }, Glyph.Link)
            }
        }
        Spacer(Modifier.width(44.dp))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Headline(manga.title, if (manga.title.length < 34) 40.sp else 28.sp, lines = 2)
            val about = remember(manga.description) { manga.description?.let { Jsoup.parse(it).text() }.orEmpty() }
            if (about.isNotEmpty()) Label(about, Modifier.padding(top = 10.dp).widthIn(max = 720.dp), color = Muted, lines = 2)
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp)) {
                when {
                    state.detailsError != null -> Message(state.detailsError!!, "Повторить") { state.loadDetails() }
                    !state.detailsReady -> Label("Загружаю список глав", size = 17.sp, color = Muted)
                    manga.chapters.isNullOrEmpty() -> Message("На ${siteTitle(manga.source)} глав этого тайтла нет. Поищите его на другом сайте", "Назад") { state.close() }
                    else -> Picker(state, manga, variants, branch!!, { branch = it }, { read(it, 0, 0f) }, shelf, dirOf(branch!!), namesOf(branch!!)) { onDownload(manga, coverAt) }
                }
            }
        }
    }
}

@Composable
private fun Picker(
    state: AppState, manga: Manga, variants: List<Translation>, branch: Translation, onBranch: (Translation) -> Unit, onRead: (Int) -> Unit,
    shelf: Shelf?, dir: File, names: Map<Long, String>, onStart: () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    val settings = state.settings
    val chapters = branch.chapters
    var picked by remember(manga.id, branch) { mutableStateOf(emptySet<Long>()) }
    var from by remember(manga.id, branch) { mutableStateOf("") }
    var to by remember(manga.id, branch) { mutableStateOf("") }
    var hint by remember { mutableStateOf<MangaChapter?>(null) }

    val downloads by state.downloader.downloads.collectAsState()
    val finished = downloads.sumOf { it.ready }
    val saved by produceState(emptySet<Long>(), dir, settings.format, finished) {
        // В библиотеке скачано всё, отмечать нечего
        if (shelf != null) return@produceState
        value = withContext(Dispatchers.IO) {
            val files = dir.list().orEmpty().toSet()
            names.filterValues { it + settings.format.extension in files }.keys.toSet()
        }
    }
    fun choose(set: Set<Long>) { from = ""; to = ""; picked = set }
    fun range() {
        val a = from.replace(',', '.').toFloatOrNull()
        val b = to.replace(',', '.').toFloatOrNull()
        picked = if (a == null && b == null) emptySet() else chapters.filter { it.number >= (a ?: 0f) && it.number <= (b ?: Float.MAX_VALUE) }.mapTo(HashSet()) { it.id }
    }

    if (variants.size > 1) Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).wheelRow(), Arrangement.spacedBy(8.dp)) {
        for (b in variants) Press({ onBranch(b) }, color = if (b == branch) Color(0x2EF3EDE1) else Color(0x0FF3EDE1)) {
            Label("${b.title}, ${b.chapters.size}", size = 14.sp, color = if (b == branch) Paper else Muted, weight = 500)
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Label("Главы с", color = Muted)
        NumberField(from, chapters.minByOrNull { it.number }?.numberString() ?: "0") { from = it; range() }
        Label("по", color = Muted)
        NumberField(to, chapters.maxByOrNull { it.number }?.numberString() ?: "0") { to = it; range() }
        Spacer(Modifier.width(6.dp))
        QuietButton("Все", { choose(chapters.mapTo(HashSet()) { it.id }) })
        if (saved.isNotEmpty()) QuietButton("Только новые", { choose(chapters.filter { it.id !in saved }.mapTo(HashSet()) { it.id }) })
        if (picked.size == 1) QuietButton("Читать", { onRead(chapters.indexOfFirst { it.id in picked }) }, Glyph.Book)
        if (picked.isNotEmpty()) QuietButton("Снять выбор", { choose(emptySet()) })
    }
    ChapterGrid(chapters, picked, saved, state.ink, Modifier.weight(1f), { hint = it }, onRead, ::choose)
    Label(
        hint?.let { c ->
            val date = c.uploadDate.takeIf { it > 0 }?.let { DateFormat.getDateInstance(DateFormat.LONG, Locale.of("ru")).format(Date(it)) }
            val kind = shelf?.chapters?.firstOrNull { it.chapter.id == c.id }?.format?.let { if (it == Format.FOLDER) "картинки" else it.title }
            listOfNotNull(names[c.id], c.title?.takeIf { it.isNotBlank() }, kind, date, "уже скачана".takeIf { c.id in saved }).joinToString(" · ")
        } ?: "Двойной щелчок открывает главу. Чтобы выбрать несколько, проведите по номерам с зажатой кнопкой",
        Modifier.padding(top = 10.dp), size = 14.sp, color = Muted,
    )
    if (shelf != null) Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 26.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (shelf.online) QuietButton("Все главы на сайте", { state.open(manga.copy(chapters = null)) }, Glyph.Link)
        Spacer(Modifier.weight(1f))
        DangerButton(if (picked.isEmpty()) "Выберите главы" else "Убрать " + plural(picked.size, "главу", "главы", "глав"), {
            state.forget(shelf, shelf.chapters.filter { it.chapter.id in picked })
            choose(emptySet())
        }, Glyph.Trash, enabled = picked.isNotEmpty())
    } else Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 26.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Segments(Format.entries, settings.format, { it.title }, { settings.format = it })
        Box(Modifier.weight(1f)) { FolderButton(state) }
        MainButton(if (picked.isEmpty()) "Выберите главы" else "Скачать " + plural(picked.size, "главу", "главы", "глав"), {
            state.downloader.enqueue(manga, chapters.filter { it.id in picked }, names, dir, settings.format, settings.webpToPng)
            choose(emptySet())
            onStart()
        }, icon = Glyph.Save, enabled = picked.isNotEmpty())
    }
}

@Composable
private fun NumberField(value: String, placeholder: String, onChange: (String) -> Unit) = BasicTextField(
    value, { if (it.length <= 6 && it.all { c -> c.isDigit() || c == '.' || c == ',' }) onChange(it) },
    Modifier.width(68.dp), singleLine = true, textStyle = type(15.sp, align = TextAlign.Center, weight = 500), cursorBrush = SolidColor(Paper),
) { field ->
    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0x14F3EDE1)).padding(8.dp), Alignment.Center) {
        if (value.isEmpty()) Label(placeholder, color = Muted)
        field()
    }
}

/** Номера глав. Выбор закрашивается движением мыши, Shift продолжает от прошлой главы. */
@Composable
private fun ChapterGrid(
    chapters: List<MangaChapter>, picked: Set<Long>, saved: Set<Long>, ink: Ink, modifier: Modifier,
    onHover: (MangaChapter?) -> Unit, onRead: (Int) -> Unit, onPick: (Set<Long>) -> Unit,
) {
    val grid = remember(chapters) { LazyGridState() }
    val now by rememberUpdatedState(picked)
    val pick by rememberUpdatedState(onPick)
    val open by rememberUpdatedState(onRead)
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var drag by remember { mutableStateOf<((Int) -> Unit)?>(null) }
    fun at(p: Offset): Int? = grid.layoutInfo.visibleItemsInfo.firstOrNull {
        p.x >= it.offset.x - 3 && p.x < it.offset.x + it.size.width + 3 && p.y >= it.offset.y - 3 && p.y < it.offset.y + it.size.height + 3
    }?.index
    // Если дотянуть выделение до края, список едет дальше сам
    LaunchedEffect(drag != null) {
        while (drag != null) {
            withFrameNanos { }
            val h = grid.layoutInfo.viewportSize.height
            val by = when { pointer.y < 20 -> -9f; pointer.y > h - 20 -> 9f; else -> 0f }
            if (by == 0f) continue
            grid.scrollBy(by)
            at(Offset(pointer.x, pointer.y.coerceIn(8f, h - 8f)))?.let { drag?.invoke(it) }
        }
    }
    LazyVerticalGrid(
        GridCells.Adaptive(58.dp),
        modifier.fillMaxWidth().pointerInput(chapters) {
            var anchor = 0
            var pressed = -1
            var pressedAt = 0L
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    pointer = e.changes.first().position
                    val i = at(pointer)
                    when (e.type) {
                        PointerEventType.Press -> if (i != null && e.buttons.isPrimaryPressed) {
                            val base = now
                            val on = chapters[i].id !in base
                            if (!e.keyboardModifiers.isShiftPressed) anchor = i
                            val start = anchor
                            val paint = { end: Int ->
                                val part = (minOf(start, end)..maxOf(start, end)).mapTo(HashSet()) { chapters[it].id }
                                val next = if (on) base + part else base - part
                                if (next != now) Haptics.tick()
                                pick(next)
                            }
                            paint(i)
                            // Второй щелчок вернул выбор как был, остаётся открыть главу
                            val time = e.changes.first().uptimeMillis
                            val twice = i == pressed && time - pressedAt < 380
                            pressed = if (twice) -1 else i
                            pressedAt = time
                            drag = paint.takeUnless { twice }
                            if (twice) open(i)
                        }
                        PointerEventType.Release -> drag = null
                        PointerEventType.Exit -> if (drag == null) onHover(null)
                        PointerEventType.Move -> { onHover(i?.let(chapters::get)); if (i != null) drag?.invoke(i) }
                    }
                }
            }
        },
        grid, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(chapters.size, { chapters[it].id }) { i ->
            val c = chapters[i]
            val on = c.id in picked
            val shape = RoundedCornerShape(8.dp)
            Box(
                Modifier.height(40.dp).clip(shape).background(if (on) ink.main else Color(0x14F3EDE1))
                    .then(if (c.id in saved && !on) Modifier.border(1.dp, ink.main.copy(alpha = 0.75f), shape) else Modifier)
                    .pointerHoverIcon(PointerIcon.Hand),
                Alignment.Center,
            ) {
                Label(c.numberString() ?: "0", size = 14.sp, weight = if (on) 600 else 500, color = if (on) ink.onMain else if (c.id in saved) ink.main else Paper)
            }
        }
    }
}
