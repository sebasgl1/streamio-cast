package com.sebasgl1.streamiocast.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.collectAsState
import com.sebasgl1.streamiocast.data.MetaItem
import com.sebasgl1.streamiocast.data.Video
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sebasgl1.streamiocast.data.StreamFilter
import com.sebasgl1.streamiocast.data.StreamResult
import com.sebasgl1.streamiocast.data.StreamSort
import com.sebasgl1.streamiocast.data.StreamsOutcome
import com.sebasgl1.streamiocast.data.arrangeStreams
import com.sebasgl1.streamiocast.data.languageFamilies
import com.sebasgl1.streamiocast.data.languageLabel
import com.sebasgl1.streamiocast.data.matchesQuery
import com.sebasgl1.streamiocast.data.resolutionLabel
import com.sebasgl1.streamiocast.desktop.DesktopApp
import com.sebasgl1.streamiocast.history.watchTargetFor
import com.sebasgl1.streamiocast.player.toPlayback
import kotlin.math.min
import androidx.compose.material3.Button
import kotlinx.coroutines.CancellationException

/**
 * Orden "Recomendado" para el PC: mpv reproduce cualquier formato, así que solo cuentan las
 * fuentes, la calidad (hasta 4K) y los seeds. Los torrents con menos de 5 seeds van al final.
 */
fun pcStreamComparator(): Comparator<StreamResult> = compareBy<StreamResult> { health(it) }
    .thenByDescending { min(it.info.resolution ?: 0, 2160) }
    .thenByDescending { it.info.dolbyVision || it.info.hdr10 || it.info.hdr }
    .thenByDescending { it.info.seeders ?: 0 }

/**
 * 0 = enlace directo o torrent con muchos seeds, 1 = aceptable, 2 = pocos seeds (se traba).
 * Un 1080p con 200 seeds arranca y fluye mejor que un 4K con 8.
 */
private fun health(r: StreamResult): Int {
    if (r.stream.url != null) return 0
    val seeds = r.info.seeders ?: 0
    return when {
        seeds >= 25 -> 0
        seeds >= 8 -> 1
        else -> 2
    }
}

/** Lo último que se pidió (al volver del reproductor no se pide de nuevo). */
private object StreamsCache {
    var key: String? = null
    var outcome: StreamsOutcome? = null
    var at = 0L

    /** Los seeds cambian: pasados 10 minutos se pide de nuevo. */
    fun get(wanted: String): StreamsOutcome? =
        outcome.takeIf { key == wanted && System.currentTimeMillis() - at < 10 * 60_000L }
}

@Composable
fun StreamsScreen(nav: Navigator, screen: Screen.Streams) {
    val meta = screen.meta
    val target = remember(screen) { watchTargetFor(meta, screen.video) }
    val cacheKey = "${target.type}/${target.videoId}"
    var outcome by remember(screen) { mutableStateOf(StreamsCache.get(cacheKey)) }
    var loading by remember(screen) { mutableStateOf(outcome == null) }

    val prefs = DesktopApp.playbackPrefs
    var sort by remember { mutableStateOf(runCatching { StreamSort.valueOf(prefs.streamSort) }.getOrDefault(StreamSort.RECOMMENDED)) }
    var descending by remember { mutableStateOf(prefs.streamSortDescending) }
    var language by remember { mutableStateOf(prefs.streamLanguage) }
    var query by remember(screen) { mutableStateOf("") }

    var attempt by remember(screen) { mutableStateOf(0) }
    LaunchedEffect(screen, attempt) {
        if (!loading) return@LaunchedEffect
        val result = try {
            // Se muestran a medida que responde cada addon.
            DesktopApp.repo.fetchStreams(target.type, target.videoId) { partial -> outcome = partial }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        outcome = result
        // Un fallo no se recuerda: al volver se intenta de nuevo.
        if (result != null && result.results.isNotEmpty()) {
            StreamsCache.key = cacheKey
            StreamsCache.outcome = result
            StreamsCache.at = System.currentTimeMillis()
        }
        loading = false
    }
    val retry: () -> Unit = {
        outcome = null
        loading = true
        attempt++
    }

    val all = outcome?.results.orEmpty()
    val languages = remember(all) {
        all.flatMap { it.info.languageFamilies }.groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }.map { it.key }.filter { it != "multi" }.take(8)
    }
    val shown = remember(all, sort, descending, language, query) {
        val base = if (sort == StreamSort.RECOMMENDED) all.sortedWith(pcStreamComparator()) else arrangeStreams(all, StreamFilter.ALL, sort, descending)
        base.filter { r ->
            (language == "ALL" || language in r.info.languageFamilies || "multi" in r.info.languages) && r.matchesQuery(query)
        }
    }

    val isSeries = remember(meta) { meta.videos.any { it.season != null } }
    Row(Modifier.fillMaxSize()) {
    // Series: a la izquierda los episodios (como en Stremio), para cambiar de episodio sin salir.
    if (isSeries) {
        EpisodePicker(
            meta = meta,
            current = screen.video,
            onPick = { video -> if (video.id != screen.video?.id) nav.replace(Screen.Streams(meta, video)) },
        )
    }
    LazyColumn(
        modifier = Modifier.weight(1f).fillMaxHeight(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { nav.back() }) { Icon(Icons.Filled.ArrowBack, contentDescription = "Atrás") }
                Column {
                    Text(target.displayTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    target.episodeTitle?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    placeholder = { Text("Filtrar: latino, 1080, hevc…") },
                    modifier = Modifier.width(320.dp),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(StreamSort.entries) { s ->
                        val arrow = if (s == sort && s != StreamSort.RECOMMENDED) (if (descending) " ↓" else " ↑") else ""
                        FilterChip(
                            selected = s == sort,
                            onClick = {
                                if (s == sort) descending = !descending else {
                                    sort = s
                                    descending = s.defaultDescending
                                }
                                prefs.streamSort = sort.name
                                prefs.streamSortDescending = descending
                            },
                            label = { Text(s.label + arrow) },
                        )
                    }
                }
            }
        }
        if (languages.isNotEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(selected = language == "ALL", onClick = {
                            language = "ALL"
                            prefs.streamLanguage = "ALL"
                        }, label = { Text("Todos los idiomas") })
                    }
                    items(languages) { code ->
                        FilterChip(selected = language == code, onClick = {
                            language = code
                            prefs.streamLanguage = code
                        }, label = { Text(languageLabel(code)) })
                    }
                }
            }
        }
        when {
            loading && all.isEmpty() -> item {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            outcome == null -> item { RetryLine("No pude pedir los streams. Revisa tu conexión.", retry) }
            all.isEmpty() -> item {
                if (outcome?.queried == 0) {
                    Text("Ningún addon instalado ofrece streams para esto. Añade uno (por ejemplo Torrentio) en Ajustes.", color = Warn)
                } else {
                    RetryLine("Ningún addon trajo streams para esto.", retry)
                }
            }
            shown.isEmpty() -> item {
                Text(
                    "Ningún stream coincide con el filtro (${all.size} en total). Prueba \"Todos los idiomas\".",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (loading && all.isNotEmpty()) {
            item {
                Text(
                    "Esperando a los demás addons…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        outcome?.failures?.takeIf { it.isNotEmpty() }?.let { failed ->
            item {
                Text(
                    "No respondieron: ${failed.joinToString()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(shown, key = { (it.stream.infoHash ?: "") + ":" + it.stream.fileIdx + ":" + (it.stream.url ?: "") }) { result ->
            StreamRow(result) {
                DesktopApp.player.play(result.toPlayback(target), meta)
            }
        }
    }
    }
}

@Composable
private fun RetryLine(message: String, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(message, color = Warn)
        Button(onClick = onRetry) { Text("Reintentar") }
    }
}

/** Lista de episodios de la temporada elegida, con el actual marcado. */
@Composable
private fun EpisodePicker(meta: MetaItem, current: Video?, onPick: (Video) -> Unit) {
    val history by DesktopApp.history.entries.collectAsState()
    val seasons = remember(meta) { meta.videos.mapNotNull { it.season }.distinct().sorted() }
    var season by remember(meta.id, current?.id) { mutableStateOf(current?.season ?: seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull() ?: 0) }
    val episodes = remember(meta, season) { meta.videos.filter { it.season == season }.distinctBy { it.id }.sortedBy { it.episode ?: 0 } }
    val listState = rememberLazyListState()
    LaunchedEffect(season, current?.id) {
        val index = episodes.indexOfFirst { it.id == current?.id }
        if (index > 2) listState.scrollToItem(index - 2)
    }
    Column(
        modifier = Modifier.width(330.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(meta.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
            items(seasons) { s ->
                FilterChip(selected = s == season, onClick = { season = s }, label = { Text(if (s == 0) "Especiales" else "T$s") })
            }
        }
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(episodes, key = { it.id }) { video ->
                val selected = video.id == current?.id
                val entry = history[video.id]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { onPick(video) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("${video.episode ?: "?"}", fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text(video.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                        val progress = entry?.progress ?: 0f
                        if (entry?.watched == true) {
                            Text("Visto", style = MaterialTheme.typography.labelSmall, color = Good)
                        } else if (progress > 0f) {
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamRow(result: StreamResult, onClick: () -> Unit) {
    val info = result.info
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            info.resolutionLabel()?.let { Badge(it, Accent.copy(alpha = 0.55f)) }
            if (info.dolbyVision) Badge("Dolby Vision")
            if (info.hdr10 || (info.hdr && !info.dolbyVision)) Badge("HDR")
            info.sizeText?.let { Badge(it) }
            info.seeders?.let { Badge("👤 $it", if (it < 5) Warn.copy(alpha = 0.35f) else MaterialTheme.colorScheme.secondaryContainer) }
            info.languages.filter { it != "multi" }.take(4).forEach { Badge(languageLabel(it)) }
            Text(
                result.addon + (info.provider?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
        Text(
            info.releaseName.ifBlank { result.stream.text },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
