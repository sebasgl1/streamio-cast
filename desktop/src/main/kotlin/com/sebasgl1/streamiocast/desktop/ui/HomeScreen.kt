package com.sebasgl1.streamiocast.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.unit.dp
import com.sebasgl1.streamiocast.data.MetaItem
import com.sebasgl1.streamiocast.data.requiresExtra
import com.sebasgl1.streamiocast.data.typeLabel
import com.sebasgl1.streamiocast.desktop.DesktopApp
import com.sebasgl1.streamiocast.history.WatchEntry
import com.sebasgl1.streamiocast.history.continueWatching
import com.sebasgl1.streamiocast.history.remainingLabel
import com.sebasgl1.streamiocast.player.resumeRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button

/** Una fila del inicio (un catálogo de un addon). */
data class CatalogRow(val title: String, val items: List<MetaItem>)

/** Los catálogos del inicio: se piden una vez (y con "Actualizar"). */
object HomeModel {
    private val _rows = MutableStateFlow<List<CatalogRow>>(emptyList())
    val rows: StateFlow<List<CatalogRow>> = _rows

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var loadedFor: Int = -1

    fun ensureLoaded() {
        val addons = DesktopApp.repo.addons.value
        if (addons.hashCode() == loadedFor || _loading.value) return
        refresh()
    }

    fun refresh() {
        val addons = DesktopApp.repo.addons.value
        loadedFor = addons.hashCode()
        _loading.value = true
        _error.value = null
        DesktopApp.scope.launch {
            val defs = addons.flatMap { addon ->
                addon.manifest.catalogs
                    .filter { !it.requiresExtra && it.type in setOf("movie", "series", "anime") }
                    .map { addon to it }
            }.take(16)
            val rows = coroutineScope {
                defs.map { (addon, catalog) ->
                    async {
                        val items = runCatching { DesktopApp.repo.fetchCatalog(addon, catalog) }.getOrDefault(emptyList()).distinctBy { it.id }
                        val name = catalog.name ?: catalog.id
                        CatalogRow("$name · ${typeLabel(catalog.type)}", items)
                    }
                }.awaitAll()
            }.filter { it.items.isNotEmpty() }
            _rows.value = rows
            _error.value = if (rows.isEmpty()) {
                if (addons.isEmpty()) "No hay addons. Inicia sesión en Ajustes o añade uno." else "No pude cargar los catálogos. Revisa tu conexión."
            } else {
                null
            }
            _loading.value = false
        }
    }
}

@Composable
fun HomeScreen(nav: Navigator) {
    val rows by HomeModel.rows.collectAsState()
    val loading by HomeModel.loading.collectAsState()
    val error by HomeModel.error.collectAsState()
    val addons by DesktopApp.repo.addons.collectAsState()
    val history by DesktopApp.history.entries.collectAsState()
    LaunchedEffect(addons) { HomeModel.ensureLoaded() }

    val continueRow = remember(history) { continueWatching(history.values) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Inicio", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { HomeModel.refresh() }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Actualizar")
                }
            }
        }
        if (continueRow.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionTitle("Continuar viendo")
                    ScrollRow {
                        items(continueRow, key = { it.target.videoId }) { entry ->
                            ContinueCard(entry, nav)
                        }
                    }
                }
            }
        }
        if (loading && rows.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
        error?.let { message ->
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(message, color = Warn)
                    Button(onClick = { HomeModel.refresh() }) { Text("Reintentar") }
                }
            }
        }
        // La posición en la clave: dos addons pueden tener un catálogo con el mismo nombre.
        itemsIndexed(rows, key = { index, row -> "$index:${row.title}" }) { _, row ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle(row.title)
                ScrollRow {
                    items(row.items, key = { it.id }) { meta ->
                        PosterCard(
                            title = meta.name,
                            poster = meta.poster,
                            subtitle = meta.releaseInfo,
                        ) { nav.go(Screen.Detail(meta.type, meta.id, meta)) }
                    }
                }
            }
        }
    }
}

/** Lista de streams del episodio (o la película) de [entry]; si no se puede, la ficha. */
private suspend fun openStreams(nav: Navigator, entry: WatchEntry) {
    val t = entry.target
    val meta = MetaCache.get(t.type, t.metaId)
        ?: runCatching { DesktopApp.repo.fetchMeta(t.type, t.metaId) }.getOrNull()?.also { MetaCache.put(it) }
    if (meta == null) {
        nav.go(Screen.Detail(t.type, t.metaId))
        return
    }
    val video = meta.videos.firstOrNull { it.id == t.videoId }
    // La ficha queda detrás: "atrás" lleva a ella (temporadas y episodios).
    nav.go(Screen.Detail(t.type, t.metaId, meta))
    if (t.season == null || video != null) nav.go(Screen.Streams(meta, video))
}

/** Tocar retoma directo con el mismo stream; clic derecho: abrir la ficha o quitar de la fila. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun ContinueCard(entry: WatchEntry, nav: Navigator) {
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val t = entry.target
    val subtitle = listOfNotNull(
        if (t.season != null && t.episode != null) "T${t.season} E${t.episode}" else null,
        remainingLabel(entry) ?: if (entry.upNext) "Siguiente" else null,
    ).joinToString(" · ")
    Box(
        Modifier.onPointerEvent(PointerEventType.Press) { event ->
            if (event.button == PointerButton.Secondary) menu = true
        },
    ) {
        // ▶ del centro: continuar directo con el mismo stream. El resto: elegir otro stream.
        PosterCard(
            title = t.name,
            poster = t.poster,
            subtitle = subtitle,
            progress = entry.progress,
            onPlay = {
                val request = entry.resumeRequest()
                if (request != null) DesktopApp.player.play(request) else scope.launch { openStreams(nav, entry) }
            },
        ) { scope.launch { openStreams(nav, entry) } }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Ver la ficha") }, onClick = {
                menu = false
                nav.go(Screen.Detail(t.type, t.metaId))
            })
            DropdownMenuItem(text = { Text("Quitar de Continuar viendo") }, onClick = {
                menu = false
                DesktopApp.history.hideMeta(t.metaId)
            })
        }
    }
}
