package com.sebasgl1.streamiocast.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.sebasgl1.streamiocast.data.MetaItem
import com.sebasgl1.streamiocast.data.Video
import com.sebasgl1.streamiocast.desktop.DesktopApp
import com.sebasgl1.streamiocast.history.WatchEntry
import com.sebasgl1.streamiocast.history.continueWatching
import com.sebasgl1.streamiocast.history.markWatched
import com.sebasgl1.streamiocast.history.remainingLabel
import com.sebasgl1.streamiocast.history.resumePosition
import com.sebasgl1.streamiocast.history.watchTargetFor
import com.sebasgl1.streamiocast.player.resumeRequest

@Composable
fun DetailScreen(nav: Navigator, screen: Screen.Detail) {
    var meta by remember(screen) { mutableStateOf(MetaCache.get(screen.type, screen.id) ?: screen.preview) }
    var loading by remember(screen) { mutableStateOf(MetaCache.get(screen.type, screen.id) == null) }
    var failed by remember(screen) { mutableStateOf(false) }
    var attempt by remember(screen) { mutableStateOf(0) }
    LaunchedEffect(screen, attempt) {
        if (MetaCache.get(screen.type, screen.id) != null) return@LaunchedEffect
        failed = false
        loading = true
        val loaded = runCatching { DesktopApp.repo.fetchMeta(screen.type, screen.id) }.getOrNull()
        if (loaded != null) {
            MetaCache.put(loaded)
            meta = loaded
        } else {
            failed = true
        }
        loading = false
    }
    val history by DesktopApp.history.entries.collectAsState()
    val m = meta

    Box(Modifier.fillMaxSize()) {
        // Fondo de la ficha, oscurecido.
        m?.background?.let { bg ->
            AsyncImage(
                model = bg,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(520.dp).alpha(0.35f),
            )
            Box(
                Modifier.fillMaxWidth().height(520.dp).background(
                    Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.background)),
                ),
            )
        }

        when {
            m == null && loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            m == null -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BackButton(nav)
                Text("No pude abrir esta ficha. Revisa tu conexión.", color = Warn)
                Button(onClick = { attempt++ }) { Text("Reintentar") }
            }
            else -> DetailContent(nav, m, history, loading, failed) { attempt++ }
        }
    }
}

@Composable
private fun BackButton(nav: Navigator) {
    if (nav.canGoBack) {
        IconButton(onClick = { nav.back() }) { Icon(Icons.Filled.ArrowBack, contentDescription = "Atrás") }
    }
}

@Composable
private fun DetailContent(
    nav: Navigator,
    meta: MetaItem,
    history: Map<String, WatchEntry>,
    loading: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
) {
    val hasEpisodes = meta.videos.any { it.season != null }
    // Una serie sigue siendo serie mientras llegan sus episodios (no mostrar "Ver" como en una película).
    val isSeries = hasEpisodes || (meta.type == "series" && (loading || failed))
    val seasons = remember(meta) { meta.videos.mapNotNull { it.season }.distinct().sorted() }
    val resume = remember(history, meta.id) {
        continueWatching(history.values, limit = Int.MAX_VALUE).firstOrNull { it.target.metaId == meta.id }
    }
    val resumeVideo = remember(meta, resume) { resume?.let { r -> meta.videos.firstOrNull { it.id == r.target.videoId } } }
    var season by remember(meta.id) {
        mutableStateOf(resumeVideo?.season ?: seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull() ?: 0)
    }
    val episodes = remember(meta, season) { meta.videos.filter { it.season == season }.distinctBy { it.id }.sortedBy { it.episode ?: 0 } }

    // A medias y con stream recordado: retoma directo. Si no, la lista de streams.
    fun open(video: Video?) {
        val target = watchTargetFor(meta, video)
        val entry = history[target.videoId]
        val request = entry?.takeIf { resumePosition(it) != null }?.resumeRequest()
        if (request != null) DesktopApp.player.play(request, meta) else nav.go(Screen.Streams(meta, video))
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { BackButton(nav) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Box(
                    Modifier.width(220.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    meta.poster?.let {
                        AsyncImage(model = it, contentDescription = meta.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(meta.name, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    val facts = listOfNotNull(meta.releaseInfo, meta.runtime, meta.imdbRating?.let { "★ $it" }).joinToString("   ·   ")
                    if (facts.isNotEmpty()) Text(facts, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (meta.genres.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { meta.genres.take(5).forEach { Badge(it) } }
                    }
                    meta.description?.let {
                        Text(it, maxLines = 7, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (loading) LinearProgressIndicator(Modifier.width(160.dp))
                    if (failed) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("No pude cargar los detalles.", color = Warn)
                            TextButton(onClick = onRetry) { Text("Reintentar") }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                        if (isSeries) {
                            if (resume != null && resumeVideo != null) {
                                Button(onClick = { open(resumeVideo) }) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                    Text(" Continuar · T${resumeVideo.season} E${resumeVideo.episode}")
                                }
                            }
                        } else {
                            val entry = history[meta.id]
                            val label = entry?.let { remainingLabel(it) }
                            Button(onClick = { open(null) }) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                Text(if (label != null && resumePosition(entry) != null) " Continuar · $label" else " Ver")
                            }
                            OutlinedButton(onClick = { nav.go(Screen.Streams(meta, null)) }) { Text("Elegir stream") }
                            val watched = entry?.watched == true
                            TextButton(onClick = { markWatched(DesktopApp.history, DesktopApp.sync, meta, emptyList(), !watched) }) {
                                Text(if (watched) "Quitar visto" else "Marcar visto")
                            }
                        }
                    }
                }
            }
        }

        if (hasEpisodes) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Episodios", Modifier.weight(1f))
                    val allWatched = episodes.isNotEmpty() && episodes.all { history[it.id]?.watched == true }
                    TextButton(onClick = { markWatched(DesktopApp.history, DesktopApp.sync, meta, episodes, !allWatched) }) {
                        Text(if (allWatched) "Quitar visto a la temporada" else "Marcar temporada vista")
                    }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(seasons) { s ->
                        FilterChip(
                            selected = s == season,
                            onClick = { season = s },
                            label = { Text(if (s == 0) "Especiales" else "Temporada $s") },
                        )
                    }
                }
            }
            items(episodes, key = { it.id }) { video ->
                val entry = history[video.id]
                EpisodeRow(
                    video = video,
                    entry = entry,
                    // ▶ sobre la miniatura: continuar directo (solo si va empezado).
                    onResume = entry?.takeIf { resumePosition(it) != null && it.lastStream != null }?.let { { open(video) } },
                    onStreams = { nav.go(Screen.Streams(meta, video)) },
                    onToggleWatched = { watched -> markWatched(DesktopApp.history, DesktopApp.sync, meta, listOf(video), watched) },
                )
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    video: Video,
    entry: WatchEntry?,
    onResume: (() -> Unit)?,
    onStreams: () -> Unit,
    onToggleWatched: (Boolean) -> Unit,
) {
    val watched = entry?.watched == true
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onStreams)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.width(178.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            video.thumbnail?.let {
                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            val progress = entry?.progress ?: 0f
            if (!watched && progress > 0f) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                )
            }
            onResume?.let { PlayOverlay(highlighted = true, onPlay = it, modifier = Modifier.align(Alignment.Center), size = 44.dp) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${video.episode ?: "?"}. ${video.label}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val info = listOfNotNull(
                video.released?.take(10)?.let { "Estreno: $it" },
                entry?.let { remainingLabel(it) },
            ).joinToString("  ·  ")
            if (info.isNotEmpty()) Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = { onToggleWatched(!watched) }) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = if (watched) "Quitar visto" else "Marcar visto",
                tint = if (watched) Good else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(26.dp),
            )
        }
    }
}
