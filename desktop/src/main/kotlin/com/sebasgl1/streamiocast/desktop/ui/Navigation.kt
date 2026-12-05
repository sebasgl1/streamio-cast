package com.sebasgl1.streamiocast.desktop.ui

import androidx.compose.runtime.mutableStateListOf
import com.sebasgl1.streamiocast.data.MetaItem
import com.sebasgl1.streamiocast.data.Video

/** Las pantallas de la app. */
sealed interface Screen {
    data object Home : Screen
    data object Search : Screen
    data object Settings : Screen
    data class Detail(val type: String, val id: String, val preview: MetaItem? = null) : Screen
    data class Streams(val meta: MetaItem, val video: Video?) : Screen
}

/** Historial de pantallas (atrás = la anterior). */
class Navigator {
    val stack = mutableStateListOf<Screen>(Screen.Home)

    val current: Screen get() = stack.last()

    fun go(screen: Screen) {
        if (stack.lastOrNull() != screen) stack.add(screen)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Cambia la pantalla actual por otra (sin sumar un paso al "atrás"). */
    fun replace(screen: Screen) {
        if (stack.isEmpty()) stack.add(screen) else stack[stack.lastIndex] = screen
    }

    /** Las secciones del menú lateral empiezan su propio historial. */
    fun root(screen: Screen) {
        stack.clear()
        stack.add(screen)
    }

    val canGoBack: Boolean get() = stack.size > 1
}
