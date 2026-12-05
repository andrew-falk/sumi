package sumi

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.sun.jna.Function
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import io.github.vinceglb.filekit.FileKit
import org.jetbrains.skia.Image
import sumi.ui.App
import java.awt.Dimension

fun main() {
    FileKit.init("Sumi")
    application {
        val scope = rememberCoroutineScope()
        MainWindow(remember { AppState(scope) }, ::exitApplication)
    }
}

@Composable
fun MainWindow(state: AppState, onClose: () -> Unit, onReady: (ComposeWindow) -> Unit = {}) {
    val icon = remember { BitmapPainter(Image.makeFromEncoded(AppState::class.java.getResourceAsStream("/icon.png")!!.readBytes()).toComposeImageBitmap()) }
    val frame = rememberWindowState(size = DpSize(1320.dp, 840.dp), position = WindowPosition(Alignment.Center))
    val usual = remember { arrayOf(WindowPlacement.Floating) }
    LaunchedEffect(state.fullscreen) {
        if (state.fullscreen) { usual[0] = frame.placement; frame.placement = WindowPlacement.Fullscreen }
        else if (frame.placement == WindowPlacement.Fullscreen) frame.placement = usual[0]
    }
    LaunchedEffect(state.settings.haptics) { Haptics.enabled = state.settings.haptics }
    Window(onClose, frame, title = "Sumi", icon = icon) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(1100, 700)
            darkTitleBar(window.windowHandle)
            onReady(window)
        }
        App(state)
    }
}

/** Заголовок окна сливается с фоном. На старых Windows просто останется обычным. */
private fun darkTitleBar(handle: Long) = runCatching {
    val set = Function.getFunction("dwmapi", "DwmSetWindowAttribute")
    for ((attribute, value) in listOf(20 to 1, 35 to 0x0B0A0B, 34 to 0x0B0A0B)) set.invoke(Int::class.java, arrayOf(Pointer(handle), attribute, IntByReference(value), 4))
}
