package com.sebasgl1.streamiocast.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.sebasgl1.streamiocast.desktop.ui.App
import kotlinx.coroutines.launch

fun main() {
    // Catálogo por defecto (Cinemeta) y "Continuar viendo" desde tu cuenta de Stremio.
    DesktopApp.scope.launch {
        runCatching { DesktopApp.repo.ensureDefaults() }
        DesktopApp.sync.pull()
    }
    application {
        val state = rememberWindowState(size = DpSize(1360.dp, 860.dp))
        Window(
            onCloseRequest = {
                DesktopApp.player.shutdown()
                exitApplication()
            },
            title = "Streamio Cast",
            state = state,
        ) {
            window.minimumSize = java.awt.Dimension(960, 640)
            App()
        }
    }
}
