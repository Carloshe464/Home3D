package br.com.kakatecnologias.home3d

import android.view.accessibility.AccessibilityEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeRedirectServiceTest {
    private val google = HomeRedirectService.GOOGLE_TV

    @After
    fun disconnect() {
        HomeRedirectService.connected = false
    }

    private fun event(pkg: String, cls: String, type: Int = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) =
        AccessibilityEvent(type).apply {
            packageName = pkg
            className = cls
        }

    @Test
    fun onlyTheGoogleTvHomeScreenOpensHome3D() {
        val service = Robolectric.buildService(HomeRedirectService::class.java).create().get()
        val app = shadowOf(service.application)

        service.onAccessibilityEvent(event(google.packageName, "android.widget.FrameLayout"))
        service.onAccessibilityEvent(event("com.android.tv.settings", google.className))
        service.onAccessibilityEvent(
            event(google.packageName, google.className, AccessibilityEvent.TYPE_VIEW_FOCUSED),
        )
        assertNull(app.nextStartedActivity)

        service.onAccessibilityEvent(event(google.packageName, google.className))
        assertEquals(MainActivity::class.java.name, app.nextStartedActivity.component?.className)
    }

    @Test
    fun theSameOpeningAnnouncedTwiceStartsOnceButTheNextOneStartsAgain() {
        val service = Robolectric.buildService(HomeRedirectService::class.java).create().get()
        val app = shadowOf(service.application)

        for (time in listOf(1_000L, 1_030L, 4_000L)) {
            service.onAccessibilityEvent(
                event(google.packageName, google.className).apply { eventTime = time },
            )
        }

        assertEquals(2, generateSequence { app.nextStartedActivity }.count())
    }

    @Test
    fun backLeavesTheHomeOnlyWhileTheRedirectIsOff() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        HomeRedirectService.connected = true
        @Suppress("DEPRECATION")
        activity.onBackPressed()
        assertFalse(activity.isFinishing)

        HomeRedirectService.connected = false
        @Suppress("DEPRECATION")
        activity.onBackPressed()
        assertTrue(activity.isFinishing)
    }
}
