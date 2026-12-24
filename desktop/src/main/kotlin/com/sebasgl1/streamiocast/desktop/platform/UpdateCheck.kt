package com.sebasgl1.streamiocast.desktop.platform

import com.sebasgl1.streamiocast.data.AppJson
import com.sebasgl1.streamiocast.data.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray

/** Una versión de Windows más nueva que esta. */
data class NewVersion(val build: Int, val page: String)

/**
 * Busca si hay una versión de Windows más nueva en los Releases del repo. Solo avisa y abre la
 * página: la app no se reemplaza a sí misma. (Las de Windows no son "latest": ese es el APK.)
 */
object UpdateCheck {
    private const val RELEASES = "https://api.github.com/repos/sebasgl1/streamio-cast/releases?per_page=30"
    private val TAG = Regex("""windows-v1\.0\.(\d+)""")

    private val _available = MutableStateFlow<NewVersion?>(null)
    val available: StateFlow<NewVersion?> = _available

    /** Devuelve true si se pudo consultar. */
    suspend fun run(): Boolean {
        val found = runCatching { newest(Http().get(RELEASES)) }
        val newest = found.getOrNull()
        _available.value = newest?.takeIf { AppVersion.build in 1 until it.build }
        return found.isSuccess
    }

    fun dismiss() {
        _available.value = null
    }

    fun newest(json: String): NewVersion? = AppJson.parseToJsonElement(json).jsonArray
        .mapNotNull { it as? JsonObject }
        .mapNotNull { r ->
            fun text(key: String) = (r[key] as? JsonPrimitive)?.contentOrNull
            val build = TAG.matchEntire(text("tag_name").orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            val page = text("html_url")
            if (build != null && page != null) NewVersion(build, page) else null
        }
        .maxByOrNull { it.build }
}
