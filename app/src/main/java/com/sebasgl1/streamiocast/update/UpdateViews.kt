package com.sebasgl1.streamiocast.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.sebasgl1.streamiocast.transcode.FfmpegLibs
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sebasgl1.streamiocast.BuildConfig
import java.util.Locale

/** Aviso "Hay una versión nueva": se muestra encima de cualquier pantalla. */
@Composable
fun UpdateDialog(updates: UpdateController) {
    val ui by updates.ui.collectAsStateWithLifecycle()
    val info = ui.available
    if (!ui.showDialog || info == null) return
    val downloading = ui.downloading
    AlertDialog(
        onDismissRequest = { if (downloading == null) updates.later() },
        title = { Text("Hay una versión nueva") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Tienes la ${BuildConfig.VERSION_NAME}; ya salió la ${info.tag.removePrefix("v")} (${megabytes(info.sizeBytes)}).")
                if (info.notes.isNotBlank()) {
                    Text("Qué trae:", fontWeight = FontWeight.SemiBold)
                    Text(
                        text = info.notes,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                when {
                    downloading != null -> {
                        Text("Bajando… $downloading %")
                        LinearProgressIndicator(progress = { downloading / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    ui.needsPermission -> Text(
                        text = "Android pide permiso para que Streamio Cast instale sus actualizaciones. " +
                            "Activa \"Permitir de esta fuente\", vuelve y toca Instalar.",
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    ui.message != null -> Text(ui.message.orEmpty(), color = MaterialTheme.colorScheme.error)
                }
                Text(
                    text = "Se instala encima: no pierdes nada.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            if (downloading == null) {
                Button(onClick = updates::install) { Text(if (ui.needsPermission) "Instalar" else "Actualizar") }
            }
        },
        dismissButton = {
            if (downloading != null) {
                TextButton(onClick = updates::cancelDownload) { Text("Cancelar") }
            } else {
                TextButton(onClick = updates::later) { Text("Más tarde") }
            }
        },
    )
}

/** Sección de Ajustes: versión instalada y botón para buscar actualizaciones. */
@Composable
fun UpdateSection(updates: UpdateController) {
    val ui by updates.ui.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 16.dp)) {
        Text("Actualizaciones", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Versión instalada: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = updates::checkNow, enabled = !ui.checking && ui.downloading == null) {
                Text(if (ui.checking) "Buscando…" else "Buscar actualizaciones")
            }
            val info = ui.available
            if (info != null && Updater.isNewer(info) && !ui.showDialog) {
                Button(onClick = updates::install, enabled = ui.downloading == null) { Text("Instalar ${info.tag.removePrefix("v")}") }
            }
        }
        ui.downloading?.let { pct ->
            LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
        }
        ui.message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun megabytes(bytes: Long): String =
    if (bytes <= 0) "tamaño desconocido" else String.format(Locale.US, "%.0f MB", bytes / 1_048_576.0)

/** Sección de Ajustes: el conversor (FFmpeg) que se baja aparte, con opción de borrarlo. */
@Composable
fun ConverterSection() {
    val context = LocalContext.current
    var installed by remember { mutableStateOf(FfmpegLibs.isInstalled(context)) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 16.dp)) {
        Text("Conversor", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (installed) {
            val size = megabytes(FfmpegLibs.sizeBytes(context))
            Text("Instalado ($size). Se usa para arreglar el sonido o el vídeo que el televisor no reproduce.", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = {
                FfmpegLibs.uninstall(context)
                installed = false
            }) { Text("Borrar conversor") }
            Text(
                text = "Si lo borras, se vuelve a bajar solo la próxima vez que haga falta. " +
                    "El espacio se libera del todo al cerrar la app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = "No está bajado. Se baja solo (unos ${FfmpegLibs.APPROX_MB} MB, una vez) " +
                    "la primera vez que toques \"Convertir en el celular\".",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
