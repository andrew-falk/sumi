package sumi.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaState
import sumi.AppState
import sumi.Haptics
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

val MangaState.title: String get() = when (this) {
    MangaState.ONGOING -> "Выходит"
    MangaState.FINISHED -> "Завершена"
    MangaState.ABANDONED -> "Заброшена"
    MangaState.PAUSED -> "На паузе"
    MangaState.UPCOMING -> "Скоро выйдет"
    MangaState.RESTRICTED -> "Закрыта правообладателем"
}

fun facts(manga: Manga) = listOfNotNull(
    manga.state?.title, if (manga.hasRating) "оценка %.1f".format(manga.rating * 10).replace('.', ',') else null,
).joinToString(" · ")

private fun titleSize(text: String) = when { text.length < 16 -> 58.sp; text.length < 30 -> 46.sp; text.length < 55 -> 36.sp; else -> 28.sp }

/** Общий переход обложки между экранами. */
@OptIn(ExperimentalSharedTransitionApi::class)
class Shared(val transition: SharedTransitionScope, val visibility: AnimatedVisibilityScope) {
    @Composable fun cover(id: Long): Modifier = with(transition) {
        Modifier.sharedElement(rememberSharedContentState(id), visibility, boundsTransform = { _, _ -> spring(0.82f, 320f) })
    }
}

@Composable
fun Home(state: AppState, shared: Shared, wall: LazyGridState) = Box(Modifier.fillMaxSize()) {
    when {
        state.error != null && !state.shelves.isNullOrEmpty() -> Message(state.error!! + ". Скачанное можно читать и без интернета", "Открыть библиотеку") { state.showLibrary() }
        state.error != null -> Message(state.error!!, "Повторить") { state.reload() }
        state.items.isEmpty() && state.loading -> Waiting()
        state.items.isEmpty() -> Message("По запросу «${state.searched}» ничего не нашлось. Попробуйте другой сайт или название покороче", "Показать популярное") { state.query = ""; state.search() }
        state.searched.isEmpty() -> Deck(state, shared)
        else -> Wall(state, shared, wall)
    }
}

@Composable
fun BoxScope.Message(text: String, action: String, onClick: () -> Unit) = Column(Modifier.align(Alignment.Center).widthIn(max = 520.dp), Arrangement.spacedBy(22.dp), Alignment.CenterHorizontally) {
    Label(text, size = 18.sp, lines = 5, align = TextAlign.Center)
    MainButton(action, onClick)
}

@Composable
private fun BoxScope.Waiting() {
    val pulse by rememberInfiniteTransition().animateFloat(0.25f, 0.7f, infiniteRepeatable(tween(800), RepeatMode.Reverse))
    Headline("Листаю каталог", 34.sp, Modifier.align(Alignment.Center).graphicsLayer { alpha = pulse })
}

/** Популярное: объёмная колода обложек. Колесо, стрелки или перетаскивание. */
@Composable
private fun Deck(state: AppState, shared: Shared) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val scope = rememberCoroutineScope()
    val place = remember { Animatable(state.focus.toFloat()) }
    val last = state.items.lastIndex
    val keys = remember { FocusRequester() }
    // При запуске колода раздаётся веером, дальше это не повторяется
    val deal = remember { Animatable(if (state.dealt) 1f else 0f) }
    LaunchedEffect(Unit) { state.dealt = true; deal.animateTo(1f, tween(900, 80, OutQuint)) }
    fun go(to: Int, fast: Boolean = false) {
        state.focus = to.coerceIn(0, last)
        scope.launch { place.animateTo(state.focus.toFloat(), spring(if (fast) 1f else 0.82f, if (fast) 900f else 210f)) }
    }
    val height = (maxHeight * 0.72f).coerceAtMost(540.dp)
    val width = height * 0.69f
    val shiftX = maxWidth * 0.14f
    val textWidth = maxWidth * 0.36f
    val current = state.items[state.focus.coerceIn(0, last)]
    val cover = rememberCover(current)
    LaunchedEffect(current.id, cover) { cover?.let { state.ink = it.ink } }
    LaunchedEffect(state.focus, state.items.size) { if (state.focus > last - 8) state.more() }
    LaunchedEffect(Unit) { runCatching { keys.requestFocus() } }
    LaunchedEffect(Unit) { snapshotFlow { place.value.roundToInt() }.drop(1).collect { Haptics.tick() } }

    Box(
        Modifier.fillMaxSize().focusRequester(keys)
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) false
                else when (it.key) {
                    Key.DirectionRight -> { go(state.focus + 1, true); true }
                    Key.DirectionLeft -> { go(state.focus - 1, true); true }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(last) {
                awaitPointerEventScope {
                    var sum = 0f
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type != PointerEventType.Scroll) continue
                        val d = e.changes.first().scrollDelta
                        sum += if (abs(d.x) > abs(d.y)) d.x else d.y
                        if (abs(sum) >= 1f) { go(state.focus + sum.sign.toInt() * maxOf(1, abs(sum).toInt())); sum = 0f }
                    }
                }
            }
            .draggable(
                rememberDraggableState { dx -> scope.launch { place.snapTo((place.value - dx / (width.value * 1.1f)).coerceIn(-0.3f, last + 0.3f)) } },
                Orientation.Horizontal,
                onDragStopped = { v -> go((place.value - v / 2600f).roundToInt()) },
            ),
    ) {
        for (i in (state.focus - 4).coerceAtLeast(0)..(state.focus + 8).coerceAtMost(last)) key(state.items[i].id) {
            val manga = state.items[i]
            val front = i == state.focus
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier.align(Alignment.Center).offset(x = shiftX, y = (-26).dp).zIndex(-abs(i - state.focus).toFloat()).size(width, height)
                    .graphicsLayer {
                        val d = i - place.value
                        val near = d.coerceIn(-1f, 1f)
                        val far = (abs(d) - 1).coerceAtLeast(0f)
                        translationX = size.width * (near * 0.74f + sign(d) * far * 0.36f) * deal.value
                        translationY = (1 - deal.value) * 60.dp.toPx()
                        rotationY = -near * 46f * deal.value
                        val s = 1f - abs(near) * 0.14f - far * 0.05f
                        scaleX = s; scaleY = s
                        cameraDistance = 11f
                        // Слева лежит текст, поэтому пролистанные обложки уходят в темноту раньше
                        alpha = if (d < 0) (1f + (d + 0.15f) * 0.85f).coerceIn(0f, 1f) else (1f - (d - 4.5f) * 0.6f).coerceIn(0f, 1f)
                    },
            ) {
                // Отражение на мокрой туши
                CoverImage(manga, Modifier.fillMaxSize().offset(y = height + 5.dp)
                    .graphicsLayer { scaleY = -1f; compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0.72f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.26f)), blendMode = BlendMode.DstIn)
                    }.clip(shape))
                Box(
                    Modifier.fillMaxSize().then(if (front) shared.cover(manga.id).tilt() else Modifier)
                        .shadow(if (front) 40.dp else 14.dp, shape).clip(shape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(null, null, onClickLabel = manga.title) { if (front) state.open(manga) else go(i) },
                ) {
                    CoverImage(manga, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = (abs(i - place.value) * 0.34f).coerceIn(0f, 0.72f) }.background(Night))
                }
            }
        }
        Column(Modifier.align(Alignment.CenterStart).padding(start = 44.dp).width(textWidth).offset(y = (-26).dp)) {
            AnimatedContent(current, transitionSpec = {
                (fadeIn(tween(220, 40)) + slideInVertically(tween(260, 40, OutQuint)) { 22 }) togetherWith fadeOut(tween(90)) using null
            }, contentKey = { it.id }) { manga ->
                Column {
                    Headline(manga.title, titleSize(manga.title), lines = 5)
                    val line = facts(manga)
                    if (line.isNotEmpty()) Label(line, Modifier.padding(top = 18.dp), size = 16.sp, color = Muted)
                }
            }
            MainButton("Выбрать главы", { state.open(current) }, Modifier.padding(top = 30.dp))
        }
    }
}

/** Результаты поиска: стена обложек. */
@Composable
private fun Wall(state: AppState, shared: Shared, grid: LazyGridState) {
    val nearEnd by remember { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > state.items.size - 12 } }
    LaunchedEffect(nearEnd, state.items.size) { if (nearEnd) state.more() }
    LaunchedEffect(state.items.firstOrNull()?.id) { state.items.firstOrNull()?.let { Covers.load(it)?.let { c -> state.ink = c.ink } } }
    LazyVerticalGrid(
        GridCells.Adaptive(176.dp), Modifier.fillMaxSize(), grid, PaddingValues(44.dp, 18.dp, 44.dp, 60.dp),
        horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        itemsIndexed(state.items, key = { _, m -> m.id }) { i, manga ->
            val enter = remember { Animatable(if (i < 24 && grid.firstVisibleItemIndex == 0) 0f else 1f) }
            LaunchedEffect(Unit) { enter.animateTo(1f, tween(300, (i * 28).coerceAtMost(400), OutQuint)) }
            Column(Modifier.graphicsLayer { alpha = enter.value; translationY = (1 - enter.value) * 26.dp.toPx() }) {
                Box(shared.cover(manga.id).tilt(12f).fillMaxWidth().aspectRatio(0.69f).clip(RoundedCornerShape(9.dp))
                    .pointerHoverIcon(PointerIcon.Hand).clickable(null, null, onClickLabel = manga.title) {
                        Covers.cached(manga)?.let { state.ink = it.ink }
                        state.open(manga)
                    }) { CoverImage(manga, Modifier.fillMaxSize()) }
                Label(manga.title, Modifier.padding(top = 11.dp), weight = 500, lines = 2)
                val line = facts(manga)
                if (line.isNotEmpty()) Label(line, Modifier.padding(top = 2.dp), size = 13.sp, color = Muted)
            }
        }
    }
}
