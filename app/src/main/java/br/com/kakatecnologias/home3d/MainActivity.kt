package br.com.kakatecnologias.home3d

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var actions: TvActions
    private lateinit var carousel: HomeCarousel
    private lateinit var weather: WeatherController
    private lateinit var spotify: SpotifySession
    private var savedFocusId: String? = null
    private var loading = false
    private var loaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        savedFocusId = savedInstanceState?.getString(STATE_FOCUS_ID)
        actions = TvActions(this)
        carousel = HomeCarousel(this).also { view ->
            view.onActivate = ::activate
            setContentView(view)
        }
        weather = WeatherController(this) { carousel.showWeather(it) }
        spotify = SpotifySession(this) { carousel.showMusic(it) }
        carousel.onWeather = ::openWeather
        carousel.onMediaCommand = spotify::send
        carousel.onMusicSetup = ::openMusicAccess
        applyDebugOptions(intent)
        hideSystemBars()
        loadItems()
    }

    override fun onResume() {
        super.onResume()
        weather.start()
        spotify.start()
    }

    private fun openWeather() {
        val (page, focus) = weatherPage(this, carousel.u, weather, carousel::closeOverlay)
        carousel.openOverlay(page, focus)
    }

    private fun openMusicAccess() {
        val open = {
            carousel.closeOverlay()
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.action_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
        val (page, focus) = musicAccessPage(this, carousel.u, open, carousel::closeOverlay)
        carousel.openOverlay(page, focus)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyDebugOptions(intent)
    }

    private fun applyDebugOptions(intent: Intent) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        carousel.animatedScenery = !intent.getBooleanExtra("home3d.still", false)
        // Ex.: adb shell am start -n <app>/.MainActivity --el home3d.at <ms> --ei home3d.code 63
        val at = intent.getLongExtra("home3d.at", 0).takeIf { it > 0 }
        val code = intent.getIntExtra("home3d.code", -1)
        val report = if (code < 0) null else WeatherReport(
            temperature = 0.0, code = code, isDay = true, observedAt = 0, intervalMs = 900_000, fetchedAt = 0,
            cloudCover = intent.getIntExtra("home3d.cloud", -1),
            precipitation = intent.getFloatExtra("home3d.precip", 0f).toDouble(),
        )
        carousel.simulatedSky = if (at == null && report == null) null else at to report
    }

    private fun hideSystemBars() {
        val controller = window.decorView.windowInsetsController ?: return
        controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun loadItems() {
        if (loading || loaded || isFinishing || isDestroyed) return
        loading = true
        worker.execute {
            val result = runCatching { actions.loadItems() }
            runOnUiThread {
                loading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { loadedItems ->
                    loaded = true
                    carousel.submitItems(loadedItems)
                    savedFocusId?.let(carousel::focusItem)
                }.onFailure {
                    Toast.makeText(this, R.string.apps_load_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun activate(item: HomeItem) {
        savedFocusId = item.id
        if (item.id == ID_VOICE) {
            startVoiceSearch()
            return
        }
        if (!actions.launch(item)) {
            Toast.makeText(this, R.string.action_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun startVoiceSearch() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt))
        }
        try {
            startActivityForResult(intent, REQUEST_VOICE)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("System speech intent result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_VOICE || resultCode != RESULT_OK) return
        val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (spoken.isNullOrBlank()) return
        val match = actions.matchVoice(spoken)
        if (match == null) {
            Toast.makeText(this, R.string.voice_no_match, Toast.LENGTH_SHORT).show()
        } else {
            if (match.id == ID_VOICE) {
                Toast.makeText(this, R.string.voice_no_match, Toast.LENGTH_SHORT).show()
            } else {
                activate(match)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
            if (::carousel.isInitialized) savedFocusId?.let(carousel::focusItem)
        } else if (::carousel.isInitialized) {
            savedFocusId = carousel.selectedId() ?: savedFocusId
        }
    }

    override fun onPause() {
        if (::carousel.isInitialized) savedFocusId = carousel.selectedId() ?: savedFocusId
        weather.stop()
        spotify.stop()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        savedFocusId = carousel.selectedId() ?: savedFocusId
        outState.putString(STATE_FOCUS_ID, savedFocusId)
        super.onSaveInstanceState(outState)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            savedFocusId = carousel.selectedId() ?: savedFocusId
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Com o botão Início redirecionado, sair da tela inicial só mostraria o Google TV de relance.
        if (HomeRedirectService.connected) return
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        weather.close()
        super.onDestroy()
    }

    private companion object {
        const val ID_VOICE = "voice"
        const val REQUEST_VOICE = 31
        const val STATE_FOCUS_ID = "home3d.focusId"
    }
}
