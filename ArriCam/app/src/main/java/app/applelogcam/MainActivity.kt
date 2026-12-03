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
import android.os.BatteryManager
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
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
        FPS("FPS"), SHUTTER("SHUTTER"), ISO("EI"), EV("EV"), WB("WB"), FOCUS("FOCUS")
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
            0f to "OFF", 2.39f to "2.39:1", 1.85f to "1.85:1", 4f / 3f to "4:3", 1f to "1:1", 9f / 16f to "9:16",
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
    private var focusAssist = false
    private var zoomAnim: ValueAnimator? = null
    private var pinching = false
    private var chromeKey = ""

    private val ui = Handler(Looper.getMainLooper())
    private val content = RectF()

    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var overlay: OverlayView
    private lateinit var topBar: LinearLayout
    private lateinit var recDot: TextView
    private lateinit var recLabel: TextView
    private lateinit var timecode: TextView
    private lateinit var clipLabel: TextView
    private lateinit var statusLine1: TextView
    private lateinit var statusLine2: TextView
    private lateinit var bottomStack: LinearLayout
    private lateinit var dialPanel: LinearLayout
    private lateinit var dial: RulerDial
    private lateinit var dialLeft: TextView
    private lateinit var lensBar: LensBar
    private val chips = LinkedHashMap<Param, ParamChip>()
    private lateinit var leftBar: LinearLayout
    private lateinit var rightBar: LinearLayout
    private lateinit var recordButton: RecordButton
    private lateinit var thumb: ImageView
    private lateinit var flipBtn: TextView
    private val toggles = LinkedHashMap<String, TextView>()
    private lateinit var meter: AudioMeter
    private lateinit var menu: CineMenu
    private lateinit var stylePanel: StylePanel
    private lateinit var vertBtn: TextView
    private lateinit var leftGap: View
    private lateinit var leftSpacer: View
    private lateinit var micLabel: TextView
    private lateinit var gallery: GalleryPanel
    private lateinit var lutStore: LutStore
    private var currentLut: CubeLut? = null
    private var currentLook: CubeLut? = null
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
        applyOrientation()
        createGestures()
        buildUi()
        setContentView(root)
        pushMonitor()
        refreshAll()
        loadThumb()
        loadSelectedLut()
        loadSelectedLook()

        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            when {
                drPanel.visibility == View.VISIBLE -> drPanel.visibility = View.GONE
                drBanner.visibility == View.VISIBLE -> cancelDr()
                gallery.isOpen -> gallery.back()
                stylePanel.isOpen -> stylePanel.close()
                menu.isOpen -> menu.back()
                openParam != null -> closeDial()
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
        ui.post(statusTicker)
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        ui.removeCallbacks(statusTicker)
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
        if (gallery.isOpen) return super.onKeyDown(keyCode, event)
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
            overlay.flash("SEM PERMISSÃO DE CÂMERA")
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
        pushMonitor()
        e.start(s, settings.front, settings.height, settings.openGate, settings.fps, controls)
    }

    // ================================================================ montagem da interface

    private fun text(s: String, sizeSp: Float, color: Int, tf: Typeface = Ui.COND, spacing: Float = 0.1f) =
        TextView(this).apply {
            text = s
            textSize = sizeSp
            setTextColor(color)
            typeface = tf
            letterSpacing = spacing
            includeFontPadding = false
        }

    private fun outline(radiusDp: Float, stroke: Int = Ui.FAINT, fill: Int = 0) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp)
        setStroke(dpi(1), stroke)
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

        // ---- barra superior: REC + timecode à esquerda, status à direita
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dpi(14), dpi(10), dpi(14), dpi(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xC8000000.toInt(), 0x00000000)
            )
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val recRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        recDot = text("●", 12f, Ui.DIM, Ui.MONO, 0f)
        recLabel = text("STBY", 12f, Ui.DIM, Ui.COND, 0.2f)
        timecode = text("00:00:00:00", 20f, Ui.CREAM, Ui.MONO_BOLD, 0.02f)
        recRow.addView(recDot)
        recRow.addView(recLabel, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dpi(6) })
        recRow.addView(timecode, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dpi(14) })
        clipLabel = text("", 10f, Ui.DIM, Ui.MONO, 0.08f)
        left.addView(recRow, LinearLayout.LayoutParams(WRAP, WRAP))
        left.addView(clipLabel, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(4) })
        topBar.addView(left, LinearLayout.LayoutParams(WRAP, WRAP))
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        statusLine1 = text("", 11f, Ui.CREAM, Ui.MONO, 0.04f)
        statusLine2 = text("", 10f, Ui.DIM, Ui.MONO, 0.04f)
        right.addView(statusLine1, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END })
        right.addView(statusLine2, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END; topMargin = dpi(5) })
        topBar.addView(right, LinearLayout.LayoutParams(WRAP, WRAP))
        root.addView(topBar, FrameLayout.LayoutParams(MATCH, WRAP))

        // ---- parte de baixo: régua (quando aberta), seletor de lentes, chips de parâmetros
        bottomStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        dialPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = outline(14f, Ui.LINE, Ui.PANEL)
            visibility = View.GONE
        }
        dialLeft = text("AUTO", 12f, Ui.DIM, Ui.COND, 0.16f).apply { gravity = Gravity.CENTER }
        dial = RulerDial(this)
        val dialClose = text("✕", 16f, Ui.DIM, Ui.COND, 0f).apply {
            gravity = Gravity.CENTER
            setOnClickListener { closeDial() }
        }
        dialPanel.addView(dialLeft, LinearLayout.LayoutParams(dpi(76), MATCH))
        dialPanel.addView(dial, LinearLayout.LayoutParams(0, dpi(84), 1f))
        dialPanel.addView(dialClose, LinearLayout.LayoutParams(dpi(50), MATCH))
        bottomStack.addView(dialPanel, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            setMargins(dpi(16), 0, dpi(16), dpi(6))
        })

        lensBar = LensBar(this).apply { onSelect = { setZoom(it, true) } }
        bottomStack.addView(lensBar, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = dpi(2) })

        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dpi(8), dpi(14), dpi(8), dpi(2))
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xD6000000.toInt(), 0x00000000)
            )
        }
        for (p in Param.entries) {
            val chip = ParamChip(this, p.title)
            chip.setOnClickListener { openDial(p) }
            chipRow.addView(chip, LinearLayout.LayoutParams(0, dpi(56), 1f))
            chips[p] = chip
        }
        bottomStack.addView(chipRow, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(bottomStack, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        // ---- barra lateral esquerda: menu, ferramentas, medidor de áudio
        leftBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dpi(14), 0, dpi(12))
            setBackgroundColor(Ui.BG)
        }
        val menuBtn = text("MENU", 12f, Ui.CREAM, Ui.COND, 0.22f).apply {
            gravity = Gravity.CENTER
            background = outline(6f)
            setPadding(dpi(11), dpi(7), dpi(11), dpi(7))
            setOnClickListener { openSettings() }
        }
        leftBar.addView(menuBtn)
        leftBar.addView(text("STYLE", 12f, Ui.AMBER, Ui.COND, 0.22f).apply {
            gravity = Gravity.CENTER
            background = outline(6f, Ui.AMBER)
            setPadding(dpi(9), dpi(7), dpi(9), dpi(7))
            setOnClickListener { openStyles() }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(8) })
        leftGap = View(this)
        leftBar.addView(leftGap, LinearLayout.LayoutParams(1, dpi(10)))
        for ((key, label) in listOf(
            "lut" to "LUT", "zebra" to "ZEBRA", "peak" to "PEAK", "false" to "FALSE", "grid" to "GRID", "torch" to "TORCH"
        )) {
            val t = text(label, 11f, Ui.DIM, Ui.MONO_BOLD, 0.06f).apply {
                gravity = Gravity.CENTER
                setPadding(dpi(6), dpi(7), dpi(6), dpi(7))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onToggle(key)
                }
            }
            toggles[key] = t
            leftBar.addView(t)
        }
        leftSpacer = View(this)
        leftBar.addView(leftSpacer, LinearLayout.LayoutParams(1, 0, 1f))
        meter = AudioMeter(this)
        leftBar.addView(meter)
        micLabel = text("MIC", 9f, Ui.DIM, Ui.COND, 0.2f)
        leftBar.addView(micLabel, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(3) })
        root.addView(leftBar, FrameLayout.LayoutParams(dpi(84), MATCH))

        // ---- barra lateral direita: último clipe, gravar, trocar câmera
        rightBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Ui.BG)
        }
        thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = outline(10f, Ui.FAINT, 0xFF1A1918.toInt())
            clipToOutline = true
            contentDescription = "Último clipe"
            setOnClickListener { openGallery() }
        }
        rightBar.addView(thumb, LinearLayout.LayoutParams(dpi(46), dpi(46)).apply { bottomMargin = dpi(22) })
        recordButton = RecordButton(this).apply { setOnClickListener { toggleRecord() } }
        rightBar.addView(recordButton, LinearLayout.LayoutParams(dpi(74), dpi(74)))
        flipBtn = text("⇄ CAM", 11f, Ui.CREAM, Ui.COND, 0.16f).apply {
            gravity = Gravity.CENTER
            background = outline(6f)
            setPadding(dpi(10), dpi(8), dpi(10), dpi(8))
            setOnClickListener { flipCamera() }
        }
        rightBar.addView(flipBtn, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(22) })
        vertBtn = text("16:9", 11f, Ui.CREAM, Ui.MONO_BOLD, 0.06f).apply {
            gravity = Gravity.CENTER
            background = outline(6f)
            setPadding(dpi(10), dpi(8), dpi(10), dpi(8))
            setOnClickListener { toggleVertical() }
        }
        rightBar.addView(vertBtn, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(10) })
        root.addView(rightBar, FrameLayout.LayoutParams(dpi(96), MATCH, Gravity.END))

        // ---- menu (tela cheia, no jeito de câmera de cinema)
        menu = CineMenu(
            this,
            categories = { menuModel() },
            status = { menuStatus() },
            isRecording = { recording },
            flash = { overlay.flash(it) },
            onClosed = { refreshAll() }
        )
        root.addView(menu, FrameLayout.LayoutParams(MATCH, MATCH))

        // ---- teste de alcance dinâmico: aviso com progresso e tela de resultado
        drBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = outline(14f, Ui.LINE, Ui.PANEL)
            setPadding(dpi(20), dpi(14), dpi(20), dpi(14))
            visibility = View.GONE
            isClickable = true
        }
        drBanner.addView(text("ALCANCE DINÂMICO", 11f, Ui.AMBER, Ui.COND, 0.3f))
        drText = text("", 14f, Ui.CREAM, Ui.COND_REG, 0.02f).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.2f)
        }
        drBanner.addView(drText, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(8) })
        val drRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        drLeft = text("CANCELAR", 11f, Ui.CREAM, Ui.COND, 0.16f).apply {
            background = outline(6f)
            setPadding(dpi(14), dpi(8), dpi(14), dpi(8))
            setOnClickListener { cancelDr() }
        }
        drRight = text("INICIAR", 11f, Ui.AMBER, Ui.COND, 0.16f).apply {
            background = outline(6f, Ui.AMBER)
            setPadding(dpi(14), dpi(8), dpi(14), dpi(8))
        }
        drRow.addView(drLeft)
        drRow.addView(drRight, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dpi(10) })
        drBanner.addView(drRow, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(12) })
        root.addView(drBanner, FrameLayout.LayoutParams(WRAP, WRAP))

        drPanel = FrameLayout(this).apply {
            setBackgroundColor(0xF20B0B0C.toInt())
            visibility = View.GONE
            isClickable = true
        }
        root.addView(drPanel, FrameLayout.LayoutParams(MATCH, MATCH))

        // ---- galeria (tela cheia)
        gallery = GalleryPanel(this, settings, { overlay.flash(it) }) {
            loadThumb()
            refreshClipLabel()
            refreshStatus()
        }
        // ---- estilos de diretor (gaveta lateral; a imagem continua visível)
        stylePanel = StylePanel(
            this,
            current = { settings.style },
            profileOk = { !settings.profile.sdr },
            onPick = { applyStyle(it) },
            onExport = { exportStyle(it) }
        )
        root.addView(stylePanel, FrameLayout.LayoutParams(MATCH, MATCH))

        root.addView(gallery, FrameLayout.LayoutParams(MATCH, MATCH))
        gallery.migrateLegacy()

        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutChrome() }
    }

    /** Posiciona as barras em volta do quadro (16:9 dentro da tela 20:9). */
    private fun layoutChrome() {
        val w = root.width
        val h = root.height
        if (w == 0 || h == 0) return
        val aspect = engine?.contentAspect() ?: (16f / 9f)
        var cw = w.toFloat()
        var ch = cw / aspect
        if (ch > h) {
            ch = h.toFloat()
            cw = ch * aspect
        }
        val l = (w - cw) / 2f
        val t = (h - ch) / 2f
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
        val portrait = h > w
        arrangeBars(portrait)
        place(topBar, li, ti, cwi, WRAP, Gravity.TOP or Gravity.START)
        place(bottomStack, li, h - (ti + chi), cwi, WRAP, Gravity.BOTTOM or Gravity.START)
        if (portrait) {
            // Vertical: ferramentas numa faixa em cima, gravar numa faixa embaixo.
            place(leftBar, 0, 0, MATCH, maxOf(ti, dpi(64)), Gravity.TOP or Gravity.START)
            place(rightBar, 0, 0, MATCH, maxOf(h - (ti + chi), dpi(104)), Gravity.BOTTOM or Gravity.START)
        } else {
            place(leftBar, 0, 0, maxOf(li, dpi(84)), MATCH, Gravity.TOP or Gravity.START)
            place(rightBar, 0, 0, maxOf(w - (li + cwi), dpi(96)), MATCH, Gravity.TOP or Gravity.END)
        }
        place(drPanel, li, ti, cwi, chi, Gravity.TOP or Gravity.START)
        val bw = minOf(cwi - dpi(48), dpi(520))
        place(drBanner, li + (cwi - bw) / 2, ti + dpi(84), bw, WRAP, Gravity.TOP or Gravity.START)
    }

    private fun lpl(w: Int, h: Int, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0, weight: Float = 0f) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(l, t, r, b) }

    /** Troca a disposição das barras laterais entre paisagem (colunas) e retrato (faixas). */
    private fun arrangeBars(portrait: Boolean) {
        if (barsPortrait == portrait) return
        barsPortrait = portrait
        val o = if (portrait) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        leftBar.orientation = o
        rightBar.orientation = o
        topBar.orientation = if (portrait) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        if (portrait) {
            leftBar.gravity = Gravity.CENTER_VERTICAL
            leftBar.setPadding(dpi(12), dpi(6), dpi(12), dpi(6))
            leftGap.layoutParams = lpl(dpi(6), 1)
            leftSpacer.layoutParams = lpl(0, 1, weight = 1f)
            micLabel.visibility = View.GONE
            for (t in toggles.values) t.setPadding(dpi(5), dpi(7), dpi(5), dpi(7))
            thumb.layoutParams = lpl(dpi(46), dpi(46), r = dpi(30))
            flipBtn.layoutParams = lpl(WRAP, WRAP, l = dpi(30))
            vertBtn.layoutParams = lpl(WRAP, WRAP, l = dpi(10))
        } else {
            leftBar.gravity = Gravity.CENTER_HORIZONTAL
            leftBar.setPadding(0, dpi(14), 0, dpi(12))
            leftGap.layoutParams = lpl(1, dpi(10))
            leftSpacer.layoutParams = lpl(1, 0, weight = 1f)
            micLabel.visibility = View.VISIBLE
            for (t in toggles.values) t.setPadding(dpi(6), dpi(7), dpi(6), dpi(7))
            thumb.layoutParams = lpl(dpi(46), dpi(46), b = dpi(22))
            flipBtn.layoutParams = lpl(WRAP, WRAP, t = dpi(22))
            vertBtn.layoutParams = lpl(WRAP, WRAP, t = dpi(10))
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
        ui.postDelayed({
            menu.rebuild()
            if (stylePanel.isOpen) stylePanel.open()
        }, 300L)
    }

    private fun toggleVertical() {
        if (recording) {
            overlay.flash("PARE A GRAVAÇÃO PARA MUDAR O FORMATO")
            return
        }
        vertBtn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        settings.vertical = !settings.vertical
        settings.save()
        closeDial()
        overlay.hideFocus()
        applyOrientation()
        refreshVertBtn()
        overlay.flash(if (settings.vertical) "VERTICAL 9:16" else "HORIZONTAL 16:9")
    }

    private fun refreshVertBtn() {
        vertBtn.text = if (settings.vertical) "9:16" else "16:9"
        vertBtn.setTextColor(if (settings.vertical) Ui.AMBER else Ui.CREAM)
        vertBtn.background = outline(6f, if (settings.vertical) Ui.AMBER else Ui.FAINT)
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
                overlay.flash(fmtZoom(controls.zoom) + "×")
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
        e.setRegion(rect, true, controls)
        overlay.showFocus(x, y, false)
        overlay.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        ui.removeCallbacks(lockRunnable)
        if (lock) ui.postDelayed(lockRunnable, 700)
        refreshChips()
    }

    private val lockRunnable = Runnable {
        controls = controls.copy(aeLock = true)
        engine?.updateControls(controls)
        overlay.setLocked(true)
        overlay.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        refreshChips()
    }

    private fun resetFocus() {
        ui.removeCallbacks(lockRunnable)
        controls = controls.copy(focusMode = CamControls.FOCUS_CONTINUOUS, aeLock = false)
        engine?.setRegion(null, false, controls)
        overlay.hideFocus()
        overlay.flash("AF-C · MEDIÇÃO CENTRAL")
        refreshChips()
    }

    private fun setZoom(target: Float, animate: Boolean) {
        val inf = info ?: return
        val t = target.coerceIn(inf.zoomRange.lower, inf.zoomRange.upper)
        zoomAnim?.cancel()
        if (!animate) {
            controls = controls.copy(zoom = t)
            engine?.updateControls(controls)
            lensBar.zoom = t
            return
        }
        zoomAnim = ValueAnimator.ofFloat(controls.zoom, t).apply {
            duration = 280L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val z = it.animatedValue as Float
                controls = controls.copy(zoom = z)
                engine?.updateControls(controls)
                lensBar.zoom = z
            }
            start()
        }
    }

    // ================================================================ réguas de parâmetros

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
        val list = raw.filter { it in lo..hi }
        return if (settings.shutterAngle) list else list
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
        1f / d < 1f -> "${(100f / d).roundToInt()}cm"
        else -> String.format(Locale.US, "%.1fm", 1f / d)
    }

    private fun wbOptions(inf: CamInfo) = WB_OPTIONS.filter { it.mode == CameraMetadata.CONTROL_AWB_MODE_AUTO || inf.awbModes.contains(it.mode) }

    private fun nearestIndex(values: List<Long>, v: Long): Int =
        values.indices.minByOrNull { abs(values[it] - v) } ?: 0

    private fun openDial(p: Param) {
        if (engine?.drActive == true) return
        if (openParam == p) {
            closeDial()
            return
        }
        val inf = info ?: return
        when (p) {
            Param.FPS -> {
                if (recording) { overlay.flash("PARE A GRAVAÇÃO PARA MUDAR O FPS"); return }
                val list = inf.supportedFps(size)
                dial.setItems(list.map { "$it" }, list.indexOf(fps).coerceAtLeast(0))
                setDialLeft(null, false) {}
                dial.onChange = null
                dial.onCommit = { i -> if (list[i] != fps) changeFps(list[i]) }
            }
            Param.SHUTTER -> {
                if (!inf.manualSensor) { overlay.flash("ESSA CÂMERA NÃO ACEITA OBTURADOR MANUAL"); return }
                val values = shutterValues(inf)
                if (values.isEmpty()) return
                val cur = if (controls.aeAuto) lastExp else controls.exposureNs
                dial.setItems(values.map { shutterLabel(it) }, nearestIndex(values, cur))
                setDialLeft("AUTO", controls.aeAuto) { setAutoExposure() }
                dial.onChange = { i -> setManualExposure(exp = values[i]) }
                dial.onCommit = null
            }
            Param.ISO -> {
                if (!inf.manualSensor) { overlay.flash("ESSA CÂMERA NÃO ACEITA ISO MANUAL"); return }
                val values = isoValues(inf)
                val cur = if (controls.aeAuto) lastIso else controls.iso
                val idx = values.indices.minByOrNull { abs(values[it] - cur) } ?: 0
                dial.setItems(values.map { "$it" }, idx)
                setDialLeft("AUTO", controls.aeAuto) { setAutoExposure() }
                dial.onChange = { i -> setManualExposure(iso = values[i]) }
                dial.onCommit = null
            }
            Param.EV -> {
                if (inf.evRange.lower == inf.evRange.upper) { overlay.flash("SEM COMPENSAÇÃO DE EXPOSIÇÃO"); return }
                val steps = (inf.evRange.lower..inf.evRange.upper).toList()
                dial.setItems(steps.map { evLabel(it) }, steps.indexOf(controls.evSteps).coerceAtLeast(0))
                setDialLeft("AE-L", controls.aeLock) {
                    controls = controls.copy(aeLock = !controls.aeLock)
                    pushControls()
                    refreshDialLeft("AE-L", controls.aeLock)
                }
                dial.onChange = { i ->
                    if (!controls.aeAuto) overlay.flash("EV LIGA A EXPOSIÇÃO AUTOMÁTICA")
                    controls = controls.copy(evSteps = steps[i], aeAuto = true)
                    pushControls()
                }
                dial.onCommit = null
            }
            Param.WB -> {
                val opts = wbOptions(inf)
                dial.setItems(opts.map { it.label }, opts.indexOfFirst { it.mode == controls.awbMode }.coerceAtLeast(0))
                setDialLeft("LOCK", controls.awbLock) {
                    controls = controls.copy(awbLock = !controls.awbLock)
                    pushControls()
                    refreshDialLeft("LOCK", controls.awbLock)
                }
                dial.onChange = { i ->
                    controls = controls.copy(awbMode = opts[i].mode)
                    pushControls()
                }
                dial.onCommit = null
            }
            Param.FOCUS -> {
                if (inf.minFocusDiopters <= 0f) { overlay.flash("FOCO FIXO NESSA CÂMERA"); return }
                val values = (0..FOCUS_STEPS).map { inf.minFocusDiopters * it / FOCUS_STEPS }
                val cur = if (controls.focusMode == CamControls.FOCUS_MANUAL) controls.focusDiopters else lastFocus
                val idx = values.indices.minByOrNull { abs(values[it] - cur) } ?: 0
                dial.setItems(values.map { focusLabel(it) }, idx)
                setDialLeft("AF-C", controls.focusMode == CamControls.FOCUS_CONTINUOUS) {
                    resetFocus()
                    refreshDialLeft("AF-C", true)
                }
                dial.onChange = { i ->
                    ui.removeCallbacks(assistOff)
                    setFocusAssist(true)
                    controls = controls.copy(focusMode = CamControls.FOCUS_MANUAL, focusDiopters = values[i])
                    pushControls()
                    refreshDialLeft("AF-C", false)
                }
                dial.onCommit = { ui.removeCallbacks(assistOff); ui.postDelayed(assistOff, 1400) }
            }
        }
        openParam = p
        dialPanel.visibility = View.VISIBLE
        lensBar.visibility = View.GONE
        refreshChips()
    }

    private fun setDialLeft(label: String?, on: Boolean, action: () -> Unit) {
        if (label == null) {
            dialLeft.visibility = View.INVISIBLE
            dialLeft.setOnClickListener(null)
            return
        }
        dialLeft.visibility = View.VISIBLE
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

    private fun reconfigure() {
        engine?.reconfigure(settings.front, settings.height, settings.openGate, settings.fps, controls)
    }

    private fun pushControls() {
        engine?.updateControls(controls)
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
            arriLook = settings.look == 0,
            grain = activeStyle()?.grain ?: 0f,
            vignette = activeStyle()?.vignette ?: 0f
        )
        engine?.profile = settings.profile
        overlay.grid = settings.grid
        overlay.symmetry = settings.symmetry
        val fl = FRAME_LINES.getOrElse(settings.frameLine) { FRAME_LINES[0] }
        overlay.frameLabel = fl.second
        overlay.frameAspect = fl.first
        overlay.assist = focusAssist
    }

    private fun onToggle(key: String) {
        when (key) {
            "lut" -> settings.lut = !settings.lut
            "zebra" -> settings.zebra = !settings.zebra
            "peak" -> settings.peaking = !settings.peaking
            "false" -> settings.falseColor = !settings.falseColor
            "grid" -> settings.grid = !settings.grid
            "torch" -> {
                if (info?.hasFlash != true) { overlay.flash("SEM LANTERNA NESSA CÂMERA"); return }
                controls = controls.copy(torch = !controls.torch)
                pushControls()
            }
        }
        settings.save()
        pushMonitor()
        refreshToggles()
    }

    private fun flipCamera() {
        if (recording) { overlay.flash("PARE A GRAVAÇÃO PARA TROCAR DE CÂMERA"); return }
        val target = !settings.front
        if (cameras.none { it.front == target }) { overlay.flash("SÓ HÁ UMA CÂMERA"); return }
        settings.front = target
        settings.save()
        controls = baseControls()
        lastIso = 0
        lastExp = 0L
        closeDial()
        overlay.hideFocus()
        flipBtn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        reconfigure()
    }

    private fun clipName() = String.format(Locale.US, "A001C%03d", settings.clip)

    private fun toggleRecord() {
        val e = engine ?: return
        if (e.drActive || drIntro) {
            overlay.flash("TERMINE O TESTE DE ALCANCE DINÂMICO PRIMEIRO")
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
                grain = activeStyle()?.grain ?: 0f,
                vignette = activeStyle()?.vignette ?: 0f
            )
        )
    }

    private fun setRecordingUi(on: Boolean) {
        recording = on
        recordButton.recording = on
        overlay.recording = on
        recLabel.text = if (on) "REC" else "STBY"
        recLabel.setTextColor(if (on) Ui.RED else Ui.DIM)
        recDot.setTextColor(if (on) Ui.RED else Ui.DIM)
        flipBtn.alpha = if (on) 0.35f else 1f
        vertBtn.alpha = if (on) 0.35f else 1f
        chips[Param.FPS]?.disabled = on
        if (!on) timecode.text = "00:00:00:00"
        refreshClipLabel()
    }

    private fun openLastClip() {
        val s = settings.lastClip
        if (s == null) { overlay.flash("NENHUM CLIPE AINDA"); return }
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(s), "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (_: Throwable) {
            overlay.flash("NENHUM APP PARA ABRIR O VÍDEO")
        }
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
        closeDial()
        closeSettings()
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
            overlay.flash("NÃO ACHEI UM SELETOR DE ARQUIVOS")
        }
    }

    private fun loadSelectedLut() = loadSlot(settings.lutName, look = false)

    /** O encaixe de look recebe o estilo de diretor (gerado para o perfil atual) ou a LUT criativa importada. */
    private fun loadSelectedLook() {
        val st = activeStyle()
        if (st == null) {
            loadSlot(settings.lookName, look = true)
            return
        }
        val prof = settings.profile
        Thread {
            val lut = try { if (prof.sdr) null else Styles.lutFor(st, prof) } catch (_: Throwable) { null }
            runOnUiThread { if (settings.style == st.id) applySlot(true, lut) }
        }.start()
    }

    private fun activeStyle(): Style? = Styles.byId(settings.style)

    private fun openStyles() {
        closeDial()
        closeSettings()
        stylePanel.open()
    }

    private fun applyStyle(style: Style?) {
        if (recording && settings.lutBurn) {
            overlay.flash("PARE A GRAVAÇÃO PARA TROCAR O ESTILO")
            return
        }
        settings.style = style?.id ?: ""
        if (style != null) {
            settings.lookName = null   // o estilo ocupa o encaixe do look
            settings.lut = true
            if (settings.styleFraming) {
                val idx = FRAME_LINES.indexOfFirst { abs(it.first - style.frameLine) < 0.01f }
                if (idx >= 0) settings.frameLine = idx
                when (style.guide) {
                    Guide.THIRDS -> { settings.grid = true; settings.symmetry = false }
                    Guide.SYMMETRY -> { settings.grid = false; settings.symmetry = true }
                }
            }
            overlay.flash(if (settings.profile.sdr) "ESTILOS PRECISAM DE PERFIL LOG OU HLG" else style.name)
        } else {
            overlay.flash("SEM ESTILO")
        }
        settings.save()
        pushMonitor()
        loadSelectedLook()
        refreshAll()
        if (menu.isOpen) menu.refresh()
    }

    private fun exportStyle(style: Style) {
        // Perfis Rec.709 não são log: exporta em LogC4, o espaço de grading dos estilos.
        val prof = if (settings.profile.sdr) Profile.LOGC4 else settings.profile
        overlay.flash("GERANDO LUT…")
        Thread {
            val msg = try {
                "LUT SALVA EM DOWNLOAD/ARRICAM · " + Styles.exportCube(this, style, prof)
            } catch (t: Throwable) {
                "NÃO CONSEGUI EXPORTAR: ${t.message}"
            }
            runOnUiThread { overlay.flash(msg) }
        }.start()
    }

    private fun applySlot(look: Boolean, lut: CubeLut?) {
        if (look) {
            currentLook = lut
            engine?.setLook(lut)
        } else {
            currentLut = lut
            engine?.setLut(lut)
        }
        refreshStatus()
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
                    overlay.flash("LUT NÃO ENCONTRADA")
                }
                applySlot(look, lut)
            }
        }.start()
    }

    private fun selectLut(name: String?, look: Boolean = false) {
        if (recording && settings.lutBurn) {
            overlay.flash("PARE A GRAVAÇÃO PARA TROCAR A LUT")
            return
        }
        if (look) settings.lookName = name else settings.lutName = name
        if (look && name != null) settings.style = ""   // look importado substitui o estilo
        settings.save()
        if (!look && name != null && settings.profile.sdr) {
            overlay.flash("ATENÇÃO: PERFIL ${settings.profile.label} JÁ SAI PRONTO; A LUT VAI RENDERIZAR DE NOVO")
        }
        if (!settings.lut) {
            settings.lut = true
            pushMonitor()
            refreshToggles()
        }
        if (look) loadSelectedLook() else loadSelectedLut()
        if (menu.isOpen) menu.refresh()
    }

    /** Depois de importar: a LUT vira transformação de exibição ou look criativo? */
    private fun askLutRole(name: String) {
        val guessLook = Regex("(?i)log-?to-?log|logc4-to-logc4|logc3-to-logc3|log2log").containsMatchIn(name)
        val opts = arrayOf("LUT de exibição (log → Rec.709)", "Look criativo (log → log)")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Usar \"$name\" como")
            .setSingleChoiceItems(opts, if (guessLook) 1 else 0, null)
            .setPositiveButton("USAR") { d, _ ->
                val pos = (d as AlertDialog).listView.checkedItemPosition
                selectLut(name, look = pos == 1)
            }
            .setNegativeButton("SÓ IMPORTAR") { _, _ -> if (menu.isOpen) menu.refresh() }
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
                        overlay.flash("LUT IMPORTADA · $name")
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

    // ================================================================ menu

    private fun openSettings() {
        closeDial()
        menu.open()
    }

    private fun closeSettings() {
        menu.close()
    }

    // ---- conteúdo do menu

    /** Escolha que salva, aplica no monitor e atualiza a tela depois de mudar. */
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

    private fun onOff(label: String, help: String, get: () -> Boolean, set: (Boolean) -> Unit) =
        pick(label, help, { listOf("OFF", "ON") }, { if (get()) 1 else 0 }) { i -> set(i == 1) }

    private fun freeMinutes(): Long {
        val free = try { StatFs(Environment.getExternalStorageDirectory().path).availableBytes } catch (_: Throwable) { 0L }
        return free * 8L / (settings.bitrateMbps * 1_000_000L + 192_000L) / 60L
    }

    private fun menuStatus(): String {
        val exp = if (controls.aeAuto) lastExp else controls.exposureNs
        val iso = if (controls.aeAuto) lastIso else controls.iso
        val wb = WB_OPTIONS.firstOrNull { it.mode == controls.awbMode }?.label ?: "AUTO"
        val bat = try {
            getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (_: Throwable) { -1 }
        val res = if (ogActive) "OG 4:3" else if (size.height >= 2160) "4K" else "HD"
        return "$res ${fps}P   ${shutterLabel(exp)}   EI ${if (iso > 0) iso else "—"}   $wb   ${settings.profile.label}   BAT $bat%"
    }

    private fun lutRole(name: String) = buildList {
        if (settings.lutName == name) add("DISPLAY")
        if (settings.lookName == name) add("LOOK")
    }.joinToString(" + ")

    private fun confirmDeleteLut(name: String) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Remover a LUT \"$name\"?")
            .setPositiveButton("REMOVER") { _, _ ->
                lutStore.delete(name)
                if (settings.lutName == name) selectLut(null, look = false)
                if (settings.lookName == name) selectLut(null, look = true)
                menu.refresh()
            }
            .setNegativeButton("CANCELAR", null)
            .show()
    }

    private fun menuModel(): List<MCategory> = listOf(
        MCategory("RECORDING") {
            listOf(
                pick(
                    "PROJECT FPS", "Quadros por segundo da gravação. 24 é o padrão de cinema.",
                    { info?.supportedFps(size)?.map { "$it FPS" } ?: listOf("$fps FPS") },
                    { info?.supportedFps(size)?.indexOf(fps)?.coerceAtLeast(0) ?: 0 },
                    standby = true
                ) { i -> info?.supportedFps(size)?.getOrNull(i)?.let { if (it != fps) changeFps(it) } },
                pick(
                    "SENSOR MODE",
                    "4K e HD recortam o sensor em 16:9. Open gate grava o sensor inteiro em 4:3, no maior tamanho que o encoder aceita.",
                    { listOf("4K UHD  3840×2160", "HD  1920×1080", "OPEN GATE  4:3") },
                    { if (settings.openGate) 2 else if (settings.height >= 2160) 0 else 1 },
                    standby = true
                ) { i ->
                    settings.openGate = i == 2
                    if (i < 2) settings.height = if (i == 0) 2160 else 1080
                    reconfigure()
                },
                MInfo("RECORDED SIZE", "Tamanho do arquivo. Em open gate a câmera entrega o sensor inteiro e a GPU reduz para o tamanho do encoder.") {
                    val base = "${recordSize.width}×${recordSize.height}"
                    if (ogActive) "$base · SENSOR ${size.width}×${size.height}" else base
                },
                pick(
                    "ASPECT", "Horizontal 16:9 ou vertical 9:16. No vertical a tela fica em pé e o arquivo sai em 2160×3840.",
                    { listOf("16:9  LANDSCAPE", "9:16  PORTRAIT") }, { if (settings.vertical) 1 else 0 },
                    standby = true
                ) { i -> if ((i == 1) != settings.vertical) toggleVertical() },
                MInfo("CODEC", "Formato do arquivo gravado.") { "HEVC MAIN10 · MP4" },
                pick(
                    "BITRATE", "Taxa de dados do vídeo. Mais alto guarda mais detalhe e ocupa mais espaço.",
                    { BITRATES.map { "$it Mb/s" } }, { BITRATES.indexOf(settings.bitrateMbps).coerceAtLeast(0) },
                    standby = true
                ) { i -> settings.bitrateMbps = BITRATES[i] },
                MInfo("REEL · CLIP", "Nome do próximo clipe, no padrão rolo + clipe.") { clipName() },
                MAction("RESET CLIP COUNTER", "Volta a numeração dos clipes para C001.", { "" }) {
                    settings.clip = 1
                    settings.save()
                    refreshClipLabel()
                    overlay.flash("CONTADOR ZERADO · ${clipName()}")
                }
            )
        },
        MCategory("COLOR") {
            val names = lutStore.list()
            listOf(
                pick(
                    "RECORDING CURVE", "Curva log e gamut gravados no arquivo. LogC4/AWG4 é o espaço da ALEXA 35.",
                    { Profile.entries.map { it.label } }, { settings.profile.ordinal },
                    standby = true
                ) { i ->
                    settings.profile = Profile.entries[i]
                    if (settings.style.isNotEmpty()) loadSelectedLook()   // a LUT do estilo depende da curva
                    if (settings.profile.sdr && currentLut != null) {
                        overlay.flash("ATENÇÃO: A LUT DE EXIBIÇÃO VAI RECEBER REC.709, NÃO LOG")
                    }
                },
                MInfo("POST INPUT", "Espaço de cor para escolher na entrada do clipe no Resolve, Premiere ou Final Cut.") { settings.profile.gamut.uppercase() },
                pick(
                    "MONITOR RENDERING", "Como o monitor mostra o log: emulação ARRI, Rec.709 simples ou o sinal log cru.",
                    { listOf("ARRI EMULATION", "REC.709 SIMPLE", "OFF · LOG") },
                    { if (!settings.lut) 2 else settings.look.coerceIn(0, 1) }
                ) { i ->
                    settings.lut = i != 2
                    if (i != 2) settings.look = i
                },
                MChoice(
                    "DISPLAY LUT", "LUT log → Rec.709 que substitui a renderização interna. Ex.: ARRI_LogC4-to-Gamma24_Rec709.",
                    { listOf("INTERNAL") + names }, { (names.indexOf(settings.lutName) + 1).coerceAtLeast(0) }
                ) { i -> selectLut(if (i == 0) null else names[i - 1], look = false) },
                MChoice(
                    "CREATIVE LOOK", "Look log → log aplicado antes da transformação de exibição (ARRI Look Library).",
                    { listOf("NONE") + names }, { (names.indexOf(settings.lookName) + 1).coerceAtLeast(0) }
                ) { i -> selectLut(if (i == 0) null else names[i - 1], look = true) },
                pick(
                    "APPLY LUT TO", "Só no monitor, ou também gravado no arquivo (aí o clipe sai em Rec.709).",
                    { listOf("MONITOR ONLY", "MONITOR + FILE") }, { if (settings.lutBurn) 1 else 0 },
                    standby = true
                ) { i -> settings.lutBurn = i == 1 },
                MAction("IMPORT LUT (.CUBE)", "Escolhe um .cube 3D no celular ou no Drive. O app pergunta se é exibição ou look.") { importLut() },
                MPage(
                    "MANAGE LUTS", "LUTs importadas. Toque numa para remover.",
                    { if (names.isEmpty()) "NONE" else "${names.size}" }
                ) {
                    val list = lutStore.list()
                    if (list.isEmpty()) listOf(MInfo("NO LUTS", "Importe uma LUT em IMPORT LUT.") { "" })
                    else list.map { n -> MAction(n, "Remove a LUT \"$n\" do app.", { lutRole(n) }, danger = true) { confirmDeleteLut(n) } }
                }
            )
        },
        MCategory("STYLE") {
            val st = activeStyle()
            listOf(
                MAction("DIRECTOR STYLE", "Looks inspirados em diretores: cor, grão, vinheta, linha de corte e guia. Abre ao lado da imagem.", { st?.name ?: "NONE" }) {
                    menu.close()
                    openStyles()
                },
                onOff("STYLE FRAMING", "Quando ligado, o estilo também troca a linha de corte e o guia de composição.", { settings.styleFraming }) {
                    settings.styleFraming = it
                },
                onOff("SYMMETRY GUIDE", "Eixos centrais e diagonais até o ponto de fuga, para quadros simétricos.", { settings.symmetry }) {
                    settings.symmetry = it
                },
                MInfo("SHOOTING NOTES", st?.about ?: "Escolha um estilo para ver como filmar nele.") { st?.shutter?.let { "OBTURADOR $it" } ?: "" },
                MAction("EXPORT STYLE LUT", "Salva a cor do estilo como .cube (log → log) em Download/ArriCam, para usar no Resolve antes da LUT de exibição.", { if (st == null) "—" else "" }) {
                    if (st == null) overlay.flash("ESCOLHA UM ESTILO PRIMEIRO") else exportStyle(st)
                }
            )
        },
        MCategory("IMAGE") {
            val inf = info
            listOf(
                pick(
                    "EXPOSURE", "Automática, ou manual com EI e obturador fixos (ajuste pelos chips da tela).",
                    { listOf("AUTO", "MANUAL") }, { if (controls.aeAuto) 0 else 1 },
                    enabled = { inf?.manualSensor != false }
                ) { i -> if (i == 0) setAutoExposure() else setManualExposure() },
                pick(
                    "SHUTTER UNIT", "Obturador em ângulo (180° = 1/48 a 24 fps) ou em fração de segundo.",
                    { listOf("ANGLE", "SPEED") }, { if (settings.shutterAngle) 0 else 1 }
                ) { i -> settings.shutterAngle = i == 0 },
                pick(
                    "WHITE BALANCE", "Temperatura de cor. AUTO acompanha a cena; os presets travam o valor.",
                    { inf?.let { c -> wbOptions(c).map { it.label } } ?: listOf("AUTO") },
                    { inf?.let { c -> wbOptions(c).indexOfFirst { it.mode == controls.awbMode }.coerceAtLeast(0) } ?: 0 }
                ) { i ->
                    val opts = inf?.let { wbOptions(it) } ?: return@pick
                    controls = controls.copy(awbMode = opts[i].mode)
                    pushControls()
                },
                onOff("WB LOCK", "Trava o balanço de branco atual.", { controls.awbLock }) {
                    controls = controls.copy(awbLock = it)
                    pushControls()
                },
                onOff("STABILIZATION", "Estabilização eletrônica e óptica da lente.", { settings.stabilization }) {
                    settings.stabilization = it
                    controls = controls.copy(stabilization = it)
                    pushControls()
                },
                onOff("SHARPNESS", "Nitidez do processamento. Desligada fica com cara mais de cinema.", { settings.sharpening }) {
                    settings.sharpening = it
                    controls = controls.copy(sharpening = it)
                    pushControls()
                },
                pick(
                    "NOISE REDUCTION", "Redução de ruído do processamento do Pixel.",
                    { listOf("OFF", "LOW", "HIGH") }, { settings.noiseReduction }
                ) { i ->
                    settings.noiseReduction = i
                    controls = controls.copy(noiseReduction = i)
                    pushControls()
                },
                pick(
                    "ANTI-FLICKER", "Evita listras de lâmpadas. No Brasil a rede é de 60 Hz.",
                    { listOf("OFF", "50 HZ", "60 HZ", "AUTO") }, { settings.antibanding }
                ) { i ->
                    settings.antibanding = i
                    controls = controls.copy(antibanding = i)
                    pushControls()
                }
            )
        },
        MCategory("MONITORING") {
            listOf(
                pick(
                    "ZEBRA", "Listras onde a imagem passa do nível escolhido (na renderização Rec.709).",
                    { listOf("OFF") + ZEBRA_LEVELS.map { "$it%" } },
                    { if (!settings.zebra) 0 else ZEBRA_LEVELS.indexOf(settings.zebraLevel).coerceAtLeast(0) + 1 }
                ) { i ->
                    settings.zebra = i > 0
                    if (i > 0) settings.zebraLevel = ZEBRA_LEVELS[i - 1]
                },
                onOff("FOCUS PEAKING", "Contorno vermelho nas bordas em foco.", { settings.peaking }) { settings.peaking = it },
                onOff("FALSE COLOR", "Cores por stop: verde no cinza 18%, rosa na pele, amarelo perto do branco, vermelho no clip.", { settings.falseColor }) { settings.falseColor = it },
                pick("GRID", "Linhas dos terços.", { listOf("OFF", "THIRDS") }, { if (settings.grid) 1 else 0 }) { i -> settings.grid = i == 1 },
                pick(
                    "FRAME LINES", "Máscara de corte para enquadrar em outra proporção.",
                    { FRAME_LINES.map { it.second } }, { settings.frameLine }
                ) { i -> settings.frameLine = i }
            )
        },
        MCategory("LENS") {
            val inf = info
            listOf(
                pick(
                    "CAMERA", "Traseira (todas as lentes pelo zoom) ou frontal.",
                    { listOf("BACK", "FRONT") }, { if (settings.front) 1 else 0 },
                    standby = true,
                    enabled = { cameras.any { it.front } && cameras.any { !it.front } }
                ) { i -> if ((i == 1) != settings.front) flipCamera() },
                MInfo("LENS STOPS", "Só as lentes físicas, pela focal de cada uma. Zoom digital entre elas: pinça no quadro.") {
                    inf?.lensStops?.joinToString("  ") { fmtStop(it) + "×" } ?: "—"
                },
                MInfo("ZOOM RANGE", "Zoom mínimo e máximo da câmera lógica. Acima da lente mais longa é zoom digital.") {
                    inf?.let { String.format(Locale.US, "%.2f× – %.0f×", it.zoomRange.lower, it.zoomRange.upper) } ?: "—"
                },
                MInfo("FOCUS", "Toque no quadro foca; toque longo trava AE/AF; toque duplo volta ao AF-C.") {
                    when (controls.focusMode) {
                        CamControls.FOCUS_MANUAL -> "MF " + focusLabel(controls.focusDiopters)
                        CamControls.FOCUS_POINT -> "AF-S"
                        else -> "AF-C"
                    }
                },
                pick(
                    "TORCH", "Lanterna do flash, para iluminar de perto.",
                    { listOf("OFF", "ON") }, { if (controls.torch) 1 else 0 },
                    enabled = { inf?.hasFlash == true }
                ) { i ->
                    controls = controls.copy(torch = i == 1)
                    pushControls()
                }
            )
        },
        MCategory("AUDIO") {
            listOf(
                pick(
                    "AUDIO", "Grava o som do microfone junto do vídeo.",
                    { listOf("ON", "OFF") }, { if (settings.audio) 0 else 1 },
                    standby = true
                ) { i -> settings.audio = i == 0 },
                MInfo("INPUT", "Microfone do celular no modo de filmagem.") { "MIC · CAMCORDER" },
                MInfo("FORMAT", "Codificação do áudio.") { "AAC 48 kHz STEREO 192 kb/s" }
            )
        },
        MCategory("MEDIA") {
            listOf(
                MAction("GALLERY", "Clipes gravados, pastas, mover, compartilhar e apagar.") {
                    menu.close()
                    openGallery()
                },
                MInfo("RECORD FOLDER", "Muda na galeria: toque longo numa pasta > Gravar novos clipes aqui.") {
                    if (settings.recordFolder.isEmpty()) "SEM PASTA" else settings.recordFolder.uppercase()
                },
                MInfo("FREE SPACE", "Tempo de gravação que cabe no armazenamento com o bitrate atual.") {
                    val m = freeMinutes()
                    if (m >= 60) "${m / 60} H ${String.format(Locale.US, "%02d", m % 60)} MIN" else "$m MIN"
                },
                MInfo("PATH", "Pasta dos clipes no celular.") { GalleryPanel.BASE.trimEnd('/') }
            )
        },
        MCategory("SYSTEM") {
            val inf = info
            listOf(
                MAction("DYNAMIC RANGE TEST", "Mede os stops do sensor com uma folha branca. Leva uns 20 s.") {
                    menu.close()
                    openDrIntro()
                },
                MInfo("SENSOR SIGNAL", "O que a câmera entrega ao app antes da curva log.") {
                    if (inf == null) "—" else (if (inf.hlg10) "HLG10 · BT.2020" else "SDR · 8 BIT") + " · ${size.width}×${size.height}"
                },
                MInfo("CAMERA ID", "Identificador da câmera no Camera2.") { inf?.id ?: "—" },
                MInfo("APP VERSION", "Arri Cam é um app pessoal, sem ligação com a ARRI.") {
                    try { packageManager.getPackageInfo(packageName, 0).versionName ?: "—" } catch (_: Throwable) { "—" }
                }
            )
        }
    )

    // ================================================================ atualização da tela

    private fun refreshAll() {
        refreshVertBtn()
        refreshChips()
        refreshToggles()
        refreshStatus()
        refreshClipLabel()
    }

    private fun refreshChips() {
        val inf = info
        chips[Param.FPS]?.apply {
            value = "$fps"
            badge = null
            disabled = recording
        }
        val exp = if (controls.aeAuto) lastExp else controls.exposureNs
        chips[Param.SHUTTER]?.apply {
            value = shutterLabel(exp)
            badge = if (controls.aeAuto) "AUTO" else null
            auto = controls.aeAuto
            disabled = inf != null && !inf.manualSensor && !controls.aeAuto
        }
        val iso = if (controls.aeAuto) lastIso else controls.iso
        chips[Param.ISO]?.apply {
            value = if (iso > 0) "$iso" else "—"
            badge = if (controls.aeAuto) "AUTO" else null
            auto = controls.aeAuto
        }
        chips[Param.EV]?.apply {
            value = if (controls.aeAuto) evLabel(controls.evSteps) else "—"
            badge = if (controls.aeLock) "LOCK" else null
            disabled = !controls.aeAuto
        }
        chips[Param.WB]?.apply {
            value = WB_OPTIONS.firstOrNull { it.mode == controls.awbMode }?.label ?: "AUTO"
            badge = if (controls.awbLock) "LOCK" else null
            auto = controls.awbMode == CameraMetadata.CONTROL_AWB_MODE_AUTO
        }
        chips[Param.FOCUS]?.apply {
            if (inf != null && inf.minFocusDiopters <= 0f) {
                value = "FIXO"; badge = null; disabled = true
            } else {
                disabled = false
                when (controls.focusMode) {
                    CamControls.FOCUS_MANUAL -> { value = focusLabel(controls.focusDiopters); badge = "MF"; auto = false }
                    CamControls.FOCUS_POINT -> { value = "AF-S"; badge = null; auto = true }
                    else -> { value = "AF-C"; badge = null; auto = true }
                }
            }
        }
        for ((p, c) in chips) c.active = p == openParam
    }

    private fun refreshToggles() {
        fun set(key: String, on: Boolean, enabled: Boolean = true) {
            toggles[key]?.setTextColor(
                when {
                    !enabled -> Ui.FAINT
                    on -> Ui.AMBER
                    else -> Ui.DIM
                }
            )
        }
        set("lut", settings.lut)
        set("zebra", settings.zebra)
        set("peak", settings.peaking)
        set("false", settings.falseColor)
        set("grid", settings.grid)
        set("torch", controls.torch, info?.hasFlash == true)
    }

    private fun refreshStatus() {
        val inf = info
        val res = if (ogActive) "OPEN GATE ${recordSize.width}×${recordSize.height}"
        else if (size.height >= 2160) "4K UHD" else "HD ${size.height}"
        val extras = buildList {
            val st = activeStyle()
            if (st != null) add(st.name) else if (currentLook != null) add("LOOK")
            if (currentLut != null) add("LUT")
        }
        val baked = if (settings.lutBurn && !settings.profile.sdr) " → 709" else ""
        val look = settings.profile.label + (if (extras.isEmpty()) "" else " + " + extras.joinToString(" + ")) + baked
        val shape = if (settings.vertical) " 9:16" else ""
        statusLine1.text = "$res$shape · ${fps}P · $look · HEVC 10-BIT · ${settings.bitrateMbps} Mb/s"
        val free = try { StatFs(Environment.getExternalStorageDirectory().path).availableBytes } catch (_: Throwable) { 0L }
        val bps = settings.bitrateMbps * 1_000_000L + 192_000L
        val minutes = free * 8L / bps / 60L
        val bat = try {
            getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (_: Throwable) { -1 }
        val cam = when {
            inf == null -> "—"
            inf.front -> "FRONTAL"
            else -> "TRASEIRA"
        }
        val src = if (inf?.hlg10 == true) "HLG10" else "SDR"
        val card = if (minutes >= 60) "${minutes / 60}H${String.format(Locale.US, "%02d", minutes % 60)}" else "$minutes MIN"
        statusLine2.text = "$cam · $src · CARD $card · BAT $bat%"
    }

    private fun refreshClipLabel() {
        val folder = if (settings.recordFolder.isEmpty()) "" else " · ${settings.recordFolder.uppercase()}"
        clipLabel.text = if (recording) "${clipName()} · GRAVANDO$folder" else "PRÓXIMO ${clipName()}$folder"
    }

    private fun formatTc(ns: Long): String {
        val f = maxOf(1, fps)
        val frames = ns * f / 1_000_000_000L
        val ff = frames % f
        val total = frames / f
        return String.format(Locale.US, "%02d:%02d:%02d:%02d", total / 3600, (total / 60) % 60, total % 60, ff)
    }

    private val ticker = object : Runnable {
        override fun run() {
            val e = engine
            if (e != null && recording) {
                timecode.text = formatTc(e.elapsedNs)
                val lv = e.audioLevels()
                meter.set(lv[0], lv[1])
                val blink = (System.currentTimeMillis() / 500) % 2 == 0L
                recDot.setTextColor(if (blink) Ui.RED else 0x40E5322D)
            } else {
                meter.set(0f, 0f)
            }
            ui.postDelayed(this, 50)
        }
    }

    private val statusTicker = object : Runnable {
        override fun run() {
            refreshStatus()
            ui.postDelayed(this, 3000)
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
            overlay.flash("OPEN GATE INDISPONÍVEL NESSA CÂMERA · USANDO 16:9")
        } else if (openGate) {
            overlay.flash("OPEN GATE 4:3 · ${recordSize.width}×${recordSize.height}")
        }
        if (settings.fps != fps) {
            settings.fps = fps
            settings.save()
        }
        if (!info.manualSensor && !controls.aeAuto) controls = controls.copy(aeAuto = true)
        val z = controls.zoom.coerceIn(info.zoomRange.lower, info.zoomRange.upper)
        if (z != controls.zoom) {
            controls = controls.copy(zoom = z)
            engine?.updateControls(controls)
        }
        lensBar.stops = info.lensStops
        lensBar.zoom = controls.zoom
        flipBtn.visibility = if (cameras.any { it.front } && cameras.any { !it.front }) View.VISIBLE else View.INVISIBLE
        chromeKey = ""
        layoutChrome()
        refreshAll()
    }

    override fun onConfigFailed(message: String) {
        when {
            settings.openGate -> {
                settings.openGate = false
                overlay.flash("OPEN GATE RECUSADO PELA CÂMERA · VOLTANDO PARA 16:9")
            }
            settings.fps > 30 -> {
                settings.fps = 30
                overlay.flash("${fps}P RECUSADO NESSA RESOLUÇÃO · VOLTANDO PARA 30P")
            }
            settings.height > 1080 -> {
                settings.height = 1080
                overlay.flash("4K RECUSADO · USANDO 1080P")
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
        refreshChips()
    }

    override fun onError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        setRecordingUi(false)
    }

    override fun onRecording(recording: Boolean) {
        setRecordingUi(recording)
        if (recording) closeSettings()
    }

    // ================================================================ teste de alcance dinâmico

    private fun openDrIntro() {
        if (recording) {
            overlay.flash("PARE A GRAVAÇÃO PRIMEIRO")
            return
        }
        closeSettings()
        closeDial()
        drIntro = true
        drText.text = "Aponte para uma folha branca lisa, em luz de ambiente interno (sem sol direto),\n" +
            "cobrindo o quadrado do meio. Celular apoiado e parado.\n" +
            "No fim o app pede para tampar a lente com o dedo."
        drLeft.text = "CANCELAR"
        drRight.text = "INICIAR"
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
        drText.text = "PREPARANDO…"
        e.startDrTest(controls)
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
        drLeft.text = "CANCELAR"
        if (dark) {
            showMeasureBox(false)
            drRight.text = "PULAR"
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
        engine?.updateControls(controls)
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
        header.addView(text("ALCANCE DINÂMICO", 16f, Ui.CREAM, Ui.COND, 0.3f))
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(text("✕", 20f, Ui.CREAM, Ui.COND, 0f).apply {
            setPadding(dpi(14), dpi(6), dpi(4), dpi(6))
            setOnClickListener { drPanel.visibility = View.GONE }
        })
        col.addView(header)

        if (r.valid) {
            val big = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
            }
            big.addView(text(String.format(br, "%.1f", r.drSnr1), 40f, Ui.AMBER, Ui.MONO_BOLD, 0f))
            big.addView(text(" STOPS  (SNR 1)", 12f, Ui.DIM, Ui.COND, 0.16f), LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = dpi(8) })
            big.addView(View(this), LinearLayout.LayoutParams(dpi(24), 1))
            big.addView(text(String.format(br, "%.1f", r.drSnr2), 26f, Ui.CREAM, Ui.MONO_BOLD, 0f))
            big.addView(text(" STOPS LIMPOS  (SNR 2)", 12f, Ui.DIM, Ui.COND, 0.16f), LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = dpi(5) })
            col.addView(big, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(6) })
        } else {
            col.addView(text("Teste inválido: ${r.message}", 14f, Ui.RED, Ui.COND_REG, 0.02f),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(10) })
        }

        val graph = DrGraph(this).apply { result = r }
        col.addView(graph, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dpi(10) })

        val notes = buildString {
            append("Linha creme: sinal. Linha âmbar: ruído. Eixo X: stops abaixo do clip.\n")
            if (r.valid) {
                val clip = r.clipExposureNs
                val clipTxt = if (clip >= 1e9 / 1.5) String.format(br, "%.2f s", clip / 1e9) else "1/${(1e9 / clip).toLong()}"
                append("Clip em $clipTxt com EI ${r.iso}, entrada ${if (r.hlg) "HLG10" else "SDR"}.")
                if (!r.slope.isNaN()) append(String.format(br, " Resposta do ISP: inclinação %.2f (1 = linear).", r.slope))
                if (r.extrapolated1 || r.extrapolated2) append(" O ruído não chegou ao limite dentro da varredura: parte do valor é extrapolada.")
                if (r.darkSigma.isNaN()) append(" Sem medição com a lente tampada.")
                append(" O ISP do Pixel corta o ruído no preto e aplica redução de ruído, então a margem de erro é de uns ±0,5 stop.")
            }
        }
        col.addView(text(notes, 11f, Ui.DIM, Ui.COND_REG, 0.02f).apply { setLineSpacing(0f, 1.2f) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(8) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(text("COPIAR DADOS", 11f, Ui.CREAM, Ui.COND, 0.16f).apply {
            background = outline(6f)
            setPadding(dpi(12), dpi(8), dpi(12), dpi(8))
            setOnClickListener {
                val cm = getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("Arri Cam DR", r.report()))
                this@MainActivity.overlay.flash("DADOS COPIADOS")
            }
        })
        row.addView(text("REFAZER", 11f, Ui.AMBER, Ui.COND, 0.16f).apply {
            background = outline(6f, Ui.AMBER)
            setPadding(dpi(12), dpi(8), dpi(12), dpi(8))
            setOnClickListener {
                drPanel.visibility = View.GONE
                openDrIntro()
            }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dpi(10) })
        col.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpi(10) })

        drPanel.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        drPanel.visibility = View.VISIBLE
    }

    override fun onSaved(uri: Uri?, name: String) {
        if (uri == null) {
            overlay.flash("NADA GRAVADO")
            return
        }
        settings.lastClip = uri.toString()
        settings.clip += 1
        settings.save()
        loadThumb()
        refreshClipLabel()
        if (gallery.isOpen) gallery.reload()
        overlay.flash("SALVO · $name")
    }
}

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
