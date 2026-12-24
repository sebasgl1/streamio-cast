package com.sebasgl1.streamiocast.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sebasgl1.streamiocast.data.PlaybackPrefs
import com.sebasgl1.streamiocast.desktop.DesktopApp
import com.sebasgl1.streamiocast.desktop.Smoothness
import com.sebasgl1.streamiocast.desktop.platform.AppDirs
import com.sebasgl1.streamiocast.desktop.platform.AppVersion
import com.sebasgl1.streamiocast.desktop.player.MpvProcess
import com.sebasgl1.streamiocast.desktop.player.RifePack
import kotlinx.coroutines.launch
import java.awt.Desktop
import androidx.compose.material3.AlertDialog
import com.sebasgl1.streamiocast.data.Addon
import com.sebasgl1.streamiocast.desktop.platform.UpdateCheck

@Composable
fun SettingsScreen() {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item { Text("Ajustes", style = MaterialTheme.typography.headlineMedium) }
        item { Section("Reproductor (NVIDIA)") { PlayerSettings() } }
        item { Section("Fluidez del movimiento") { SmoothnessSettings() } }
        item { Section("Idiomas") { LanguageSettings() } }
        item { Section("Cuenta de Stremio") { AccountSettings() } }
        item { Section("Addons") { AddonSettings() } }
        item { Section("Acerca de") { About() } }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .widthIn(max = 900.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun PlayerSettings() {
    val prefs = DesktopApp.prefs
    // Se lee de nuevo cada vez que cambia un ajuste.
    val tick by prefs.changes.collectAsState()
    tick.hashCode()
    SwitchRow(
        "RTX Video Super Resolution",
        "Mejora con IA los vídeos de menor resolución que tu pantalla (1080p → 1440p). La intensidad (1–4) se " +
            "elige en la app de NVIDIA → Sistema → Vídeo.",
        prefs.vsr,
    ) { prefs.vsr = it }
    SwitchRow(
        "Mi monitor está en HDR",
        "Actívalo en el PC del monitor OLED si Windows tiene el HDR encendido (Configuración → Pantalla → HDR). " +
            "Las películas HDR se ven con su HDR real.",
        prefs.hdrDisplay,
    ) { prefs.hdrDisplay = it }
    SwitchRow(
        "RTX Video HDR",
        "Convierte en HDR los vídeos que no lo son. Da colores más intensos que el original (piel más naranja): " +
            "apagado, mpv muestra los vídeos SDR con su color real aunque Windows esté en HDR.",
        prefs.rtxHdr && prefs.hdrDisplay,
        enabled = prefs.hdrDisplay,
    ) { prefs.rtxHdr = it }
    SwitchRow("Pantalla completa al abrir", "El reproductor arranca a pantalla completa (Esc la quita).", prefs.fullscreen) { prefs.fullscreen = it }
    SwitchRow("Siguiente episodio automático", "Al terminar un episodio sigue con el próximo (o tecla N cuando quieras).", prefs.autoNext) { prefs.autoNext = it }

    val playback = DesktopApp.playbackPrefs
    var buffer by remember { mutableStateOf(playback.bufferSeconds.toFloat()) }
    Text("Esperar ${buffer.toInt()} s de vídeo descargado antes de arrancar", fontWeight = FontWeight.SemiBold)
    Slider(
        value = buffer,
        onValueChange = { buffer = it },
        onValueChangeFinished = { playback.bufferSeconds = buffer.toInt() },
        valueRange = 3f..60f,
        modifier = Modifier.widthIn(max = 500.dp),
    )
    if (!MpvProcess.isAvailable()) {
        Text("No encuentro el reproductor (mpv) en ${MpvProcess.executable.parent}. Reinstala la app.", color = Warn)
    }
}

@Composable
private fun SmoothnessSettings() {
    val prefs = DesktopApp.prefs
    val tick by prefs.changes.collectAsState()
    tick.hashCode()
    val rifeState by DesktopApp.rife.state.collectAsState()

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Smoothness.entries.forEach { mode ->
            FilterChip(selected = prefs.smoothness == mode, onClick = { prefs.smoothness = mode }, label = { Text(mode.label) })
        }
    }
    Text(prefs.smoothness.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (prefs.smoothness == Smoothness.AI) {
        when (val s = rifeState) {
            RifePack.State.Missing -> {
                Text("Hay que bajar el paquete de IA (VapourSynth + RIFE, gratis desde GitHub). Se baja una sola vez.")
                Button(onClick = { DesktopApp.scope.launch { DesktopApp.rife.install() } }) { Text("Bajar fluidez IA") }
            }
            is RifePack.State.Downloading -> {
                Text("Bajando… ${s.percent} %")
                LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.widthIn(max = 500.dp).fillMaxWidth())
            }
            RifePack.State.Installing -> {
                Text("Instalando…")
                LinearProgressIndicator(modifier = Modifier.widthIn(max = 500.dp).fillMaxWidth())
            }
            RifePack.State.Ready -> {
                val model = remember(s, prefs.rifeLite) { DesktopApp.rife.pickModel(prefs.rifeLite)?.name?.substringBefore('_') ?: "?" }
                Text("Listo (modelo $model). Duplica los cuadros: 24 → 48 fps, 30 → 60 fps.", color = Good)
                SwitchRow(
                    "Modelo liviano",
                    "Menos exigente con la tarjeta (recomendado en la RTX 3070 o si el vídeo se traba).",
                    prefs.rifeLite,
                ) { prefs.rifeLite = it }
                SwitchRow(
                    "IA + Super Resolution (experimental)",
                    "Después de RIFE los cuadros vuelven a la tarjeta para que NVIDIA los escale. Pide más a la GPU: " +
                        "en la 5070 debería ir bien en 1080p; en la 3070 puede no alcanzar. Si no funciona, queda solo la IA.",
                    prefs.aiWithVsr && prefs.vsr,
                    enabled = prefs.vsr,
                ) { prefs.aiWithVsr = it }
                TextButton(onClick = { DesktopApp.rife.uninstall() }) { Text("Borrar el paquete de IA") }
            }
            is RifePack.State.Failed -> {
                Text("No se pudo bajar: ${s.message}", color = Warn)
                Button(onClick = { DesktopApp.scope.launch { DesktopApp.rife.install() } }) { Text("Intentar de nuevo") }
            }
        }
    }
}

private val LANGS = listOf("es" to "Español", "en" to "Inglés", "pt" to "Portugués", "fr" to "Francés", "it" to "Italiano", "ja" to "Japonés")

@Composable
private fun LanguageSettings() {
    val prefs = DesktopApp.playbackPrefs
    var audio by remember { mutableStateOf(prefs.audioLang) }
    var subs by remember { mutableStateOf(prefs.subtitleLang) }
    Text("Audio preferido", fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (LANGS + (PlaybackPrefs.ORIGINAL to "Original")).forEach { (code, label) ->
            FilterChip(selected = audio == code, onClick = {
                audio = code
                prefs.audioLang = code
            }, label = { Text(label) })
        }
    }
    Text("Subtítulos", fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (LANGS + (PlaybackPrefs.OFF to "Apagados")).forEach { (code, label) ->
            FilterChip(selected = subs == code, onClick = {
                subs = code
                prefs.subtitleLang = code
            }, label = { Text(label) })
        }
    }
    Text(
        "Los subtítulos de internet se buscan y se bajan mientras carga el vídeo: al abrir el reproductor ya están " +
            "en su menú (tecla S). Si el audio ya está en tu idioma, no se activan solos.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AccountSettings() {
    val repo = DesktopApp.repo
    val account by repo.accountEmail.collectAsState()
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    if (account == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(email, { email = it }, label = { Text("Correo") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(
                password,
                { password = it },
                label = { Text("Contraseña") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = !busy && email.isNotBlank() && password.isNotEmpty(),
                onClick = {
                    busy = true
                    message = null
                    scope.launch {
                        message = runCatching { repo.login(email.trim(), password) }.fold(
                            { DesktopApp.sync.pull(); HomeModel.refresh(); "Listo: addons importados." },
                            { "No se pudo iniciar sesión: ${it.message}" },
                        )
                        password = ""
                        busy = false
                    }
                },
            ) { Text("Iniciar sesión") }
        }
        Text(
            "Importa tus addons (Torrentio incluido) y sincroniza \"Continuar viendo\" con la app oficial y la de tu celular.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Text("Sesión iniciada como $account")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    message = runCatching { repo.refreshAddons() }.fold(
                        { DesktopApp.sync.pull(); HomeModel.refresh(); "Addons sincronizados." },
                        { "No se pudo sincronizar: ${it.message}" },
                    )
                    busy = false
                }
            }) { Text("Sincronizar addons") }
            OutlinedButton(onClick = { repo.logout() }) { Text("Cerrar sesión") }
        }
    }
    if (busy) LinearProgressIndicator(Modifier.widthIn(max = 400.dp).fillMaxWidth())
    message?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
}

@Composable
private fun AddonSettings() {
    val repo = DesktopApp.repo
    val addons by repo.addons.collectAsState()
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<Addon?>(null) }

    removing?.let { addon ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("¿Quitar ${addon.manifest.name.ifBlank { addon.manifest.id }}?") },
            text = { Text("Dejarás de ver sus catálogos y streams en este PC. Puedes volver a añadirlo con su URL.") },
            confirmButton = {
                Button(onClick = {
                    repo.removeAddon(addon)
                    removing = null
                }) { Text("Quitar") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancelar") } },
        )
    }

    addons.forEach { addon ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(addon.manifest.name.ifBlank { addon.manifest.id }, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(addon.manifest.version?.let { "v$it" }, addon.manifest.types.joinToString(", ").ifBlank { null }).joinToString("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { removing = addon }) { Icon(Icons.Filled.Delete, contentDescription = "Quitar addon") }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(url, { url = it }, label = { Text("URL del addon (manifest.json)") }, singleLine = true, modifier = Modifier.weight(1f))
        Button(enabled = url.isNotBlank(), onClick = {
            scope.launch {
                message = runCatching { repo.addAddon(url.trim()) }.fold(
                    { url = ""; HomeModel.refresh(); "Addon añadido." },
                    { "No se pudo añadir: ${it.message}" },
                )
            }
        }) { Text("Añadir") }
    }
    message?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
}

@Composable
private fun About() {
    Text("Streamio Cast para Windows · versión ${AppVersion.label}")
    val scope = rememberCoroutineScope()
    var updateMessage by remember { mutableStateOf<String?>(null) }
    updateMessage?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
    Text(
        "Reproductor: mpv con decodificación por hardware (D3D11), salida gpu-next y controles uosc.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { runCatching { Desktop.getDesktop().open(AppDirs.data) } }) { Text("Abrir carpeta de datos") }
        OutlinedButton(onClick = {
            scope.launch {
                val ok = UpdateCheck.run()
                updateMessage = when {
                    !ok -> "No pude consultar GitHub. Revisa tu conexión."
                    UpdateCheck.available.value != null -> "Hay una versión nueva (mira el aviso de abajo)."
                    else -> "Ya tienes la última versión."
                }
            }
        }) { Text("Buscar actualizaciones") }
        val playerState by DesktopApp.player.state.collectAsState()
        OutlinedButton(
            enabled = playerState is com.sebasgl1.streamiocast.desktop.player.PlayerState.Idle,
            onClick = { runCatching { AppDirs.cache.deleteRecursively() } },
        ) { Text("Borrar caché") }
    }
}
