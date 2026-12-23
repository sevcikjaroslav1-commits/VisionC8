package sk.vespal.visionc8

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt
import sk.vespal.visionc8.core.Frame
import sk.vespal.visionc8.core.GapWatch
import sk.vespal.visionc8.core.Group
import sk.vespal.visionc8.core.Pic
import sk.vespal.visionc8.core.Track
import sk.vespal.visionc8.core.Tracker

class MainActivity : ComponentActivity() {
    private enum class Tab { DRIVE, RADAR, HOME }

    private lateinit var prefs: Prefs
    private lateinit var ego: Ego
    private lateinit var bold: Typeface
    private lateinit var semi: Typeface
    private lateinit var root: FrameLayout
    private lateinit var preview: PreviewView
    private lateinit var overlay: OverlayView
    private lateinit var hud: FrameLayout
    private var settings: View? = null

    private var bigRadar: RadarView? = null
    private var miniRadar: RadarView? = null
    private var speedText: TextView? = null
    private var gpsText: TextView? = null
    private var banner: TextView? = null
    private var listBox: LinearLayout? = null

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var previewUse: Preview? = null
    private var analysisUse: ImageAnalysis? = null
    @Volatile private var focalRatio = 0.78f       // ohnisko / dlhšia strana obrazu
    @Volatile private var tab = Tab.DRIVE
    @Volatile private var groups: Set<Group> = emptySet()
    @Volatile private var zoom = 1f
    private var zoomText: TextView? = null
    private var zoomAt = 0L
    /** najväčšie rozlíšenie, ktoré telefón stíha */
    private var wanted = Size(3840, 2160)
    private var checked = 0
    @Volatile private var resetWanted = false

    // iba na vlákne rozpoznávania
    private var detector: Detector? = null
    private val tracker = Tracker()
    private var plates: PlateReader? = null
    @Volatile private var fps = 0f
    private val gapWatch = GapWatch()

    private var tone: ToneGenerator? = null
    private var lastGapBeep = 0L
    private var alarmUntil = 0L
    private var range = 10f
    private var rangeAt = 0L
    private var zonePanel: View? = null
    private val events = ArrayList<String>()
    private var askedCamera = false
    private var status = ""

    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).roundToInt()
    private fun t(sk: String, en: String) = prefs.t(sk, en)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = Prefs(this)
        ego = Ego(this)
        bold = resources.getFont(R.font.barlow_condensed_bold)
        semi = resources.getFont(R.font.barlow_semibold)
        groups = prefs.groups
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT in 30..34) window.setDecorFitsSystemWindows(false)

        root = FrameLayout(this)
        root.setBackgroundColor(BG)
        preview = PreviewView(this)
        preview.scaleType = PreviewView.ScaleType.FILL_CENTER
        preview.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        overlay = OverlayView(this, prefs, bold)
        overlay.onZone = { zonePanel?.visibility = View.VISIBLE }
        hud = FrameLayout(this)
        root.addView(preview, full())
        root.addView(overlay, full())
        root.addView(hud, full())
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, i ->
            if (Build.VERSION.SDK_INT >= 28) i.displayCutout?.let { d ->
                hud.setPadding(d.safeInsetLeft, d.safeInsetTop, d.safeInsetRight, d.safeInsetBottom)
            } ?: hud.setPadding(0, 0, 0, 0)
            i
        }
        loadTestPhoto()
        overlay.onPinch = { setZoom(zoom * it) }
        overlay.onDoubleTap = { setZoom(if (zoom > 1.05f) 1f else 2f) }
        buildHud()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (settings != null) closeSettings() else finish() }
        })
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displays, main)
        if (!prefs.flag("intro", false)) intro() else askPermissions()
    }

    private val displays = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) = applyRotation()
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        buildHud()
        applyRotation()
        if (settings != null) openSettings()
    }

    override fun onResume() {
        super.onResume()
        hideBars()
        ego.start()
        if (provider == null && prefs.flag("intro", false) && granted(Manifest.permission.CAMERA)) startCamera()
    }

    override fun onPause() {
        super.onPause()
        ego.stop()
    }

    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) hideBars() }

    override fun onDestroy() {
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displays)
        analysisUse?.clearAnalyzer()
        worker.shutdown()
        plates?.close()
        tone?.release()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsets.Type.systemBars())
        } else window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    /** Iba skúšobná verzia: ak je v priečinku appky foto.jpg, rozpoznáva sa ona namiesto kamery. */
    private var testPhoto: Bitmap? = null
    private var testPic: Pic? = null

    private fun loadTestPhoto() {
        if (!packageName.endsWith(".debug")) return
        val file = File(getExternalFilesDir(null) ?: return, "foto.jpg")
        if (!file.canRead()) return
        val b = BitmapFactory.decodeFile(file.path)?.copy(Bitmap.Config.ARGB_8888, false) ?: return
        // rovnaký formát, aký dáva kamera
        val w = b.width and -2; val h = b.height and -2
        val y = ByteBuffer.allocateDirect(w * h); val uv = ByteBuffer.allocateDirect(w * h / 2)
        for (j in 0 until h) for (i in 0 until w) {
            val c = b.getPixel(i, j); val r = (c shr 16) and 255; val g = (c shr 8) and 255; val bl = c and 255
            y.put(j * w + i, (0.299f * r + 0.587f * g + 0.114f * bl).toInt().toByte())
            if (i % 2 == 0 && j % 2 == 0) {
                uv.put(j / 2 * w + i, (128 - 0.169f * r - 0.331f * g + 0.5f * bl).toInt().coerceIn(0, 255).toByte())
                uv.put(j / 2 * w + i + 1, (128 + 0.5f * r - 0.419f * g - 0.081f * bl).toInt().coerceIn(0, 255).toByte())
            }
        }
        uv.position(1)
        val v = uv.slice()
        uv.position(0)
        testPic = Pic(y, uv, v, w, 1, w, 2, w, h, 0)
        testPhoto = b
        overlay.photo = b
    }

    // ---------- povolenia ----------

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun intro() {
        AlertDialog.Builder(this)
            .setTitle("VisionC8")
            .setMessage(t(
                "Metre a rýchlosť sú odhad z kamery, nie overené meranie. Appka môže objekt prehliadnuť.\n\nV aute daj telefón do držiaka, appku nastav pred jazdou a sleduj cestu, nie displej.\n\nObraz sa spracúva iba v telefóne a nikam sa neposiela. Poloha slúži len na tvoju rýchlosť.",
                "Distance and speed are camera estimates, not certified measurements. The app can miss objects.\n\nIn a car, use a phone holder, set the app up before driving and watch the road, not the screen.\n\nVideo is processed only on this phone and is never sent anywhere. Location is used only for your own speed."))
            .setCancelable(false)
            .setPositiveButton(t("Rozumiem", "I understand")) { _, _ -> prefs.save("intro", true); askPermissions() }
            .show()
    }

    private fun askPermissions() {
        val want = listOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .filter { !granted(it) }
        if (granted(Manifest.permission.CAMERA)) startCamera()
        if (want.isNotEmpty() && !(granted(Manifest.permission.CAMERA) && prefs.flag("askedGps", false))) {
            prefs.save("askedGps", true)
            requestPermissions(want.toTypedArray(), 1)
        }
    }

    @Deprecated("Jednoduchšie ako launcher, stále podporované")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(code: Int, perms: Array<String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (granted(Manifest.permission.CAMERA)) startCamera()
        else if (!askedCamera) {
            askedCamera = true
            AlertDialog.Builder(this)
                .setMessage(t("Bez kamery appka nemôže fungovať.", "The app cannot work without the camera."))
                .setPositiveButton(t("Otvoriť nastavenia", "Open settings")) { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                }
                .setNegativeButton(t("Zavrieť", "Close"), null)
                .show()
        }
        ego.stop(); ego.start()
    }

    // ---------- kamera ----------

    private var starting = false

    private fun startCamera() {
        if (starting || provider != null) return
        starting = true
        status = t("Pripravujem rozpoznávanie…", "Preparing recognition…")
        showBanner()
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            try {
                provider = f.get()
                bind()
            } catch (e: Exception) {
                Log.e("VisionC8", "kamera", e)
                provider = null
                status = t("Kameru sa nepodarilo spustiť", "The camera could not be started")
                showBanner()
            }
            starting = false
        }, mainExecutor)
    }

    private fun currentRotation(): Int = @Suppress("DEPRECATION") windowManager.defaultDisplay.rotation

    private fun bind() {
        val p = provider ?: return
        val rot = currentRotation()
        ego.rotation = rot
        val wide = AspectRatioStrategy(AspectRatio.RATIO_16_9, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        val pre = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(wide).build())
            .setTargetRotation(rot).build()
        val ana = ImageAnalysis.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(wide)
                .setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
                .setResolutionStrategy(ResolutionStrategy(if (prefs.flag("small", false)) Size(1920, 1080) else wanted, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
            .setTargetRotation(rot)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        pre.setSurfaceProvider(preview.surfaceProvider)
        ana.setAnalyzer(worker) { analyze(it) }
        p.unbindAll()
        val sel = if (p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        val cam = try { p.bindToLifecycle(this, sel, pre, ana) } catch (e: IllegalArgumentException) {
            if (wanted.width <= 1920) throw e
            wanted = Size(1920, 1080)                    // telefón 4K naživo nedovolí
            bind()
            return
        }
        checked = 0
        Log.i("VisionC8", "obraz: ${ana.resolutionInfo?.resolution}")
        camera = cam
        previewUse = pre
        analysisUse = ana
        readFocal(cam)
        zoom = 1f
        showZoom()
    }

    /** Skutočný uhol záberu z údajov kamery – bez neho by boli metre nesprávne. */
    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun readFocal(cam: Camera) {
        try {
            val info = Camera2CameraInfo.from(cam.cameraInfo)
            val mm = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val size = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            if (mm != null && size != null) {
                val r = mm / max(size.width, size.height)
                if (r in 0.3f..3f) focalRatio = r
            }
            Log.i("VisionC8", "ohnisko: $focalRatio")
        } catch (e: Exception) { Log.w("VisionC8", "ohnisko sa nedá zistiť", e) }
    }

    private fun applyRotation() {
        val r = currentRotation()
        ego.rotation = r
        if (previewUse?.targetRotation != r) resetWanted = true
        previewUse?.targetRotation = r
        analysisUse?.targetRotation = r
    }

    /** Priblíženie dvoma prstami; telefón s teleobjektívom ho použije sám. Metre sa prepočítajú. */
    private fun setZoom(z: Float) {
        val cam = camera ?: return
        val st = cam.cameraInfo.zoomState.value ?: return
        Log.i("VisionC8", "priblizenie: $z z ${st.maxZoomRatio}")
        val v = z.coerceIn(1f.coerceIn(st.minZoomRatio, st.maxZoomRatio), minOf(st.maxZoomRatio, 10f))
        if (kotlin.math.abs(v - zoom) < 0.02f) return
        zoom = v
        resetWanted = true
        cam.cameraControl.setZoomRatio(v)
        zoomAt = SystemClock.elapsedRealtime()
        showZoom()
    }

    private fun showZoom() {
        zoomText?.let { put(it, String.format(Locale.GERMANY, "%.1f×", zoom)); it.visibility = if (zoom > 1.05f) View.VISIBLE else View.GONE }
    }

    private var lastFrame = 0L

    /** Farba vozidiel – z karosérie pod oknami, voči jasu celej scény. */
    private fun paint(tracks: List<Track>, pic: Pic) {
        val w = pic.w; val h = pic.h
        val cars = tracks.filter { it.box.w >= 40 && (it.kind.group == Group.CAR || it.kind.group == Group.TRUCK) }
        if (cars.isEmpty()) return
        val rgb = { x: Int, y: Int -> pic.rgb(x, y) }
        val light = IntArray(24 * 14) { val p = rgb((it % 24) * (w - 1) / 23, (it / 24) * (h - 1) / 13); max((p shr 16) and 255, max((p shr 8) and 255, p and 255)) }
        light.sort()
        val ref = light[light.size * 9 / 10].toFloat()
        if (ref < 70) return                             // príliš tma, farba by bola vymyslená
        for (t in cars) t.paint.add(t.box, w, h, max(90f, ref), rgb)
    }

    /** Beží na vlákne rozpoznávania. */
    private fun analyze(img: ImageProxy) {
        try {
            val d = detector ?: Detector(applicationContext).also { detector = it }
            if (resetWanted) { resetWanted = false; tracker.reset() }
            val pic = testPic ?: img.planes.let { p ->
                Pic(p[0].buffer, p[1].buffer, p[2].buffer, p[0].rowStride, p[0].pixelStride, p[1].rowStride, p[1].pixelStride,
                    img.width, img.height, img.imageInfo.rotationDegrees)
            }
            val w = pic.w; val h = pic.h
            val now = SystemClock.elapsedRealtime()
            val speed = ego.speed
            val head = ego.heading
            val dets = d.detect(pic, groups, Detector.Mode.AUTO)
            val tracks = tracker.update(dets, Frame(now, w, h, focalRatio * zoom * max(w, h), speed, head))
            paint(tracks, pic)
            if (prefs.flag("plates", true)) (plates ?: PlateReader(applicationContext).also { plates = it }).step(pic, tracks, now)
            val gap = if (tab == Tab.HOME) null else gapWatch.update(tracks, speed, now)
            var visitor: String? = null
            if (tab == Tab.HOME) {
                val z = prefs.zone
                for (k in tracks) {
                    val inside = z.contains(k.box.cx / w, (k.box.b - 0.05f * k.box.h) / h)
                    k.inZone = if (inside) k.inZone + 1 else 0
                    if (k.inZone == 3 && (k.kind.group == Group.PERSON || k.kind.group == Group.ANIMAL || k.kind.group == Group.CAR))
                        visitor = prefs.name(k.kind)
                }
            }
            val seen = tracks.map { Seen(it) }
            if (lastFrame > 0) { val f = 1000f / max(1L, now - lastFrame); fps += 0.1f * (f - fps) }
            lastFrame = now
            // keď je obraz na tento telefón priveľký, sama prejdi na menší
            if (++checked == 40 && d.fillMs > 55 && max(img.width, img.height) > 1920) main.post { wanted = Size(1920, 1080); prefs.save("small", true); bind() }
            main.post { show(seen, w, h, speed, gap, visitor) }
        } catch (e: Throwable) {
            Log.e("VisionC8", "rozpoznavanie", e)
            main.post { status = t("Rozpoznávanie zlyhalo: ", "Recognition failed: ") + e.javaClass.simpleName; showBanner() }
        } finally {
            img.close()
        }
    }

    // ---------- zobrazenie ----------

    private fun show(seen: List<Seen>, w: Int, h: Int, speed: Float?, gap: Float?, visitor: String?) {
        if (isDestroyed) return
        val now = SystemClock.elapsedRealtime()
        if (visitor != null) {
            alarmUntil = now + 5000
            events.add(0, SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date()) + "  " + visitor)
            while (events.size > 30) events.removeAt(events.size - 1)
            if (prefs.flag("zoneSound", true)) beep(ToneGenerator.TONE_PROP_ACK, 350)
            fillEvents()
        }
        overlay.alarm = now < alarmUntil
        overlay.show(seen, w, h)
        val far = seen.maxOfOrNull { it.distance ?: 0f } ?: 0f
        val want = if ((speed ?: 0f) > 4f || far > 23f) 50f else if (far > 9f) 25f else 10f
        if (want >= range) { range = want; rangeAt = now } else if (now - rangeAt > 3000) range = want
        miniRadar?.let { it.range = range; it.show(seen) }
        bigRadar?.let { it.range = range; it.show(seen) }
        if (tab == Tab.RADAR) fillRadarList(seen)
        put(speedText, speed?.let { (it * 3.6f).roundToInt().toString() } ?: "–")
        put(gpsText, if (speed == null) t("hľadám GPS", "no GPS yet") else "km/h")
        status = when {
            gap != null -> t("Malý odstup: ", "Too close: ") + String.format(Locale.GERMANY, "%.1f s", gap)
            tab == Tab.HOME && now < alarmUntil -> t("V zóne: ", "In zone: ") + (events.firstOrNull()?.substringAfter("  ") ?: "")
            overlay.editing -> t("Ťahaj prstom po obraze", "Drag on the picture")
            else -> ""
        }
        if (gap != null && prefs.flag("gapSound", true) && now - lastGapBeep > 4000) {
            lastGapBeep = now
            beep(ToneGenerator.TONE_PROP_BEEP2, 250)
        }
        showBanner()
    }

    private fun beep(kind: Int, ms: Int) {
        try {
            val g = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 90).also { tone = it }
            g.startTone(kind, ms)
        } catch (e: RuntimeException) { /* zvuk nie je dostupný */ }
    }

    private fun put(v: TextView?, s: String) { if (v != null && v.text.toString() != s) v.text = s }

    private fun showBanner() {
        banner?.let { put(it, status); it.visibility = if (status.isEmpty()) View.GONE else View.VISIBLE }
    }

    private fun full() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    private fun at(g: Int, l: Int = 12, tp: Int = 12, r: Int = 12, b: Int = 12, w: Int = -2, h: Int = -2) =
        FrameLayout.LayoutParams(w, h, g).apply { setMargins(px(l), px(tp), px(r), px(b)) }

    private fun round(color: Int, radius: Int = 12, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius * dp
        if (stroke != 0) setStroke(px(if (stroke == EDGE) 1 else 2), stroke)
    }

    private fun label(s: String, size: Float, color: Int = TEXT, face: Typeface = semi) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); typeface = face; includeFontPadding = false
    }

    private fun button(s: String, bg: Int, fg: Int, click: () -> Unit) = label(s, 16f, fg).apply {
        background = round(bg, 9)
        gravity = Gravity.CENTER
        minHeight = px(48)
        minWidth = px(48)
        setPadding(px(16), 0, px(16), 0)
        isClickable = true
        isFocusable = true
        setOnClickListener { click() }
    }

    private fun icon(v: TextView, res: Int, color: Int, side: Boolean) {
        val d = getDrawable(res)!!.mutate()
        d.setTint(color)
        if (side) v.setCompoundDrawablesWithIntrinsicBounds(d, null, null, null) else v.setCompoundDrawablesWithIntrinsicBounds(null, d, null, null)
        v.compoundDrawablePadding = px(if (side) 8 else 2)
    }

    private fun course(s: Seen) = when {
        s.speed == null -> t("meriam…", "measuring…")
        s.still -> t("stojí", "standing")
        s.course < 0 -> t("oproti", "oncoming")
        s.course > 0 -> t("ide tvojím smerom", "going your way")
        else -> t("v pohybe", "moving")
    }

    private fun plateView(s: String): View = LinearLayout(this).apply {
        background = round(WHITE, 4)
        addView(View(this@MainActivity).apply { background = round(0xFF2456B8.toInt(), 4) }, LinearLayout.LayoutParams(px(9), -1))
        addView(label(s, 17f, BG, bold).apply { setPadding(px(6), px(3), px(7), px(3)) })
    }

    private fun buildHud() {
        hud.removeAllViews()
        bigRadar = null; miniRadar = null; zoomText = null; speedText = null; gpsText = null; listBox = null; zonePanel = null
        val wide = resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        overlay.showZone = tab == Tab.HOME
        hud.setBackgroundColor(if (tab == Tab.RADAR) BG else 0)
        overlay.editing = false
        overlay.reserve = if (wide) 84 else if (tab == Tab.DRIVE) 224 else if (tab == Tab.HOME) 312 else 84

        when (tab) {
            Tab.DRIVE -> {
                val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(GLASS, 14, EDGE); setPadding(px(16), px(9), px(16), px(10)) }
                speedText = label("–", 48f, TEXT, bold).also { box.addView(it) }
                gpsText = label("km/h", 13f, MUTED).also { box.addView(it) }
                hud.addView(box, at(Gravity.TOP or Gravity.START))
                zoomText = label("", 20f, TEXT, bold).also {
                    it.background = round(GLASS, 14, EDGE); it.setPadding(px(14), px(10), px(14), px(10))
                    hud.addView(it, at(Gravity.BOTTOM or if (wide) Gravity.CENTER_HORIZONTAL else Gravity.START, b = if (wide) 16 else 88))
                }
                showZoom()
                miniRadar = RadarView(this, false, bold).also {
                    it.background = round(GLASS, 14, EDGE)
                    hud.addView(it, at(Gravity.BOTTOM or Gravity.END, b = if (wide) 12 else 88, w = px(128), h = px(128)))
                }
            }
            Tab.RADAR -> {
                val back = LinearLayout(this).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; setBackgroundColor(BG); isClickable = true }
                val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                listBox = list
                val radar = RadarView(this, true, bold)
                bigRadar = radar
                val sc = ScrollView(this).apply { addView(list); setPadding(px(16), px(16), px(16), 0) }
                if (wide) {
                    back.addView(sc, LinearLayout.LayoutParams(px(330), -1).apply { bottomMargin = px(80) })
                    back.addView(radar, LinearLayout.LayoutParams(0, -1, 1f))
                } else {
                    back.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = px(52) })
                    back.addView(radar, LinearLayout.LayoutParams(-1, 0, 1.3f).apply { bottomMargin = px(84) })
                }
                hud.addView(back, full())
            }
            Tab.HOME -> {
                val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(GLASS, 14, EDGE); setPadding(px(16), px(14), px(16), px(14)) }
                side.addView(label(t("Dnes v zóne", "In the zone today"), 24f, TEXT, bold))
                val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                listBox = list
                side.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, px(if (wide) 130 else 96)).apply { topMargin = px(8) })
                zonePanel = side
                button(t("Nakresliť zónu", "Draw zone"), TEXT, BG) {
                    overlay.editing = true
                    side.visibility = View.GONE
                }.also { side.addView(it, LinearLayout.LayoutParams(-1, px(48)).apply { topMargin = px(8) }) }
                if (wide) hud.addView(side, at(Gravity.TOP or Gravity.END, tp = 72, w = px(220)))
                else hud.addView(side, at(Gravity.BOTTOM or Gravity.START, b = 88, w = -1))
                fillEvents()
            }
        }

        val gear = ImageView(this).apply {
            setImageResource(R.drawable.ic_settings)
            scaleType = ImageView.ScaleType.CENTER
            background = round(if (tab == Tab.RADAR) PANEL else GLASS, 12, EDGE)
            contentDescription = t("Nastavenia", "Settings")
            isFocusable = true
            setOnClickListener { openSettings() }
        }
        hud.addView(gear, at(Gravity.TOP or Gravity.END, w = px(48), h = px(48)))
        banner = label("", 18f, BG).apply {
            background = round(YELLOW); setPadding(px(13), px(11), px(16), px(11)); visibility = View.GONE; icon(this, R.drawable.ic_warn, BG, true)
        }
        hud.addView(banner, at(Gravity.TOP or Gravity.CENTER_HORIZONTAL, tp = if (wide) 12 else 122))
        showBanner()

        val nav = LinearLayout(this).apply { background = round(if (tab == Tab.RADAR) PANEL else GLASS, 14, EDGE); setPadding(px(4), px(4), px(4), px(4)) }
        for ((k, n, pic) in listOf(Triple(Tab.DRIVE, t("Jazda", "Drive"), R.drawable.ic_drive), Triple(Tab.RADAR, "Radar", R.drawable.ic_radar), Triple(Tab.HOME, t("Doma", "Home"), R.drawable.ic_home))) {
            val on = k == tab
            nav.addView(button(n, if (on) TEXT else 0, if (on) BG else TEXT) { if (tab != k) { tab = k; status = ""; alarmUntil = 0; buildHud() } }.apply {
                textSize = 13f
                setPadding(0, px(5), 0, px(5))
                icon(this, pic, if (on) BG else TEXT, false)
            }, LinearLayout.LayoutParams(px(if (wide) 78 else 104), px(54)))
        }
        hud.addView(nav, at(Gravity.BOTTOM or if (wide) Gravity.START else Gravity.CENTER_HORIZONTAL))
    }

    private fun fillEvents() {
        if (tab != Tab.HOME) return
        val l = listBox ?: return
        l.removeAllViews()
        if (events.isEmpty()) l.addView(label(t("Zatiaľ nikto", "Nobody yet"), 15f, MUTED))
        for (e in events) l.addView(label(e, 15f).apply { setPadding(0, px(4), 0, px(4)) })
    }

    private var listAt = 0L
    private fun fillRadarList(seen: List<Seen>) {
        val l = listBox ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - listAt < 400) return
        listAt = now
        l.removeAllViews()
        val near = seen.filter { it.distance != null || it.plate != null }.sortedBy { it.distance ?: 0f }.take(8)
        l.addView(label(t("Okolo teba: ", "Around you: ") + near.size, 26f, TEXT, bold).apply { setPadding(0, 0, 0, px(8)) })
        for (s in near) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(5), 0, px(5)) }
            row.addView(View(this).apply { background = round(s.color, 3) }, LinearLayout.LayoutParams(px(10), px(28)).apply { rightMargin = px(11) })
            val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            words.addView(label(prefs.name(s), 16f).apply { maxLines = 1 })
            words.addView(label(course(s), 13f, MUTED).apply { setPadding(0, px(2), 0, 0) })
            row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            if (prefs.flag("plates", true)) s.plate?.let { row.addView(plateView(it)) }
            row.addView(label(s.speed?.let { kmh(it) } ?: "", 17f, if (s.still) WHITE else GREEN, bold).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(px(66), -2))
            row.addView(label(s.distance?.let { meters(it) } ?: t("blízko", "near"), 21f, TEXT, bold).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(px(52), -2))
            l.addView(row)
        }
    }

    // ---------- nastavenia ----------

    private fun closeSettings() {
        settings?.let { root.removeView(it) }
        settings = null
        buildHud()
    }

    private fun openSettings() {
        val y = (settings as? ScrollView)?.scrollY ?: 0
        settings?.let { root.removeView(it) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sc = ScrollView(this).apply { setBackgroundColor(BG); isClickable = true; isFillViewport = true }
        col.setPadding(px(20) + hud.paddingLeft, px(20) + hud.paddingTop, px(20) + hud.paddingRight, px(28) + hud.paddingBottom)

        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(t("Nastavenia", "Settings"), 28f, TEXT, bold), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(button(if (prefs.sk) "SK" else "EN", PANEL, TEXT) { prefs.sk = !prefs.sk; openSettings() }, LinearLayout.LayoutParams(-2, px(48)).apply { rightMargin = px(8) })
        head.addView(button(t("Hotovo", "Done"), YELLOW, BG) { closeSettings() })
        col.addView(head)

        fun title(s: String) = col.addView(label(s, 18f).apply { setPadding(0, px(24), 0, px(8)) })

        title(t("Čo sledovať", "What to track"))
        val perRow = if (resources.configuration.screenWidthDp > 600) 4 else 2
        for (part in Group.entries.chunked(perRow)) {
            val r = LinearLayout(this)
            for (g in part) {
                val on = g in groups
                r.addView(button(prefs.name(g), if (on) g.color else BG, if (on) BG else TEXT) {
                    prefs.toggle(g); groups = prefs.groups; openSettings()
                }.apply {
                    background = round(if (on) g.color else BG, 10, if (on) g.color else 0xFF7C8F93.toInt())
                    setPadding(px(4), 0, px(4), 0)
                    contentDescription = prefs.name(g) + if (on) t(", zapnuté", ", on") else t(", vypnuté", ", off")
                }, LinearLayout.LayoutParams(0, px(48), 1f).apply { setMargins(0, 0, px(8), px(8)) })
            }
            col.addView(r)
        }

        fun row(key: String, def: Boolean, name: String, info: String, after: () -> Unit = {}) {
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(64) }
            val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            words.addView(label(name, 17f))
            words.addView(label(info, 14f, MUTED).apply { setPadding(0, px(3), px(12), 0) })
            r.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            @Suppress("UseSwitchCompatOrMaterialCode")
            val s = Switch(this).apply { isChecked = prefs.flag(key, def); contentDescription = name; setOnCheckedChangeListener { _, v -> prefs.save(key, v); after() } }
            r.addView(s)
            r.setOnClickListener { s.toggle() }
            col.addView(r)
        }
        title(t("Autá a motorky", "Cars and motorbikes"))
        row("plates", true, t("Čítať ŠPZ", "Read number plates"), t("Naživo zblízka, nič sa neukladá", "Live, at close range, nothing is stored"))
        title(t("Zvuky", "Sounds"))
        row("gapSound", true, t("Zvuk pri malom odstupe", "Sound when too close"), t("Nad 30 km/h, keď je odstup pod 1,2 s", "Above 30 km/h when the gap is under 1.2 s"))
        row("zoneSound", true, t("Zvuk pri vstupe do zóny", "Sound when someone enters the zone"), t("Na obrazovke Doma", "On the Home screen"))

        col.addView(label(t("Rozpoznávanie: ", "Recognition: ") + String.format(Locale.GERMANY, "%.0f", fps) + t("× za sekundu, obraz ", "× per second, picture ") + (analysisUse?.resolutionInfo?.resolution?.toString() ?: "–"), 15f, MUTED).apply { setPadding(0, px(18), 0, 0) })
        val ver = packageManager.getPackageInfo(packageName, 0).versionName
        col.addView(label(t(
            "Metre a rýchlosť sú orientačný odhad, nie overené meradlo. Obraz ostáva v telefóne, ŠPZ sa nikam neukladajú.\n\nVisionC8 $ver · © VESPAL s. r. o.\nRozpoznávanie: YOLOX (Megvii, Apache 2.0) · ŠPZ: ankandrew (MIT) · Písmo: Barlow (OFL)",
            "Distance and speed are estimates, not certified measurements. Video stays on the phone, number plates are never stored.\n\nVisionC8 $ver · © VESPAL s. r. o.\nRecognition: YOLOX (Megvii, Apache 2.0) · Plates: ankandrew (MIT) · Font: Barlow (OFL)"), 14f, MUTED).apply { setPadding(0, px(20), 0, 0); setLineSpacing(0f, 1.2f) })

        sc.addView(col)
        settings = sc
        root.addView(sc, full())
        sc.post { sc.scrollTo(0, y) }
    }
}
