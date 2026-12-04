package com.sebasgl1.streamiocast.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.sebasgl1.streamiocast.data.MetaItem
import com.sebasgl1.streamiocast.data.supportsSearch
import com.sebasgl1.streamiocast.desktop.DesktopApp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Lo último buscado (al volver de una ficha sigue ahí). */
private object SearchState {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<MetaItem>>(emptyList())
    var message by mutableStateOf<String?>(null)
}

@Composable
fun SearchScreen(nav: Navigator) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    fun search() {
        val q = SearchState.query.trim()
        if (q.isEmpty()) return
        loading = true
        SearchState.message = null
        scope.launch {
            val addons = DesktopApp.repo.addons.value
            val found = coroutineScope {
                addons.flatMap { addon -> addon.manifest.catalogs.filter { it.supportsSearch }.map { addon to it } }
                    .map { (addon, catalog) ->
                        async { runCatching { DesktopApp.repo.fetchCatalog(addon, catalog, search = q) }.getOrDefault(emptyList()) }
                    }.awaitAll()
            }.flatten().distinctBy { it.type + it.id }
            SearchState.results = found
            SearchState.message = if (found.isEmpty()) "No encontré nada para \"$q\"." else null
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text("Buscar", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = SearchState.query,
            onValueChange = { SearchState.query = it },
            modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) {
                    search()
                    true
                } else {
                    false
                }
            },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            placeholder = { Text("Película o serie… (Enter para buscar)") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }, onDone = { search() }),
        )
        when {
            loading -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            SearchState.message != null -> Text(SearchState.message.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(160.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            items(SearchState.results, key = { it.type + it.id }) { meta ->
                PosterCard(meta.name, meta.poster, subtitle = meta.releaseInfo) {
                    nav.go(Screen.Detail(meta.type, meta.id, meta))
                }
            }
        }
    }
}
