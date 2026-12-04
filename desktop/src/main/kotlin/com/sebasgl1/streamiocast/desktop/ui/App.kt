package com.sebasgl1.streamiocast.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sebasgl1.streamiocast.desktop.DesktopApp
import com.sebasgl1.streamiocast.desktop.player.PlayerState
import com.sebasgl1.streamiocast.history.formatClock
import com.sebasgl1.streamiocast.torrent.TorrentStats
import java.awt.Desktop

@Composable
fun App() {
    StreamioTheme {
        val nav = remember { Navigator() }
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxHeight(),
                    header = {
                        Text(
                            "Streamio",
                            color = Accent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    },
                ) {
                    val root = nav.stack.first()
                    NavigationRailItem(
                        selected = root == Screen.Home,
                        onClick = { nav.root(Screen.Home) },
                        icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                        label = { Text("Inicio") },
                    )
                    NavigationRailItem(
                        selected = root == Screen.Search,
                        onClick = { nav.root(Screen.Search) },
                        icon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        label = { Text("Buscar") },
                    )
                    NavigationRailItem(
                        selected = root == Screen.Settings,
                        onClick = { nav.root(Screen.Settings) },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                        label = { Text("Ajustes") },
                    )
                }
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (val screen = nav.current) {
                            Screen.Home -> HomeScreen(nav)
                            Screen.Search -> SearchScreen(nav)
                            Screen.Settings -> SettingsScreen()
                            is Screen.Detail -> DetailScreen(nav, screen)
                            is Screen.Streams -> StreamsScreen(nav, screen)
                        }
                    }
                    PlayerBar()
                }
            }
        }
    }
}

/** Barra de abajo: qué se está abriendo o reproduciendo en mpv. */
@Composable
private fun PlayerBar() {
    val state by DesktopApp.player.state.collectAsState()
    AnimatedVisibility(visible = state !is PlayerState.Idle) {
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (val s = state) {
                    is PlayerState.Preparing -> {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Column(Modifier.weight(1f)) {
                            Text(s.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(s.message, s.stats?.let { statsLine(it) }).joinToString("  ·  "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = { DesktopApp.player.stop() }) { Text("Cancelar") }
                    }

                    is PlayerState.Playing -> {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(s.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (s.durationMs > 0) {
                                LinearProgressIndicator(
                                    progress = { (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            val line = listOfNotNull(
                                if (s.durationMs > 0) "${formatClock(s.positionMs)} / ${formatClock(s.durationMs)}" else null,
                                if (s.paused) "En pausa" else null,
                                s.stats?.let { statsLine(it) },
                                s.nextUp?.let { "Sigue: $it (tecla N)" },
                            ).joinToString("  ·  ")
                            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            s.notes.forEach { note ->
                                Text(note, style = MaterialTheme.typography.bodySmall, color = Good)
                            }
                        }
                        Button(onClick = { DesktopApp.player.stop() }) { Text("Cerrar reproductor") }
                    }

                    is PlayerState.Failed -> {
                        Column(Modifier.weight(1f)) {
                            Text(s.title, fontWeight = FontWeight.SemiBold)
                            Text(s.message, color = Warn, style = MaterialTheme.typography.bodySmall)
                        }
                        s.logFile?.takeIf { it.isFile }?.let { log ->
                            TextButton(onClick = { runCatching { Desktop.getDesktop().open(log) } }) { Text("Ver registro") }
                        }
                        OutlinedButton(onClick = { DesktopApp.player.dismissError() }) { Text("Cerrar") }
                    }

                    PlayerState.Idle -> Spacer(Modifier.width(1.dp))
                }
            }
        }
    }
}

fun statsLine(s: TorrentStats): String {
    val speed = s.downloadRate / 1024.0
    val rate = if (speed >= 1024) String.format("%.1f MB/s", speed / 1024) else String.format("%.0f KB/s", speed)
    return "${s.peers} peers · $rate · ${(s.progress * 100).toInt()} %"
}
