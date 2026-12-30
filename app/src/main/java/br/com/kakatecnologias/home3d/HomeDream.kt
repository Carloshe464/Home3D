package br.com.kakatecnologias.home3d

import android.service.dreams.DreamService
import android.view.KeyEvent
import android.view.WindowInsets

/**
 * Descanso de tela com o visual da própria Home: cenário pelo horário e clima, relógio, blocos e
 * faixa do Spotify. Quem decide quando começa, quando a TV dorme e o que volta ao sair é o Android.
 * Não é interativo: a primeira tecla encerra o descanso. Não mantém a TV acordada.
 */
class HomeDream : DreamService() {
    private var weather: WeatherController? = null
    private var spotify: SpotifySession? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        val carousel = HomeCarousel(this)
        setContentView(carousel)
        weather = WeatherController(this) { carousel.showWeather(it) }
        spotify = SpotifySession(this) { carousel.showMusic(it) }
        window?.insetsController?.hide(WindowInsets.Type.systemBars())
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        weather?.start()
        spotify?.start()
    }

    override fun onDreamingStopped() {
        weather?.stop()
        spotify?.stop()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        weather?.close()
        weather = null
        spotify = null
        super.onDetachedFromWindow()
    }

    /** Teclas de mídia seguem para o player sem encerrar o descanso nem serem consumidas aqui. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (KeyEvent.isMediaSessionKey(event.keyCode)) false else super.dispatchKeyEvent(event)
}
