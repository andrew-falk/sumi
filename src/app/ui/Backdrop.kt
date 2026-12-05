package sumi.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlinx.coroutines.delay
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/** Тушь в воде, напечатанная растровой точкой, как фон в манге. Красится в цвета обложки. */
private const val INK = """
uniform float2 size; uniform float t; uniform float cell; uniform float power; uniform float3 a; uniform float3 b;
float perm(float x) { x = (34.0 * x + 1.0) * x; return floor(x - 289.0 * floor((x + 0.5) / 289.0) + 0.5); }
float hash(float2 p) { p = p - 289.0 * floor((p + 0.5) / 289.0); return perm(perm(p.x) + p.y) / 289.0; }
float noise(float2 p) {
  float2 i = floor(p); float2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + float2(1, 0)), f.x), mix(hash(i + float2(0, 1)), hash(i + float2(1, 1)), f.x), f.y);
}
float fbm(float2 p) {
  float v = 0.04; float k = 0.5;
  for (int i = 0; i < 3; i++) { v += k * noise(p); p = float2(p.x * 1.6 + p.y * 1.2, p.y * 1.6 - p.x * 1.2); k *= 0.5; }
  return v;
}
half4 main(float2 p) {
  float2 uv = p / size.y;
  float2 q = float2(fbm(uv * 1.5 + t * 0.05), fbm(uv * 1.5 + float2(5.2, 1.3) - t * 0.04));
  float v = fbm(uv * 1.3 + q * 2.1 + t * 0.02);
  float ink = smoothstep(0.33, 0.62, v) * mix(0.28, 1.0, smoothstep(0.05, 0.75, p.x / size.x));
  float3 color = mix(a, b, clamp(q.x * 2.2 - 0.6, 0.0, 1.0));
  float2 f = fract(float2(p.x + p.y, p.y - p.x) * 0.7071 / cell) - 0.5;
  float r = ink * 0.60;
  float dotted = (1.0 - smoothstep(r - 0.10, r + 0.10, length(f))) * smoothstep(0.0, 0.25, ink);
  float3 c = float3(0.0431, 0.0392, 0.0431) + (color * ink * 0.36 + color * dotted * (0.10 + ink * 0.26)) * power;
  return half4(half3(c), 1.0);
}
"""

@Composable
fun Backdrop(ink: Ink, strength: Float, moving: Boolean) {
    val a by animateColorAsState(ink.main, tween(900))
    val b by animateColorAsState(ink.second, tween(900))
    val power by animateFloatAsState(strength, tween(500))
    val shader = remember { RuntimeShaderBuilder(RuntimeEffect.makeForShader(INK)) }
    val paint = remember { Paint() }
    var time by remember { mutableFloatStateOf(12f) }
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        // 24 кадров в секунду фону хватает, видеокарта остаётся свободной
        while (true) { delay(42); time += 0.042f }
    }
    Canvas(Modifier.fillMaxSize()) {
        shader.uniform("size", size.width, size.height)
        shader.uniform("t", time)
        shader.uniform("power", power)
        shader.uniform("cell", 6.5f * density)
        shader.uniform("a", a.red, a.green, a.blue)
        shader.uniform("b", b.red, b.green, b.blue)
        paint.shader = shader.makeShader()
        drawIntoCanvas { it.nativeCanvas.drawRect(Rect.makeWH(size.width, size.height), paint) }
    }
}

/** Цвета, снятые с обложки. */
data class Ink(val main: Color, val second: Color) {
    val onMain: Color get() = if (main.red * 0.3f + main.green * 0.59f + main.blue * 0.11f > 0.52f) Night else Paper

    companion object {
        val Default = Ink(Color(0xFFE5402B), Color(0xFF8C8478))
    }
}
