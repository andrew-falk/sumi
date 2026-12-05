package sumi.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import org.koitharu.kotatsu.parsers.model.Manga
import sumi.AppState
import sumi.Download
import sumi.Reader
import sumi.Shelf
import sumi.sites
import kotlin.math.PI
import kotlin.math.sin

private val Drop = PathParser().parsePathString("M12 4C12 4 6 10.6 6 14.4C6 17.7 8.7 20.2 12 20.2C15.3 20.2 18 17.7 18 14.4C18 10.6 12 4 12 4z").toPath()

private class Flight(val manga: Manga, val from: Rect)

private sealed interface Screen { val key: Any }
private object HomeScreen : Screen { override val key = "home" }
private object ShelvesScreen : Screen { override val key = "library" }
private class TitleScreen(val manga: Manga, val shelf: Shelf?) : Screen { override val key = manga.id }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun App(state: AppState) {
    val downloads by state.downloader.downloads.collectAsState()
    val wall = rememberLazyGridState()
    val shelfGrid = rememberLazyGridState()
    // Без сети при запуске сразу показываем скачанное
    var autoLibrary by remember { mutableStateOf(false) }
    LaunchedEffect(state.offline, state.shelves) { if (!autoLibrary && state.offline && !state.shelves.isNullOrEmpty() && state.opened == null) { autoLibrary = true; state.showLibrary() } }
    LaunchedEffect(state.notice) { if (state.notice != null) { delay(3200); state.notice = null } }
    var flight by remember { mutableStateOf<Flight?>(null) }
    var dock by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(Unit) { if (state.items.isEmpty()) state.reload() }
    LaunchedEffect(state.searched, state.settings.site) { wall.scrollToItem(0) }

    val press = remember { arrayOf(Offset.Zero) }
    val reader = state.reader
    var covered by remember { mutableStateOf(false) }
    LaunchedEffect(reader == null) { if (reader == null) covered = false else { delay(700); covered = true } }

    Box(Modifier.fillMaxSize().background(Night).pointerInput(Unit) {
        awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.type == PointerEventType.Press) press[0] = e.changes.first().position } }
    }.onKeyEvent {
        if (it.type != KeyEventType.KeyDown || it.key != Key.Escape) return@onKeyEvent false
        when { state.ask != null -> state.ask = null; state.options -> state.options = false; state.panel -> state.panel = false; state.opened != null -> state.close(); state.library -> state.goHome(); else -> return@onKeyEvent false }
        true
    }) {
        Backdrop(state.ink, if (state.opened == null && state.searched.isEmpty() && !state.library) 1f else 0.5f, state.settings.motion && reader == null && LocalWindowInfo.current.isWindowFocused)
        Column(Modifier.fillMaxSize().graphicsLayer { alpha = if (covered) 0f else 1f }) {
            TopBar(state, downloads) { dock = it }
            SharedTransitionLayout(Modifier.weight(1f)) {
                val screen = state.opened?.let { TitleScreen(it, state.shelf) } ?: if (state.library) ShelvesScreen else HomeScreen
                AnimatedContent(screen, Modifier.fillMaxSize(), contentKey = { it.key }, transitionSpec = {
                    fadeIn(tween(240, 60)) togetherWith fadeOut(tween(140)) using null
                }) { s ->
                    val shared = Shared(this@SharedTransitionLayout, this)
                    when (s) {
                        is TitleScreen -> Details(state, s.manga, shared, s.shelf) { m, from -> flight = Flight(m, from) }
                        ShelvesScreen -> LibraryScreen(state, shared, shelfGrid)
                        else -> Home(state, shared, wall)
                    }
                }
            }
        }

        // Обложка улетает в загрузки
        flight?.takeIf { it.from.width > 0 }?.let { f ->
            val p = remember(f) { Animatable(0f) }
            LaunchedEffect(f) { p.animateTo(1f, tween(620, easing = CubicBezierEasing(0.5f, 0f, 0.1f, 1f))); flight = null }
            CoverImage(f.manga, Modifier.graphicsLayer {
                val k = 24.dp.toPx() / f.from.width
                val to = Rect(dock.left + 6.dp.toPx(), dock.top + 5.dp.toPx(), dock.left + 30.dp.toPx(), dock.top + 5.dp.toPx() + f.from.height * k)
                val r = lerp(f.from, to, p.value)
                val arc = sin(p.value * PI).toFloat()
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = r.left; translationY = r.top + arc * 46.dp.toPx()
                scaleX = r.width / f.from.width; scaleY = r.height / f.from.height
                rotationZ = arc * 10f
                alpha = ((1 - p.value) * 8).coerceIn(0f, 1f)
            }.size(with(LocalDensity.current) { DpSize(f.from.width.toDp(), f.from.height.toDp()) }).clip(RoundedCornerShape(10.dp)))
        }

        val dim by animateFloatAsState(if (state.panel) 0.55f else 0f, tween(220))
        if (dim > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = dim }.background(Color.Black).then(if (state.panel) Modifier.pointerInput(Unit) { detectTapGestures { state.panel = false } } else Modifier))
        LaunchedEffect(downloads.isEmpty()) { if (downloads.isEmpty()) state.panel = false }
        AnimatedVisibility(state.panel, Modifier.align(Alignment.CenterEnd), slideInHorizontally(tween(320, easing = Drawer)) { it }, slideOutHorizontally(tween(200, easing = OutQuint)) { it }) {
            Panel(state, downloads)
        }

        if (state.options) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { state.options = false } })
        AnimatedVisibility(
            state.options, Modifier.align(Alignment.TopEnd).padding(top = 66.dp, end = 44.dp),
            fadeIn(tween(140)) + scaleIn(tween(180, easing = OutQuint), 0.95f, TransformOrigin(1f, 0f)), fadeOut(tween(100)),
        ) { Box(Modifier.pointerInput(Unit) { detectTapGestures { } }) { Options(state) } }

        state.notice?.let { text ->
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 30.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xF2201D1E)).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(18.dp, 12.dp)) { Label(text, weight = 500) }
        }
        state.ask?.let { AskDialog(it) { state.ask = null } }

        val shown = remember { arrayOfNulls<Reader>(1) }
        if (reader != null) shown[0] = reader
        AnimatedVisibility(reader != null, enter = EnterTransition.None, exit = fadeOut(tween(160))) {
            shown[0]?.let { r -> key(r) { Box(Modifier.fillMaxSize().inkReveal(press[0], state.ink.main)) { ReaderScreen(state, r) } } }
        }
    }
}

@Composable
private fun TopBar(state: AppState, downloads: List<Download>, onDock: (Rect) -> Unit) = Row(Modifier.fillMaxWidth().height(76.dp).padding(horizontal = 44.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    if (state.opened != null || state.library) IconButton(Glyph.Back, "Назад", { if (state.opened != null) state.close() else state.goHome() })
    else Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(Seal).clickable(null, null, onClickLabel = "На главную") { state.goHome() }, Alignment.Center) { Canvas(Modifier.size(40.dp)) { scale(size.width / 24f, Offset.Zero) { drawPath(Drop, Paper) } } }
    Row(Modifier.weight(1f).wheelRow(), verticalAlignment = Alignment.CenterVertically) {
        for (site in sites) Press({ state.choose(site) }, padding = PaddingValues(10.dp, 9.dp)) {
            val on = site == state.settings.site && !state.library
            Label(site.title, weight = if (on) 600 else 400, color = if (on) Paper else Muted)
        }
    }
    Row(Modifier.width(250.dp).height(44.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xC41B1819)).padding(start = 14.dp, end = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Glyph(Glyph.Search, 18.dp, Muted)
        BasicTextField(
            state.query, { state.query = it },
            Modifier.weight(1f).onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter)) { state.search(); true } else false },
            singleLine = true, textStyle = type(15.sp), cursorBrush = SolidColor(Paper),
        ) { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (state.query.isEmpty()) Label("Название или ссылка", color = Muted)
                field()
            }
        }
        if (state.query.isNotEmpty()) Press({ state.query = ""; state.search() }, Modifier.size(36.dp), "Очистить поиск", padding = PaddingValues(0.dp)) { Glyph(Glyph.Close, 16.dp, Muted) }
    }
    val count = state.shelves?.size ?: 0
    Press({ if (state.library && state.opened == null) state.goHome() else state.showLibrary() }, Modifier.height(44.dp), "Библиотека",
        color = if (state.library) Paper else Color(0xC41B1819), hover = if (state.library) Color.White else Color(0xFF2C2829), shape = RoundedCornerShape(14.dp), padding = PaddingValues(14.dp, 0.dp)) {
        Glyph(Glyph.Shelf, 18.dp, if (state.library) Night else Paper)
        Label("Библиотека", weight = 600, color = if (state.library) Night else Paper)
        if (count > 0) Box(Modifier.clip(RoundedCornerShape(9.dp)).background(if (state.library) Color(0x260B0A0B) else Color(0x29F3EDE1)).padding(7.dp, 1.dp)) { Label("$count", size = 13.sp, weight = 600, color = if (state.library) Night else Paper) }
    }
    if (downloads.isNotEmpty()) DockButton(downloads, Modifier.onGloballyPositioned { onDock(it.boundsInRoot()) }) { state.panel = true }
    IconButton(Glyph.Tune, "Настройки", { state.options = !state.options })
}
