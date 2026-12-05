package sumi.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.koitharu.kotatsu.parsers.model.Manga
import sumi.Sources
import kotlin.math.PI
import kotlin.math.sin

class Cover(val image: ImageBitmap, val ink: Ink)

object Covers {
    private val gate = Semaphore(8)
    private val cache = object : LinkedHashMap<String, Cover>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Cover>) = size > 140
    }

    fun cached(manga: Manga): Cover? = synchronized(cache) { cache[key(manga)] }
    private fun key(manga: Manga) = (manga.largeCoverUrl ?: manga.coverUrl).orEmpty()

    suspend fun load(manga: Manga): Cover? {
        cached(manga)?.let { return it }
        for (url in listOfNotNull(manga.largeCoverUrl, manga.coverUrl).filter { it.startsWith("http") || it.startsWith("file:") }.distinct()) {
            try {
                val cover = withContext(Dispatchers.IO) { gate.withPermit { decode(if (url.startsWith("file:")) java.io.File(java.net.URI(url)).readBytes() else Sources.bytes(url, manga.source)) } }
                synchronized(cache) { cache[key(manga)] = cover }
                return cover
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Пробуем обложку поменьше, а без неё покажем название
            }
        }
        return null
    }

    private fun decode(data: ByteArray): Cover = org.jetbrains.skia.Image.makeFromEncoded(data).use { src ->
        val k = minOf(1f, 620f / src.width)
        val w = (src.width * k).toInt().coerceAtLeast(1)
        val h = (src.height * k).toInt().coerceAtLeast(1)
        Surface.makeRasterN32Premul(w, h).use { s ->
            s.canvas.drawImageRect(src, Rect.makeWH(src.width.toFloat(), src.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.MITCHELL, null, true)
            val image = s.makeImageSnapshot().toComposeImageBitmap()
            Cover(image, inkOf(image))
        }
    }

    /** Самый заметный цвет обложки и второй, не похожий на него. */
    private fun inkOf(image: ImageBitmap): Ink {
        val pixels = image.toPixelMap()
        val weight = FloatArray(24); val sat = FloatArray(24); val light = FloatArray(24)
        val hsb = FloatArray(3)
        for (y in 0 until 40) for (x in 0 until 28) {
            val c = pixels[x * (image.width - 1) / 27, y * (image.height - 1) / 39]
            java.awt.Color.RGBtoHSB((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt(), hsb)
            val w = hsb[1] * hsb[1] * hsb[2]
            val bin = (hsb[0] * 24).toInt() % 24
            weight[bin] += w; sat[bin] += hsb[1] * w; light[bin] += hsb[2] * w
        }
        val best = weight.indices.maxBy { weight[it] }
        if (weight[best] < 8f) return Ink(Color(0xFFD8D0C2), Color(0xFF8C8478))
        fun color(i: Int) = Color.hsv(i * 15f + 7.5f, (sat[i] / weight[i]).coerceIn(0.35f, 0.78f), (light[i] / weight[i]).coerceIn(0.78f, 0.96f))
        val other = weight.indices.filter { minOf((it - best + 24) % 24, (best - it + 24) % 24) >= 3 }.maxBy { weight[it] }
        return Ink(color(best), if (weight[other] > 3f) color(other) else color(best).copy(red = color(best).red * 0.7f, blue = color(best).blue * 0.7f))
    }
}

@Composable
fun rememberCover(manga: Manga): Cover? {
    var cover by remember(manga.id) { mutableStateOf(Covers.cached(manga)) }
    LaunchedEffect(manga.id) { if (cover == null) cover = Covers.load(manga) }
    return cover
}

@Composable
fun CoverImage(manga: Manga, modifier: Modifier = Modifier) {
    val cover = rememberCover(manga)
    val shown by animateFloatAsState(if (cover != null) 1f else 0f, tween(260, easing = OutQuint))
    Box(modifier.background(Color(0xFF1D1A1B))) {
        if (shown < 1f) Headline(manga.title, 17.sp, Modifier.align(Alignment.BottomStart).padding(14.dp), 5)
        if (cover != null) Image(cover.image, manga.title, Modifier.fillMaxSize().graphicsLayer { alpha = shown }, contentScale = ContentScale.Crop)
    }
}

/** Карточка поворачивается за курсором и ловит блик. */
fun Modifier.tilt(max: Float = 10f): Modifier = composed {
    var at by remember { mutableStateOf(Offset.Zero) }
    var over by remember { mutableStateOf(false) }
    val soft = spring<Float>(0.65f, 170f)
    val x by animateFloatAsState(if (over) at.x else 0f, soft)
    val y by animateFloatAsState(if (over) at.y else 0f, soft)
    val glow by animateFloatAsState(if (over) 1f else 0f, tween(200))
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                over = e.type != PointerEventType.Exit
                e.changes.firstOrNull()?.position?.let { at = Offset((it.x / size.width * 2 - 1).coerceIn(-1f, 1f), (it.y / size.height * 2 - 1).coerceIn(-1f, 1f)) }
            }
        }
    }.graphicsLayer { rotationY = x * max; rotationX = -y * max; cameraDistance = 16f }
        .drawWithContent {
            drawContent()
            if (glow > 0f) drawRect(
                Brush.radialGradient(listOf(Color.White.copy(alpha = 0.26f * glow), Color.Transparent), Offset((x + 1) / 2 * size.width, (y + 1) / 2 * size.height), size.width * 0.9f),
                blendMode = BlendMode.Screen,
            )
        }
}

private val gray = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f); timesAssign(ColorMatrix().apply { setToScale(0.42f, 0.42f, 0.42f, 1f) }) })

/** Обложка заливается цветом по мере загрузки: уровень краски и есть прогресс. */
@Composable
fun InkCover(manga: Manga, progress: Float, flowing: Boolean, modifier: Modifier) {
    val cover = rememberCover(manga)
    val level by animateFloatAsState(progress, tween(600, easing = OutQuint))
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(flowing) { if (flowing) while (true) withFrameNanos { phase = (it / 1e9 % 1000).toFloat() } }
    Box(modifier.background(Color(0xFF1D1A1B))) {
        if (cover == null) return@Box
        Image(cover.image, manga.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = gray)
        Image(cover.image, null, Modifier.fillMaxSize().drawWithContent {
            if (level >= 0.999f) return@drawWithContent drawContent()
            val amp = if (flowing) size.height * 0.018f else 0f
            fun surface(x: Float) = size.height * (1 - level) + amp * (sin(x / size.width * 2 * PI + phase * 2.6) + 0.6 * sin(x / size.width * 5 * PI - phase * 3.7)).toFloat()
            val line = Path().apply { moveTo(0f, surface(0f)); for (i in 1..24) lineTo(size.width * i / 24, surface(size.width * i / 24)) }
            val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
            clipPath(fill) { this@drawWithContent.drawContent() }
            if (level > 0f) drawPath(line, Paper, style = Stroke(1.5f * density))
        }, contentScale = ContentScale.Crop)
    }
}
