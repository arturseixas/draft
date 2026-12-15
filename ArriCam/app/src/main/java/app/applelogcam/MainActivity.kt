package app.applelogcam

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraMetadata
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.util.Size
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class MainActivity : Activity(), SurfaceHolder.Callback, CaptureEngine.Listener {

    private enum class Param(val title: String) {
        EV("EXPOSIÇÃO"), ISO("ISO"), SHUTTER("OBTURADOR"), WB("BRANCO"), FOCUS("FOCO")
    }

    private class WbOpt(val label: String, val mode: Int)

    companion object {
        private val ISO_LIST = intArrayOf(
            25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800,
            1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800
        )
        private val ANGLES = floatArrayOf(11.25f, 22.5f, 45f, 90f, 120f, 144f, 172.8f, 180f, 216f, 270f, 360f)
        private val SPEEDS = intArrayOf(24, 25, 30, 48, 50, 60, 100, 120, 125, 160, 250, 500, 1000, 2000, 4000, 8000)
        private val FRAME_LINES = listOf(
            0f to "Desligadas", 2.39f to "2.39:1", 1.85f to "1.85:1", 4f / 3f to "4:3", 1f to "1:1", 9f / 16f to "9:16",
            16f / 9f to "16:9", 1.37f to "1.37:1", 1.43f to "1.43:1", 1.66f to "1.66:1", 2.0f to "2.00:1"
        )
        private val ZEBRA_LEVELS = listOf(70, 80, 90, 95, 100)
        private val BITRATES = listOf(50, 100, 150, 200)
        private val WB_OPTIONS = listOf(
            WbOpt("AUTO", CameraMetadata.CONTROL_AWB_MODE_AUTO),
            WbOpt("3200K", CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT),
            WbOpt("4000K", CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT),
            WbOpt("5600K", CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT),
            WbOpt("6500K", CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
            WbOpt("7500K", CameraMetadata.CONTROL_AWB_MODE_SHADE)
        )
        private const val FOCUS_STEPS = 48
        private const val REQ_LUT = 30
        private const val REQ_MEDIA = 2
    }

    private lateinit var settings: CamSettings
    private var controls = CamControls()
    private var engine: CaptureEngine? = null
    private var surface: Surface? = null

    private var info: CamInfo? = null
    private var cameras: List<CamInfo> = emptyList()
    private var size = Size(3840, 2160)
    private var recordSize = Size(3840, 2160)
    private var ogActive = false
    private var fps = 30
    private var recording = false
    private var lastIso = 0
    private var lastExp = 0L
    private var lastFocus = 0f
    private var openParam: Param? = null
    private var trayOpen = false
    private var focusAssist = false
    private var zoomAnim: ValueAnimator? = null
    private var pinching = false
    private var chromeKey = ""

    private val ui = Handler(Looper.getMainLooper())
    private val content = RectF()

    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var overlay: OverlayView
    private lateinit var sideA: LinearLayout
    private lateinit var sideB: LinearLayout
    private lateinit var torchBtn: IconButton
    private lateinit var adjustBtn: IconButton
    private lateinit var gearBtn: IconButton
    private lateinit var modePill: TextView
    private lateinit var resPill: TextView
    private lateinit var fpsPill: TextView
    private lateinit var filterPill: TextView
    private lateinit var recPill: TextView
    private lateinit var meter: AudioMeter
    private lateinit var bottomStack: LinearLayout
    private lateinit var dialPanel: LinearLayout
    private lateinit var dial: RulerDial
    private lateinit var dialLeft: TextView
    private lateinit var chipRow: LinearLayout
    private val chips = LinkedHashMap<Param, ParamChip>()
    private lateinit var lensBar: LensBar
    private lateinit var carousel: Carousel
    private lateinit var recordButton: RecordButton
    private lateinit var thumb: ImageView
    private lateinit var flipBtn: IconButton
    private lateinit var sheet: SettingsSheet
    private lateinit var gallery: GalleryPanel
    private lateinit var lutStore: LutStore
    private var currentLut: CubeLut? = null
    private var currentLook: CubeLut? = null
    private var currentFilm: FilmLook? = null
    private var filmNames: List<Pair<String, String>> = emptyList()
    private var barsPortrait: Boolean? = null
    private var askedMedia = false
    private lateinit var drBanner: LinearLayout
    private lateinit var drText: TextView
    private lateinit var drLeft: TextView
    private lateinit var drRight: TextView
    private lateinit var drPanel: FrameLayout
    private var drIntro = false
    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestureDetector: GestureDetector

    // ================================================================ ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        settings = CamSettings(getSharedPreferences("cam", MODE_PRIVATE))
        controls = baseControls()
        lutStore = LutStore(this)
        filmNames = FilmLook.names(this)
        if (filmNames.none { it.first == settings.filmId }) settings.filmId = filmNames.firstOrNull()?.first ?: "k250d"
        applyOrientation()
        createGestures()
        buildUi()
        setContentView(root)
        pushMonitor()
        refreshAll()
        loadThumb()
        loadSelectedLut()
        loadSelectedLook()
        loadFilm()

        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            when {
                drPanel.visibility == View.VISIBLE -> drPanel.visibility = View.GONE
                drBanner.visibility == View.VISIBLE -> cancelDr()
                gallery.isOpen -> gallery.back()
                sheet.isOpen -> sheet.back()
                trayOpen -> closeTray()
                else -> finish()
            }
        }

        if (!granted(Manifest.permission.CAMERA) || !granted(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        ui.post(ticker)
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        engine?.release()
        engine = null
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (gallery.isOpen || sheet.isOpen) return super.onKeyDown(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == KeyEvent.KEYCODE_CAMERA
        ) {
            if (event.repeatCount == 0) toggleRecord()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MEDIA) {
            gallery.reload()
            return
        }
        if (!granted(Manifest.permission.CAMERA)) {
            overlay.flash("Sem permissão de câmera")
            return
        }
        startEngineIfReady()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surface = holder.surface
        startEngineIfReady()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        engine?.release()
        engine = null
        surface = null
        setRecordingUi(false)
    }

    private fun startEngineIfReady() {
        val s = surface ?: return
        if (engine != null || !granted(Manifest.permission.CAMERA)) return
        val e = CaptureEngine(this, this)
        engine = e
        e.setLut(currentLut)
        e.setLook(currentLook)
        e.setFilm(currentFilm)
        pushMonitor()
        e.start(s, settings.front, settings.height, settings.openGate, settings.fps, ec())
    }

    // ================================================================ montagem da interface

    private fun text(s: String, sizeSp: Float, color: Int, tf: Typeface = Ui.COND, spacing: Float = 0f) =
        TextView(this).apply {
            text = s
            textSize = sizeSp
            setTextColor(color)
            typeface = tf
            letterSpacing = spacing
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }

    private fun rounded(radiusDp: Float, fill: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp)
        if (stroke != 0) setStroke(dpi(1), stroke)
    }

    private fun pill(s: String, action: () -> Unit) = text(s, 12f, Ui.CREAM, Ui.COND, 0.04f).apply {
        gravity = Gravity.CENTER
        background = rounded(14f, 0x59000000)
        setPadding(dpi(11), dpi(7), dpi(11), dpi(7))
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            action()
        }
    }

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }

        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(MATCH, MATCH))

        overlay = OverlayView(this)
        overlay.setOnTouchListener { _, ev ->
            scaleDetector.onTouchEvent(ev)
            gestureDetector.onTouchEvent(ev)
            true
        }
        root.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))

        // ---- lado A: lanterna, modo, resolução, fps, controles, ajustes
        sideA = LinearLayout(this).apply { gravity = Gravity.CENTER }
        torchBtn = IconButton(this, IconButton.BOLT).apply { setOnClickListener { toggleTorch() } }
        adjustBtn = IconButton(this, IconButton.SLIDERS).apply { setOnClickListener { if (trayOpen) closeTray() else openTray() } }
        gearBtn = IconButton(this, IconButton.GEAR).apply { setOnClickListener { openSettings() } }
        modePill = pill("FILME") { toggleMode() }
        resPill = pill("4K") { cycleResolution() }
        fpsPill = pill("24") { cycleFps() }
        filterPill = pill("85") { toggle85() }
        meter = AudioMeter(this).apply { visibility = View.GONE }
        root.addView(sideA, FrameLayout.LayoutParams(MATCH, WRAP))

        // ---- lado B: galeria, gravar, trocar câmera
        sideB = LinearLayout(this).apply { gravity = Gravity.CENTER }
        thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(10f, 0xFF1C1C1E.toInt(), 0x66FFFFFF)
            clipToOutline = true
            contentDescription = "Galeria"
            setOnClickListener { openGallery() }
        }
        recordButton = RecordButton(this).apply { setOnClickListener { toggleRecord() } }
        flipBtn = IconButton(this, IconButton.FLIP).apply {
            contentDescription = "Trocar câmera"
            setOnClickListener { flipCamera() }
        }
        root.addView(sideB, FrameLayout.LayoutParams(MATCH, WRAP))

        // ---- sobre o quadro, embaixo: controles manuais, lentes, seletor de looks
        bottomStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dpi(24), 0, dpi(6))
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0x8C000000.toInt(), 0x00000000))
        }
        dialPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(18f, 0xB3000000.toInt())
            visibility = View.GONE
        }
        dialLeft = text("AUTO", 12f, Ui.DIM, Ui.COND, 0.04f).apply { gravity = Gravity.CENTER }
        dial = RulerDial(this)
        dialPanel.addView(dialLeft, LinearLayout.LayoutParams(dpi(70), MATCH))
        dialPanel.addView(dial, LinearLayout.LayoutParams(0, dpi(80), 1f))
        dialPanel.addView(View(this), LinearLayout.LayoutParams(dpi(16), 1))
        bottomStack.addView(dialPanel, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            setMargins(dpi(14), 0, dpi(14), dpi(6))
        })
        chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        for (p in Param.entries) {
            val chip = ParamChip(this, p.title)
            chip.setOnClickListener { openDial(p) }
            chipRow.addView(chip, LinearLayout.LayoutParams(0, dpi(52), 1f))
            chips[p] = chip
        }
        bottomStack.addView(chipRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dpi(6), 0, dpi(6), dpi(4)) })
        lensBar = LensBar(this).apply { onSelect = { setZoom(it, true) } }
        bottomStack.addView(lensBar, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = dpi(8) })
        carousel = Carousel(this).apply { onSelect = { onCarousel(it) } }
        bottomStack.addView(carousel, LinearLayout.LayoutParams(MATCH, dpi(34)))
        root.addView(bottomStack, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        // ---- tempo de gravação, em cima do quadro
        recPill = text("00:00:00", 15f, Ui.CREAM, Ui.COND, 0.02f).apply {
            gravity = Gravity.CENTER
            background = rounded(8f, Ui.RED)
            setPadding(dpi(10), dpi(4), dpi(10), dpi(4))
            visibility = View.GONE
        }
        root.addView(recPill, FrameLayout.LayoutParams(WRAP, WRAP))

        // ---- teste de alcance dinâmico: aviso com progresso e tela de resultado
        drBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(16f, Ui.PANEL)
            setPadding(dpi(20), dpi(14), dpi(20), dpi(14))
            visibility = View.GONE
            isClickable = true
        }
        drBanner.addView(text("Alcance dinâmico", 13f, Ui.AMBER, Ui.COND))
        drText = text("", 14f, Ui.CREAM, Ui.COND_REG).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.2f)
        }
        drBanner.addView(drText, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(8) })
        val drRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        drLeft = pill("Cancelar") { cancelDr() }
        drRight = pill("Iniciar") {}.apply { setTextColor(Ui.AMBER) }
        drRow.addView(drLeft)
        drRow.addView(drRight, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dpi(10) })
        drBanner.addView(drRow, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(12) })
        root.addView(drBanner, FrameLayout.LayoutParams(WRAP, WRAP))

        drPanel = FrameLayout(this).apply {
            setBackgroundColor(0xF2000000.toInt())
            visibility = View.GONE
            isClickable = true
        }
        root.addView(drPanel, FrameLayout.LayoutParams(MATCH, MATCH))

        sheet = SettingsSheet(
            this,
            sections = { settingsModel() },
            isRecording = { recording },
            flash = { overlay.flash(it) },
            onClosed = { refreshAll() }
        )
        root.addView(sheet, FrameLayout.LayoutParams(MATCH, MATCH))

        gallery = GalleryPanel(this, settings, { overlay.flash(it) }) { loadThumb() }
        root.addView(gallery, FrameLayout.LayoutParams(MATCH, MATCH))
        gallery.migrateLegacy()

        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutChrome() }
    }

    /** Posiciona as barras em volta do quadro. */
    private fun layoutChrome() {
        val w = root.width
        val h = root.height
        if (w == 0 || h == 0) return
        val aspect = engine?.contentAspect() ?: (if (settings.vertical) 9f / 16f else 16f / 9f)
        var cw = w.toFloat()
        var ch = cw / aspect
        if (ch > h) {
            ch = h.toFloat()
            cw = ch * aspect
        }
        val portrait = h > w
        // no retrato o quadro sobe um pouco para sobrar espaço embaixo para o botão de gravar
        val t = if (portrait) minOf((h - ch) / 2f, dp(56f)) else (h - ch) / 2f
        val l = (w - cw) / 2f
        val key = "$w:$h:$aspect"
        if (key == chromeKey) return
        chromeKey = key
        content.set(l, t, l + cw, t + ch)
        overlay.content.set(content)
        overlay.invalidate()

        val li = l.roundToInt()
        val ti = t.roundToInt()
        val cwi = cw.roundToInt()
        val chi = ch.roundToInt()
        arrangeBars(portrait)
        if (portrait) {
            place(sideA, 0, 0, MATCH, maxOf(ti, dpi(56)), Gravity.TOP or Gravity.START)
            val below = h - (ti + chi)
            place(sideB, 0, 0, MATCH, maxOf(below, dpi(120)), Gravity.BOTTOM or Gravity.START)
            place(bottomStack, li, h - (ti + chi), cwi, WRAP, Gravity.BOTTOM or Gravity.START)
        } else {
            place(sideA, 0, 0, maxOf(li, dpi(76)), MATCH, Gravity.TOP or Gravity.START)
            place(sideB, 0, 0, maxOf(w - (li + cwi), dpi(100)), MATCH, Gravity.TOP or Gravity.END)
            place(bottomStack, li, h - (ti + chi), cwi, WRAP, Gravity.BOTTOM or Gravity.START)
        }
        place(recPill, li + cwi / 2 - dpi(56), ti + dpi(12), dpi(112), WRAP, Gravity.TOP or Gravity.START)
        place(drPanel, li, ti, cwi, chi, Gravity.TOP or Gravity.START)
        val bw = minOf(cwi - dpi(48), dpi(520))
        place(drBanner, li + (cwi - bw) / 2, ti + dpi(56), bw, WRAP, Gravity.TOP or Gravity.START)
    }

    private fun lpl(w: Int, h: Int, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0, weight: Float = 0f) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(l, t, r, b) }

    private fun detach(v: View) {
        (v.parent as? ViewGroup)?.removeView(v)
    }

    /** Monta as duas barras para retrato (faixas em cima e embaixo) ou paisagem (colunas). */
    private fun arrangeBars(portrait: Boolean) {
        if (barsPortrait == portrait) return
        barsPortrait = portrait
        for (v in listOf(torchBtn, adjustBtn, gearBtn, modePill, resPill, fpsPill, filterPill, meter, thumb, recordButton, flipBtn)) detach(v)
        sideA.removeAllViews()
        sideB.removeAllViews()
        val s = dpi(40)
        if (portrait) {
            sideA.orientation = LinearLayout.HORIZONTAL
            sideA.setPadding(dpi(14), dpi(6), dpi(14), dpi(6))
            sideA.addView(torchBtn, lpl(s, s))
            sideA.addView(View(this), lpl(0, 1, weight = 1f))
            sideA.addView(modePill, lpl(WRAP, WRAP))
            sideA.addView(resPill, lpl(WRAP, WRAP, l = dpi(6)))
            sideA.addView(fpsPill, lpl(WRAP, WRAP, l = dpi(6)))
            sideA.addView(filterPill, lpl(WRAP, WRAP, l = dpi(6)))
            sideA.addView(View(this), lpl(0, 1, weight = 1f))
            sideA.addView(adjustBtn, lpl(s, s, r = dpi(10)))
            sideA.addView(gearBtn, lpl(s, s))
            sideB.orientation = LinearLayout.HORIZONTAL
            sideB.setPadding(dpi(28), 0, dpi(28), 0)
            sideB.addView(thumb, lpl(dpi(48), dpi(48)))
            sideB.addView(View(this), lpl(0, 1, weight = 1f))
            sideB.addView(recordButton, lpl(dpi(76), dpi(76)))
            sideB.addView(View(this), lpl(0, 1, weight = 1f))
            sideB.addView(flipBtn, lpl(dpi(48), dpi(48)))
        } else {
            sideA.orientation = LinearLayout.VERTICAL
            sideA.setPadding(0, dpi(16), 0, dpi(16))
            sideA.addView(gearBtn, lpl(s, s))
            sideA.addView(adjustBtn, lpl(s, s, t = dpi(12)))
            sideA.addView(torchBtn, lpl(s, s, t = dpi(12)))
            sideA.addView(View(this), lpl(1, 0, weight = 1f))
            sideA.addView(modePill, lpl(WRAP, WRAP))
            sideA.addView(resPill, lpl(WRAP, WRAP, t = dpi(8)))
            sideA.addView(fpsPill, lpl(WRAP, WRAP, t = dpi(8)))
            sideA.addView(filterPill, lpl(WRAP, WRAP, t = dpi(8)))
            sideA.addView(View(this), lpl(1, 0, weight = 1f))
            sideA.addView(meter, lpl(WRAP, WRAP))
            sideB.orientation = LinearLayout.VERTICAL
            sideB.setPadding(0, dpi(24), 0, dpi(24))
            sideB.addView(flipBtn, lpl(dpi(48), dpi(48)))
            sideB.addView(View(this), lpl(1, 0, weight = 1f))
            sideB.addView(recordButton, lpl(dpi(76), dpi(76)))
            sideB.addView(View(this), lpl(1, 0, weight = 1f))
            sideB.addView(thumb, lpl(dpi(48), dpi(48)))
        }
    }

    private fun applyOrientation() {
        requestedOrientation = if (settings.vertical) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // A rotação da câmera chega pelo DisplayListener; refaz o layout depois que ela muda.
        for (delay in longArrayOf(250L, 700L)) {
            ui.postDelayed({
                chromeKey = ""
                layoutChrome()
            }, delay)
        }
        ui.postDelayed({ sheet.refresh() }, 300L)
    }

    private fun setVertical(v: Boolean) {
        if (recording) {
            overlay.flash("Pare a gravação para mudar a orientação")
            return
        }
        if (settings.vertical == v) return
        settings.vertical = v
        settings.save()
        closeTray()
        overlay.hideFocus()
        applyOrientation()
    }

    private fun place(v: View, x: Int, y: Int, width: Int, height: Int, gravity: Int) {
        val lp = (v.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(width, height)
        lp.width = width
        lp.height = height
        lp.gravity = gravity
        lp.leftMargin = if ((gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.END) 0 else x
        lp.rightMargin = 0
        if ((gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM) {
            lp.topMargin = 0
            lp.bottomMargin = y
        } else {
            lp.topMargin = y
            lp.bottomMargin = 0
        }
        v.layoutParams = lp
    }

    // ================================================================ modo, looks e formato

    private fun toggleMode() {
        if (recording) { overlay.flash("Pare a gravação para trocar o modo"); return }
        settings.filmMode = !settings.filmMode
        settings.save()
        pushMonitor()
        pushControls()
        refreshAll()
        overlay.flash(if (settings.filmMode) "Película · ${currentFilm?.title ?: ""}" else "Log · ${settings.profile.label}")
    }

    private fun carouselItems(): List<String> =
        if (settings.filmMode) filmNames.map { it.second } else Profile.entries.map { it.label }

    private fun carouselIndex(): Int =
        if (settings.filmMode) filmNames.indexOfFirst { it.first == settings.filmId }.coerceAtLeast(0)
        else settings.profile.ordinal

    private fun onCarousel(i: Int) {
        if (recording) {
            overlay.flash("Pare a gravação para trocar")
            carousel.select(carouselIndex(), true)
            return
        }
        if (settings.filmMode) {
            val id = filmNames.getOrNull(i)?.first ?: return
            settings.filmId = id
            settings.save()
            loadFilm()
        } else {
            settings.profile = Profile.entries[i]
            settings.save()
            pushMonitor()
            overlay.flash(settings.profile.gamut)
        }
        refreshPills()
    }

    private fun loadFilm() {
        val id = settings.filmId
        Thread {
            val look = try { FilmLook.load(this, id) } catch (t: Throwable) { null }
            runOnUiThread {
                if (settings.filmId != id) return@runOnUiThread
                if (look == null) {
                    overlay.flash("Não consegui abrir o look $id")
                    return@runOnUiThread
                }
                currentFilm = look
                engine?.setFilm(look)
                pushMonitor()
                pushControls()
                refreshPills()
                if (settings.filmMode) overlay.flash(look.title)
            }
        }.start()
    }

    private fun cycleResolution() {
        if (recording) { overlay.flash("Pare a gravação para mudar a resolução"); return }
        when {
            settings.openGate -> { settings.openGate = false; settings.height = 2160 }
            settings.height >= 2160 -> settings.height = 1080
            else -> { settings.openGate = true }
        }
        settings.save()
        reconfigure()
        refreshPills()
    }

    private fun cycleFps() {
        if (recording) { overlay.flash("Pare a gravação para mudar o fps"); return }
        val inf = info ?: return
        val list = inf.supportedFps(size)
        if (list.isEmpty()) return
        val i = list.indexOf(fps)
        changeFps(list[(i + 1) % list.size])
    }

    /** Filtro 85: converte luz do dia em 3200 K para os estoques de tungstênio. */
    private fun toggle85() {
        settings.filter85 = !settings.filter85
        settings.save()
        pushControls()
        refreshPills()
        overlay.flash(if (settings.filter85) "Filtro 85 · luz do dia" else "Sem filtro · 3200 K")
    }

    private fun toggleTorch() {
        if (info?.hasFlash != true) { overlay.flash("Sem lanterna nessa câmera"); return }
        controls = controls.copy(torch = !controls.torch)
        pushControls()
        torchBtn.on = controls.torch
    }

    // ================================================================ gestos no quadro

    private fun createGestures() {
        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinching = true
                zoomAnim?.cancel()
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                setZoom(controls.zoom * detector.scaleFactor, false)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                pinching = false
            }
        })
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (openParam != null) closeDial() else focusAt(e.x, e.y, false)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                resetFocus()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (!pinching) focusAt(e.x, e.y, true)
            }
        })
    }

    private fun focusAt(x: Float, y: Float, lock: Boolean) {
        if (!content.contains(x, y)) return
        val e = engine ?: return
        val nx = (x - content.left) / content.width()
        val ny = (y - content.top) / content.height()
        val rect = e.meteringRect(nx, ny) ?: return
        controls = controls.copy(focusMode = CamControls.FOCUS_POINT, aeLock = false)
        e.setRegion(rect, true, ec())
        overlay.showFocus(x, y, false)
        overlay.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        ui.removeCallbacks(lockRunnable)
        if (lock) ui.postDelayed(lockRunnable, 700)
        refreshChips()
    }

    private val lockRunnable = Runnable {
        controls = controls.copy(aeLock = true)
        engine?.updateControls(ec())
        overlay.setLocked(true)
        overlay.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        refreshChips()
    }

    private fun resetFocus() {
        ui.removeCallbacks(lockRunnable)
        controls = controls.copy(focusMode = CamControls.FOCUS_CONTINUOUS, aeLock = false)
        engine?.setRegion(null, false, ec())
        overlay.hideFocus()
        overlay.flash("Foco automático contínuo")
        refreshChips()
    }

    private fun setZoom(target: Float, animate: Boolean) {
        val inf = info ?: return
        val t = target.coerceIn(inf.zoomRange.lower, inf.zoomRange.upper)
        zoomAnim?.cancel()
        if (!animate) {
            controls = controls.copy(zoom = t)
            engine?.updateControls(ec())
            lensBar.zoom = t
            return
        }
        zoomAnim = ValueAnimator.ofFloat(controls.zoom, t).apply {
            duration = 280L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val z = it.animatedValue as Float
                controls = controls.copy(zoom = z)
                engine?.updateControls(ec())
                lensBar.zoom = z
            }
            start()
        }
    }

    // ================================================================ controles manuais

    private fun frameNs() = 1_000_000_000L / fps

    private fun shutterLabel(exp: Long): String {
        if (exp <= 0) return "—"
        return if (settings.shutterAngle) {
            val angle = exp.toDouble() * fps * 360.0 / 1e9
            if (abs(angle - angle.roundToInt()) < 0.05) "${angle.roundToInt()}°"
            else String.format(Locale.US, "%.1f°", angle)
        } else {
            val den = (1e9 / exp).roundToLong()
            if (den <= 1) String.format(Locale.US, "%.1fs", exp / 1e9) else "1/$den"
        }
    }

    private fun shutterValues(inf: CamInfo): List<Long> {
        val lo = inf.exposureRange.lower
        val hi = minOf(inf.exposureRange.upper, frameNs())
        val raw = if (settings.shutterAngle) {
            ANGLES.map { (it / 360.0 * 1e9 / fps).toLong() }
        } else {
            SPEEDS.filter { it >= fps }.map { 1_000_000_000L / it }.sortedDescending()
        }
        return raw.filter { it in lo..hi }
    }

    private fun isoValues(inf: CamInfo): List<Int> =
        ISO_LIST.filter { it in inf.isoRange.lower..inf.isoRange.upper }
            .ifEmpty { listOf(inf.isoRange.lower, inf.isoRange.upper) }

    private fun evLabel(steps: Int): String {
        val inf = info ?: return "±0"
        val v = steps * inf.evStep
        return if (abs(v) < 0.05f) "±0" else String.format(Locale.US, "%+.1f", v)
    }

    private fun focusLabel(d: Float): String = when {
        d <= 0.001f -> "∞"
        1f / d < 1f -> "${(100f / d).roundToInt()} cm"
        else -> String.format(Locale.US, "%.1f m", 1f / d)
    }

    private fun wbOptions(inf: CamInfo) = WB_OPTIONS.filter { it.mode == CameraMetadata.CONTROL_AWB_MODE_AUTO || inf.awbModes.contains(it.mode) }

    private fun nearestIndex(values: List<Long>, v: Long): Int =
        values.indices.minByOrNull { abs(values[it] - v) } ?: 0

    private fun openTray() {
        if (engine?.drActive == true) return
        trayOpen = true
        chipRow.visibility = View.VISIBLE
        carousel.visibility = View.GONE
        adjustBtn.on = true
        refreshChips()
    }

    private fun closeTray() {
        closeDial()
        trayOpen = false
        chipRow.visibility = View.GONE
        carousel.visibility = View.VISIBLE
        adjustBtn.on = false
    }

    private fun openDial(p: Param) {
        if (engine?.drActive == true) return
        if (openParam == p) {
            closeDial()
            return
        }
        val inf = info ?: return
        when (p) {
            Param.SHUTTER -> {
                if (!inf.manualSensor) { overlay.flash("Essa câmera não aceita obturador manual"); return }
                val values = shutterValues(inf)
                if (values.isEmpty()) return
                val cur = if (controls.aeAuto) lastExp else controls.exposureNs
                dial.setItems(values.map { shutterLabel(it) }, nearestIndex(values, cur))
                setDialLeft("AUTO", controls.aeAuto) { setAutoExposure() }
                dial.onChange = { i -> setManualExposure(exp = values[i]) }
                dial.onCommit = null
            }
            Param.ISO -> {
                if (!inf.manualSensor) { overlay.flash("Essa câmera não aceita ISO manual"); return }
                val values = isoValues(inf)
                val cur = if (controls.aeAuto) lastIso else controls.iso
                val idx = values.indices.minByOrNull { abs(values[it] - cur) } ?: 0
                dial.setItems(values.map { "$it" }, idx)
                setDialLeft("AUTO", controls.aeAuto) { setAutoExposure() }
                dial.onChange = { i -> setManualExposure(iso = values[i]) }
                dial.onCommit = null
            }
            Param.EV -> {
                if (inf.evRange.lower == inf.evRange.upper) { overlay.flash("Sem compensação de exposição"); return }
                val steps = (inf.evRange.lower..inf.evRange.upper).toList()
                dial.setItems(steps.map { evLabel(it) }, steps.indexOf(controls.evSteps).coerceAtLeast(0))
                setDialLeft("TRAVA", controls.aeLock) {
                    controls = controls.copy(aeLock = !controls.aeLock)
                    pushControls()
                    refreshDialLeft("TRAVA", controls.aeLock)
                }
                dial.onChange = { i ->
                    if (!controls.aeAuto) overlay.flash("Exposição voltou para automática")
                    controls = controls.copy(evSteps = steps[i], aeAuto = true)
                    pushControls()
                }
                dial.onCommit = null
            }
            Param.WB -> {
                val opts = wbOptions(inf)
                dial.setItems(opts.map { it.label }, opts.indexOfFirst { it.mode == controls.awbMode }.coerceAtLeast(0))
                setDialLeft("TRAVA", controls.awbLock) {
                    controls = controls.copy(awbLock = !controls.awbLock)
                    pushControls()
                    refreshDialLeft("TRAVA", controls.awbLock)
                }
                dial.onChange = { i ->
                    controls = controls.copy(awbMode = opts[i].mode)
                    pushControls()
                }
                dial.onCommit = null
            }
            Param.FOCUS -> {
                if (inf.minFocusDiopters <= 0f) { overlay.flash("Foco fixo nessa câmera"); return }
                val values = (0..FOCUS_STEPS).map { inf.minFocusDiopters * it / FOCUS_STEPS }
                val cur = if (controls.focusMode == CamControls.FOCUS_MANUAL) controls.focusDiopters else lastFocus
                val idx = values.indices.minByOrNull { abs(values[it] - cur) } ?: 0
                dial.setItems(values.map { focusLabel(it) }, idx)
                setDialLeft("AF", controls.focusMode == CamControls.FOCUS_CONTINUOUS) {
                    resetFocus()
                    refreshDialLeft("AF", true)
                }
                dial.onChange = { i ->
                    ui.removeCallbacks(assistOff)
                    setFocusAssist(true)
                    controls = controls.copy(focusMode = CamControls.FOCUS_MANUAL, focusDiopters = values[i])
                    pushControls()
                    refreshDialLeft("AF", false)
                }
                dial.onCommit = { ui.removeCallbacks(assistOff); ui.postDelayed(assistOff, 1400) }
            }
        }
        openParam = p
        dialPanel.visibility = View.VISIBLE
        lensBar.visibility = View.GONE
        refreshChips()
    }

    private fun setDialLeft(label: String, on: Boolean, action: () -> Unit) {
        refreshDialLeft(label, on)
        dialLeft.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            action()
        }
    }

    private fun refreshDialLeft(label: String, on: Boolean) {
        dialLeft.text = label
        dialLeft.setTextColor(if (on) Ui.AMBER else Ui.DIM)
    }

    private fun closeDial() {
        if (openParam == Param.FOCUS) {
            ui.removeCallbacks(assistOff)
            setFocusAssist(false)
        }
        openParam = null
        dialPanel.visibility = View.GONE
        lensBar.visibility = View.VISIBLE
        refreshChips()
    }

    private val assistOff = Runnable { setFocusAssist(false) }

    private fun setFocusAssist(on: Boolean) {
        if (focusAssist == on) return
        focusAssist = on
        pushMonitor()
    }

    private fun setAutoExposure() {
        controls = controls.copy(aeAuto = true, aeLock = false)
        pushControls()
        refreshDialLeft("AUTO", true)
    }

    private fun setManualExposure(iso: Int? = null, exp: Long? = null) {
        val baseIso = if (controls.aeAuto) (if (lastIso > 0) lastIso else 200) else controls.iso
        val baseExp = if (controls.aeAuto) {
            if (lastExp > 0) minOf(lastExp, frameNs()) else frameNs() / 2
        } else controls.exposureNs
        controls = controls.copy(aeAuto = false, aeLock = false, iso = iso ?: baseIso, exposureNs = exp ?: baseExp)
        pushControls()
        refreshDialLeft("AUTO", false)
    }

    private fun changeFps(f: Int) {
        if (recording) return
        if (!controls.aeAuto && settings.shutterAngle) {
            val angle = controls.exposureNs.toDouble() * fps * 360.0 / 1e9
            controls = controls.copy(exposureNs = (angle / 360.0 * 1e9 / f).toLong())
        }
        settings.fps = f
        settings.save()
        reconfigure()
    }

    // ================================================================ ações

    private fun baseControls() = CamControls(
        stabilization = settings.stabilization,
        sharpening = settings.sharpening,
        noiseReduction = settings.noiseReduction,
        antibanding = settings.antibanding
    )

    /** Balanço de branco que vai para a câmera: no modo película fica fixo na luz do negativo. */
    private fun filmWbMode(): Int? {
        val f = currentFilm ?: return null
        if (!settings.filmMode || !settings.filmWb || controls.awbMode != CameraMetadata.CONTROL_AWB_MODE_AUTO) return null
        if (f.balance == "A") return null
        val want = if (f.balance == "T" && !settings.filter85) CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
        else CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
        val inf = info
        if (inf != null && !inf.awbModes.contains(want)) return null
        return want
    }

    private fun ec(): CamControls {
        val m = filmWbMode() ?: return controls
        return controls.copy(awbMode = m)
    }

    private fun reconfigure() {
        engine?.reconfigure(settings.front, settings.height, settings.openGate, settings.fps, ec())
    }

    private fun pushControls() {
        engine?.updateControls(ec())
        refreshChips()
    }

    private fun pushMonitor() {
        val zebra = if (settings.zebra) (settings.zebraLevel / 100f).coerceAtMost(0.985f) else -1f
        engine?.monitor = MonitorOpts(
            lut = settings.lut,
            zebra = zebra,
            peaking = settings.peaking || focusAssist,
            falseColor = settings.falseColor,
            magnify = if (focusAssist) 3f else 1f,
            arriLook = settings.look == 0
        )
        engine?.profile = settings.profile
        engine?.filmMode = settings.filmMode
        engine?.filmOpts = FilmOpts(settings.filmGrain, settings.filmHalation, settings.filmWeave, settings.filmMatte, settings.filmBloom)
        overlay.grid = settings.grid
        overlay.symmetry = settings.symmetry
        // no modo película com tarjas a proporção já está na imagem
        val burnedMatte = settings.filmMode && settings.filmMatte && (currentFilm?.aspect ?: 0f) > 0f && !settings.vertical
        val fl = if (burnedMatte) FRAME_LINES[0] else FRAME_LINES.getOrElse(settings.frameLine) { FRAME_LINES[0] }
        overlay.frameLabel = fl.second
        overlay.frameAspect = fl.first
        overlay.assist = focusAssist
    }

    private fun flipCamera() {
        if (recording) { overlay.flash("Pare a gravação para trocar de câmera"); return }
        val target = !settings.front
        if (cameras.none { it.front == target }) { overlay.flash("Só há uma câmera"); return }
        settings.front = target
        settings.save()
        controls = baseControls()
        lastIso = 0
        lastExp = 0L
        torchBtn.on = false
        closeDial()
        overlay.hideFocus()
        flipBtn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        flipBtn.animate().rotationBy(180f).setDuration(250L).start()
        reconfigure()
    }

    private fun clipName() = String.format(Locale.US, "A001C%03d", settings.clip)

    private fun toggleRecord() {
        val e = engine ?: return
        if (e.drActive || drIntro) {
            overlay.flash("Termine o teste de alcance dinâmico primeiro")
            return
        }
        recordButton.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (recording) {
            e.stopRecording()
            return
        }
        val stamp = SimpleDateFormat("yyMMdd_HHmmss", Locale.US).format(Date())
        val name = clipName() + "_" + stamp
        e.startRecording(
            RecordConfig(
                name, settings.profile, settings.bitrateMbps * 1_000_000,
                settings.audio && granted(Manifest.permission.RECORD_AUDIO),
                settings.recordFolder,
                settings.lutBurn,
                film = settings.filmMode && currentFilm != null
            )
        )
    }

    private fun setRecordingUi(on: Boolean) {
        recording = on
        recordButton.recording = on
        overlay.recording = on
        recPill.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) recPill.text = "00:00:00"
        meter.visibility = if (on && barsPortrait == false) View.VISIBLE else View.GONE
        for (v in listOf<View>(flipBtn, modePill, resPill, fpsPill, thumb)) v.alpha = if (on) 0.3f else 1f
        carousel.isEnabled = !on
        carousel.alpha = if (on) 0.4f else 1f
    }

    private fun loadThumb() {
        val s = settings.lastClip ?: return
        val uri = Uri.parse(s)
        Thread {
            val bmp = try { contentResolver.loadThumbnail(uri, Size(192, 192), null) } catch (_: Throwable) { null }
            runOnUiThread { if (bmp != null) thumb.setImageBitmap(bmp) else thumb.setImageDrawable(null) }
        }.start()
    }

    // ================================================================ galeria e LUTs

    private fun openGallery() {
        if (recording) return
        closeTray()
        sheet.close()
        if (!askedMedia && !granted(Manifest.permission.READ_MEDIA_VIDEO)) {
            askedMedia = true
            requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_VIDEO), REQ_MEDIA)
        }
        gallery.open()
    }

    private fun importLut() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            startActivityForResult(i, REQ_LUT)
        } catch (_: Throwable) {
            overlay.flash("Não achei um seletor de arquivos")
        }
    }

    private fun loadSelectedLut() = loadSlot(settings.lutName, look = false)

    private fun loadSelectedLook() = loadSlot(settings.lookName, look = true)

    private fun applySlot(look: Boolean, lut: CubeLut?) {
        if (look) {
            currentLook = lut
            engine?.setLook(lut)
        } else {
            currentLut = lut
            engine?.setLut(lut)
        }
    }

    private fun loadSlot(name: String?, look: Boolean) {
        if (name == null) {
            applySlot(look, null)
            return
        }
        Thread {
            val lut = try { lutStore.load(name) } catch (_: Throwable) { null }
            runOnUiThread {
                if (lut == null) {
                    if (look) settings.lookName = null else settings.lutName = null
                    settings.save()
                    overlay.flash("LUT não encontrada")
                }
                applySlot(look, lut)
            }
        }.start()
    }

    private fun selectLut(name: String?, look: Boolean = false) {
        if (recording && settings.lutBurn) {
            overlay.flash("Pare a gravação para trocar a LUT")
            return
        }
        if (look) settings.lookName = name else settings.lutName = name
        settings.save()
        if (!look && name != null && settings.profile.sdr) {
            overlay.flash("Atenção: ${settings.profile.label} já sai pronto; a LUT vai renderizar de novo")
        }
        if (!settings.lut) {
            settings.lut = true
            pushMonitor()
        }
        if (look) loadSelectedLook() else loadSelectedLut()
        sheet.refresh()
    }

    /** Depois de importar: a LUT vira transformação de exibição ou look criativo? */
    private fun askLutRole(name: String) {
        val guessLook = Regex("(?i)log-?to-?log|logc4-to-logc4|logc3-to-logc3|log2log").containsMatchIn(name)
        val opts = arrayOf("LUT de exibição (log → Rec.709)", "Look criativo (log → log)")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Usar \"$name\" como")
            .setSingleChoiceItems(opts, if (guessLook) 1 else 0, null)
            .setPositiveButton("Usar") { d, _ ->
                val pos = (d as AlertDialog).listView.checkedItemPosition
                selectLut(name, look = pos == 1)
            }
            .setNegativeButton("Só importar") { _, _ -> sheet.refresh() }
            .show()
    }

    @Deprecated("Activity.onActivityResult")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_LUT) {
            val uri = data?.data
            if (resultCode != RESULT_OK || uri == null) return
            Thread {
                try {
                    val name = lutStore.import(uri)
                    runOnUiThread {
                        overlay.flash("LUT importada · $name")
                        askLutRole(name)
                    }
                } catch (t: Throwable) {
                    runOnUiThread { Toast.makeText(this, "LUT inválida: ${t.message}", Toast.LENGTH_LONG).show() }
                }
            }.start()
            return
        }
        gallery.onActivityResult(requestCode, resultCode)
    }

    private fun confirmDeleteLut(name: String) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Remover a LUT \"$name\"?")
            .setPositiveButton("Remover") { _, _ ->
                lutStore.delete(name)
                if (settings.lutName == name) selectLut(null, look = false)
                if (settings.lookName == name) selectLut(null, look = true)
                sheet.refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ================================================================ ajustes

    private fun openSettings() {
        closeTray()
        sheet.open()
    }

    /** Escolha que salva, aplica e atualiza a tela. */
    private fun pick(
        label: String,
        help: String,
        options: () -> List<String>,
        selected: () -> Int,
        standby: Boolean = false,
        enabled: () -> Boolean = { true },
        onSelect: (Int) -> Unit
    ) = MChoice(label, help, options, selected, standby, enabled) { i ->
        onSelect(i)
        settings.save()
        pushMonitor()
        refreshAll()
    }

    private fun toggle(label: String, help: String, get: () -> Boolean, standby: Boolean = false,
                       enabled: () -> Boolean = { true }, set: (Boolean) -> Unit) =
        MToggle(label, help, get, standby, enabled) { v ->
            set(v)
            settings.save()
            pushMonitor()
            refreshAll()
        }

    private fun freeMinutes(): Long {
        val free = try { StatFs(Environment.getExternalStorageDirectory().path).availableBytes } catch (_: Throwable) { 0L }
        return free * 8L / (settings.bitrateMbps * 1_000_000L + 192_000L) / 60L
    }

    private fun settingsModel(): List<MSection> {
        val inf = info
        val names = lutStore.list()
        val film = currentFilm
        return listOf(
            MSection("Gravação") {
                listOf(
                    pick(
                        "Resolução", "4K e HD recortam o sensor em 16:9. Open gate grava o sensor inteiro em 4:3.",
                        { listOf("4K", "HD 1080p", "Open gate 4:3") },
                        { if (settings.openGate) 2 else if (settings.height >= 2160) 0 else 1 },
                        standby = true
                    ) { i ->
                        settings.openGate = i == 2
                        if (i < 2) settings.height = if (i == 0) 2160 else 1080
                        reconfigure()
                    },
                    pick(
                        "Quadros por segundo", "24 é o padrão de cinema.",
                        { inf?.supportedFps(size)?.map { "$it" } ?: listOf("$fps") },
                        { inf?.supportedFps(size)?.indexOf(fps)?.coerceAtLeast(0) ?: 0 },
                        standby = true
                    ) { i -> inf?.supportedFps(size)?.getOrNull(i)?.let { if (it != fps) changeFps(it) } },
                    pick(
                        "Orientação", "No vertical o arquivo sai em pé (9:16).",
                        { listOf("Horizontal", "Vertical") }, { if (settings.vertical) 1 else 0 },
                        standby = true
                    ) { i -> setVertical(i == 1) },
                    pick(
                        "Taxa de dados", "Mais alto guarda mais detalhe e ocupa mais espaço.",
                        { BITRATES.map { "$it Mb/s" } }, { BITRATES.indexOf(settings.bitrateMbps).coerceAtLeast(0) },
                        standby = true
                    ) { i -> settings.bitrateMbps = BITRATES[i] },
                    toggle("Som", "Microfone do celular, AAC 48 kHz.", { settings.audio }, standby = true) { settings.audio = it },
                    MInfo("Espaço livre", "") {
                        val m = freeMinutes()
                        if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
                    }
                )
            },
            MSection(
                "Película",
                if (film != null) film.detail else ""
            ) {
                if (!settings.filmMode) emptyList() else listOf(
                    toggle("Luz do filme", "A câmera fica fixa na luz do negativo (5500 K nos D, 3200 K nos T), como no filme. " +
                        "Luz de tungstênio fica laranja no 250D; luz do dia fica azul nos T sem o filtro 85.", { settings.filmWb }) {
                        settings.filmWb = it
                        pushControls()
                    },
                    toggle("Filtro 85", "Para estoques de tungstênio de dia (também no botão 85 em cima).", { settings.filter85 },
                        enabled = { settings.filmWb && currentFilm?.balance == "T" }) {
                        settings.filter85 = it
                        pushControls()
                    },
                    toggle("Grão", "Grão de cada camada do negativo, pelas fichas da Kodak, no tamanho do quadro e da resolução.", { settings.filmGrain }) { settings.filmGrain = it },
                    toggle("Halation", "Brilho avermelhado em volta de luzes fortes (luz que volta da base do filme).", { settings.filmHalation }) { settings.filmHalation = it },
                    toggle("Bloom", "Brilho largo da lente em volta das altas luzes.", { settings.filmBloom }) { settings.filmBloom = it },
                    toggle("Tremor do projetor", "A imagem treme de leve, como numa cópia projetada.", { settings.filmWeave }) { settings.filmWeave = it },
                    toggle("Tarjas da proporção", "Grava as tarjas pretas da proporção do filme (1.37, 1.43, 1.85, 2.39).", { settings.filmMatte }) { settings.filmMatte = it }
                )
            },
            MSection("Log", if (settings.filmMode) "" else "No editor, use ${settings.profile.gamut} na entrada do clipe.") {
                if (settings.filmMode) emptyList() else listOf(
                    pick(
                        "Monitor", "Como a tela mostra o log. O arquivo continua em log.",
                        { listOf("Emulação ARRI", "Rec.709 simples", "Log cru") },
                        { if (!settings.lut) 2 else settings.look.coerceIn(0, 1) }
                    ) { i ->
                        settings.lut = i != 2
                        if (i != 2) settings.look = i
                    },
                    MChoice(
                        "LUT de exibição", "LUT log → Rec.709 no lugar da renderização interna.",
                        { listOf("Nenhuma") + names }, { (names.indexOf(settings.lutName) + 1).coerceAtLeast(0) }
                    ) { i -> selectLut(if (i == 0) null else names[i - 1], look = false) },
                    MChoice(
                        "Look criativo", "LUT log → log antes da exibição.",
                        { listOf("Nenhum") + names }, { (names.indexOf(settings.lookName) + 1).coerceAtLeast(0) }
                    ) { i -> selectLut(if (i == 0) null else names[i - 1], look = true) },
                    toggle("Gravar a LUT no arquivo", "O clipe sai em Rec.709 com a LUT aplicada.", { settings.lutBurn }, standby = true) { settings.lutBurn = it },
                    MAction("Importar LUT (.cube)", "") { importLut() },
                    MPage("LUTs importadas", "Toque numa LUT para remover.", { if (names.isEmpty()) "Nenhuma" else "${names.size}" }) {
                        val l = lutStore.list()
                        if (l.isEmpty()) listOf(MInfo("Nenhuma LUT", "") { "" })
                        else l.map { n -> MAction(n, "", danger = true) { confirmDeleteLut(n) } }
                    }
                )
            },
            MSection("Imagem") {
                listOf(
                    pick("Obturador em", "180° equivale a 1/48 s em 24 fps.", { listOf("Ângulo", "Velocidade") },
                        { if (settings.shutterAngle) 0 else 1 }) { i -> settings.shutterAngle = i == 0 },
                    toggle("Estabilização", "", { settings.stabilization }) {
                        settings.stabilization = it
                        controls = controls.copy(stabilization = it)
                        pushControls()
                    },
                    toggle("Nitidez do celular", "Desligada fica mais perto do filme.", { settings.sharpening }) {
                        settings.sharpening = it
                        controls = controls.copy(sharpening = it)
                        pushControls()
                    },
                    pick("Redução de ruído", "", { listOf("Desligada", "Baixa", "Alta") }, { settings.noiseReduction }) { i ->
                        settings.noiseReduction = i
                        controls = controls.copy(noiseReduction = i)
                        pushControls()
                    },
                    pick("Antiflicker", "No Brasil a rede é de 60 Hz.", { listOf("Desligado", "50 Hz", "60 Hz", "Auto") },
                        { settings.antibanding }) { i ->
                        settings.antibanding = i
                        controls = controls.copy(antibanding = i)
                        pushControls()
                    }
                )
            },
            MSection("Monitor") {
                listOf(
                    pick("Zebra", "Listras onde a imagem passa do nível.", { listOf("Desligada") + ZEBRA_LEVELS.map { "$it%" } },
                        { if (!settings.zebra) 0 else ZEBRA_LEVELS.indexOf(settings.zebraLevel).coerceAtLeast(0) + 1 }) { i ->
                        settings.zebra = i > 0
                        if (i > 0) settings.zebraLevel = ZEBRA_LEVELS[i - 1]
                    },
                    toggle("Focus peaking", "Contorno vermelho nas bordas em foco.", { settings.peaking }) { settings.peaking = it },
                    toggle("False color", "Verde no cinza 18%, rosa na pele, vermelho no clip.", { settings.falseColor }) { settings.falseColor = it },
                    toggle("Grade", "Linhas dos terços.", { settings.grid }) { settings.grid = it },
                    toggle("Simetria", "Eixos e diagonais até o centro.", { settings.symmetry }) { settings.symmetry = it },
                    pick("Linhas de enquadramento", "Máscara para enquadrar em outra proporção.",
                        { FRAME_LINES.map { it.second } }, { settings.frameLine }) { i -> settings.frameLine = i }
                )
            },
            MSection("Ferramentas") {
                listOf(
                    MAction("Galeria", "") { sheet.close(); openGallery() },
                    MAction("Medir alcance dinâmico", "Com uma folha branca. Leva uns 20 s.") {
                        sheet.close()
                        openDrIntro()
                    },
                    MAction("Zerar contador de clipes", "Próximo: ${clipName()}") {
                        settings.clip = 1
                        settings.save()
                        overlay.flash("Contador zerado · ${clipName()}")
                        sheet.refresh()
                    }
                )
            },
            MSection(
                "Sobre",
                "Arri Cam é um app pessoal, sem ligação com a ARRI ou a Kodak. Dados de filme do spektrafilm " +
                    "(Andrea Volpato, CC BY-SA 4.0), tirados das fichas técnicas da Kodak."
            ) {
                listOf(
                    MInfo("Sinal do sensor", "") {
                        if (inf == null) "—" else (if (inf.hlg10) "HLG10" else "SDR 8 bits") + " · ${size.width}×${size.height}"
                    },
                    MInfo("Arquivo", "") { "${recordSize.width}×${recordSize.height} · HEVC 10 bits" },
                    MInfo("Lentes", "") { inf?.lensStops?.joinToString("  ") { fmtStop(it) + "×" } ?: "—" },
                    MInfo("Versão", "") {
                        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "—" } catch (_: Throwable) { "—" }
                    }
                )
            }
        )
    }

    // ================================================================ atualização da tela

    private fun refreshAll() {
        refreshPills()
        refreshChips()
        val items = carouselItems()
        if (carousel.items != items) carousel.items = items
        carousel.select(carouselIndex(), false)
        torchBtn.on = controls.torch
        torchBtn.alpha = if (info?.hasFlash == false) 0.35f else 1f
    }

    private fun refreshPills() {
        modePill.text = if (settings.filmMode) "FILME" else "LOG"
        modePill.setTextColor(if (settings.filmMode) Ui.AMBER else Ui.CREAM)
        resPill.text = if (settings.openGate) "OPEN GATE" else if (settings.height >= 2160) "4K" else "HD"
        fpsPill.text = "$fps"
        val t = settings.filmMode && settings.filmWb && currentFilm?.balance == "T"
        filterPill.visibility = if (t) View.VISIBLE else View.GONE
        filterPill.setTextColor(if (settings.filter85) Ui.AMBER else Ui.CREAM)
        filterPill.background = rounded(14f, 0x59000000, if (settings.filter85) Ui.AMBER else 0)
    }

    private fun refreshChips() {
        val inf = info
        val exp = if (controls.aeAuto) lastExp else controls.exposureNs
        chips[Param.SHUTTER]?.apply {
            value = shutterLabel(exp)
            badge = if (controls.aeAuto) "A" else null
            auto = controls.aeAuto
            disabled = inf != null && !inf.manualSensor && !controls.aeAuto
        }
        val iso = if (controls.aeAuto) lastIso else controls.iso
        chips[Param.ISO]?.apply {
            value = if (iso > 0) "$iso" else "—"
            badge = if (controls.aeAuto) "A" else null
            auto = controls.aeAuto
        }
        chips[Param.EV]?.apply {
            value = if (controls.aeAuto) evLabel(controls.evSteps) else "—"
            badge = if (controls.aeLock) "TRAVA" else null
            disabled = !controls.aeAuto
        }
        chips[Param.WB]?.apply {
            val fm = filmWbMode()
            if (fm != null) {
                value = WB_OPTIONS.firstOrNull { it.mode == fm }?.label ?: "AUTO"
                badge = "FILME"
                auto = false
            } else {
                value = WB_OPTIONS.firstOrNull { it.mode == controls.awbMode }?.label ?: "AUTO"
                badge = if (controls.awbLock) "TRAVA" else null
                auto = controls.awbMode == CameraMetadata.CONTROL_AWB_MODE_AUTO
            }
        }
        chips[Param.FOCUS]?.apply {
            if (inf != null && inf.minFocusDiopters <= 0f) {
                value = "FIXO"; badge = null; disabled = true
            } else {
                disabled = false
                when (controls.focusMode) {
                    CamControls.FOCUS_MANUAL -> { value = focusLabel(controls.focusDiopters); badge = "MF"; auto = false }
                    CamControls.FOCUS_POINT -> { value = "PONTO"; badge = null; auto = true }
                    else -> { value = "AUTO"; badge = null; auto = true }
                }
            }
        }
        for ((p, c) in chips) c.active = p == openParam
    }

    private fun formatTime(ns: Long): String {
        val total = ns / 1_000_000_000L
        return String.format(Locale.US, "%02d:%02d:%02d", total / 3600, (total / 60) % 60, total % 60)
    }

    private val ticker = object : Runnable {
        override fun run() {
            val e = engine
            if (e != null && recording) {
                recPill.text = formatTime(e.elapsedNs)
                val lv = e.audioLevels()
                meter.set(lv[0], lv[1])
            } else {
                meter.set(0f, 0f)
            }
            ui.postDelayed(this, 100)
        }
    }

    // ================================================================ CaptureEngine.Listener

    override fun onCameraReady(info: CamInfo, size: Size, recordSize: Size, openGate: Boolean, fps: Int, cameras: List<CamInfo>) {
        this.info = info
        this.cameras = cameras
        this.size = size
        this.recordSize = recordSize
        this.ogActive = openGate
        this.fps = fps
        if (settings.openGate && !openGate) {
            settings.openGate = false
            settings.save()
            overlay.flash("Open gate indisponível nessa câmera")
        } else if (openGate) {
            overlay.flash("Open gate 4:3 · ${recordSize.width}×${recordSize.height}")
        }
        if (settings.fps != fps) {
            settings.fps = fps
            settings.save()
        }
        if (!info.manualSensor && !controls.aeAuto) controls = controls.copy(aeAuto = true)
        val z = controls.zoom.coerceIn(info.zoomRange.lower, info.zoomRange.upper)
        if (z != controls.zoom) controls = controls.copy(zoom = z)
        engine?.updateControls(ec())
        lensBar.stops = info.lensStops
        lensBar.zoom = controls.zoom
        lensBar.visibility = if (openParam == null) View.VISIBLE else View.GONE
        flipBtn.visibility = if (cameras.any { it.front } && cameras.any { !it.front }) View.VISIBLE else View.INVISIBLE
        chromeKey = ""
        layoutChrome()
        refreshAll()
    }

    override fun onConfigFailed(message: String) {
        when {
            settings.openGate -> {
                settings.openGate = false
                overlay.flash("A câmera recusou o open gate · voltando para 16:9")
            }
            settings.fps > 30 -> {
                settings.fps = 30
                overlay.flash("${fps} fps recusado nessa resolução · voltando para 30")
            }
            settings.height > 1080 -> {
                settings.height = 1080
                overlay.flash("4K recusado · usando 1080p")
            }
            else -> {
                onError(message)
                return
            }
        }
        settings.save()
        reconfigure()
    }

    override fun onStats(iso: Int, exposureNs: Long, focusDiopters: Float, afState: Int) {
        lastIso = iso
        lastExp = exposureNs
        lastFocus = focusDiopters
        if (trayOpen) refreshChips()
    }

    override fun onError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        setRecordingUi(false)
    }

    override fun onRecording(recording: Boolean) {
        setRecordingUi(recording)
        if (recording) sheet.close()
    }

    // ================================================================ teste de alcance dinâmico

    private fun openDrIntro() {
        if (recording) {
            overlay.flash("Pare a gravação primeiro")
            return
        }
        sheet.close()
        closeTray()
        drIntro = true
        drText.text = "Aponte para uma folha branca lisa, em luz de ambiente interno (sem sol direto), " +
            "cobrindo o quadrado do meio. Celular apoiado e parado. No fim o app pede para tampar a lente com o dedo."
        drLeft.text = "Cancelar"
        drRight.text = "Iniciar"
        drRight.visibility = View.VISIBLE
        drRight.setOnClickListener { startDr() }
        drBanner.visibility = View.VISIBLE
        showMeasureBox(true)
    }

    private fun showMeasureBox(on: Boolean) {
        if (!on) {
            overlay.measureW = 0f
            overlay.measureH = 0f
            return
        }
        val n = DrTest.PATCH.toFloat()
        val portrait = (engine?.contentAspect() ?: 1.7f) < 1f
        overlay.measureW = n / (if (portrait) size.height else size.width)
        overlay.measureH = n / (if (portrait) size.width else size.height)
    }

    private fun startDr() {
        val e = engine ?: return
        drIntro = false
        drRight.visibility = View.GONE
        drText.text = "Preparando…"
        e.startDrTest(ec())
    }

    private fun cancelDr() {
        drIntro = false
        engine?.cancelDrTest()
        drBanner.visibility = View.GONE
        showMeasureBox(false)
    }

    override fun onDrProgress(text: String?, step: Int, total: Int, dark: Boolean) {
        if (text == null) {
            if (!drIntro) {
                drBanner.visibility = View.GONE
                showMeasureBox(false)
            }
            return
        }
        drBanner.visibility = View.VISIBLE
        drText.text = text
        drLeft.text = "Cancelar"
        if (dark) {
            showMeasureBox(false)
            drRight.text = "Pular"
            drRight.visibility = View.VISIBLE
            drRight.setOnClickListener { engine?.skipDrDark() }
            if (text.startsWith("AGORA")) drBanner.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } else {
            drRight.visibility = View.GONE
        }
    }

    override fun onDrResult(result: DrResult) {
        drIntro = false
        drBanner.visibility = View.GONE
        showMeasureBox(false)
        engine?.updateControls(ec())
        showDrResult(result)
    }

    private fun showDrResult(r: DrResult) {
        val br = Locale.forLanguageTag("pt-BR")
        drPanel.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(24), dpi(14), dpi(24), dpi(18))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(text("Alcance dinâmico", 17f, Ui.CREAM, Ui.BOLD))
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(IconButton(this, IconButton.CLOSE).apply { setOnClickListener { drPanel.visibility = View.GONE } },
            LinearLayout.LayoutParams(dpi(36), dpi(36)))
        col.addView(header)

        if (r.valid) {
            val big = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
            }
            big.addView(text(String.format(br, "%.1f", r.drSnr1), 40f, Ui.AMBER, Ui.BOLD))
            big.addView(text(" stops (SNR 1)", 13f, Ui.DIM, Ui.COND_REG), LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = dpi(8) })
            big.addView(View(this), LinearLayout.LayoutParams(dpi(24), 1))
            big.addView(text(String.format(br, "%.1f", r.drSnr2), 26f, Ui.CREAM, Ui.BOLD))
            big.addView(text(" stops limpos (SNR 2)", 13f, Ui.DIM, Ui.COND_REG), LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = dpi(5) })
            col.addView(big, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(6) })
        } else {
            col.addView(text("Teste inválido: ${r.message}", 14f, Ui.RED, Ui.COND_REG),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(10) })
        }

        val graph = DrGraph(this).apply { result = r }
        col.addView(graph, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dpi(10) })

        val notes = buildString {
            append("Linha branca: sinal. Linha amarela: ruído. Eixo X: stops abaixo do clip.\n")
            if (r.valid) {
                val clip = r.clipExposureNs
                val clipTxt = if (clip >= 1e9 / 1.5) String.format(br, "%.2f s", clip / 1e9) else "1/${(1e9 / clip).toLong()}"
                append("Clip em $clipTxt com ISO ${r.iso}, entrada ${if (r.hlg) "HLG10" else "SDR"}.")
                if (!r.slope.isNaN()) append(String.format(br, " Resposta do ISP: inclinação %.2f (1 = linear).", r.slope))
                if (r.extrapolated1 || r.extrapolated2) append(" O ruído não chegou ao limite dentro da varredura: parte do valor é extrapolada.")
                if (r.darkSigma.isNaN()) append(" Sem medição com a lente tampada.")
                append(" O ISP do Pixel corta o ruído no preto e aplica redução de ruído, então a margem de erro é de uns ±0,5 stop.")
            }
        }
        col.addView(text(notes, 12f, Ui.DIM, Ui.COND_REG).apply { setLineSpacing(0f, 1.2f) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(8) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(pill("Copiar dados") {
            val cm = getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("Arri Cam DR", r.report()))
            overlay.flash("Dados copiados")
        })
        row.addView(pill("Refazer") {
            drPanel.visibility = View.GONE
            openDrIntro()
        }.apply { setTextColor(Ui.AMBER) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dpi(10) })
        col.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(10) })

        drPanel.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        drPanel.visibility = View.VISIBLE
    }

    override fun onSaved(uri: Uri?, name: String) {
        if (uri == null) {
            overlay.flash("Nada gravado")
            return
        }
        settings.lastClip = uri.toString()
        settings.clip += 1
        settings.save()
        loadThumb()
        if (gallery.isOpen) gallery.reload()
        overlay.flash("Salvo · $name")
    }
}

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
