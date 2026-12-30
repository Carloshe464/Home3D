package br.com.kakatecnologias.home3d

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.BitmapFactory
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-xhdpi")
class HomeCarouselRobolectricTest {
    private fun home(items: List<HomeItem> = testItems): HomeCarousel {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val carousel = HomeCarousel(activity)
        activity.setContentView(carousel)
        carousel.submitItems(items)
        layout(carousel)
        // Termina a entrada dos blocos antes de capturar ou navegar.
        shadowOf(Looper.getMainLooper()).idleFor(3, java.util.concurrent.TimeUnit.SECONDS)
        return carousel
    }

    private fun layout(carousel: HomeCarousel) {
        carousel.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
        )
        carousel.layout(0, 0, 1920, 1080)
    }

    private fun panels(carousel: HomeCarousel) =
        (0 until carousel.childCount).map(carousel::getChildAt).filterIsInstance<PanelView>()

    @Test
    fun cinemaStartsFocusedAndArrowsWalkTheTwoByFourGrid() {
        val carousel = home()
        assertEquals("panel:cinema", carousel.selectedId())
        assertEquals(Panel.CINEMA, (carousel.findFocus() as PanelView).panel)

        key(carousel, KeyEvent.KEYCODE_DPAD_LEFT)
        key(carousel, KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("panel:cinema", carousel.selectedId())
        repeat(9) { key(carousel, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals("panel:adventure", carousel.selectedId())
        key(carousel, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("panel:settings", carousel.selectedId())
        key(carousel, KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("panel:store", carousel.selectedId())
        assertEquals(Panel.STORE, (carousel.findFocus() as PanelView).panel)
    }

    @Test
    fun longOkOpensTheAppOnceAndCanceledOkDoesNothing() {
        val carousel = home()
        val opened = mutableListOf<String>()
        carousel.onActivate = { opened += it.id }

        carousel.dispatchKeyEvent(KeyEvent(1, 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0))
        carousel.dispatchKeyEvent(KeyEvent(1, 40, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 1))
        carousel.dispatchKeyEvent(KeyEvent(1, 80, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0))
        carousel.dispatchKeyEvent(KeyEvent(101, 101, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0))
        carousel.dispatchKeyEvent(
            KeyEvent(101, 110, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0, 0, 0, 0, KeyEvent.FLAG_CANCELED),
        )

        assertEquals(listOf("aflix"), opened)
    }

    @Test
    fun liveTvSelectorOffersEveryHdmiAndBackReturnsToThePanel() {
        val carousel = home()
        val opened = mutableListOf<String>()
        carousel.onActivate = { opened += it.id }
        key(carousel, KeyEvent.KEYCODE_DPAD_RIGHT)

        key(carousel, KeyEvent.KEYCODE_DPAD_CENTER)
        layout(carousel)
        val seen = List(4) {
            val id = (carousel.findFocus() as SheetTile).item.id
            key(carousel, KeyEvent.KEYCODE_DPAD_RIGHT)
            id
        }
        assertEquals(listOf("pkg:com.tcl.tv", "hdmi1", "hdmi2", "hdmi3"), seen)
        assertTrue("painéis por cima do seletor", panels(carousel).none { it.visibility == View.VISIBLE })
        assertTrue(opened.isEmpty())

        key(carousel, KeyEvent.KEYCODE_BACK)
        assertEquals("panel:live_tv", carousel.selectedId())
        assertEquals(Panel.LIVE_TV, (carousel.findFocus() as PanelView).panel)
        assertTrue(panels(carousel).all { it.visibility == View.VISIBLE })
    }

    @Test
    fun adventureListsVoiceQuickPanelAndEveryAppThenReturnsFocus() {
        val carousel = home()
        val opened = mutableListOf<String>()
        carousel.onActivate = { opened += it.id }
        assertTrue(carousel.focusItem("panel:adventure"))
        key(carousel, KeyEvent.KEYCODE_DPAD_CENTER)
        layout(carousel)

        val ids = mutableListOf<String>()
        repeat(testItems.size) {
            ids += (carousel.findFocus() as SheetTile).item.id
            key(carousel, KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        val expected = listOf("voice", "quick") +
            testItems.map { it.id }.filterNot { it.startsWith("hdmi") || it in listOf("voice", "quick", "settings") }
        assertEquals(expected, ids.distinct())

        key(carousel, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(expected.last()), opened)
        assertEquals("panel:adventure", carousel.selectedId())
    }

    @Test
    fun returningByItemIdFocusesTheOwningPanelAndSurvivesReload() {
        val carousel = home()
        assertTrue(carousel.focusItem("spotify"))
        assertEquals("panel:music", carousel.selectedId())
        carousel.submitItems(testItems.reversed())
        assertEquals("panel:music", carousel.selectedId())
        assertFalse(carousel.focusItem("pkg:missing"))
    }

    @Test
    fun missingDestinationFallsBackToTheAppList() {
        val carousel = home(listOf(HomeItem("voice", "Voz", null, 0xff7c4dff.toInt())))
        key(carousel, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("voice", (carousel.findFocus() as SheetTile).item.id)
    }

    @Test
    fun everyNewSurfaceUncoversTheSceneryAgainEvenWithThePreservedContext() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var uncovered = 0
        val scenery = CarouselScenery(activity, { FloatArray(SkyModel.SIZE) }) { uncovered++ }
        activity.setContentView(scenery)
        ReflectionHelpers.setField(scenery, "program", 1)

        // Primeira abertura e retorno: só onSurfaceChanged se repete.
        repeat(2) { visit ->
            scenery.onSurfaceChanged(null, 1920, 1080)
            scenery.onDrawFrame(null)
            scenery.onDrawFrame(null)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(visit + 1, uncovered)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun iconArtDropsTheWhitePlateButKeepsInnerWhiteAndProportion() {
        val source = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        Canvas(source).apply {
            drawColor(Color.WHITE)
            val paint = android.graphics.Paint()
            paint.color = Color.RED
            drawRect(60f, 100f, 260f, 220f, paint)
            paint.color = Color.WHITE
            drawRect(140f, 140f, 180f, 180f, paint)
        }
        val art = CarouselIconArt.render(
            android.graphics.drawable.BitmapDrawable(
                Robolectric.buildActivity(Activity::class.java).get().resources,
                source,
            ),
        )
        assertEquals(384, art.width)
        assertEquals(384f * 120 / 200, art.height.toFloat(), 4f)
        assertEquals(Color.RED, art.getPixel(20, art.height / 2))
        assertEquals(Color.WHITE, art.getPixel(art.width / 2, art.height / 2))
    }

    @Test
    fun blocksEmergeFromTheSeaAndSettleWithoutBlockingTheRemote() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val carousel = HomeCarousel(activity)
        activity.setContentView(carousel)
        layout(carousel)
        // O Robolectric não anuncia a janela visível sozinho.
        carousel.dispatchWindowVisibilityChanged(View.VISIBLE)
        val cinema = panels(carousel).first()
        assertTrue(cinema.emerging)
        assertTrue(cinema.translationY > 0f)
        assertEquals("começa submerso", 0, cinema.clipBounds.height())
        val water = ReflectionHelpers.getField<Any>(carousel, "water")
        fun at(seconds: Float) {
            ReflectionHelpers.setField(water, "elapsed", seconds)
            ReflectionHelpers.callInstanceMethod<Unit>(water, "apply")
        }
        val spotify = panels(carousel)[Panel.MUSIC.ordinal]
        at(0.7f)
        assertTrue("Aflix já acima da água", cinema.clipBounds.height() > cinema.height / 3)
        assertEquals("Spotify só depois", 0, spotify.clipBounds.height())
        key(carousel, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("panel:live_tv", carousel.selectedId())
        shadowOf(Looper.getMainLooper()).idleFor(3, java.util.concurrent.TimeUnit.SECONDS)
        assertFalse(cinema.emerging)
        assertEquals(0f, cinema.translationY, 0f)
        assertNull(cinema.clipBounds)
        assertNull(spotify.clipBounds)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun nightTintsOnlyTheSceneryNotTheMenus() {
        val carousel = home()
        fun shot() = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { carousel.draw(Canvas(it)) }
        val original = shot()
        // 29/12/2026 23:00 em Belo Horizonte.
        carousel.simulatedSky = 1_798_596_000_000L to null
        val night = shot()
        fun brightness(bitmap: Bitmap, x: Int, y: Int) =
            bitmap.getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) }
        assertTrue(brightness(night, 1800, 150) < brightness(original, 1800, 150) * 0.6f)
        // Traço claro do texto "Aflix" e do relógio não passam pelo filtro do fundo.
        val label = panels(carousel).first().frame
        fun lightest(bitmap: Bitmap) = (label.left.toInt() until label.right.toInt() step 3).maxOf { x ->
            (label.top.toInt() until label.bottom.toInt() step 3).maxOf { y -> brightness(bitmap, x, y) }
        }
        assertTrue(lightest(night) >= lightest(original) - 12)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun nativeCanvasCaptureRendersTheHome() {
        val file = capture(home(), "home3d-home.png")
        val decoded = BitmapFactory.decodeFile(file.absolutePath)
        assertEquals(1920, decoded.width)
        assertEquals(1080, decoded.height)
        // O papel de parede aparece: o canto do navio não é uma cor lisa nem preta.
        assertTrue(Color.red(decoded.getPixel(1700, 1000)) + Color.blue(decoded.getPixel(1700, 1000)) > 30)
        decoded.recycle()
    }

    private fun capture(carousel: HomeCarousel, filename: String): File {
        val root = File(System.getProperty("user.dir"), "build/reports/ui-capture")
        check(root.mkdirs() || root.isDirectory)
        val file = File(root, filename)
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        try {
            carousel.draw(Canvas(bitmap))
            FileOutputStream(file).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
        } finally {
            bitmap.recycle()
        }
        println("CAPTURE=${file.absolutePath}")
        return file
    }

    private fun key(carousel: HomeCarousel, code: Int) {
        val down = KeyEvent(1, 1, KeyEvent.ACTION_DOWN, code, 0)
        val up = KeyEvent(1, 1, KeyEvent.ACTION_UP, code, 0)
        assertTrue(carousel.dispatchKeyEvent(down))
        assertTrue(carousel.dispatchKeyEvent(up))
    }

    private val testItems = listOf(
        HomeItem("aflix", "Aflix", null, 0xffe50914.toInt()),
        HomeItem("spotify", "Spotify", null, 0xff1db954.toInt()),
        HomeItem("youtube", "YouTube", null, 0xffff1744.toInt()),
        HomeItem("settings", "Configura\u00e7\u00f5es", null, 0xff607d8b.toInt()),
        HomeItem("quick", "Painel r\u00e1pido", null, 0xff00acc1.toInt()),
        HomeItem("hdmi1", "HDMI 1", null, 0xff3949ab.toInt()),
        HomeItem("hdmi2", "HDMI 2", null, 0xff5e35b1.toInt()),
        HomeItem("hdmi3", "HDMI 3", null, 0xff00897b.toInt()),
        HomeItem("voice", "Voz", null, 0xff7c4dff.toInt()),
        HomeItem("pkg:com.tcl.tv", "TV", null, 0xff00897b.toInt()),
        HomeItem("pkg:com.netflix.ninja", "Netflix", null, 0xffe50914.toInt()),
    )
}
