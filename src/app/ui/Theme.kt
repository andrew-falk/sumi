package sumi.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import sumi.Haptics

val Night = Color(0xFF0B0A0B)
val Sheet = Color(0xFF151314)
val Paper = Color(0xFFF3EDE1)
val Muted = Color(0xFFB5AEA3)
val Line = Color(0x24F3EDE1)
val Seal = Color(0xFFE5402B)

val OutQuint = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
val Drawer = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

val Dela = FontFamily(Font("fonts/dela.ttf"))
private fun golos(w: Int) = Font("fonts/golos.ttf", FontWeight(w), FontStyle.Normal, FontVariation.Settings(FontVariation.weight(w)))
val Golos = FontFamily(golos(400), golos(500), golos(600))

fun type(size: TextUnit = 15.sp, color: Color = Paper, weight: Int = 400, family: FontFamily = Golos, line: Float = 1.4f, align: TextAlign = TextAlign.Start) =
    TextStyle(color = color, fontSize = size, fontWeight = FontWeight(weight), fontFamily = family, lineHeight = size * line, textAlign = align)

@Composable
fun Label(text: String, modifier: Modifier = Modifier, size: TextUnit = 15.sp, color: Color = Paper, weight: Int = 400, lines: Int = 1, align: TextAlign = TextAlign.Start) =
    BasicText(text, modifier, type(size, color, weight, align = align), maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
fun Headline(text: String, size: TextUnit, modifier: Modifier = Modifier, lines: Int = 3) =
    BasicText(text, modifier, type(size, family = Dela, line = 1.12f), maxLines = lines, overflow = TextOverflow.Ellipsis)

/** Нажимаемая поверхность: чуть проседает под курсором, рамка видна только при работе с клавиатуры. */
@Composable
fun Press(
    onClick: () -> Unit, modifier: Modifier = Modifier, label: String? = null, enabled: Boolean = true, color: Color = Color.Transparent,
    hover: Color = Color(0x1AF3EDE1), shape: Shape = RoundedCornerShape(12.dp), padding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
    content: @Composable RowScope.(hovered: Boolean) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val keys = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, tween(130, easing = OutQuint))
    val fill by animateColorAsState(if (hovered && enabled) hover else color, tween(140))
    Row(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.45f }
            .clip(shape).background(fill)
            .then(if (focused && keys) Modifier.border(2.dp, Paper, shape) else Modifier)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(source, null, enabled, label, Role.Button, onClick)
            .padding(padding),
        Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) { content(hovered) }
}

@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Glyph? = null, enabled: Boolean = true) =
    Press(onClick, modifier, enabled = enabled, color = Paper, hover = Color.White, shape = RoundedCornerShape(14.dp), padding = PaddingValues(22.dp, 14.dp)) {
        if (icon != null) Glyph(icon, 19.dp, Night)
        Label(text, size = 16.sp, color = Night, weight = 600)
    }

@Composable
fun QuietButton(text: String, onClick: () -> Unit, icon: Glyph? = null, modifier: Modifier = Modifier) =
    Press(onClick, modifier, color = Color(0x12F3EDE1), hover = Color(0x26F3EDE1)) {
        if (icon != null) Glyph(icon, 17.dp)
        Label(text, size = 14.sp, weight = 500)
    }

/** Кнопка для действий, которые убирают данные. */
@Composable
fun DangerButton(text: String, onClick: () -> Unit, icon: Glyph? = null, enabled: Boolean = true, modifier: Modifier = Modifier) =
    Press(onClick, modifier, enabled = enabled, color = Color(0x29E5402B), hover = Color(0x47E5402B), shape = RoundedCornerShape(14.dp), padding = PaddingValues(20.dp, 14.dp)) {
        if (icon != null) Glyph(icon, 18.dp, Color(0xFFFF9C8A))
        Label(text, size = 16.sp, color = Color(0xFFFF9C8A), weight = 600)
    }

@Composable
fun IconButton(icon: Glyph, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) =
    Press(onClick, modifier.size(40.dp), label, padding = PaddingValues(0.dp)) { Glyph(icon, 20.dp, contentLabel = label) }

/** Переключатель с ползунком, который переезжает к выбранному пункту. */
@Composable
fun <T> Segments(items: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit, width: Dp = 76.dp) {
    val x by animateDpAsState(width * items.indexOf(selected), spring(0.86f, 620f))
    Box(Modifier.clip(RoundedCornerShape(13.dp)).background(Color(0x14F3EDE1)).padding(4.dp)) {
        Box(Modifier.offset { IntOffset(x.roundToPx(), 0) }.size(width, 36.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x2EF3EDE1)))
        Row {
            for (item in items) Press({ if (item != selected) Haptics.bump(); onSelect(item) }, Modifier.size(width, 36.dp), hover = Color.Transparent, padding = PaddingValues(0.dp)) {
                Label(title(item), size = 14.sp, weight = if (item == selected) 600 else 400, color = if (item == selected) Paper else Muted)
            }
        }
    }
}

@Composable
fun Switch(text: String, hint: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val x by animateDpAsState(if (on) 18.dp else 0.dp, spring(0.8f, 700f))
    Press({ Haptics.bump(); onChange(!on) }, Modifier.fillMaxWidth(), padding = PaddingValues(10.dp)) {
        Column(Modifier.weight(1f)) { Label(text, weight = 500); Label(hint, size = 13.sp, color = Muted, lines = 2) }
        Box(Modifier.size(44.dp, 26.dp).clip(RoundedCornerShape(13.dp)).background(if (on) Paper else Color(0x2EF3EDE1)).padding(4.dp)) {
            Box(Modifier.offset { IntOffset(x.roundToPx(), 0) }.size(18.dp).clip(RoundedCornerShape(9.dp)).background(if (on) Night else Muted))
        }
    }
}

/** Ряд, который едет от обычного колеса и растворяется у края, пока есть что листать. */
fun Modifier.wheelRow(): Modifier = composed {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val edge = 36.dp.toPx() / size.width
            if (scroll.canScrollForward) drawRect(Brush.horizontalGradient(1f - edge to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            if (scroll.canScrollBackward) drawRect(Brush.horizontalGradient(0f to Color.Transparent, edge to Color.Black), blendMode = BlendMode.DstIn)
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.type == PointerEventType.Scroll) scope.launch { scroll.scrollBy(e.changes.first().scrollDelta.y * 60.dp.toPx()) }
                }
            }
        }
        .horizontalScroll(scroll)
}

enum class Glyph(path: String) {
    Search("M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14 M20 20l-4-4"), Back("M19 12H5 M12 19l-7-7 7-7"), Close("M18 6L6 18 M6 6l12 12"),
    Folder("M3 6a2 2 0 0 1 2-2h4l2 3h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"), Save("M12 4v12 M7 11l5 5 5-5 M5 20h14"),
    Retry("M20 12a8 8 0 1 1-2.4-5.7L20 8.5 M20 4v4.5h-4.5"), Tune("M4 8h9 M17 8h3 M15 6a2 2 0 1 0 0 4a2 2 0 1 0 0-4 M4 16h3 M11 16h9 M9 14a2 2 0 1 0 0 4a2 2 0 1 0 0-4"),
    Shelf("M5 4h3v16H5z M10 4h3v16h-3z M15.6 5.1l2.9-.8 3.6 14.6-2.9.8z"), Trash("M4 7h16 M10 11v6 M14 11v6 M6 7l1 13h10l1-13 M9 7V4h6v3"),
    Book("M12 6c-2-1.5-5-2-8-2v14c3 0 6 .5 8 2c2-1.5 5-2 8-2V4c-3 0-6 .5-8 2z M12 6v14"), Minus("M6 12h12"), Plus("M6 12h12 M12 6v12"),
    Full("M4 9V4h5 M20 9V4h-5 M4 15v5h5 M20 15v5h-5"),
    Link("M14 4h6v6 M20 4l-9 9 M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5");

    val shape: Path by lazy { PathParser().parsePathString(path).toPath() }
}

@Composable
fun Glyph(glyph: Glyph, size: Dp, color: Color = Paper, contentLabel: String? = null) = Canvas(Modifier.size(size)) {
    scale(this.size.width / 24f, Offset.Zero) { drawPath(glyph.shape, color, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
}
