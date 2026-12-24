package com.sebasgl1.streamiocast.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.sebasgl1.streamiocast.desktop.platform.SingleInstance
import com.sebasgl1.streamiocast.desktop.platform.UpdateCheck
import com.sebasgl1.streamiocast.desktop.ui.App
import com.sebasgl1.streamiocast.desktop.ui.Navigator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

fun main() {
    // Dos ventanas a la vez se borrarían los torrents una a la otra: la segunda trae al frente la primera.
    if (!SingleInstance.acquire()) return
    // Catálogo por defecto (Cinemeta) y "Continuar viendo" desde tu cuenta de Stremio.
    DesktopApp.scope.launch {
        runCatching { DesktopApp.repo.ensureDefaults() }
        DesktopApp.sync.pull()
    }
    DesktopApp.scope.launch { UpdateCheck.run() }
    application {
        val saved = remember { DesktopApp.prefs.windowSize }
        val state = rememberWindowState(
            size = parseSize(saved),
            placement = if (saved?.endsWith(MAX) == true) WindowPlacement.Maximized else WindowPlacement.Floating,
        )
        val nav = remember { Navigator() }
        var closing by remember { mutableStateOf(false) }
        Window(
            onCloseRequest = {
                saveSize(state)
                closing = true
            },
            // Al cerrar se oculta ya, mientras se termina de guardar dónde ibas.
            visible = !closing,
            title = "Streamio Cast",
            icon = painterResource("icono.png"),
            state = state,
            onKeyEvent = { e ->
                // Escape o Alt + ← = atrás (si nadie más usó la tecla, por ejemplo un menú abierto).
                val back = e.key == Key.Escape || (e.key == Key.DirectionLeft && e.isAltPressed)
                if (e.type == KeyEventType.KeyDown && back && nav.canGoBack) {
                    nav.back()
                    true
                } else {
                    false
                }
            },
        ) {
            LaunchedEffect(Unit) { window.minimumSize = java.awt.Dimension(960, 640) }
            LaunchedEffect(Unit) {
                while (true) {
                    delay(700)
                    if (SingleInstance.takeShowRequest()) {
                        state.isMinimized = false
                        window.toFront()
                        window.requestFocus()
                    }
                }
            }
            LaunchedEffect(closing) {
                if (!closing) return@LaunchedEffect
                runCatching { DesktopApp.player.shutdown() }
                exitApplication()
            }
            App(nav)
        }
    }
}

private const val MAX = "+max"

private fun parseSize(text: String?): DpSize {
    val parts = text?.removeSuffix(MAX)?.split('x')?.mapNotNull { it.toIntOrNull() }
    if (parts == null || parts.size != 2) return DpSize(1360.dp, 860.dp)
    // Nunca más grande que la pantalla de ahora (por si cambiaste de monitor).
    val screen = runCatching { java.awt.Toolkit.getDefaultToolkit().screenSize }.getOrNull()
    val w = parts[0].coerceIn(960, maxOf(960, screen?.width ?: 3840))
    val h = parts[1].coerceIn(640, maxOf(640, screen?.height ?: 2160))
    return DpSize(w.dp, h.dp)
}

private fun saveSize(state: WindowState) {
    runCatching {
        val max = state.placement == WindowPlacement.Maximized
        // Maximizada, el tamaño es el de la pantalla: se conserva el que tenía antes.
        val size = if (max) DesktopApp.prefs.windowSize?.removeSuffix(MAX) ?: "1360x860" else
            "${state.size.width.value.toInt()}x${state.size.height.value.toInt()}"
        DesktopApp.prefs.windowSize = size + if (max) MAX else ""
    }
}
