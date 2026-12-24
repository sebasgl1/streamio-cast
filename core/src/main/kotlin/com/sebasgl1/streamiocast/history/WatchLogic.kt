package com.sebasgl1.streamiocast.history

import java.util.Locale

/** Menos de esto no cuenta como "empezado". */
const val MIN_RESUME_MS = 30_000L

/** A partir del 92 % se da por visto (créditos finales). */
const val WATCHED_FRACTION = 0.92

fun isWatched(positionMs: Long, durationMs: Long): Boolean =
    durationMs > 0 && positionMs >= durationMs * WATCHED_FRACTION

/** Dónde retomar, o null si hay que empezar desde el principio. */
fun resumePosition(entry: WatchEntry?): Long? {
    if (entry == null || (entry.watched && !entry.rewatching)) return null
    if (entry.positionMs < MIN_RESUME_MS) return null
    if (isWatched(entry.positionMs, entry.durationMs)) return null
    return entry.positionMs
}

/**
 * Anota hasta dónde vas. Algo ya visto sigue marcado como visto, pero si lo empiezas de nuevo (vas
 * antes de la mitad) se puede retomar como cualquier otro vídeo.
 */
fun WatchEntry.withProgress(positionMs: Long, durationMs: Long): WatchEntry {
    val done = isWatched(positionMs, durationMs)
    val restarted = watched && positionMs >= MIN_RESUME_MS && durationMs > 0 && positionMs < durationMs / 2
    return copy(
        positionMs = positionMs,
        durationMs = if (durationMs > 0) durationMs else this.durationMs,
        watched = watched || done,
        rewatching = !done && (rewatching || restarted),
        hidden = false,
    )
}

/** Terminado de verdad (no a medias de una segunda vez): lo que se le dice a Stremio. */
val WatchEntry.finished: Boolean
    get() = watched && !rewatching

/**
 * Fila "Continuar viendo": lo empezado y sin terminar, y el siguiente episodio de lo que
 * terminaste (como Stremio). Lo más reciente primero, uno por serie.
 */
fun continueWatching(entries: Collection<WatchEntry>, limit: Int = 20): List<WatchEntry> = entries
    .filter { !it.hidden && (resumePosition(it) != null || (it.upNext && !it.watched)) }
    .sortedByDescending { it.updatedAt }
    .distinctBy { it.target.metaId }
    .take(limit)

fun formatClock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = total / 60 % 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

/** "quedan 23 min" para las tarjetas. */
fun remainingLabel(entry: WatchEntry): String? {
    if (entry.upNext && entry.positionMs < MIN_RESUME_MS) return "Siguiente"
    if (entry.durationMs <= 0) return null
    val minutes = ((entry.durationMs - entry.positionMs) / 60_000).coerceAtLeast(1)
    return "quedan $minutes min"
}

/** Temporada y episodio de un id de Cinemeta ("tt0944947:1:2"). */
fun seasonEpisodeOf(videoId: String): Pair<Int, Int>? {
    val parts = videoId.split(':')
    if (parts.size != 3 || !parts[0].startsWith("tt")) return null
    val season = parts[1].toIntOrNull() ?: return null
    val episode = parts[2].toIntOrNull() ?: return null
    return season to episode
}
