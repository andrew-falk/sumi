package sumi.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import sumi.*
import kotlin.math.*

/** Капля туши растекается от места щелчка и открывает страницу. */
fun Modifier.inkReveal(from: Offset, color: Color): Modifier = composed {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(680, easing = CubicBezierEasing(0.45f, 0f, 0.1f, 1f))) }
    drawWithContent {
        if (p.value >= 1f) return@drawWithContent drawContent()
        val whole = hypot(max(from.x, size.width - from.x), max(from.y, size.height - from.y)) * 1.2f
        fun blob(k: Float) = Path().apply {
            for (i in 0..96) {
                val a = i / 96f * 2 * PI.toFloat()
                val r = whole * k * (1 + (1f - k * 0.6f) * (0.10f * sin(a * 5 + k * 4) + 0.06f * sin(a * 9 - k * 7)))
                if (i == 0) moveTo(from.x + r, from.y) else lineTo(from.x + cos(a) * r, from.y + sin(a) * r)
            }
            close()
        }
        // Впереди идёт волна цвета обложки, за ней сама страница
        drawPath(blob((p.value * 1.35f).coerceAtMost(1f)), color)
        clipPath(blob(((p.value - 0.14f) / 0.86f).coerceAtLeast(0f))) { this@drawWithContent.drawContent() }
    }
}

@Composable
fun ReaderScreen(state: AppState, reader: Reader) {
    val settings = state.settings
    val scope = rememberCoroutineScope()
    val keys = remember { FocusRequester() }
    var chrome by remember { mutableStateOf(true) }
    var overChrome by remember { mutableStateOf(false) }
    val touched = remember { longArrayOf(System.currentTimeMillis()) }
    val ribbon = settings.strip || reader.tall
    val strip = remember(reader.session, ribbon) { LazyListState(reader.at) }
    val pager = remember(reader.session, ribbon) { PagerState(reader.at) { reader.items.size } }
    val here = reader.here

    LaunchedEffect(Unit) {
        runCatching { keys.requestFocus() }
        while (true) { delay(250); if (chrome && !overChrome && System.currentTimeMillis() - touched[0] > 2200) chrome = false }
    }
    // Запоминаем место и заранее берём соседние страницы
    LaunchedEffect(reader.at, reader.items.size) {
        for (i in reader.at - 2..reader.at + 5) (reader.items.getOrNull(i) as? PageItem)?.let { reader.store.get(it.ref) }
        if (reader.items.isNotEmpty() && reader.at > reader.items.size - 5) reader.more()
    }
    LaunchedEffect(reader) {
        snapshotFlow { reader.place }.collect { if (it != null) settings.keepPlace(reader.manga.id, it); delay(400) }
    }
    fun step(forward: Boolean) {
        if (ribbon) scope.launch { strip.animateScrollBy(strip.layoutInfo.viewportSize.height * if (forward) 0.86f else -0.86f, tween(190, easing = OutQuint)) }
        else scope.launch { pager.scrollToPage((pager.currentPage + if (forward) 1 else -1).coerceIn(0, (reader.items.size - 1).coerceAtLeast(0))) }
    }
    fun leave() { if (state.fullscreen) state.fullscreen = false else state.closeReader() }

    Box(
        Modifier.fillMaxSize().background(Color(0xFF080708)).focusRequester(keys)
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.Escape -> leave()
                    Key.F11, Key.F -> state.fullscreen = !state.fullscreen
                    Key.DirectionRight, Key.PageDown -> step(true)
                    Key.DirectionLeft, Key.PageUp -> step(false)
                    Key.Spacebar -> step(!it.isShiftPressed)
                    Key.DirectionDown -> if (ribbon) scope.launch { strip.animateScrollBy(160f, tween(120, easing = OutQuint)) } else step(true)
                    Key.DirectionUp -> if (ribbon) scope.launch { strip.animateScrollBy(-160f, tween(120, easing = OutQuint)) } else step(false)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .focusable()
            .pointerInput(Unit) {
                var old = Offset.Zero
                awaitPointerEventScope {
                    while (true) {
                        val p = awaitPointerEvent(PointerEventPass.Initial).changes.first().position
                        if ((p - old).getDistance() > 2f) { touched[0] = System.currentTimeMillis(); chrome = true }
                        old = p
                    }
                }
            },
    ) {
        when {
            reader.error != null -> Message(reader.error!!, "Повторить") { reader.open(reader.part) }
            reader.items.isEmpty() -> Headline(spoken(reader.chapters[reader.part]), 44.sp, Modifier.align(Alignment.Center))
            ribbon -> Strip(state, reader, strip)
            else -> Sheets(state, reader, pager, ::step)
        }
        (here as? PageItem)?.let { p ->
            val k by animateFloatAsState(p.number.toFloat() / p.total, tween(220, easing = OutQuint))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).graphicsLayer { scaleX = k; transformOrigin = TransformOrigin(0f, 0f) }.background(state.ink.main))
        }
        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), fadeIn(tween(140)) + slideInVertically(tween(200, easing = OutQuint)) { -it / 3 }, fadeOut(tween(160))) {
            Controls(state, reader, ribbon, ::leave) { overChrome = it }
        }
    }
}

@Composable
private fun Controls(state: AppState, reader: Reader, ribbon: Boolean, onBack: () -> Unit, onHover: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().background(Color(0xF0131112)).pointerInput(Unit) {
        awaitPointerEventScope { while (true) { val t = awaitPointerEvent().type; if (t == PointerEventType.Enter) onHover(true) else if (t == PointerEventType.Exit) onHover(false) } }
    }.padding(horizontal = 24.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    val settings = state.settings
    IconButton(Glyph.Back, "Закрыть книгу", onBack)
    Column(Modifier.weight(1f)) {
        Label(reader.manga.title, weight = 600)
        val page = reader.here as? PageItem
        Label(spoken(reader.chapters[reader.part]) + if (page != null) ", страница ${page.number} из ${page.total}" else "", size = 13.sp, color = Muted)
    }
    if (reader.part > 0) QuietButton("Предыдущая", { reader.open(reader.part - 1) })
    if (reader.part < reader.chapters.lastIndex) QuietButton("Следующая", { reader.open(reader.part + 1) })
    if (!reader.tall) Segments(listOf(true, false), settings.strip, { if (it) "Лента" else "Страницы" }, { settings.strip = it }, 88.dp)
    if (ribbon) Row {
        IconButton(Glyph.Minus, "Уже", { settings.stripWidth = (settings.stripWidth - 80).coerceAtLeast(400) })
        IconButton(Glyph.Plus, "Шире", { settings.stripWidth = (settings.stripWidth + 80).coerceAtMost(1600) })
    }
    IconButton(Glyph.Full, "Во весь экран", { state.fullscreen = !state.fullscreen })
}

/** Сплошная лента для манхвы. */
@Composable
private fun Strip(state: AppState, reader: Reader, list: LazyListState) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val page = with(LocalDensity.current) { minOf(maxWidth, state.settings.stripWidth.dp).toPx() }
    val half = constraints.maxHeight / 2
    // Пока ширина меняется, старое место важнее того, куда съехала лента
    val hold = remember(list) { floatArrayOf(-1f) }
    LaunchedEffect(list, page, half) {
        hold[0] = 1f
        val at = reader.at
        val depth = reader.depth
        val key = (reader.items.getOrNull(at) as? PageItem)?.ref?.key
        if (key != null && depth > 0f) {
            val ratio = withTimeoutOrNull(20_000) { snapshotFlow { reader.ratios[key] }.filterNotNull().first() }
            withFrameNanos { }
            if (ratio != null) list.scrollToItem(at, (depth * page * ratio).toInt() - half)
        }
        withFrameNanos { }
        hold[0] = page
    }
    LaunchedEffect(list, page, half) {
        // Текущей считается страница посередине окна, а не та, что ушла за верхний край
        snapshotFlow {
            list.layoutInfo.visibleItemsInfo.firstOrNull { it.offset + it.size > half }?.let { it.index to ((half - it.offset).toFloat() / it.size).coerceIn(0f, 1f) }
        }.collect { if (it != null && hold[0] == page) { reader.at = it.first; reader.depth = it.second } }
    }
    LazyColumn(Modifier.fillMaxSize(), list, horizontalAlignment = Alignment.CenterHorizontally) {
        items(reader.items, { it.key }, { it is PageItem }) { item ->
            when (item) {
                is PageItem -> Page(reader, item.ref, Modifier.widthIn(max = state.settings.stripWidth.dp).fillMaxWidth())
                is EndItem -> ChapterEnd(state, reader, item.part, Modifier.fillMaxWidth().height(340.dp))
            }
        }
    }
}

/** По странице на экран для манги. Щелчок справа листает вперёд, слева назад. */
@Composable
private fun Sheets(state: AppState, reader: Reader, pager: PagerState, step: (Boolean) -> Unit) {
    val turn by rememberUpdatedState(step)
    LaunchedEffect(pager) {
        var first = true
        snapshotFlow { pager.currentPage }.collect { reader.at = it; reader.depth = 0f; if (!first) Haptics.tick(); first = false }
    }
    HorizontalPager(
        pager, Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { turn(it.x > size.width * 0.4f) } }.pointerInput(Unit) {
            var last = 0L
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    val d = e.changes.first().scrollDelta.y
                    if (e.type != PointerEventType.Scroll || d == 0f || System.currentTimeMillis() - last < 140) continue
                    last = System.currentTimeMillis()
                    turn(d > 0)
                }
            }
        }, beyondViewportPageCount = 1, userScrollEnabled = false, key = { reader.items.getOrNull(it)?.key ?: it },
    ) { i ->
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            when (val item = reader.items.getOrNull(i)) {
                is PageItem -> Page(reader, item.ref, Modifier)
                is EndItem -> ChapterEnd(state, reader, item.part, Modifier.fillMaxSize())
                null -> Unit
            }
        }
    }
}

@Composable
private fun ChapterEnd(state: AppState, reader: Reader, part: Int, modifier: Modifier) = Column(modifier, Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    val next = reader.chapters.getOrNull(part + 1)
    when {
        next == null -> {
            Headline("Дальше пока ничего нет", 34.sp)
            MainButton("Вернуться к списку глав", { state.closeReader() })
        }
        reader.nextError != null && reader.items.lastOrNull()?.part == part -> {
            Headline(spoken(next), 34.sp)
            Label(reader.nextError!!, Modifier.widthIn(max = 480.dp), color = Muted, lines = 3, align = TextAlign.Center)
            QuietButton("Повторить", { reader.more(retry = true) }, Glyph.Retry)
        }
        else -> {
            Label("${spoken(reader.chapters[part])} закончилась", color = Muted)
            Headline(spoken(next), 44.sp)
        }
    }
}

@Composable
private fun Page(reader: Reader, ref: PageRef, modifier: Modifier) {
    val ratio = reader.ratios[ref.key] ?: 1.45f
    var tiles by remember(ref.key) { mutableStateOf<Tiles?>(null) }
    var error by remember(ref.key) { mutableStateOf<String?>(null) }
    var attempt by remember(ref.key) { mutableIntStateOf(0) }
    LaunchedEffect(ref.key, attempt) {
        error = null
        try {
            val picture = reader.store.get(ref).await()
            val ready = withContext(Dispatchers.Default + NonCancellable) { Tiles.of(picture) }
            if (isActive) tiles = ready else ready.close()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = explain(e)
        }
    }
    // Картинки лежат вне памяти Java, поэтому освобождаем их сами
    DisposableEffect(ref.key) { onDispose { tiles?.close() } }
    val shown by animateFloatAsState(if (tiles != null) 1f else 0f, tween(160))
    Box(modifier.aspectRatio(1f / ratio).background(Color(0xFF121011)), Alignment.Center) {
        if (error != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Label(error!!, Modifier.padding(horizontal = 24.dp), color = Muted, lines = 3, align = TextAlign.Center)
            QuietButton("Повторить", { attempt++ }, Glyph.Retry)
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
            val t = tiles?.takeIf { it.open } ?: return@Canvas
            val k = size.height / t.height
            t.parts.forEachIndexed { i, part ->
                val top = (i * Tiles.STEP * k).roundToInt()
                val bottom = ((i * Tiles.STEP + part.height) * k).roundToInt()
                drawImage(part, dstOffset = IntOffset(0, top), dstSize = IntSize(size.width.roundToInt(), bottom - top), filterQuality = FilterQuality.Medium)
            }
        }
    }
}
