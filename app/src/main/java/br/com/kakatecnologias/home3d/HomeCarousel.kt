package br.com.kakatecnologias.home3d

import android.animation.ValueAnimator
import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Tela inicial: papel de parede, cápsula com hora e clima, oito painéis de vidro em perspectiva
 * ligados aos apps da TV e barra do Spotify. Categorias com vários destinos abrem um seletor. Grade de 960 x 540 unidades.
 * Em repouso só o cenário se move; a janela com os menus não é redesenhada.
 */
class HomeCarousel(context: Context) : FrameLayout(context) {

    var onActivate: (HomeItem) -> Unit = {}
    var onWeather: () -> Unit = {}
    var onMediaCommand: (MediaCommand) -> Unit = {}
    var onMusicSetup: () -> Unit = {}

    /** Desligado somente em depuração, para medir a navegação com o fundo parado. */
    var animatedScenery = true
        set(value) {
            field = value
            updateScenery()
        }

    private val metrics = resources.displayMetrics
    /** Unidade da grade em pixels, usada também pelas páginas sobrepostas. */
    val u = minOf(metrics.widthPixels / 960f, metrics.heightPixels / 540f)

    private var items: Map<String, HomeItem> = emptyMap()
    private var pendingId: String? = null
    private var pressedKey = KeyEvent.KEYCODE_UNKNOWN
    private var selected = Panel.CINEMA
    /** Ligado enquanto o seletor abre ou fecha: o foco automático do Android não muda a seleção. */
    private var switching = false

    private val backdrop = CarouselBackdrop(context, metrics.widthPixels)
    private var scenery: CarouselScenery? = null
    private val panels = Panel.entries.map { PanelView(context, it, u) }
    private val water = WaterEntrance(context, panels, u)

    private val capsule = WeatherCapsule(context, u).apply { setOnClickListener { onWeather() } }
    private val musicBar = MusicBar(context, u).apply {
        onCommand = { onMediaCommand(it) }
        onSetup = { onMusicSetup() }
    }
    /** Onde está o foco na tela inicial: cápsula, painéis ou barra de música. */
    private var zone = Zone.GRID
    private var barIndex = 1
    private var overlay: View? = null

    // Seletor sobreposto.
    private val sheetTiles = ArrayList<SheetTile>()
    private var sheetIndex = 0
    private val sheetTitle = TextView(context).apply { style(u, 24f, family = "sans-serif-medium") }
    private val sheetGrid = GridLayout(context).apply { columnCount = SHEET_COLUMNS }
    private val sheet = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(0xE0100C18.toInt())
        setPadding((84 * u).toInt(), (40 * u).toInt(), (84 * u).toInt(), (32 * u).toInt())
        addView(sheetTitle)
        addView(
            ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                setPadding(0, (18 * u).toInt(), 0, 0)
                addView(sheetGrid)
            },
        )
        visibility = View.GONE
    }

    private val isSheetOpen get() = sheet.visibility == View.VISIBLE
    private val isModal get() = isSheetOpen || overlay != null

    init {
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        addView(backdrop)
        addView(capsule)
        addView(musicBar)
        panels.forEach { view ->
            view.pivotX = view.panel.corners.let { (it[0] + it[2]) / 2 * u } - view.frame.left
            view.pivotY = view.panel.corners.let { (it[1] + it[7]) / 2 * u } - view.frame.top
            view.onFocused = {
                if (!switching && !isModal) {
                    zone = Zone.GRID
                    selected = view.panel
                    highlight()
                }
            }
            view.setOnClickListener { activate(view.panel) }
            addView(view)
        }
        addView(water)
        addView(sheet)
        highlight()
    }

    /** Clima e instante que o cenário desenha; a cápsula mostra sempre o clima real. */
    @Volatile private var weather = WeatherState(City.DEFAULT, null, false)

    /** Somente em depuração: simula o céu sem mexer no relógio, na rede ou na TV. */
    @Volatile var simulatedSky: Pair<Long?, WeatherReport?>? = null
        set(value) {
            field = value
            refreshSky()
        }

    private fun sky(): FloatArray {
        val (at, report) = simulatedSky ?: (null to null)
        val now = at ?: System.currentTimeMillis()
        val state = if (report == null) weather else {
            weather.copy(report = report.copy(observedAt = now), failed = false)
        }
        return SkyModel.look(now, state)
    }

    fun showWeather(state: WeatherState) {
        capsule.show(state)
        weather = state
        refreshSky()
    }

    private fun refreshSky() {
        backdrop.tint(sky())
        scenery?.refresh()
    }

    fun showMusic(state: MusicState) {
        musicBar.show(state)
        panels[Panel.MUSIC.ordinal].track = state as? MusicState.Active
        if (zone != Zone.MUSIC || isModal) return
        // O botão em foco pode ter sumido ou sido desativado com a nova situação.
        if (musicBar.targets().isEmpty()) zone = Zone.GRID
        highlight()
        focusSelected()
    }

    /** Abre uma página sobre a tela inicial; Voltar fecha. */
    fun openOverlay(page: View, initialFocus: View) {
        closeOverlay()
        closeSheet()
        switching = true
        overlay = page
        addView(page)
        showHome(false)
        initialFocus.requestFocus()
        switching = false
    }

    fun closeOverlay() {
        val page = overlay ?: return
        switching = true
        overlay = null
        showHome(true)
        removeView(page)
        focusSelected()
        switching = false
    }

    fun submitItems(items: List<HomeItem>) {
        this.items = items.associateBy { it.id }
        closeSheet()
        // Painéis que abrem um app mostram o nome oficial dele.
        for (view in panels) {
            val id = directTarget(view.panel) ?: continue
            view.label = this.items[id]?.title ?: view.panel.title
        }
        post { panels.forEach { it.prepare() } }
        val wanted = pendingId
        pendingId = null
        if (wanted == null || !focusItem(wanted)) focusSelected()
    }

    /** Foca um painel, ou o painel que dá acesso ao item pedido. */
    fun focusItem(id: String): Boolean {
        val panel = Panel.entries.firstOrNull { it.key == id }
            ?: panelFor(id).takeIf { id in items }
        if (panel == null) {
            if (items.isEmpty()) pendingId = id
            return false
        }
        if (overlay != null) return true
        if (isSheetOpen) {
            if (panel == selected) return true
            closeSheet()
        }
        // Retorno de foco da janela não tira o usuário do clima ou da barra de música.
        if (panel == selected && zone != Zone.GRID) {
            focusSelected()
            return true
        }
        zone = Zone.GRID
        selected = panel
        highlight()
        focusSelected()
        return true
    }

    fun selectedId(): String = selected.key

    private fun panelFor(id: String): Panel = when {
        id == "aflix" -> Panel.CINEMA
        id == "spotify" -> Panel.MUSIC
        id == "settings" -> Panel.SETTINGS
        id == "youtube" || id == PKG_VIDEOS || id == PKG_MEDIA -> Panel.LIBRARY
        id == PKG_LIVE_TV || id.startsWith("hdmi") -> Panel.LIVE_TV
        id == PKG_GAMES -> Panel.GAMES
        id == PKG_STORE -> Panel.STORE
        else -> Panel.ADVENTURE
    }

    private fun focusSelected() {
        if (!isModal) homeTarget().requestFocus()
    }

    private fun homeTarget(): View = when (zone) {
        Zone.TOP -> capsule
        Zone.GRID -> panels[selected.ordinal]
        Zone.MUSIC -> musicBar.targets().let { it[barIndex.coerceIn(it.indices)] }
    }

    private fun highlight() {
        for (view in panels) {
            val focused = zone == Zone.GRID && view.panel == selected
            val scale = if (focused) 1.07f else 1f
            view.translationZ = if (focused) 2f else 1f
            if (view.scaleX == scale) continue
            if (isShown) {
                view.animate().scaleX(scale).scaleY(scale).setDuration(170)
                    .setInterpolator(EASE).start()
            } else {
                view.scaleX = scale
                view.scaleY = scale
            }
        }
    }

    private fun directTarget(panel: Panel): String? = when (panel) {
        Panel.CINEMA -> "aflix"
        Panel.MUSIC -> "spotify"
        Panel.SETTINGS -> "settings"
        Panel.GAMES -> PKG_GAMES
        Panel.STORE -> PKG_STORE
        Panel.LIVE_TV, Panel.LIBRARY, Panel.ADVENTURE -> null
    }

    private fun activate(panel: Panel) {
        zone = Zone.GRID
        selected = panel
        val direct = directTarget(panel)
        when {
            direct != null -> openDirect(direct)
            panel == Panel.LIVE_TV -> openSheet(
                "Canais e entradas",
                listOfNotNull(items[PKG_LIVE_TV], items["hdmi1"], items["hdmi2"], items["hdmi3"]),
            )
            panel == Panel.LIBRARY ->
                openSheet("Vídeos e mídia", listOfNotNull(items["youtube"], items[PKG_VIDEOS], items[PKG_MEDIA]))
            else -> openExplore()
        }
    }

    /** Abre o destino do painel; se o app não existir nesta TV, mostra todos os apps. */
    private fun openDirect(id: String) {
        val item = items[id]
        if (item != null) onActivate(item) else openExplore()
    }

    /** Voz, Painel Rápido e todos os apps instalados. */
    private fun openExplore() {
        val tools = listOfNotNull(items["voice"], items["quick"])
        val apps = items.values.filterNot { it.id in NOT_APPS }
        openSheet("Aplicativos", tools + apps)
    }

    private fun openSheet(title: String, choices: List<HomeItem>) {
        if (choices.isEmpty()) return
        sheetTitle.text = title
        sheetGrid.removeAllViews()
        sheetTiles.clear()
        choices.forEachIndexed { index, item ->
            val tile = SheetTile(context, item, item.title, u)
            tile.onFocused = { sheetIndex = index }
            tile.setOnClickListener {
                closeSheet()
                onActivate(item)
            }
            sheetTiles += tile
            sheetGrid.addView(
                tile,
                GridLayout.LayoutParams().apply {
                    width = (SheetTile.WIDTH * u).toInt()
                    height = (SheetTile.HEIGHT * u).toInt()
                },
            )
        }
        sheetIndex = 0
        switching = true
        sheet.visibility = View.VISIBLE
        // Fora da tela enquanto o seletor está aberto: a elevação do foco os desenharia por cima.
        showHome(false)
        sheetTiles[0].requestFocus()
        switching = false
    }

    private fun closeSheet() {
        if (!isSheetOpen) return
        switching = true
        showHome(true)
        sheet.visibility = View.GONE
        sheetGrid.removeAllViews()
        sheetTiles.clear()
        focusSelected()
        switching = false
    }

    private fun showHome(visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.INVISIBLE
        capsule.visibility = visibility
        musicBar.visibility = visibility
        panels.forEach { it.visibility = visibility }
        water.visibility = visibility
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateScenery()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateScenery()
        // Cada volta à tela (abrir, Início, sair do descanso) faz os blocos emergirem do mar.
        if (visibility == View.VISIBLE && animatedScenery && !isModal) water.start() else water.finish()
    }

    /**
     * Cenário desenhado somente com a tela visível e em foco. Com animações desligadas no sistema,
     * mostra a hora e o clima em um quadro parado; sem aceleração de hardware, o papel de parede.
     */
    private fun updateScenery(focused: Boolean = hasWindowFocus()) {
        val allowed = animatedScenery && isAttachedToWindow && isHardwareAccelerated
        if (!allowed) {
            scenery?.let {
                it.setRunning(false)
                removeView(it)
            }
            scenery = null
            backdrop.visibility = View.VISIBLE
            return
        }
        val view = scenery ?: CarouselScenery(context, ::sky) {
            // Um aviso atrasado não pode descobrir a superfície já destruída fora da tela.
            if (windowVisibility == View.VISIBLE) backdrop.visibility = View.INVISIBLE
        }.also {
            scenery = it
            // Abaixo do papel de parede parado, que cobre a superfície até o primeiro quadro.
            addView(it, 0)
        }
        val visible = windowVisibility == View.VISIBLE
        if (!visible) {
            backdrop.tint(sky())
            backdrop.visibility = View.VISIBLE
            view.setRunning(false)
            view.onPause()
        } else {
            view.still = !ValueAnimator.areAnimatorsEnabled()
            view.setRunning(focused)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        // Nas páginas sobrepostas vale a navegação padrão do Android.
        if (overlay != null) {
            if (code != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) closeOverlay()
            return true
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            -> {
                if (event.action == KeyEvent.ACTION_DOWN) navigate(code)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A,
            -> {
                // Ativa uma única vez, ao soltar uma tecla que foi pressionada aqui.
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) pressedKey = code
                } else if (event.action == KeyEvent.ACTION_UP) {
                    val ours = pressedKey == code && !event.isCanceled
                    pressedKey = KeyEvent.KEYCODE_UNKNOWN
                    if (ours) {
                        val view = if (isSheetOpen) sheetTiles.getOrNull(sheetIndex) else homeTarget()
                        view?.performClick()
                    }
                }
                return true
            }
            KeyEvent.KEYCODE_BACK -> if (isSheetOpen) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) closeSheet()
                return true
            }
        }
        // Home, Voltar na tela inicial e demais teclas seguem o fluxo normal do sistema.
        return super.dispatchKeyEvent(event)
    }

    private fun navigate(code: Int) {
        val dx = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> 0
        }
        val dy = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            else -> 0
        }
        if (isSheetOpen) {
            val next = sheetIndex + dx + dy * SHEET_COLUMNS
            val lastRow = sheetTiles.lastIndex / SHEET_COLUMNS
            when {
                next in sheetTiles.indices -> sheetIndex = next
                // Descendo para uma última linha incompleta, vai ao último item.
                dy > 0 && sheetIndex / SHEET_COLUMNS < lastRow -> sheetIndex = sheetTiles.lastIndex
            }
            sheetTiles.getOrNull(sheetIndex)?.requestFocus()
            return
        }
        when (zone) {
            Zone.TOP -> if (dy > 0) zone = Zone.GRID
            Zone.MUSIC -> if (dy < 0) {
                zone = Zone.GRID
            } else {
                barIndex = (barIndex + dx).coerceIn(musicBar.targets().indices)
            }
            Zone.GRID -> when {
                dy < 0 && selected.row == 0 -> zone = Zone.TOP
                dy > 0 && selected.row == 1 -> musicBar.targets().let {
                    if (it.isNotEmpty()) {
                        zone = Zone.MUSIC
                        // Entra por tocar/pausar quando há os três controles.
                        barIndex = it.size / 2
                    }
                }
                else -> {
                    val column = (selected.column + dx).coerceIn(0, 3)
                    val row = (selected.row + dy).coerceIn(0, 1)
                    selected = Panel.entries[row * 4 + column]
                }
            }
        }
        highlight()
        focusSelected()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        pressedKey = KeyEvent.KEYCODE_UNKNOWN
        updateScenery(hasWindowFocus)
        if (!hasWindowFocus || overlay != null) return
        if (isSheetOpen) sheetTiles.getOrNull(sheetIndex)?.requestFocus() else focusSelected()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        scenery?.let { measure(it, width.toFloat(), height.toFloat()) }
        measure(backdrop, width.toFloat(), height.toFloat())
        measure(sheet, width.toFloat(), height.toFloat())
        measure(water, width.toFloat(), height.toFloat())
        overlay?.let { measure(it, width.toFloat(), height.toFloat()) }
        measure(capsule, 372 * u, 64 * u)
        measure(musicBar, 446 * u, 38 * u)
        panels.forEach { measure(it, it.frame.width(), it.frame.height()) }
    }

    private fun measure(view: View, w: Float, h: Float) = view.measure(
        MeasureSpec.makeMeasureSpec(w.toInt(), MeasureSpec.EXACTLY),
        MeasureSpec.makeMeasureSpec(h.toInt(), MeasureSpec.EXACTLY),
    )

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val ox = ((right - left - 960 * u) / 2f).toInt()
        val oy = ((bottom - top - 540 * u) / 2f).toInt()
        scenery?.layout(0, 0, right - left, bottom - top)
        backdrop.layout(0, 0, right - left, bottom - top)
        sheet.layout(0, 0, right - left, bottom - top)
        water.layout(0, 0, right - left, bottom - top)
        water.origin(ox, oy)
        fun place(view: View, x: Float, y: Float) {
            val l = ox + x.toInt()
            val t = oy + y.toInt()
            view.layout(l, t, l + view.measuredWidth, t + view.measuredHeight)
        }
        overlay?.layout(0, 0, right - left, bottom - top)
        place(capsule, 46 * u, 32 * u)
        place(musicBar, 46 * u, 494 * u)
        panels.forEach { place(it, it.frame.left, it.frame.top) }
    }

    private enum class Zone { TOP, GRID, MUSIC }

    private companion object {
        const val SHEET_COLUMNS = 6
        const val PKG_LIVE_TV = "pkg:com.tcl.tv"
        const val PKG_GAMES = "pkg:com.google.android.play.games"
        const val PKG_STORE = "pkg:com.android.vending"
        const val PKG_VIDEOS = "pkg:com.google.android.videos"
        const val PKG_MEDIA = "pkg:com.tcl.ui_mediaCenter"
        val NOT_APPS = setOf("voice", "quick", "settings", "hdmi1", "hdmi2", "hdmi3")
        val EASE = DecelerateInterpolator(1.6f)
    }
}
