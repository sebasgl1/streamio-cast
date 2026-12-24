package com.sebasgl1.streamiocast.desktop

import com.sebasgl1.streamiocast.platform.KeyValueStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Cómo suavizar el movimiento. */
enum class Smoothness(val label: String, val detail: String) {
    OFF("Apagado", "Los cuadros tal como vienen."),
    SMOOTH("Suave", "Quita los saltitos de las películas a 24 fps en monitores rápidos. Sin artefactos."),
    AI("IA (RIFE)", "Inventa los cuadros intermedios con IA: mucho más fluido. Se baja aparte la primera vez."),
}

/** Ajustes propios del PC (los de idiomas y streams son los mismos de Android: PlaybackPrefs). */
class DesktopPrefs(private val store: KeyValueStore) {
    private val _changes = MutableStateFlow(0)

    /** Cambia cada vez que se modifica un ajuste (para refrescar la pantalla). */
    val changes: StateFlow<Int> = _changes

    private fun changed() {
        _changes.value++
    }

    /** RTX Video Super Resolution (la calidad 1–4 se elige en la app de NVIDIA). */
    var vsr: Boolean
        get() = store.getBoolean("vsr", true)
        set(v) = store.edit().putBoolean("vsr", v).apply().also { changed() }

    /** El monitor está en modo HDR (Windows → Pantalla → HDR activado). */
    var hdrDisplay: Boolean
        get() = store.getBoolean("hdrDisplay", false)
        set(v) = store.edit().putBoolean("hdrDisplay", v).apply().also { changed() }

    /** RTX Video HDR: convierte en HDR los vídeos que no lo son (solo con monitor HDR). */
    var rtxHdr: Boolean
        get() = store.getBoolean("rtxHdr2", false)
        set(v) = store.edit().putBoolean("rtxHdr2", v).apply().also { changed() }

    var smoothness: Smoothness
        get() = runCatching { Smoothness.valueOf(store.getString("smoothness", null) ?: "OFF") }.getOrDefault(Smoothness.OFF)
        set(v) = store.edit().putString("smoothness", v.name).apply().also { changed() }

    /**
     * Con la fluidez IA, intentar también Super Resolution (experimental): los cuadros de RIFE se
     * vuelven a subir a la tarjeta para que el filtro de NVIDIA los escale.
     */
    var aiWithVsr: Boolean
        get() = store.getBoolean("aiWithVsr", true)
        set(v) = store.edit().putBoolean("aiWithVsr", v).apply().also { changed() }

    /** Modelo de RIFE más liviano (para tarjetas más modestas o vídeos pesados). */
    var rifeLite: Boolean
        get() = store.getBoolean("rifeLite", false)
        set(v) = store.edit().putBoolean("rifeLite", v).apply().also { changed() }

    /** Pantalla completa al abrir el reproductor. */
    var fullscreen: Boolean
        get() = store.getBoolean("fullscreen", true)
        set(v) = store.edit().putBoolean("fullscreen", v).apply().also { changed() }

    /** Tamaño de la ventana la última vez ("1360x860"; con "+max" si estaba maximizada). */
    var windowSize: String?
        get() = store.getString("windowSize", null)
        set(v) = store.edit().putString("windowSize", v).apply()

    /** Pasar solo al siguiente episodio al terminar. */
    var autoNext: Boolean
        get() = store.getBoolean("autoNext", true)
        set(v) = store.edit().putBoolean("autoNext", v).apply().also { changed() }
}
