package com.sebasgl1.streamiocast.update

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class UpdateUi(
    /** La versión nueva encontrada (null = no hay o no se ha buscado). */
    val available: UpdateInfo? = null,
    /** Mostrar el aviso grande (al abrir la app o tras "Buscar actualizaciones"). */
    val showDialog: Boolean = false,
    val checking: Boolean = false,
    /** Avance de la descarga (0..100), null si no está bajando. */
    val downloading: Int? = null,
    /** Bajado y listo, pero Android aún no deja instalar: hay que dar el permiso. */
    val needsPermission: Boolean = false,
    /** Resultado de la última búsqueda manual ("Ya tienes la última versión", errores…). */
    val message: String? = null,
)

/** Busca, baja e instala actualizaciones. Vive en StremioApp (una sola para toda la app). */
class UpdateController(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    private val _ui = MutableStateFlow(UpdateUi())
    val ui: StateFlow<UpdateUi> = _ui

    private var downloaded: File? = null
    private var job: Job? = null

    /** Al abrir la app: busca como mucho cada 12 h, en silencio si falla. */
    fun checkOnStart() {
        if (Updater.currentBuild <= 0) return
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("lastCheck", 0L) < CHECK_EVERY_MS) return
        scope.launch {
            val info = runCatching { Updater.latest() }.getOrNull() ?: return@launch
            prefs.edit().putLong("lastCheck", now).apply()
            // "Más tarde" en esa misma versión: no se vuelve a insistir hasta que salga otra.
            if (Updater.isNewer(info) && prefs.getInt("skipped", 0) != info.build) {
                _ui.update { it.copy(available = info, showDialog = true) }
            }
        }
    }

    /** Botón "Buscar actualizaciones" de Ajustes. */
    fun checkNow() {
        if (_ui.value.checking) return
        _ui.update { it.copy(checking = true, message = null) }
        scope.launch {
            val result = runCatching { Updater.latest() }
            prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
            val info = result.getOrNull()
            _ui.update {
                when {
                    info == null -> it.copy(checking = false, message = "No pude revisar: ${result.exceptionOrNull()?.message ?: "sin conexión"}")
                    Updater.currentBuild <= 0 -> it.copy(checking = false, available = info, message = "Esta copia se compiló a mano; la última publicada es ${info.tag}.")
                    Updater.isNewer(info) -> it.copy(checking = false, available = info, showDialog = true)
                    else -> it.copy(checking = false, available = null, message = "Ya tienes la última versión (${info.tag}).")
                }
            }
        }
    }

    fun later() {
        _ui.value.available?.let { prefs.edit().putInt("skipped", it.build).apply() }
        _ui.update { it.copy(showDialog = false) }
    }

    /** Baja la versión nueva (si hace falta) y abre el instalador de Android. */
    fun install() {
        val info = _ui.value.available ?: return
        if (job?.isActive == true) return
        job = scope.launch {
            val file = downloaded?.takeIf { it.isFile } ?: run {
                _ui.update { it.copy(downloading = 0, message = null) }
                val result = runCatching { Updater.download(context, info) { pct -> _ui.update { it.copy(downloading = pct) } } }
                val f = result.getOrNull()
                if (f == null) {
                    _ui.update { it.copy(downloading = null, message = "No se pudo bajar: ${result.exceptionOrNull()?.message ?: "sin conexión"}") }
                    return@launch
                }
                downloaded = f
                f
            }
            _ui.update { it.copy(downloading = null) }
            if (!Updater.canInstall(context)) {
                // Android pide permiso una sola vez; al volver se toca "Instalar" otra vez.
                _ui.update { it.copy(needsPermission = true, showDialog = true) }
                Updater.openInstallPermission(context)
                return@launch
            }
            _ui.update { it.copy(needsPermission = false) }
            runCatching { Updater.install(context, file) }.onFailure { e ->
                _ui.update { it.copy(message = "No se pudo abrir el instalador: ${e.message}") }
            }
        }
    }

    fun cancelDownload() {
        job?.cancel()
        _ui.update { it.copy(downloading = null) }
    }

    /** Al arrancar: borra el APK de una actualización ya instalada. */
    fun cleanUp() {
        scope.launch(Dispatchers.IO) { runCatching { Updater.apkFile(context).parentFile?.deleteRecursively() } }
    }

    private companion object {
        const val CHECK_EVERY_MS = 12 * 60 * 60 * 1000L
    }
}
