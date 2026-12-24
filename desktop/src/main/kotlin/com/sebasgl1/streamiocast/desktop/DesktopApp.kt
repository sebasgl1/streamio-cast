package com.sebasgl1.streamiocast.desktop

import com.sebasgl1.streamiocast.data.AddonRepository
import com.sebasgl1.streamiocast.data.PlaybackPrefs
import com.sebasgl1.streamiocast.data.StremioSync
import com.sebasgl1.streamiocast.desktop.platform.AppDirs
import com.sebasgl1.streamiocast.desktop.platform.FileStore
import com.sebasgl1.streamiocast.desktop.player.PlayerController
import com.sebasgl1.streamiocast.desktop.player.RifePack
import com.sebasgl1.streamiocast.history.WatchHistory
import com.sebasgl1.streamiocast.stream.LocalStreamServer
import com.sebasgl1.streamiocast.subtitles.SubtitleRepository
import com.sebasgl1.streamiocast.torrent.TorrentEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** Las piezas de la app (una sola instancia para todo el programa). */
object DesktopApp {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val repo: AddonRepository by lazy { AddonRepository(FileStore(File(AppDirs.data, "streamio.properties"))) }
    val playbackPrefs: PlaybackPrefs by lazy { PlaybackPrefs(FileStore(File(AppDirs.data, "playback.properties"))) }
    val prefs: DesktopPrefs by lazy { DesktopPrefs(FileStore(File(AppDirs.data, "desktop.properties"))) }
    val history: WatchHistory by lazy { WatchHistory(AppDirs.data) }
    val sync: StremioSync by lazy { StremioSync(repo, history) }
    val subtitles: SubtitleRepository by lazy { SubtitleRepository(repo) }
    val server: LocalStreamServer by lazy { LocalStreamServer(loopbackOnly = true).apply { start() } }
    val torrents: TorrentEngine by lazy {
        NativeLibs.prepareLibtorrent()
        TorrentEngine(AppDirs.cache, posixDiskIo = false, readAheadBytes = 48L * 1024 * 1024)
    }
    val rife: RifePack by lazy { RifePack(AppDirs.data) }
    val player: PlayerController by lazy { PlayerController(this) }
}
