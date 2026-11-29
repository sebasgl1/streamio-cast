package com.sebasgl1.streamiocast

import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.ExperimentalCoroutinesApi
import androidx.lifecycle.lifecycleScope
import androidx.annotation.RequiresApi
import android.util.Rational
import android.os.Build
import android.graphics.drawable.Icon
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.app.RemoteAction
import android.app.PictureInPictureParams
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.sebasgl1.streamiocast.ui.AppRoot
import com.sebasgl1.streamiocast.ui.StreamioTheme

/** AppCompatActivity: el botón de Cast necesita una FragmentActivity con tema AppCompat. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        // En la ventana flotante, el botón muestra pausa o reproducir según cómo vaya el vídeo.
        val app = application as StremioApp
        lifecycleScope.launch {
            app.sessionFlow
                .flatMapLatest { it?.ui ?: flowOf(null) }
                .map { it?.localPlaying }
                .distinctUntilChanged()
                .collect { playing ->
                    if (playing != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
                        runCatching { setPictureInPictureParams(pipParams(playing)) }
                    }
                }
        }
        setContent {
            StreamioTheme {
                AppRoot()
            }
        }
    }

    private var enteredPip = false

    /** Salir de la app (botón de inicio) con un vídeo en el celular: sigue en ventana flotante. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val session = (application as StremioApp).session ?: return
        if (!session.canPip || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching { enterPictureInPictureMode(pipParams(playing = true)) }
    }

    /** Ventana 16:9 con el botón de pausa/reproducir (lo atiende el servicio, igual que la notificación). */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun pipParams(playing: Boolean): PictureInPictureParams {
        val toggle = PendingIntent.getService(
            this,
            7,
            Intent(this, StreamingService::class.java).setAction(StreamingService.ACTION_TOGGLE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val icon = Icon.createWithResource(
            this,
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
        )
        val label = if (playing) "Pausar" else "Reproducir"
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(listOf(RemoteAction(icon, label, label, toggle)))
            .build()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        (application as StremioApp).pipMode.value = isInPictureInPictureMode
        if (isInPictureInPictureMode) enteredPip = true
    }

    override fun onResume() {
        super.onResume()
        enteredPip = false
    }

    override fun onStop() {
        super.onStop()
        // Se cerró la ventana flotante (la X): el vídeo no debe seguir sonando sin verse.
        if (enteredPip) {
            enteredPip = false
            (application as StremioApp).session?.pauseLocal()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Tocar la notificación abre el reproductor de lo que está sonando. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_PLAYER, false) == true) {
            (application as StremioApp).requestOpenPlayer()
        }
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "openPlayer"
    }
}
