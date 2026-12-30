package br.com.kakatecnologias.home3d

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService

/**
 * Existe só porque o Android exige um ouvinte de notificações habilitado para entregar a sessão de
 * mídia de outro app. Não implementa nenhum retorno de notificação e pede ao sistema que não envie
 * nenhum tipo (ver manifesto).
 */
class SpotifyAccessService : NotificationListenerService()

enum class MediaCommand { PREVIOUS, PLAY_PAUSE, NEXT }

sealed interface MusicState {
    /** O acesso que libera a sessão de mídia está desligado. */
    object NoAccess : MusicState

    /** Sem sessão do Spotify com faixa carregada. */
    object Inactive : MusicState

    data class Active(
        val title: String,
        val artist: String,
        val playing: Boolean,
        val commands: Set<MediaCommand>,
        /** Capa entregue pela sessão; nula quando o Spotify não a envia. */
        val art: Bitmap? = null,
    ) : MusicState

    companion object {
        fun of(
            title: CharSequence?,
            artist: CharSequence?,
            state: Int?,
            actions: Long,
            art: Bitmap? = null,
        ): MusicState {
            if (title.isNullOrBlank() || state == null ||
                state == PlaybackState.STATE_NONE || state == PlaybackState.STATE_STOPPED ||
                state == PlaybackState.STATE_ERROR
            ) {
                return Inactive
            }
            val playing = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
            fun can(mask: Long) = actions and mask != 0L
            val commands = buildSet {
                if (can(PlaybackState.ACTION_SKIP_TO_PREVIOUS)) add(MediaCommand.PREVIOUS)
                val toggle = if (playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
                if (can(toggle or PlaybackState.ACTION_PLAY_PAUSE)) add(MediaCommand.PLAY_PAUSE)
                if (can(PlaybackState.ACTION_SKIP_TO_NEXT)) add(MediaCommand.NEXT)
            }
            return Active(title.toString(), artist?.toString().orEmpty(), playing, commands, art)
        }
    }
}

/** Acompanha somente a sessão de mídia do Spotify entre [start] e [stop]. */
class SpotifySession(private val context: Context, private val onState: (MusicState) -> Unit) {
    private val component = ComponentName(context, SpotifyAccessService::class.java)
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var listening = false

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { attach(it.orEmpty()) }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onSessionDestroyed() {
            detach()
            publish()
        }
    }

    fun start() {
        stop()
        val granted = context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(component)
        if (!granted) {
            onState(MusicState.NoAccess)
            return
        }
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsListener, component, handler)
            listening = true
            attach(sessions.getActiveSessions(component))
        } catch (_: SecurityException) {
            onState(MusicState.NoAccess)
        }
    }

    fun stop() {
        if (listening) sessions.removeOnActiveSessionsChangedListener(sessionsListener)
        listening = false
        detach()
    }

    /** Envia o comando apenas ao Spotify, e só se a sessão o anunciar. */
    fun send(command: MediaCommand) {
        val target = controller ?: return
        val state = current() as? MusicState.Active ?: return
        if (command !in state.commands) return
        val controls = target.transportControls
        when (command) {
            MediaCommand.PREVIOUS -> controls.skipToPrevious()
            MediaCommand.PLAY_PAUSE -> if (state.playing) controls.pause() else controls.play()
            MediaCommand.NEXT -> controls.skipToNext()
        }
    }

    private fun attach(active: List<MediaController>) {
        val spotify = pick(active)
        if (spotify?.sessionToken != controller?.sessionToken) {
            detach()
            controller = spotify
            spotify?.registerCallback(callback, handler)
        }
        publish()
    }

    private fun detach() {
        controller?.unregisterCallback(callback)
        controller = null
    }

    private fun current(): MusicState {
        val target = controller ?: return MusicState.Inactive
        val metadata = target.metadata
        val playback = target.playbackState
        return MusicState.of(
            metadata?.getString(MediaMetadata.METADATA_KEY_TITLE),
            metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST),
            playback?.state,
            playback?.actions ?: 0L,
            // Só a imagem que já veio na sessão: nada é baixado.
            ART_KEYS.firstNotNullOfOrNull { metadata?.getBitmap(it) },
        )
    }

    private fun publish() = onState(current())

    internal companion object {
        private const val PACKAGE = "com.spotify.tv.android"
        private val ART_KEYS = listOf(
            MediaMetadata.METADATA_KEY_ALBUM_ART,
            MediaMetadata.METADATA_KEY_ART,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON,
        )

        /** Sessões de outros players são ignoradas. */
        fun pick(active: List<MediaController>) = active.firstOrNull { it.packageName == PACKAGE }
    }
}
