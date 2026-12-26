package com.newlife.tv.player

import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.Rational
import android.util.TypedValue
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.media.AudioManager
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.EditText
import android.os.ParcelFileDescriptor
import com.newlife.tv.data.AllServers
import com.newlife.tv.data.WatchItem
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.annotation.OptIn
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import com.google.gson.Gson
import com.newlife.tv.data.ContentKind
import com.newlife.tv.data.DeviceIdentity
import com.newlife.tv.data.L
import com.newlife.tv.data.MediaEntry
import com.newlife.tv.data.PlayRequest
import com.newlife.tv.data.ProfileStore
import com.newlife.tv.net.Http
import com.newlife.tv.net.Session
import com.newlife.tv.net.IptvProvider
import com.newlife.tv.net.ProviderPool
import com.newlife.tv.net.StreamProbe
import com.newlife.tv.record.RecordingService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * Full-screen player with two engines:
 *  - ExoPlayer (fast start, adaptive quality, DRM)
 *  - VLC (plays nearly every IPTV format and audio codec)
 * In "auto" mode it starts with ExoPlayer and switches to VLC by itself if the stream fails.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    companion object {
        /** the TV / soundbar refused Dolby bitstream once: ExoPlayer decodes the sound to PCM from then on */
        @JvmStatic var pcmAudioNeeded = false
        /** Background thread closing the last VLC player (it holds the video decoder until done). */
        @Volatile var releasing: Thread? = null
        private const val EXTRA_REQ = "req"
        private const val EXTRA_ENTRY = "entry"
        private const val EXTRA_INDEX = "index"
        private const val EXTRA_PROFILE = "profile"
        private const val EXTRA_WATCH = "watch"
        const val ENGINE_EXO = "exo"
        const val ENGINE_VLC = "vlc"
        private const val START_TIMEOUT_MS = 20_000L
        private val gson = Gson()

        fun start(ctx: Context, req: PlayRequest, entry: MediaEntry?, index: Int = -1, profileId: String? = null, watch: WatchItem? = null) {
            val i = Intent(ctx, PlayerActivity::class.java)
                .putExtra(EXTRA_WATCH, watch?.let { gson.toJson(it) })
                .putExtra(EXTRA_REQ, gson.toJson(req))
                .putExtra(EXTRA_ENTRY, entry?.let { gson.toJson(it) })
                .putExtra(EXTRA_INDEX, index)
                .putExtra(EXTRA_PROFILE, profileId)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        }
    }

    // ------------------------------------------------------------------ engines
    private interface Engine {
        val name: String
        val view: View
        fun play(r: PlayRequest)
        fun release()
        fun setPlaying(play: Boolean)
        fun isPlaying(): Boolean
        fun seekBy(ms: Long)
        fun position(): Long
        fun duration(): Long
        fun setResize(idx: Int)
        fun videoSize(): Pair<Int, Int>
        fun tracks(kind: Int) // 0 = video, 1 = audio, 2 = subtitles
        fun seekTo(ms: Long)
        fun setSpeed(speed: Float)
        /** false when the engine cannot do it (ExoPlayer has no audio / subtitle delay). */
        fun setAudioDelay(ms: Long): Boolean
        fun setSubtitleDelay(ms: Long): Boolean
        fun addSubtitle(file: File): Boolean
        /** false while a video track exists but no picture has been drawn yet. */
        fun hasPicture(): Boolean = true
        /** Video codec / decoder / colour details (stream info). */
        fun decoderInfo(): String = ""
        /** One short line: frames drawn / dropped (shown on screen for 4K channels). */
        fun stats(): String = ""
        /** Frame rate written in the stream (0 = unknown). */
        fun sourceFps(): Float = 0f
        /** Pictures drawn so far (-1 = this player cannot count them). */
        fun framesCount(): Int = -1
    }

    /** What is being watched (movies / episodes: resume position; channels: recently watched). */
    private var watch: WatchItem? = null
    private var resumed = false
    private var speed = 1f
    private var audioDelayMs = 0L
    private var subDelayMs = 0L
    private var sleepJob: Job? = null
    private var sleepAt = 0L
    private var digits = ""
    private var digitJob: Job? = null
    /** Links prepared in advance for the neighbouring channels: zap position -> (time, link). */
    private val prefetched = HashMap<Int, Pair<Long, PlayRequest>>()
    private var prefetchJob: Job? = null

    private val pickSubtitle = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) {
                runCatching {
                    val name = (uri.lastPathSegment ?: "sub").substringAfterLast('/').replace(Regex("[^\\w.\\-]"), "_")
                    val ext = name.substringAfterLast('.', "srt").lowercase().takeIf { it.length in 2..4 } ?: "srt"
                    val out = File(File(cacheDir, "subs").apply { mkdirs() }, "sub_${System.currentTimeMillis()}.$ext")
                    contentResolver.openInputStream(uri)!!.use { inp -> out.outputStream().use { inp.copyTo(it) } }
                    out
                }.getOrNull()
            }
            applySubtitle(f)
        }
    }

    /** Server of the item being played (may differ from the home screen's server). */
    private var prov: IptvProvider? = null
    /** Zap-list positions already tried as a backup for the current channel. */
    private val failTried = HashSet<Int>()

    private lateinit var container: FrameLayout
    private lateinit var overlay: LinearLayout
    private lateinit var info: TextView
    private lateinit var zapInfo: TextView
    private lateinit var spinner: ProgressBar
    private lateinit var firstButton: Button
    private var playButton: Button? = null
    private var recButton: Button? = null
    private var engineButton: Button? = null

    private var engine: Engine? = null
    private var engineKind = ENGINE_EXO
    private val tried = mutableSetOf<String>()
    private var forceHls = false
    private var uaSearched = false
    /** Next alternate link to try (other server address / file type). */
    private var altIndex = 0
    /** Alternate links of the item being opened (taken from its first link). */
    private var altList: List<String>? = null
    private var ready = false
    private var req: PlayRequest? = null
    private var entry: MediaEntry? = null
    private var index = -1
    private var retries = 0
    private var resizeIdx = 0
    private var qualityLabel = ""
    private var nowProgram = ""
    private var recordingId: String? = null
    private var keepAliveJob: Job? = null
    private var startJob: Job? = null
    private var hideJob: Job? = null
    private var tickJob: Job? = null
    private var hideZapJob: Job? = null
    private var errorDialog: AlertDialog? = null
    private lateinit var osd: TextView
    private lateinit var clock: TextView
    private var clockJob: Job? = null
    private var osdJob: Job? = null
    private var zoom = 1f
    private var swipeAcc = 0f
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    /** VLC waits for its whole cache before starting: keep it short for fast channel changes. */
    private val vlcCache get() = if (isLive) bufferMs.coerceIn(1000, 4000) else bufferMs.coerceIn(1500, 8000)
    private val bufferMs get() = (ProfileStore.settings.value.bufferSeconds.coerceIn(2, 120) * 1000).coerceAtLeast(2500)
    private val resizeNames get() = listOf(L.t("ملاءمة", "Fit"), L.t("ملء الشاشة", "Stretch"), L.t("تكبير", "Zoom"), L.t("عرض كامل", "Fit width"))
    private val isLive get() = req?.isLive == true || (entry?.kind == ContentKind.LIVE && req?.url?.startsWith("file") != true)

    // ------------------------------------------------------------------ setup
    override fun onCreate(savedInstanceState: Bundle?) {
        runCatching { AvSync.load(this) }
        if (!pcmAudioNeeded) pcmAudioNeeded = runCatching { getSharedPreferences("audio_out", MODE_PRIVATE).getBoolean("pcm", false) }.getOrDefault(false)
        super.onCreate(savedInstanceState)
        ProfileStore.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        resizeIdx = ProfileStore.settings.value.resizeMode.coerceIn(0, 3)
        zoom = ProfileStore.settings.value.videoScale.takeIf { it in 0.5f..3f } ?: 1f
        buildUi()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        rootView = root
        container = FrameLayout(this)
        root.addView(container, FrameLayout.LayoutParams(-1, -1))
        // picture size chosen last time (e.g. 95% for TVs that cut the edges)
        container.scaleX = zoom
        container.scaleY = zoom
        // picture brightness (TV boxes: the screen brightness cannot change over HDMI, so a dark layer dims the picture)
        dimView = View(this).apply {
            setBackgroundColor(Color.BLACK); isFocusable = false
            alpha = 1f - ProfileStore.settings.value.videoBrightness.coerceIn(0.3f, 1f)
        }
        root.addView(dimView, FrameLayout.LayoutParams(-1, -1))

        // transparent layer that toggles the controls on tap (touch screens)
        // gestures: tap = controls, pinch = zoom, double tap = zoom 150%/100%,
        // swipe up/down right half = volume, left half = brightness, swipe left/right = next/previous channel
        val touch = View(this).apply { isFocusable = false }
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean { setZoom(zoom * detector.scaleFactor, save = false); return true }
            override fun onScaleEnd(detector: ScaleGestureDetector) { setZoom(zoom) }
        })
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { swipeAcc = 0f; return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (overlay.visibility == View.VISIBLE) hideOverlay() else showOverlay(); return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean { setZoom(if (zoom > 1.01f) 1f else 1.5f); return true }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                val start = e1 ?: return false
                if (scaleDetector.isInProgress || e2.pointerCount > 1) return false
                if (kotlin.math.abs(e2.y - start.y) < kotlin.math.abs(e2.x - start.x)) return false
                swipeAcc += distanceY
                val step = dp(28).toFloat()
                while (kotlin.math.abs(swipeAcc) >= step) {
                    val dir = if (swipeAcc > 0) 1 else -1
                    if (start.x > touch.width / 2f) adjustVolume(dir) else adjustBrightness(dir * 0.06f)
                    swipeAcc -= dir * step
                }
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                val start = e1 ?: return false
                val dx = e2.x - start.x
                if (kotlin.math.abs(velocityX) > 1200 && kotlin.math.abs(dx) > dp(100) && kotlin.math.abs(dx) > 2 * kotlin.math.abs(e2.y - start.y)) {
                    zap(if (dx < 0) +1 else -1); return true
                }
                return false
            }
        })
        touch.setOnTouchListener { _, ev -> scaleDetector.onTouchEvent(ev); gestures.onTouchEvent(ev); true }
        root.addView(touch, FrameLayout.LayoutParams(-1, -1))

        spinner = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(spinner, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))

        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        info = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; setTypeface(typeface, Typeface.BOLD); maxLines = 3
        }
        overlay.addView(info)
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun add(label: String, action: () -> Unit): Button = Button(this).apply {
            text = label; isAllCaps = false; textSize = 13f
            // yellow frame = where the remote is (like the main screens)
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.StateListDrawable().apply {
                fun box(fill: Int, stroke: Int, w: Int) = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat(); setColor(fill); if (w > 0) setStroke(w, stroke)
                }
                addState(intArrayOf(android.R.attr.state_focused), box(0x66FFD54F, 0xFFFFC107.toInt(), dp(3)))
                addState(intArrayOf(android.R.attr.state_pressed), box(0x88FFD54F.toInt(), 0xFFFFC107.toInt(), dp(3)))
                addState(intArrayOf(), box(0x44FFFFFF, 0, 0))
            }
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minHeight = dp(40); minimumHeight = dp(40)
            setOnClickListener { scheduleHide(); action() }
            buttons.addView(this, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        add(L.t("⏮ السابقة", "⏮ Prev")) { zap(-1) }
        playButton = add("❚❚") { togglePlay() }
        firstButton = playButton!!
        add(L.t("التالية ⏭", "Next ⏭")) { zap(+1) }
        add("🔉 −") { adjustVolume(-1) }
        add("🔊 +") { adjustVolume(+1) }
        add("🔇") { toggleMute() }
        add("🔍 +") { setZoom(zoom + 0.1f) }
        add("🔍 −") { setZoom(zoom - 0.1f) }
        add("-10s") { engine?.seekBy(-10_000) }
        add("+10s") { engine?.seekBy(10_000) }
        engineButton = add("VLC") { switchEngine() }
        add(L.t("📐 الإطار", "📐 Frame")) { frameDialog() }
        // black picture with sound on some boxes: the other player usually shows it
        add(L.t("🧹 نسيان المشغل المحفوظ لهذه القناة", "🧹 Forget the saved player for this item")) {
            req?.let { PlayMemory.forget(this, it) }
            Toast.makeText(this, "✓", Toast.LENGTH_SHORT).show()
        }
        add(L.t("🔄 تبديل المشغل", "🔄 Switch player")) {
            val r = req
            if (r != null) {
                val next = if (engineKind == ENGINE_EXO) ENGINE_VLC else ENGINE_EXO
                val pos = engine?.position() ?: 0L
                Toast.makeText(this, L.t("التشغيل بـ ", "Playing with ") + (if (next == ENGINE_VLC) "VLC" else "ExoPlayer"), Toast.LENGTH_SHORT).show()
                tried.clear()
                startPlayback(r, next)
                if (!isLive && pos > 3000) lifecycleScope.launch { delay(2500); engine?.seekBy(pos - (engine?.position() ?: 0L)) }
            }
        }
        add(L.t("🔊⏱ مزامنة الصوت", "🔊⏱ Audio sync")) { avSyncDialog() }
        // screen capture: mode A only (or to stop a video that is still recording)
        if (!ProfileStore.settings.value.adminHidden || com.newlife.tv.record.ScreenCapture.recording)
            add(L.t("📸 تصوير الشاشة", "📸 Screen capture")) { captureDialog() }
        add("☀ −") { setVideoBrightness(-0.1f) }
        add("☀ +") { setVideoBrightness(+0.1f) }
        add(L.t("ℹ معلومات تشغيل/إغلاق", "ℹ Info on/off")) {
            val on = !ProfileStore.settings.value.playerInfoLine
            ProfileStore.updateSettings { it.copy(playerInfoLine = on) }
            if (!on) dbg.visibility = View.GONE
            showOsd(if (on) L.t("ℹ سطر المعلومات: يعمل", "ℹ Info line: on") else L.t("ℹ سطر المعلومات: مغلق", "ℹ Info line: off"))
        }
        add(L.t("⚙ المزيد", "⚙ More")) { moreDialog() }
        buildVodBar(root)
        add(L.t("خيارات", "Options")) { optionsDialog() }
        add(L.t("الجودة", "Quality")) { engine?.tracks(0) }
        add(L.t("الصوت", "Audio")) { engine?.tracks(1) }
        add(L.t("الترجمة", "Subtitles")) { engine?.tracks(2) }
        add(L.t("أبعاد الصورة", "Aspect")) { cycleResize() }
        add(L.t("صورة في صورة", "PiP")) { enterPip() }
        recButton = add(L.t("تسجيل", "Record")) { recordDialog() }
        if (ProfileStore.settings.value.adminHidden) recButton?.visibility = View.GONE
        add(L.t("مشغل خارجي", "External player")) { req?.let { ExternalPlayer.open(this, it) } }
        add(L.t("المفضلة", "Favorite")) { toggleFav() }
        add(L.t("فحص الرابط", "Check link")) { showErrorDialog(L.t("فحص يدوي للرابط", "Manual link check"), manual = true) }
        overlay.addView(HorizontalScrollView(this).apply { isFillViewport = true; addView(buttons) })
        root.addView(overlay, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        zapInfo = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 22f; setBackgroundColor(0xB3000000.toInt())
            setPadding(dp(20), dp(10), dp(20), dp(10)); visibility = View.GONE
        }
        root.addView(zapInfo, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(60) })
        osd = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 26f; setTypeface(typeface, Typeface.BOLD)
            setBackgroundColor(0xB3000000.toInt()); setPadding(dp(24), dp(12), dp(24), dp(12)); visibility = View.GONE
        }
        root.addView(osd, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        clock = TextView(this).apply {
            setTextColor(0xE6FFFFFF.toInt()); textSize = 13f; setTypeface(typeface, Typeface.BOLD)
            setBackgroundColor(0x66000000); setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = if (ProfileStore.settings.value.playerClock) View.VISIBLE else View.GONE
        }
        root.addView(clock, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(8); marginEnd = dp(8) })
        dbg = TextView(this).apply {
            setTextColor(0xFFFFE082.toInt()); textSize = 13f
            setBackgroundColor(0x99000000.toInt()); setPadding(dp(10), dp(4), dp(10), dp(4)); visibility = View.GONE
        }
        root.addView(dbg, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(8); marginStart = dp(8) })
        volumeControlStream = AudioManager.STREAM_MUSIC
        val st0 = ProfileStore.settings.value
        isMobile = DeviceProfile.mode(this, st0) == DeviceProfile.MOBILE
        if (isMobile) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (isMobile || st0.touchGestures) setupGestures(root)
        setContentView(root)
        startClock()
        startDebugLine()
    }

    private fun handleIntent(intent: Intent) {
        val r = intent.getStringExtra(EXTRA_REQ)?.let { gson.fromJson(it, PlayRequest::class.java) } ?: run { finish(); return }
        entry = intent.getStringExtra(EXTRA_ENTRY)?.let { gson.fromJson(it, MediaEntry::class.java) }
        index = intent.getIntExtra(EXTRA_INDEX, -1)
        prov = ProviderPool.peek(intent.getStringExtra(EXTRA_PROFILE)) ?: Session.provider
        saveWatch()
        watch = intent.getStringExtra(EXTRA_WATCH)?.let { gson.fromJson(it, WatchItem::class.java) }
            ?: entry?.takeIf { it.kind != ContentKind.LIVE }?.let { e -> realOwner(e)?.let { (pid, inner) -> WatchItem(pid, inner) } }
        tooBigShown = false
        useTunnel = false; externalTried = false; beyondShown = false; hlsDowngradeTried = false
        chainDone = false; extQueue = null; extTried.clear()
        resumed = false; speed = 1f; audioDelayMs = 0; subDelayMs = 0
        prefetched.clear()
        failTried.clear()
        newSession()
        startPlayback(r, null)
    }

    private fun newSession() {
        stopTimeshift()
        retries = 0; liveIoRetries = 0; forceHls = false; uaSearched = false; tried.clear(); altIndex = 0; altList = null
        errorDialog?.dismiss(); errorDialog = null
    }

    // ---------------------------------------------------------------- playback
    private fun preferredEngine(r: PlayRequest): String {
        val mode = ProfileStore.settings.value.playerEngine
        // 4K / 8K channels: the Doctor channel test showed their picture with plain ExoPlayer
        // (VLC and the direct mode stay black on this kind of box) -> always start there
        if (r.isLive && isUhdTitle(r)) return ENGINE_EXO
        when (PlayMemory.get(this, r)) {
            ENGINE_VLC -> return ENGINE_VLC
            ENGINE_EXO -> return ENGINE_EXO
            PlayMemory.EXO_TUNNEL -> { useTunnel = true; return ENGINE_EXO }
        }
        return when {
            // movies / episodes: VLC shows the picture of 4K / 8K files on boxes where ExoPlayer gives
            // sound only (Allwinner); ExoPlayer stays as the fallback. "ExoPlayer" chosen in the settings is kept.
            !r.isLive && r.url.startsWith("http") && mode != ENGINE_EXO -> ENGINE_VLC
            mode == ENGINE_VLC -> ENGINE_VLC
            mode == ENGINE_EXO -> ENGINE_EXO
            needsVlc(r.url) || needsVlc(r.title) -> ENGINE_VLC
            else -> ENGINE_EXO
        }
    }

    /** Formats / protocols ExoPlayer does not open: they go straight to VLC (no waiting for a failure). */
    private fun needsVlc(url: String): Boolean {
        val u = url.lowercase().trim()
        val scheme = u.substringBefore("://", "")
        if (scheme in setOf("mms", "mmsh", "mmst", "udp", "rtp", "smb", "ftp", "sftp", "srt", "dvb", "bluray", "dvd")) return true
        val path = u.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('/').substringAfterLast('.', "")
        return ext in setOf("avi", "wmv", "asf", "flv", "f4v", "rm", "rmvb", "vob", "divx", "xvid", "mpg", "mpeg", "m2v",
            "ogm", "3g2", "dv", "wtv", "dvr-ms", "iso", "mxf", "nsv", "ram", "amv", "m2p", "ps", "evo", "ape", "wv", "dts", "ac3", "mka")
    }

    private fun startPlayback(r: PlayRequest, kind: String?) {
        val mem = if (kind == null && !r.url.startsWith("http://127.0.0.1")) PlayMemory.get(this, r) else null
        if (mem != null && mem.startsWith(PlayMemory.EXTERNAL + ":")) {
            val pkg = mem.substringAfter(':')
            if (ExternalPlayer.isInstalled(this, pkg)) {
                Toast.makeText(this, L.t("تعمل في ", "Works in ") + ExternalPlayer.label(pkg) + L.t(" — فتحها هناك", " — opening it"), Toast.LENGTH_SHORT).show()
                runCatching { startActivity(ExternalPlayer.intentFor(r, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                finish()
                return
            }
        }
        // the previous VLC is still closing (it holds the video decoder): start once it is free
        val rel = releasing
        if (rel != null && rel.isAlive) {
            spinner.visibility = View.VISIBLE
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { runCatching { rel.join(4000) } }
                releasing = null
                if (!isFinishing && !isDestroyed) startPlayback(r, kind)
            }
            return
        }
        com.newlife.tv.ui.PreviewRegistry.stopAll()
        if (!r.url.startsWith("http://127.0.0.1")) Session.lastPlay = r
        // 4K / 8K named channels and movies: switch the box output before the picture arrives
        if (Regex("(?i)(\\b(4k|8k|uhd|2160p?|3840p?|4320p?|8192p?)\\b)").containsMatchIn(r.title + " " + (entry?.title ?: ""))) matchDisplay(3840, 2160)
        if (altList == null) altList = com.newlife.tv.net.Alternates.get(r.url)
        req = r
        ready = false
        playStartedAt = System.currentTimeMillis()
        val k = kind ?: preferredEngine(r)
        engine?.release()
        engine = null
        container.removeAllViews()
        val e: Engine = try {
            if (k == ENGINE_VLC) VlcEngine() else ExoEngine()
        } catch (t: Throwable) {
            Toast.makeText(this, "${t.javaClass.simpleName}: ${t.message}", Toast.LENGTH_LONG).show()
            if (k == ENGINE_VLC) ExoEngine() else VlcEngine()
        }
        engineKind = if (e is VlcEngine) ENGINE_VLC else ENGINE_EXO
        tried += engineKind
        engine = e
        container.addView(e.view, FrameLayout.LayoutParams(-1, -1))
        engineButton?.text = if (engineKind == ENGINE_VLC) "ExoPlayer" else "VLC"
        spinner.visibility = View.VISIBLE
        qualityLabel = ""
        com.newlife.tv.data.ErrorLog.step("${e.name} ${if (r.isLive) "live" else "vod"}: ${r.title} | ${r.url}")
        try {
            e.play(r)
            e.setResize(resizeIdx)
        } catch (t: Throwable) {
            onEngineError("${e.name}: ${t.message ?: t.javaClass.simpleName}", containerIssue = false)
            return
        }
        startFpsMatch()
        startJob?.cancel()
        startJob = lifecycleScope.launch {
            val wait = if (isLive) START_TIMEOUT_MS else START_TIMEOUT_MS + 5_000
            delay(wait)
            if (!ready) onEngineError(L.t("لم تبدأ الصورة خلال ${wait / 1000} ثانية", "No picture after ${wait / 1000} seconds") + " (${e.name})", containerIssue = isLive)
        }
        nowProgram = ""
        updateInfo()
        loadNowProgram()
        startKeepAlive()
    }

    private fun onReady() {
        if (ready) return
        ready = true
        startJob?.cancel()
        spinner.visibility = View.GONE
        updateInfo()
        if (speed != 1f) engine?.setSpeed(speed)
        if (audioDelayMs != 0L) engine?.setAudioDelay(audioDelayMs)
        if (subDelayMs != 0L) engine?.setSubtitleDelay(subDelayMs)
        if (!isLive) showOverlay()
        resumeIfSaved()
        rememberChannel()
        prefetchNeighbours()
        watchProgress()
    }

    /**
     * Movies: some players say "playing" before any picture arrives. If the time does not move
     * for 20 seconds, it is treated as a failure so the next link / player is tried.
     */
    private fun watchProgress() {
        val eng = engine ?: return
        if (!isLive) lifecycleScope.launch {
            val start = eng.position()
            delay(20_000)
            if (engine === eng && !isFinishing && eng.isPlaying() && eng.position() <= start + 500) {
                ready = false
                onEngineError(L.t("الفيلم لا يتقدم (لا تصل بيانات)", "The movie does not move (no data)") + " (${eng.name})", false)
            }
        }
        // picture confirmed after a while: remember the player that works for this item
        lifecycleScope.launch {
            delay(12_000)
            val r = req
            // VLC and the direct (tunneled) mode cannot tell a black screen from a picture:
            // remembering them kept channels black for good -> only a counted ExoPlayer picture
            // (live) is remembered; VLC only for movies
            if (r != null && engine === eng && eng.isPlaying() && eng.hasPicture() && tsReq == null) {
                if (eng is ExoEngine && !eng.tunneled && eng.framesDrawn() > 0) PlayMemory.put(this@PlayerActivity, r, ENGINE_EXO)
                else if (eng is VlcEngine && !r.isLive) PlayMemory.put(this@PlayerActivity, r, ENGINE_VLC)
            }
        }
        // live channel whose picture really is black (provider stopped it / "event only" channel):
        // the frames are drawn but they are black -> tell the user instead of a silent black screen
        if (isLive) lifecycleScope.launch {
            delay(10_000)
            suspend fun black(): Boolean {
                val e = engine as? ExoEngine ?: return false
                if (e !== eng || e.tunneled || e.framesDrawn() < 30) return false
                val lum = kotlinx.coroutines.suspendCancellableCoroutine<Float?> { c -> e.sampleBrightness { if (c.isActive) c.resumeWith(Result.success(it)) } }
                return lum != null && lum < 0.06f
            }
            if (black()) {
                delay(5_000)   // not a fade between two programmes
                if (black() && !isFinishing) {
                    com.newlife.tv.data.ErrorLog.log("player", "Source sends a black picture", req?.title ?: "")
                    showOsd(L.t("📴 القناة لا تبث صورة حالياً من المزوّد\n(متوقفة أو تعمل وقت الحدث فقط)",
                        "📴 This channel sends no picture right now\n(stopped by the provider or event-only)"), 8000)
                }
            }
        }
        // sound but black screen (decoder gives no picture on this box): try the other player
        lifecycleScope.launch {
            delay(9_000)
            if (engine === eng && !isFinishing && !tooBigShown && eng.isPlaying() && eng.position() > 2000 && !eng.hasPicture()) {
                noPicture(eng)
            }
        }
    }

    /** Server and original entry of [e] (entries of the "all servers" mode carry their server in the id). */
    private fun realOwner(e: MediaEntry): Pair<String, MediaEntry>? {
        val pid = prov?.profile?.id ?: return null
        return if (pid == AllServers.ID) AllServers.unwrap(e) else pid to e
    }

    private fun resumeIfSaved() {
        if (resumed || isLive) return
        resumed = true
        val w = watch ?: return
        if (!ProfileStore.settings.value.resumePlayback) return
        val saved = ProfileStore.findHistory(w.key) ?: return
        if (saved.position < 30_000 || (saved.duration > 0 && saved.position > saved.duration * 0.95)) return
        // watched before: ask — continue / from the start / exit
        engine?.setPlaying(false)
        val items = arrayOf(
            L.t("▶ تكملة من ", "▶ Continue from ") + fmt(saved.position) + (if (saved.duration > 0) " / " + fmt(saved.duration) else ""),
            L.t("⏮ العرض من البداية", "⏮ Play from the start"),
            L.t("✖ خروج", "✖ Exit"),
        )
        AlertDialog.Builder(this).setTitle(req?.title ?: entry?.title ?: "")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> { engine?.seekTo(saved.position); engine?.setPlaying(true); showOverlay() }
                    1 -> { engine?.seekTo(0); engine?.setPlaying(true); showOverlay() }
                    else -> finish()
                }
            }
            .setOnCancelListener { engine?.seekTo(saved.position); engine?.setPlaying(true) }
            .show()
    }

    /** Remembers how far a movie / episode was watched (for "continue watching"). */
    private fun saveWatch() {
        val w = watch ?: return
        val eng = engine ?: return
        if (isLive || !ready) return
        val dur = eng.duration(); val pos = eng.position()
        if (dur < 60_000 || pos < 5_000) return
        ProfileStore.putHistory(w.copy(position = pos, duration = dur))
    }

    private fun rememberChannel() {
        val e = entry ?: return
        if (!isLive || e.kind != ContentKind.LIVE) return
        val (pid, inner) = realOwner(e) ?: return
        ProfileStore.putHistory(WatchItem(pid, inner))
    }

    // ------------------------------------------------------------------ fast zapping
    /** Prepares the links of the previous / next channels so zapping starts at once. */
    private fun prefetchNeighbours() {
        if (!isLive || !ProfileStore.settings.value.fastZap) return
        val list = Session.zapList
        if (list.size < 2) return
        val pos = currentZapPos().takeIf { it >= 0 } ?: return
        prefetchJob?.cancel()
        prefetchJob = lifecycleScope.launch {
            for (d in intArrayOf(1, -1)) {
                val i = ((pos + d) % list.size + list.size) % list.size
                val owner = Session.zapOwners.getOrNull(i)
                val p = (if (owner != null) ProviderPool.peek(owner) else prov) ?: continue
                // Stalker links carry short-lived tokens: always asked at the moment of zapping
                if (p.profile.type == com.newlife.tv.data.ProfileType.STALKER) continue
                if (p.profile.id == AllServers.ID) {
                    val realPid = AllServers.owner(list[i].id)
                    if (realPid == null || ProfileStore.profile(realPid)?.type == com.newlife.tv.data.ProfileType.STALKER) continue
                }
                val r = runCatching {
                    if (owner != null) ProviderPool.resolve(this@PlayerActivity, owner, list[i]) else p.resolve(list[i])
                }.getOrNull() ?: continue
                prefetched[i] = System.currentTimeMillis() to r
            }
        }
    }

    private fun takePrefetched(i: Int): PlayRequest? {
        val (t, r) = prefetched.remove(i) ?: return null
        return if (System.currentTimeMillis() - t < 45_000) r else null
    }

    private fun onBuffering(buffering: Boolean) {
        spinner.visibility = if (buffering) View.VISIBLE else View.GONE
    }

    private val liveEnds = ArrayList<Long>()
    /** ExoPlayer in tunneled mode (set after a black picture, or for 4K / 8K titles). */
    private var useTunnel = false
    /** network reconnects of ExoPlayer for the current 4K channel (before trying VLC) */
    private var liveIoRetries = 0
    /** sound decoded on the box (no Dolby bitstream): kept until the app closes once needed */
    private var pcmAudio: Boolean
        get() = pcmAudioNeeded
        set(v) { pcmAudioNeeded = v }
    private var externalTried = false

    private fun isUhdTitle(r: PlayRequest) =
        Regex("(?i)\\b(4k|8k|uhd|2160p?|3840p?|4320p?|8192p?)\\b").containsMatchIn(r.title + " " + (entry?.title ?: ""))

    /**
     * Sound but black picture: 1) ExoPlayer tunneled  2) the other player  3) the preferred
     * external player (e.g. Vimu) if one is chosen in the settings.
     */
    private fun noPicture(eng: Engine) {
        val r = req ?: return
        ready = false
        // order: the other player first (its picture can be checked), the direct mode last
        val other = if (engineKind == ENGINE_EXO) ENGINE_VLC else ENGINE_EXO
        if (other !in tried) {
            Toast.makeText(this, L.t("صوت بدون صورة — التشغيل بـ ", "No picture — playing with ") + (if (other == ENGINE_VLC) "VLC" else "ExoPlayer"), Toast.LENGTH_SHORT).show()
            tried += engineKind
            retryLater { startPlayback(r, other) }
            return
        }
        if (!useTunnel) {
            useTunnel = true
            showOsd(L.t("🎞 صوت بدون صورة — تجربة الوضع المباشر للصورة…", "🎞 No picture — trying the direct video path…"))
            engine?.release(); engine = null
            lifecycleScope.launch { delay(800); if (!isFinishing && req === r) startPlayback(r, ENGINE_EXO) }
            // the direct mode cannot report its picture: after 12 s the user decides (message stays)
            lifecycleScope.launch {
                delay(12_000)
                if (!isFinishing && req === r && engine != null)
                    Toast.makeText(this@PlayerActivity, L.t("لا صورة؟ اضغط OK ← 🔄 تبديل المشغل، أو رجوع", "No picture? OK → 🔄 Switch player, or Back"), Toast.LENGTH_LONG).show()
            }
            return
        }
        externalTried = true
        if (ProfileStore.settings.value.autoExternal) startExternalChain(L.t("صوت بدون صورة", "Sound but no picture"))
        else notSuitable(L.t("صوت بدون صورة", "Sound but no picture"))
    }

    /**
     * A live channel that was playing and was cut by the server (it happens often with IPTV):
     * reconnect quietly to the same channel instead of showing an error. After 6 cuts in
     * 2 minutes the normal error handling takes over.
     */
    private fun liveEnded() {
        // saved (timeshift) playback reached the end of what was saved: back to live
        if (tsReq != null) { goLive(); return }
        val r = req ?: return
        val now = System.currentTimeMillis()
        liveEnds.removeAll { now - it > 120_000 }
        if (ready && liveEnds.size < 6) {
            liveEnds += now
            showOsd(L.t("🔄 إعادة الاتصال بالقناة…", "🔄 Reconnecting…"))
            val kind = engineKind
            ready = false
            engine?.release(); engine = null
            spinner.visibility = View.VISIBLE
            lifecycleScope.launch { delay(1500); if (!isFinishing && !isDestroyed && req === r) startPlayback(r, kind) }
            return
        }
        onEngineError(L.t("انتهى البث من الخادم", "Stream ended by the server"), false)
    }

    private var beyondShown = false

    // ================================================================ automatic external players
    // the result itself is not used (some players answer at once); the return to this screen is
    private val extResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    private var extLeft = false
    private var extQueue: ArrayDeque<String>? = null
    private var extCurrent = ""
    private var extStart = 0L
    private val extTried = ArrayList<String>()
    private var chainReason = ""
    private var chainDone = false

    /**
     * The app's players (ExoPlayer, direct mode, VLC) did not show this item: try every installed
     * external player one after the other (Vimu, Just Player, Nova, VLC app, mpv, MX). A player
     * that is closed again within 25 s is taken as "did not work" and the next one opens; one
     * that was watched longer is remembered for this item. If none works: not suitable for this device.
     */
    private fun startExternalChain(reason: String) {
        if (chainDone) { notSuitable(reason); return }
        chainDone = true
        chainReason = reason
        val pref = ProfileStore.settings.value.externalPackage
        val list = (listOf(pref) + ExternalPlayer.CHAIN).filter { it.isNotBlank() && ExternalPlayer.isInstalled(this, it) }.distinct()
        if (list.isEmpty()) { notSuitable(reason); return }
        engine?.release(); engine = null
        container.removeAllViews()
        spinner.visibility = View.GONE
        extQueue = ArrayDeque(list)
        nextExternal()
    }

    private fun nextExternal() {
        val q = extQueue ?: return
        val r = req ?: return
        val pkg = q.removeFirstOrNull()
        if (pkg == null) { extQueue = null; notSuitable(chainReason); return }
        extCurrent = pkg
        extTried += ExternalPlayer.label(pkg)
        Toast.makeText(this, L.t("تجربة المشغل: ", "Trying player: ") + ExternalPlayer.label(pkg) +
            L.t("  — إذا لم تظهر الصورة اضغط رجوع", "  — if no picture, press Back"), Toast.LENGTH_LONG).show()
        extStart = System.currentTimeMillis()
        extLeft = false
        try { extResult.launch(ExternalPlayer.intentFor(r, pkg)) } catch (_: Exception) { nextExternal() }
    }

    /** Back on this screen after an external player (called from onStart). */
    private fun onExternalReturned() {
        if (extQueue == null || !extLeft) return
        extLeft = false
        val watched = System.currentTimeMillis() - extStart
        val r = req
        if (watched >= 25_000 && r != null) {
            // it was watched: this player works for this item
            PlayMemory.put(this, r, PlayMemory.EXTERNAL + ":" + extCurrent)
            extQueue = null
            finish()
            return
        }
        nextExternal()
    }

    /** Every player was tried: the item does not suit this device. */
    private fun notSuitable(reason: String) {
        if (isFinishing) return
        val r = req
        val tried = (listOf("ExoPlayer", "ExoPlayer (direct)", "VLC") + extTried).distinct()
        com.newlife.tv.data.ErrorLog.log("player", L.t("غير مناسب لمواصفات الجهاز: ", "Not suitable for this device: ") + (r?.title ?: ""),
            reason + "\n" + tried.joinToString(", "))
        val e = entry
        val b = AlertDialog.Builder(this)
            .setTitle(L.t("⚠ غير مناسب لمواصفات جهازك", "⚠ Not suitable for your device"))
            .setMessage(L.t(
                "جُرّبت كل المشغلات المتاحة ولم تظهر الصورة:\n${tried.joinToString(" • ")}\n\nالسبب: $reason\n\nأقصى ما يعرضه جهازك وتلفزيونك: ${DeviceCaps.bestHeight(this)}p.\nاختر نسخة أخرى من نفس القناة أو الفيلم (FHD / HD).",
                "All available players were tried, no picture:\n${tried.joinToString(" • ")}\n\nReason: $reason\n\nYour box + TV show up to ${DeviceCaps.bestHeight(this)}p.\nPick another version (FHD / HD)."))
            .setNegativeButton(L.t("رجوع", "Back")) { _, _ -> finish() }
        if (e != null) b.setPositiveButton(L.t("🔍 نسخ أخرى", "🔍 Other versions")) { _, _ -> Session.findBetterFor = e; finish() }
        if (!chainDone && ExternalPlayer.CHAIN.any { ExternalPlayer.isInstalled(this, it) })
            b.setNeutralButton(L.t("▶ جرّب المشغلات الخارجية", "▶ Try external players")) { _, _ -> startExternalChain(reason) }
        runCatching { b.show().getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
    }

    private var hlsDowngradeTried = false
    private var isMobile = false
    private var gestureLabel: TextView? = null

    /**
     * Phone touch controls: tap = show / hide controls; double tap left / right = -10 s / +10 s
     * (live: timeshift 30 s); swipe up / down on the right = volume, on the left = brightness;
     * pinch = zoom the picture.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupGestures(root: FrameLayout) {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val label = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 22f; setBackgroundColor(0x88000000.toInt())
            setPadding(dp(18), dp(10), dp(18), dp(10)); visibility = View.GONE
        }
        gestureLabel = label
        root.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        var startY = 0f; var startVol = 0; var startBright = 0.5f; var side = 0; var swiping = false
        fun flash(t: String) { label.text = t; label.visibility = View.VISIBLE; label.removeCallbacks(hideLabel); label.postDelayed(hideLabel, 900) }
        val detector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent): Boolean {
                startY = e.y; startVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                startBright = window.attributes.screenBrightness.takeIf { it >= 0 } ?: 0.5f
                side = if (e.x > root.width / 2f) 1 else -1; swiping = false
                return true
            }
            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                if (overlay.visibility == View.VISIBLE) hideOverlay() else showOverlay(); return true
            }
            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                val fwd = e.x > root.width / 2f
                when {
                    tsReq != null -> tsSeek(if (fwd) 30 else -30)
                    !isLive -> { engine?.seekBy(if (fwd) 10_000 else -10_000); flash(if (fwd) "⏩ 10s" else "⏪ 10s") }
                    else -> if (canTimeshift() && !fwd) flash(L.t("اضغط ⏸ أولاً للرجوع في البث", "Press ⏸ first to go back")) else Unit
                }
                return true
            }
            override fun onScroll(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, dx: Float, dy: Float): Boolean {
                val total = startY - e2.y
                if (!swiping && kotlin.math.abs(total) < dp(20)) return false
                swiping = true
                val frac = total / (root.height * 0.7f)
                if (side > 0) {
                    val v = (startVol + frac * maxVol).toInt().coerceIn(0, maxVol)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                    flash("🔊 ${v * 100 / maxOf(1, maxVol)}%")
                } else {
                    val b = (startBright + frac).coerceIn(0.02f, 1f)
                    window.attributes = window.attributes.also { it.screenBrightness = b }
                    flash("☀ ${(b * 100).toInt()}%")
                }
                return true
            }
        })
        val pinch = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                setZoom((zoom * d.scaleFactor).coerceIn(0.8f, 1.6f), false); return true
            }
        })
        root.setOnTouchListener { _, ev -> pinch.onTouchEvent(ev); if (!pinch.isInProgress) detector.onTouchEvent(ev); true }
    }

    private val hideLabel = Runnable { gestureLabel?.visibility = View.GONE }

    /**
     * The stream needs more than this box (or TV) can show. Like other IPTV apps:
     * 1) Xtream live channel: ask the HLS (.m3u8) version - if the server offers several
     *    qualities, the player takes the best one the box can show (no conversion on the box:
     *    its 4 small cores cannot re-encode video, the server sends the lower quality);
     * 2) otherwise propose another version of the same channel / movie (HD / FHD / 4K).
     */
    private fun beyondDevice(why: String) {
        if (beyondShown || isFinishing) return
        beyondShown = true
        val r = req ?: return
        com.newlife.tv.data.ErrorLog.log("player", L.t("البث أكبر من قدرة الجهاز: ", "Stream beyond device: ") + why, r.title)
        val ts = r.url.substringBefore('?')
        // switching a working .ts channel to .m3u8 broke it (the server answers 407 / a bad list
        // for m3u8): never change the link by itself any more
        if (false && !hlsDowngradeTried && isLive && "/live/" in ts && ts.endsWith(".ts")) {
            hlsDowngradeTried = true
            showOsd(L.t("⚙ البث أكبر من قدرة الجهاز — طلب جودة مناسبة من السيرفر…", "⚙ Too big for this box — asking the server for a fitting quality…"))
            val hls = r.copy(url = r.url.replace(Regex("\\.ts(\\?|$)"), ".m3u8$1"))
            req = hls
            engine?.release(); engine = null
            forceHls = true
            lifecycleScope.launch { delay(700); if (!isFinishing) { beyondShown = false; startPlayback(hls, ENGINE_EXO) } }
            return
        }
        val e = entry
        val b = AlertDialog.Builder(this)
            .setTitle(L.t("⚠ أكبر من قدرة الجهاز", "⚠ Beyond this device"))
            .setMessage(L.t(
                "هذا البث يحتاج: $why\n\nأقصى ما يعرضه جهازك وتلفزيونك: ${DeviceCaps.bestHeight(this)}p.\nالجهاز لا يستطيع تحويل الجودة بنفسه، لذلك اختر نسخة أخرى من نفس القناة أو الفيلم (FHD / HD).",
                "This stream needs: $why\n\nYour box + TV show at most ${DeviceCaps.bestHeight(this)}p.\nThe box cannot convert the quality itself, so pick another version (FHD / HD)."))
            .setNeutralButton(L.t("متابعة", "Keep playing")) { d, _ -> d.dismiss() }
            .setNegativeButton(L.t("رجوع", "Back")) { _, _ -> finish() }
        if (e != null) b.setPositiveButton(L.t("🔍 نسخ أخرى", "🔍 Other versions")) { _, _ -> Session.findBetterFor = e; finish() }
        runCatching { b.show().getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
    }

    private var tooBigShown = false

    /**
     * The picture is larger than this device can decode (e.g. 8K on a 4K box): the sound plays
     * but the screen stays black. Offer to look for a smaller version of the same movie.
     */
    private fun tooBig(w: Int, h: Int, mime: String) {
        if (tooBigShown || isFinishing) return
        tooBigShown = true
        val e = entry
        val max = DeviceCaps.maxHeight(mime)
        val label = when { h >= 4000 || w >= 7000 -> "8K"; h >= 2000 || w >= 3800 -> "4K"; else -> "${h}p" }
        com.newlife.tv.data.ErrorLog.log("player", L.t("الجهاز لا يدعم دقة ", "Device cannot decode ") + "$label ($w×$h)", mime)
        val b = AlertDialog.Builder(this)
            .setTitle(L.t("⚠ الجهاز لا يدعم دقة $label", "⚠ This device cannot show $label"))
            .setMessage(L.t(
                "الصورة ${w}×${h} أكبر مما يستطيع هذا الجهاز عرضه (أقصى دقة تقريباً ${max}p)، لذلك يظهر الصوت فقط والشاشة سوداء.\n\nاختر نسخة 4K أو HD من نفس الفيلم.",
                "The picture ${w}×${h} is larger than this device can show (about ${max}p max), so only the sound plays.\n\nPick a 4K or HD version of the same movie."))
            .setNegativeButton(L.t("رجوع", "Back")) { _, _ -> finish() }
            .setNeutralButton(L.t("متابعة بالصوت", "Keep the sound")) { d, _ -> d.dismiss() }
        if (e != null && e.kind != ContentKind.LIVE) {
            b.setPositiveButton(L.t("🔍 ابحث عن نسخة 4K / HD", "🔍 Find a 4K / HD version")) { _, _ ->
                Session.findBetterFor = e
                finish()
            }
        }
        runCatching { b.show().getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
    }

    private var modeSwitched = false
    private var fpsJob: Job? = null
    /** Shown in the info line: "25 fps • 50 Hz". */
    private var motionLabel = ""

    /**
     * Smooth motion: read (or count) the video's frame rate, then run the screen at the highest
     * exact multiple of it (25 → 50 Hz, 30 → 60 Hz, 24 → 120/144 Hz). Every real frame is shown
     * for the same time, so 25 / 30 fps channels no longer judder. Settings → Player: "Motion".
     */
    private fun startFpsMatch() {
        fpsJob?.cancel()
        motionLabel = ""
        val mode = ProfileStore.settings.value.motionMode
        if (mode == "off" || Build.VERSION.SDK_INT < 23) return
        fpsJob = lifecycleScope.launch {
            delay(2500)
            val e = engine ?: return@launch
            var fps = Refresh.normalize(e.sourceFps())
            if (fps <= 0f) {
                // not written in the stream (most TS channels): count the pictures drawn for 3 s
                var a = -1
                repeat(10) { if (a < 0) { a = e.framesCount(); if (a <= 0) { a = -1; delay(1000) } } }
                if (a > 0) {
                    val t0 = System.currentTimeMillis()
                    delay(3000)
                    if (engine !== e) return@launch
                    val b = e.framesCount()
                    fps = Refresh.normalize((b - a) * 1000f / (System.currentTimeMillis() - t0).coerceAtLeast(1))
                }
            }
            if (engine !== e) return@launch
            val hz = Refresh.forVideo(this@PlayerActivity, fps, max = mode == "max")
            delay(if (hz != null) 1500 else 0)
            val now = Refresh.currentHz(this@PlayerActivity)
            motionLabel = (if (fps > 0f) "${trimFps(fps)} fps • " else "") + "${now.toInt()} Hz"
            com.newlife.tv.data.ErrorLog.log("player", "Motion: video ${trimFps(fps)} fps, screen ${now} Hz (${mode})")
            if (hz != null) showOsd("🎞 " + L.t("حركة سلسة: ", "Smooth motion: ") + motionLabel)
            updateInfo()
        }
    }

    private fun trimFps(f: Float) = if (f == f.toInt().toFloat()) f.toInt().toString() else String.format(java.util.Locale.US, "%.2f", f)

    /**
     * Many boxes run their screen at 1080p; on some (Allwinner) a 4K/8K picture is then not shown
     * (sound only). Like other IPTV apps, switch the box output to its highest mode (4K) for this
     * video, keeping the same refresh rate. Android puts the old mode back when the player closes.
     */
    private fun matchDisplay(w: Int, h: Int) {
        if (Build.VERSION.SDK_INT < 23 || modeSwitched || (h < 1600 && w < 3000) || !ProfileStore.settings.value.autoFrameRate) return
        runCatching {
            @Suppress("DEPRECATION") val d = windowManager.defaultDisplay
            val cur = d.mode
            val curMax = maxOf(cur.physicalWidth, cur.physicalHeight)
            // already a 4K output (UI may still be 720p): never switch, it put the video in a corner
            if (curMax >= 3800) return
            val best = d.supportedModes
                .filter { maxOf(it.physicalWidth, it.physicalHeight) >= 3840 }
                .minWithOrNull(compareBy({ kotlin.math.abs(it.refreshRate - cur.refreshRate) }, { -it.physicalWidth }))
            if (best != null && maxOf(best.physicalWidth, best.physicalHeight) > curMax && best.modeId != cur.modeId) {
                modeSwitched = true
                window.attributes = window.attributes.also { it.preferredDisplayModeId = best.modeId }
                showOsd(L.t("📺 تحويل خرج الجهاز إلى ", "📺 Box output switched to ") + "${best.physicalWidth}×${best.physicalHeight}")
                com.newlife.tv.data.ErrorLog.log("player", "Display ${cur.physicalWidth}x${cur.physicalHeight} -> ${best.physicalWidth}x${best.physicalHeight}")
            }
        }
    }

    private fun onVideoSize(w: Int, h: Int) {
        matchDisplay(w, h)
        // 4K / 8K pictures: a scaled video layer makes many boxes show black (sound only) -> original frame
        if ((h >= 1600 || w >= 3000) && (container.scaleX != 1f || container.scaleY != 1f)) {
            container.scaleX = 1f; container.scaleY = 1f
            showOsd(L.t("4K: الإطار الأصلي 100%", "4K: original frame 100%"))
        }
        qualityLabel = if (h > 0) "${w}×$h ${L.quality(h)}" else ""
        updateInfo()
        if (Build.VERSION.SDK_INT >= 26 && inPip()) runCatching { setPictureInPictureParams(pipParams()) }
    }

    /** Failure handling: HLS retry → other engine (auto mode) → fresh link for live → error dialog. */
    private fun onEngineError(msg: String, containerIssue: Boolean) {
        if (isFinishing || isDestroyed) return
        startJob?.cancel()
        val r = req ?: return
        attempt++
        lastMsg = msg.lines().first()
        // every failed try is written to the Doctor report (not only the last one)
        com.newlife.tv.data.ErrorLog.log("player", L.t("محاولة ", "Try ") + "$attempt: " + msg.lines().first(),
            msg + "\n" + r.url, prov?.profile?.displayName() ?: "")
        info.text = L.t("محاولة ", "Try ") + "$attempt — " + msg.lines().first()
        Toast.makeText(this, L.t("محاولة ", "Try ") + "$attempt: " + msg.lines().first(), Toast.LENGTH_SHORT).show()
        spinner.visibility = View.GONE
        if (engineKind == ENGINE_EXO && containerIssue && isLive && !forceHls && !r.url.contains("m3u8", true) && r.url.startsWith("http")) {
            forceHls = true
            startPlayback(r, ENGINE_EXO)
            return
        }
        if (ProfileStore.settings.value.playerEngine == "auto" || !isLive) {
            val other = if (engineKind == ENGINE_EXO) ENGINE_VLC else ENGINE_EXO
            if (other !in tried) {
                Toast.makeText(this, L.t("جارٍ التشغيل بمشغل ", "Trying ") + (if (other == ENGINE_VLC) "VLC" else "ExoPlayer") + "…", Toast.LENGTH_SHORT).show()
                retryLater { startPlayback(r, other) }
                return
            }
        }
        // other addresses / file types for the same item (real streaming server, .mkv, .ts…)
        val alts: List<String> = altList.orEmpty()
        if (altIndex < alts.size) {
            val next = alts[altIndex++]
            Toast.makeText(this, L.t("جارٍ تجربة رابط بديل ", "Trying another link ") + "($altIndex/${alts.size})…", Toast.LENGTH_SHORT).show()
            tried.clear(); forceHls = false
            retryLater { startPlayback(r.copy(url = next), null) }
            return
        }
        val e = entry
        val provider = prov
        // The server may refuse unknown players: look for a User-Agent it accepts (what makes MX/VLC work).
        if (!uaSearched && r.url.startsWith("http")) {
            uaSearched = true
            info.text = L.t("جارٍ تجربة إعدادات اتصال أخرى…", "Trying other connection settings…")
            spinner.visibility = View.VISIBLE
            engine?.release(); engine = null
            lifecycleScope.launch {
                if (!isLive) delay(3000)
                val ua = StreamProbe.findWorkingUa(r, gapMs = if (isLive) 0L else 2500L)
                if (ua == null) { spinner.visibility = View.GONE; continueAfterUa(msg, containerIssue); return@launch }
                applyUserAgent(ua)
            }
            return
        }
        continueAfterUa(msg, containerIssue)
    }

    /**
     * Movies: waits a little before the next try, so the server has closed the previous
     * connection (subscriptions with 1 connection refuse a second one for a few seconds).
     */
    private var attempt = 0
    private lateinit var dbg: TextView
    private var playStartedAt = 0L
    private var lastMsg = ""

    /**
     * Movies: a small status line (player, state, time, try) for the first minute, so a photo of
     * the screen says what the player is doing. Hidden as soon as the movie really moves.
     */
    private fun startDebugLine() {
        lifecycleScope.launch {
            var shownMs = 0
            while (!isFinishing && !isDestroyed) {
                val r = req
                if (r != null && r.isLive && isUhdTitle(r)) {
                    // 4K channels: what the player really does, for the first 40 s (photo for the Doctor)
                    val e = engine
                    dbg.visibility = if (ProfileStore.settings.value.playerInfoLine && System.currentTimeMillis() - playStartedAt < 40_000) View.VISIBLE else View.GONE
                    dbg.text = "v${runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()} • 4K • " +
                        (e?.stats()?.ifBlank { e.name } ?: L.t("لا مشغل", "no player")) +
                        (if (lastMsg.isNotBlank()) "\n" + lastMsg.take(120) else "")
                } else if (r != null && !r.isLive && shownMs < 120_000) {
                    val e = engine
                    val pos = e?.position() ?: 0
                    if (pos > 5000) { dbg.visibility = View.GONE; shownMs = 120_000; delay(1000); continue }
                    dbg.visibility = if (ProfileStore.settings.value.playerInfoLine && shownMs >= 8000) View.VISIBLE else View.GONE
                    dbg.text = "v${runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()}  •  " +
                        (e?.name ?: L.t("لا مشغل", "no player")) + "  •  " +
                        (if (e?.isPlaying() == true) "▶" else "⏸") + " ${pos / 1000}s  •  " +
                        L.t("جاهز", "ready") + "=" + ready + "  •  " + L.t("محاولة", "try") + " $attempt" +
                        (if (lastMsg.isNotBlank()) "\n" + lastMsg.take(120) else "") +
                        "\n" + com.newlife.tv.data.ErrorLog.hideSecrets(r.url).substringAfter("://").take(80)
                } else dbg.visibility = View.GONE
                delay(1000); shownMs += 1000
            }
        }
    }

    private fun retryLater(block: () -> Unit) {
        engine?.release(); engine = null
        if (isLive) { block(); return }
        spinner.visibility = View.VISIBLE
        lifecycleScope.launch { delay(3000); if (!isFinishing && !isDestroyed) block() }
    }

    private fun continueAfterUa(msg: String, containerIssue: Boolean) {
        val r = req ?: return
        val e = entry
        val provider = prov
        if (isLive && retries < 2 && e != null && provider != null) {
            retries++
            info.text = L.t("إعادة طلب رابط جديد…", "Requesting a fresh link…") + " ($retries)"
            lifecycleScope.launch {
                delay(1200)
                val fresh = runCatching { provider.resolve(e) }.getOrNull() ?: r
                startPlayback(fresh, engineKind)
            }
            return
        }
        if (isLive && tryBackupServer()) return
        if ((containerIssue || msg.contains("DECOD", true) || msg.contains("FORMAT", true)) && !chainDone) {
            if (ProfileStore.settings.value.autoExternal) startExternalChain(msg.lines().first())
            else notSuitable(msg.lines().first())
            return
        }
        showErrorDialog(msg, manual = false)
    }

    /** Uses [ua] for this stream, remembers it for the subscription and restarts playback. */
    private fun applyUserAgent(ua: String) {
        val r = req ?: return
        Session.uaOverride = ua
        prov?.profile?.let { p ->
            ProfileStore.profile(p.id)?.let { ProfileStore.saveProfile(it.copy(playerUserAgent = ua)) }
        }
        Toast.makeText(this, L.t("تم العثور على إعداد مناسب للخادم: ", "Found settings the server accepts: ") + ua.take(40), Toast.LENGTH_LONG).show()
        tried.clear(); retries = 0
        val e = entry
        val provider = prov
        lifecycleScope.launch {
            val fresh = if (isLive && e != null && provider != null) runCatching { provider.resolve(e) }.getOrNull() else null
            startPlayback((fresh ?: r).copy(userAgent = ua), null)
        }
    }

    private fun optionsDialog() {
        val r = req ?: return
        val uas = com.newlife.tv.data.DeviceIdentity.playerUaCandidates()
        val labels = mutableListOf(L.t("تشغيل بمشغل VLC", "Play with VLC"), L.t("تشغيل بمشغل ExoPlayer", "Play with ExoPlayer"))
        labels += uas.map { "User-Agent: " + it.take(45) + (if (it == r.userAgent) "  ✓" else "") }
        AlertDialog.Builder(this)
            .setTitle(L.t("خيارات التشغيل", "Playback options"))
            .setItems(labels.toTypedArray()) { _, i ->
                when (i) {
                    0 -> { tried.clear(); startPlayback(r, ENGINE_VLC) }
                    1 -> { tried.clear(); startPlayback(r, ENGINE_EXO) }
                    else -> applyUserAgent(uas[i - 2])
                }
            }
            .setNegativeButton(L.t("إلغاء", "Cancel"), null)
            .show()
    }

    private fun showErrorDialog(msg: String, manual: Boolean) {
        val r = req ?: return
        errorDialog?.dismiss()
        if (!manual) com.newlife.tv.data.ErrorLog.log(
            "player", msg, (r.title.ifBlank { entry?.title ?: "" }) + "\n" + (engine?.name ?: "") + "\n" + r.url,
            prov?.profile?.displayName() ?: "",
        )
        val base = buildString {
            append(msg).append("\n\n")
            append(L.t("المشغل: ", "Engine: ")).append(engine?.name ?: "-").append("\n")
            append(L.t("الرابط: ", "Link: ")).append(r.url.take(160)).append("\n\n")
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (manual) L.t("فحص رابط القناة", "Stream link check") else L.t("تعذر تشغيل القناة", "Cannot play this stream"))
            .setMessage(base + L.t("جارٍ فحص الرابط…", "Checking the link…"))
            .setPositiveButton(L.t("خيارات أخرى", "More options")) { _, _ -> optionsDialog() }
            .setNeutralButton(L.t("مشغل خارجي", "External player")) { _, _ -> ExternalPlayer.open(this, r) }
            .setNegativeButton(if (manual) L.t("إغلاق", "Close") else L.t("رجوع", "Back")) { _, _ -> if (!manual) finish() }
            .show()
        errorDialog = dlg
        lifecycleScope.launch {
            val probe = StreamProbe.probe(r)
            if (dlg.isShowing) dlg.setMessage(base + probe)
            com.newlife.tv.data.ErrorLog.log("player", L.t("فحص الرابط", "Link check") + ": " + probe.lines().firstOrNull().orEmpty(),
                probe + "\n" + r.url, prov?.profile?.displayName() ?: "")
        }
    }

    private fun switchEngine() {
        val r = req ?: return
        tried.clear(); retries = 0; forceHls = false
        startPlayback(r, if (engineKind == ENGINE_VLC) ENGINE_EXO else ENGINE_VLC)
    }

    private fun togglePlay() {
        // live channel, first pause: start saving the channel (timeshift)
        if (tsReq == null && canTimeshift() && engine?.isPlaying() == true) { startTimeshift(); return }
        if (tsReq != null && tsWaiting) { resumeTimeshift(tsResumeOffset); return }
        val e = engine ?: return
        e.setPlaying(!e.isPlaying())
        playButton?.text = if (e.isPlaying()) "❚❚" else "▶"
        if (tsReq != null && !e.isPlaying()) showOsd(L.t("⏸ متوقف — البث يُحفظ، اضغط ▶ للمتابعة", "⏸ Paused — the channel is being saved, press ▶ to continue"))
    }

    // ================================================================ timeshift (pause live TV)
    /** The live channel being saved (null = normal live). */
    private var tsReq: PlayRequest? = null
    /** Paused before any saved playback started. */
    private var tsWaiting = false
    private var tsResumeOffset = 0L
    /** Byte where the current saved playback started. */
    private var tsPlayOffset = 0L
    private var tsLabel: TextView? = null
    private lateinit var rootView: FrameLayout
    private var tsJob: Job? = null

    private fun canTimeshift(): Boolean {
        val r = req ?: return false
        val st = ProfileStore.settings.value
        return st.timeshift && isLive && entry?.kind == ContentKind.LIVE && r.url.startsWith("http") &&
            !r.url.substringBefore('?').endsWith(".m3u8", true) && !r.url.contains("m3u8", true) && r.drmLicense.isBlank()
    }

    private fun startTimeshift() {
        val r = req ?: return
        // one connection only: close the player's connection, then save the channel
        engine?.release(); engine = null
        container.removeAllViews()
        val ok = Timeshift.start(this, r.url, r.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA }, r.headers,
            ProfileStore.settings.value.timeshiftMinutes)
        if (!ok) {
            Toast.makeText(this, L.t("لا توجد مساحة كافية لحفظ البث — إيقاف عادي", "Not enough space to save — normal pause"), Toast.LENGTH_SHORT).show()
            startPlayback(r, engineKind); return
        }
        tsReq = r
        tsWaiting = true
        tsResumeOffset = 0
        playButton?.text = "▶"
        spinner.visibility = View.GONE
        showOsd(L.t("⏸ متوقف — يتم حفظ القناة، اضغط ▶ للمتابعة من نفس اللحظة", "⏸ Paused — saving the channel, press ▶ to continue from here"))
        startTsLabel()
    }

    private fun resumeTimeshift(offset: Long) {
        val orig = tsReq ?: return
        tsWaiting = false
        tsPlayOffset = offset.coerceIn(0, maxOf(0, Timeshift.downloaded - 188))
        val local = orig.copy(url = Timeshift.localUrl(tsPlayOffset), headers = emptyMap())
        startPlayback(local, ENGINE_EXO)
        playButton?.text = "❚❚"
    }

    /** Where the picture is now, in saved bytes. */
    private fun tsCurrentByte(): Long {
        if (tsWaiting) return tsResumeOffset
        val bps = Timeshift.bytesPerSec()
        return tsPlayOffset + ((engine?.position() ?: 0L) / 1000.0 * bps).toLong()
    }

    /** Seconds behind live. */
    private fun tsDelaySec(): Long {
        val bps = Timeshift.bytesPerSec()
        if (bps <= 0) return Timeshift.savedSeconds()
        return ((Timeshift.downloaded - tsCurrentByte()) / bps).toLong().coerceAtLeast(0)
    }

    private fun tsSeek(seconds: Int) {
        if (tsReq == null) return
        val bps = Timeshift.bytesPerSec()
        if (bps <= 0) return
        val target = (tsCurrentByte() + seconds * bps).toLong()
        if (target >= Timeshift.downloaded - (3 * bps).toLong()) { goLive(); return }
        showOsd(if (seconds < 0) "⏪ ${-seconds}s" else "⏩ ${seconds}s")
        if (tsWaiting) { tsResumeOffset = target.coerceAtLeast(0); return }
        resumeTimeshift(target)
    }

    /** Back to the live picture: stop saving and play the channel normally. */
    private fun goLive() {
        val orig = tsReq ?: return
        stopTimeshift()
        showOsd(L.t("🔴 مباشر", "🔴 Live"))
        startPlayback(orig, engineKind)
        playButton?.text = "❚❚"
    }

    private fun stopTimeshift() {
        tsJob?.cancel(); tsJob = null
        tsLabel?.visibility = View.GONE
        if (tsReq != null || Timeshift.active) Timeshift.stop()
        tsReq = null; tsWaiting = false
    }

    private fun startTsLabel() {
        val lbl = tsLabel ?: TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 14f
            setBackgroundColor(0xAAB71C1C.toInt()); setPadding(dp(10), dp(4), dp(10), dp(4))
        }.also { tsLabel = it; rootView.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(16); marginEnd = dp(16) }) }
        lbl.visibility = View.VISIBLE
        tsJob?.cancel()
        tsJob = lifecycleScope.launch {
            while (isActive && tsReq != null) {
                val d = tsDelaySec()
                lbl.text = (if (tsWaiting || engine?.isPlaying() == false) "⏸ " else "⏪ ") +
                    L.t("متأخر عن المباشر ", "Behind live ") + fmt(d * 1000) +
                    (if (Timeshift.limitReached) L.t("  •  امتلأت مدة الحفظ", "  •  save limit reached") else "") +
                    L.t("   ◄ ► ٣٠ ث  •  🔵 مباشر", "   ◄ ► 30s  •  🔵 live")
                delay(1000)
            }
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }

    private fun updateInfo() {
        val e = entry
        val num = if (e != null && e.kind == ContentKind.LIVE && e.number > 0) "${e.number}. " else ""
        val eng = engine
        val pos = if (eng != null && !isLive && eng.duration() > 0) "${fmt(eng.position())} / ${fmt(eng.duration())}" else null
        val parts = listOfNotNull(
            num + (req?.title ?: e?.title ?: ""),
            nowProgram.takeIf { it.isNotBlank() },
            qualityLabel.takeIf { it.isNotBlank() },
            motionLabel.takeIf { it.isNotBlank() }?.let { "🎞 $it" },
            pos,
            eng?.name,
            if (recordingId != null) "● REC" else null,
        )
        info.text = parts.joinToString("   •   ")
    }

    private fun loadNowProgram() {
        val e = entry ?: return
        if (e.kind != ContentKind.LIVE || req?.isLive != true) return
        val provider = prov ?: return
        lifecycleScope.launch {
            val list = runCatching { provider.epg(e) }.getOrDefault(emptyList())
            val now = list.firstOrNull { it.isNow }
            val next = list.firstOrNull { it.start >= (now?.end ?: System.currentTimeMillis()) }
            nowProgram = listOfNotNull(
                now?.let { "▶ ${L.hm(it.start)} ${it.title}" },
                next?.let { L.t("التالي", "Next") + ": ${L.hm(it.start)} ${it.title}" },
            ).joinToString("  |  ")
            updateInfo()
        }
    }

    private fun startKeepAlive() {
        keepAliveJob?.cancel()
        val provider = prov ?: return
        if (req?.isLive != true) return
        keepAliveJob = lifecycleScope.launch {
            while (isActive) {
                delay(60_000)
                runCatching { provider.keepAlive() }
            }
        }
    }

    // ------------------------------------------------------------------ overlay
    private fun showOverlay() {
        if (inPip()) return
        val wasShown = overlay.visibility == View.VISIBLE
        overlay.visibility = View.VISIBLE
        playButton?.text = if (engine?.isPlaying() == false) "▶" else "❚❚"
        updateInfo()
        if (!isLive && ::vodBar.isInitialized) {
            vodBar.visibility = View.VISIBLE
            updateVodBar()
            if (!wasShown) vodPlay.requestFocus()
        } else firstButton.requestFocus()
        scheduleHide()
        tickJob?.cancel()
        tickJob = lifecycleScope.launch { while (isActive) { delay(1000); updateInfo(); if (!isLive) updateVodBar() } }
    }

    private fun hideOverlay() {
        overlay.visibility = View.GONE
        if (::vodBar.isInitialized) vodBar.visibility = View.GONE
        hideJob?.cancel(); tickJob?.cancel()
    }

    private fun scheduleHide() {
        hideJob?.cancel()
        // movies / episodes: the bar stays 20 s (OK shows it again)
        hideJob = lifecycleScope.launch { delay(if (isLive) 7000 else 20_000); hideOverlay() }
    }

    // ------------------------------------------------------------------ zapping & keys
    private fun zap(delta: Int) {
        val list = Session.zapList
        val cur = entry ?: return
        if (list.isEmpty() || cur.kind != ContentKind.LIVE) return
        val pos = currentZapPos()
        val next = ((pos + delta) % list.size + list.size) % list.size
        failTried.clear()
        openZap(next, showName = true)
    }

    private fun currentZapPos(): Int {
        val list = Session.zapList
        val cur = entry ?: return -1
        val owners = Session.zapOwners
        val curOwner = prov?.profile?.id
        if (index in list.indices && list[index].id == cur.id) return index
        return list.indices.firstOrNull { list[it].id == cur.id && (owners.getOrNull(it) ?: curOwner) == curOwner }
            ?: list.indexOfFirst { it.id == cur.id }
    }

    /** Opens item [i] of the zap list, on whichever server it belongs to. */
    private fun openZap(i: Int, showName: Boolean) {
        val list = Session.zapList
        val e = list.getOrNull(i) ?: return
        val owner = Session.zapOwners.getOrNull(i)
        if (showName) {
            val server = owner?.takeIf { it != prov?.profile?.id }?.let { ProfileStore.profile(it)?.displayName() }
            zapInfo.text = (if (e.number > 0) "${e.number}  " else "") + e.title + (server?.let { "\n⇄ $it" } ?: "")
            zapInfo.visibility = View.VISIBLE
            hideZapJob?.cancel()
            hideZapJob = lifecycleScope.launch { delay(2500); zapInfo.visibility = View.GONE }
        }
        val ready0 = takePrefetched(i)
        if (ready0 != null) {
            saveWatch()
            if (owner != null) ProviderPool.peek(owner)?.let { prov = it }
            entry = e; index = i
            newSession()
            startPlayback(ready0, null)
            return
        }
        lifecycleScope.launch {
            val result = runCatching {
                if (owner != null) {
                    val r = ProviderPool.resolve(this@PlayerActivity, owner, e)
                    ProviderPool.peek(owner) to r
                } else {
                    val p = prov ?: return@launch
                    p to p.resolve(e)
                }
            }.getOrNull()
            if (result == null) {
                Toast.makeText(this@PlayerActivity, L.t("تعذر فتح القناة", "Cannot open channel"), Toast.LENGTH_SHORT).show()
                return@launch
            }
            result.first?.let { prov = it }
            entry = e; index = i
            newSession()
            startPlayback(result.second, null)
        }
    }

    /**
     * When a live channel fails, looks for the same channel among the favourites of the other
     * servers and switches to it automatically.
     */
    private fun tryBackupServer(): Boolean {
        val cur = entry ?: return false
        if (cur.kind != ContentKind.LIVE) return false
        val list = Session.zapList
        val owners = Session.zapOwners
        if (owners.isEmpty()) return false
        val pos = currentZapPos()
        if (pos >= 0) failTried += pos
        val name = sameName(cur.title)
        if (name.isEmpty()) return false
        val curOwner = prov?.profile?.id
        val j = list.indices.firstOrNull { it !in failTried && owners.getOrNull(it) != curOwner && sameName(list[it].title) == name }
            ?: return false
        failTried += j
        val server = owners.getOrNull(j)?.let { ProfileStore.profile(it)?.displayName() } ?: ""
        Toast.makeText(this, L.t("القناة لا تعمل — جارٍ التحويل إلى سيرفر: ", "Channel down — switching to server: ") + server, Toast.LENGTH_LONG).show()
        openZap(j, showName = true)
        return true
    }

    private fun sameName(t: String): String = t.lowercase()
        .replace(Regex("^[a-z]{2,4}\\s*[:|]\\s*"), "")
        .replace(Regex("\\b(hd|fhd|sd|uhd|4k|8k|hevc|h265|h\\.265|raw|backup|vip)\\b"), "")
        .replace(Regex("[^\\p{L}\\p{N}]"), "")

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && !inPip()) {
            val key = event.keyCode
            if (overlay.visibility == View.VISIBLE) {
                scheduleHide()
                if (key == KeyEvent.KEYCODE_BACK) { hideOverlay(); return true }
                return super.dispatchKeyEvent(event)
            }
            val live = entry?.kind == ContentKind.LIVE && isLive
            if (tsReq != null) when (key) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { tsSeek(-30); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { tsSeek(+30); return true }
                KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_LAST_CHANNEL -> { goLive(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (engine?.isPlaying() == true || tsWaiting.not()) togglePlay(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { if (tsWaiting || engine?.isPlaying() == false) togglePlay(); return true }
            }
            if (tsReq == null && live && key == KeyEvent.KEYCODE_MEDIA_PAUSE && engine?.isPlaying() == true) { togglePlay(); return true }
            when (key) {
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_DPAD_UP -> if (live) { zap(+1); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_DPAD_DOWN -> if (live) { zap(-1); return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND ->
                    if (!live) { engine?.seekBy(-10_000); showOverlay(); return true } else { adjustVolume(-1); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ->
                    if (!live) { engine?.seekBy(10_000); showOverlay(); return true } else { adjustVolume(+1); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> if (live) { zap(+1); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (live) { zap(-1); return true }
                KeyEvent.KEYCODE_ZOOM_IN, KeyEvent.KEYCODE_PLUS -> { setZoom(zoom + 0.1f); return true }
                KeyEvent.KEYCODE_ZOOM_OUT, KeyEvent.KEYCODE_MINUS -> { setZoom(zoom - 0.1f); return true }
                KeyEvent.KEYCODE_MUTE, KeyEvent.KEYCODE_VOLUME_MUTE -> { toggleMute(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_GUIDE -> { showOverlay(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { togglePlay(); return true }
                KeyEvent.KEYCODE_PROG_RED -> { recordDialog(); return true }
                KeyEvent.KEYCODE_PROG_GREEN -> { moreDialog(); return true }
                KeyEvent.KEYCODE_CAPTIONS -> { engine?.tracks(2); return true }
            }
            if (live && key >= KeyEvent.KEYCODE_0 && key <= KeyEvent.KEYCODE_9) { typeDigit(key - KeyEvent.KEYCODE_0); return true }
        }
        return super.dispatchKeyEvent(event)
    }

    /** Channel number typed on the remote: jumps to it after a short pause. */
    private fun typeDigit(d: Int) {
        if (digits.length >= 5) digits = ""
        digits += d
        zapInfo.text = "▶ $digits"
        zapInfo.visibility = View.VISIBLE
        digitJob?.cancel()
        digitJob = lifecycleScope.launch {
            delay(1600)
            val n = digits.toIntOrNull(); digits = ""
            val list = Session.zapList
            val i = if (n == null) -1 else list.indexOfFirst { it.number == n }.takeIf { it >= 0 } ?: (n - 1).takeIf { it in list.indices } ?: -1
            if (i >= 0) { failTried.clear(); openZap(i, showName = true) }
            else {
                zapInfo.text = L.t("لا توجد قناة بهذا الرقم", "No channel with this number")
                hideZapJob?.cancel()
                hideZapJob = lifecycleScope.launch { delay(1500); zapInfo.visibility = View.GONE }
            }
        }
    }

    // ------------------------------------------------------------------ more options
    private fun moreDialog() {
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        fun opt(label: String, action: () -> Unit) { labels += label; actions += action }
        if (!isLive) opt(L.t("⏩ سرعة التشغيل", "⏩ Playback speed") + " (${speed}x)") { speedDialog() }
        if (tsReq != null) {
            opt(L.t("🔴 العودة إلى البث المباشر", "🔴 Back to live")) { goLive() }
            opt(L.t("⏪ رجوع ٥ دقائق", "⏪ Back 5 minutes")) { tsSeek(-300) }
            opt(L.t("⏪ رجوع ٣٠ ثانية", "⏪ Back 30 seconds")) { tsSeek(-30) }
            opt(L.t("⏩ تقديم ٣٠ ثانية", "⏩ Forward 30 seconds")) { tsSeek(30) }
        } else if (canTimeshift()) {
            opt(L.t("⏸ إيقاف مؤقت مع حفظ البث", "⏸ Pause and save the channel")) { togglePlay() }
        }
        opt(L.t("📐 إطار وحجم الصورة", "📐 Picture frame & size") + " (${(zoom * 100).toInt()}%)") { frameDialog() }
        opt(L.t("💬 إضافة ترجمة من ملف (SRT / ASS / VTT)", "💬 Load subtitle file (SRT / ASS / VTT)")) { pickSubtitle.launch("*/*") }
        opt(L.t("🌐 إضافة ترجمة من رابط", "🌐 Load subtitle from a link")) { subtitleUrlDialog() }
        opt(L.t("⏱ تأخير الترجمة", "⏱ Subtitle delay") + " ($subDelayMs ms)") { delayDialog(subtitle = true) }
        opt(L.t("🎵 تأخير الصوت", "🎵 Audio delay") + " ($audioDelayMs ms)") { delayDialog(subtitle = false) }
        opt(if (sleepJob?.isActive == true) L.t("😴 مؤقت النوم: ", "😴 Sleep timer: ") + L.hm(sleepAt) else L.t("😴 مؤقت النوم", "😴 Sleep timer")) { sleepDialog() }
        if (!isLive) opt(L.t("⏮ من البداية", "⏮ From the start")) { engine?.seekTo(0) }
        opt(L.t("ℹ معلومات البث", "ℹ Stream info")) { streamInfo() }
        AlertDialog.Builder(this)
            .setTitle(L.t("المزيد", "More"))
            .setItems(labels.toTypedArray()) { _, i -> actions[i]() }
            .setNegativeButton(L.t("إغلاق", "Close"), null)
            .show()
    }

    private fun speedDialog() {
        val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        AlertDialog.Builder(this)
            .setTitle(L.t("سرعة التشغيل", "Playback speed"))
            .setItems(speeds.map { "${it}x" + if (it == speed) "  ✓" else "" }.toTypedArray()) { _, i ->
                speed = speeds[i]; engine?.setSpeed(speed); showOsd("⏩ ${speed}x")
            }
            .show()
    }

    private fun delayDialog(subtitle: Boolean) {
        val steps = longArrayOf(-2000, -1000, -500, -250, -100, 0, 100, 250, 500, 1000, 2000)
        val cur = if (subtitle) subDelayMs else audioDelayMs
        AlertDialog.Builder(this)
            .setTitle(if (subtitle) L.t("تأخير الترجمة (ms)", "Subtitle delay (ms)") else L.t("تأخير الصوت (ms)", "Audio delay (ms)"))
            .setItems(steps.map { (if (it > 0) "+" else "") + "$it ms" + if (it == cur) "  ✓" else "" }.toTypedArray()) { _, i ->
                val v = steps[i]
                val ok = if (subtitle) engine?.setSubtitleDelay(v) else engine?.setAudioDelay(v)
                if (ok == true) {
                    if (subtitle) subDelayMs = v else audioDelayMs = v
                    showOsd((if (subtitle) "💬 " else "🎵 ") + "$v ms")
                } else {
                    Toast.makeText(this, L.t("هذه الخاصية متاحة في مشغل VLC — جارٍ التحويل إليه", "Available in VLC — switching to it"), Toast.LENGTH_LONG).show()
                    if (subtitle) subDelayMs = v else audioDelayMs = v
                    req?.let { r -> tried.clear(); startPlayback(r, ENGINE_VLC) }
                }
            }
            .show()
    }

    private fun subtitleUrlDialog() {
        val input = EditText(this).apply { hint = "https://…/subtitle.srt"; setSingleLine() }
        AlertDialog.Builder(this)
            .setTitle(L.t("رابط ملف الترجمة", "Subtitle file link"))
            .setView(input)
            .setPositiveButton(L.t("تحميل", "Load")) { _, _ ->
                val url = input.text.toString().trim()
                if (!url.startsWith("http")) return@setPositiveButton
                lifecycleScope.launch {
                    val f = withContext(Dispatchers.IO) {
                        runCatching {
                            val ext = url.substringBefore('?').substringAfterLast('.', "srt").lowercase().takeIf { it.length in 2..4 } ?: "srt"
                            val out = File(File(cacheDir, "subs").apply { mkdirs() }, "sub_${System.currentTimeMillis()}.$ext")
                            Http.client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { resp ->
                                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                                out.writeBytes(resp.body!!.bytes())
                            }
                            out
                        }.getOrNull()
                    }
                    applySubtitle(f)
                }
            }
            .setNegativeButton(L.t("إلغاء", "Cancel"), null)
            .show()
    }

    private fun applySubtitle(f: File?) {
        if (f == null || f.length() == 0L) {
            Toast.makeText(this, L.t("تعذر تحميل ملف الترجمة", "Could not load the subtitle file"), Toast.LENGTH_LONG).show(); return
        }
        val ok = engine?.addSubtitle(f) == true
        Toast.makeText(this, if (ok) L.t("تمت إضافة الترجمة ✓", "Subtitle added ✓") else L.t("المشغل لم يقبل ملف الترجمة", "The player refused the subtitle file"), Toast.LENGTH_SHORT).show()
    }

    private fun sleepDialog() {
        val mins = intArrayOf(0, 15, 30, 45, 60, 90, 120, 180)
        AlertDialog.Builder(this)
            .setTitle(L.t("إيقاف التشغيل بعد", "Stop playback after"))
            .setItems(mins.map { if (it == 0) L.t("إلغاء المؤقت", "Cancel timer") else L.t("$it دقيقة", "$it min") }.toTypedArray()) { _, i ->
                sleepJob?.cancel()
                val m = mins[i]
                if (m == 0) { Toast.makeText(this, L.t("أُلغي مؤقت النوم", "Sleep timer cancelled"), Toast.LENGTH_SHORT).show(); return@setItems }
                sleepAt = System.currentTimeMillis() + m * 60_000L
                sleepJob = lifecycleScope.launch {
                    delay(m * 60_000L - 60_000L)
                    Toast.makeText(this@PlayerActivity, L.t("سيتوقف التشغيل بعد دقيقة 😴", "Playback stops in one minute 😴"), Toast.LENGTH_LONG).show()
                    delay(60_000L)
                    saveWatch()
                    engine?.setPlaying(false)
                    finish()
                }
                showOsd("😴 " + L.hm(sleepAt))
            }
            .show()
    }

    private fun streamInfo() {
        val r = req ?: return
        val (w, h) = engine?.videoSize() ?: (0 to 0)
        val text = buildString {
            append(L.t("المشغل: ", "Engine: ")).append(engine?.name ?: "-").append("\n")
            if (h > 0) append(L.t("الدقة: ", "Resolution: ")).append("${w}×$h ${L.quality(h)}").append("\n")
            prov?.profile?.let { append(L.t("السيرفر: ", "Server: ")).append(it.displayName()).append("\n") }
            append("User-Agent: ").append(r.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA }.take(80)).append("\n")
            engine?.decoderInfo()?.takeIf { it.isNotBlank() }?.let { append(it).append("\n") }
            append(displayInfo()).append("\n")
            append(L.t("الرابط: ", "Link: ")).append(com.newlife.tv.data.ErrorLog.hideSecrets(r.url).take(200))
        }
        AlertDialog.Builder(this).setTitle(L.t("معلومات البث", "Stream info")).setMessage(text)
            .setPositiveButton(L.t("إغلاق", "Close"), null).show()
    }

    /** Screen mode now, best mode and HDR types of the box (for the stream info). */
    private fun displayInfo(): String = runCatching {
        @Suppress("DEPRECATION") val d = windowManager.defaultDisplay
        val cur = d.mode
        val modes = d.supportedModes.map { "${it.physicalWidth}x${it.physicalHeight}@${it.refreshRate.toInt()}" }.distinct()
        val hdr = if (Build.VERSION.SDK_INT >= 24) d.hdrCapabilities?.supportedHdrTypes?.joinToString(",") { t ->
            when (t) { 1 -> "DolbyVision"; 2 -> "HDR10"; 3 -> "HLG"; 4 -> "HDR10+"; else -> "$t" }
        }.orEmpty() else ""
        L.t("الشاشة الآن: ", "Screen now: ") + "${cur.physicalWidth}x${cur.physicalHeight}@${cur.refreshRate.toInt()}\n" +
            L.t("أوضاع الجهاز: ", "Box modes: ") + modes.take(8).joinToString(" ") + "\n" +
            "HDR: " + hdr.ifBlank { "-" }
    }.getOrDefault("")

    /** Always-visible clock + date (hidden under the controls bar and in PiP). */
    private fun startClock() {
        clockJob?.cancel()
        if (!ProfileStore.settings.value.playerClock) return
        clockJob = lifecycleScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                clock.text = L.hm(now) + "  •  " + L.day(now)
                clock.visibility = if (overlay.visibility == View.VISIBLE || inPip()) View.GONE else View.VISIBLE
                delay(1000)
            }
        }
    }

    // ------------------------------------------------------------------ volume / brightness / zoom
    /** 📸 picture of the screen / ⏺ video of the screen (⏹ when it is recording). */
    private fun captureDialog() {
        val rec = com.newlife.tv.record.ScreenCapture.recording
        val items = if (rec) arrayOf(L.t("⏹ إيقاف تسجيل الشاشة وحفظه", "⏹ Stop and save the screen video"))
                    else arrayOf(L.t("📸 لقطة صورة للشاشة", "📸 Picture of the screen"), L.t("⏺ تسجيل فيديو للشاشة", "⏺ Video of the screen"))
        AlertDialog.Builder(this).setTitle(L.t("📸 تصوير الشاشة", "📸 Screen capture"))
            .setItems(items) { _, w ->
                hideOverlay()
                when {
                    rec -> com.newlife.tv.record.ScreenCapture.stop(this)
                    w == 0 -> com.newlife.tv.record.ScreenCapture.start(this, com.newlife.tv.record.ScreenCapture.SHOT)
                    else -> com.newlife.tv.record.ScreenCapture.start(this, com.newlife.tv.record.ScreenCapture.RECORD)
                }
            }.show()
    }

    /** Sound earlier / later against the picture (ExoPlayer), plus the sound output mode. */
    private fun avSyncDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val value = TextView(this).apply { textSize = 20f; setTextColor(Color.WHITE); gravity = android.view.Gravity.CENTER }
        fun show() {
            val ms = AvSync.offsetUs / 1000
            value.text = when {
                ms == 0L -> L.t("بدون تعديل (0 ms)", "No change (0 ms)")
                ms > 0 -> L.t("الصوت متأخر $ms ms", "Sound later by $ms ms")
                else -> L.t("الصوت مُقدَّم ${-ms} ms", "Sound earlier by ${-ms} ms")
            }
        }
        show()
        box.addView(TextView(this).apply {
            text = L.t("الكلام يسبق حركة الشفاه ← اضغط «الصوت أبطأ»\nحركة الشفاه تسبق الكلام ← اضغط «الصوت أسرع»",
                "Voice before the lips → \"Sound later\"\nLips before the voice → \"Sound earlier\"")
            setTextColor(Color.LTGRAY); textSize = 14f
        })
        box.addView(value)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER }
        fun btn(label: String, deltaMs: Long?) = android.widget.Button(this).apply {
            text = label; isFocusable = true
            setOnClickListener {
                AvSync.save(this@PlayerActivity, if (deltaMs == null) 0L else AvSync.offsetUs + deltaMs * 1000)
                show()
            }
            row.addView(this)
        }
        btn(L.t("الصوت أسرع −100", "Sound earlier −100"), -100)
        btn("−25", -25)
        btn("0", null)
        btn("+25", 25)
        btn(L.t("الصوت أبطأ +100", "Sound later +100"), 100)
        box.addView(row)
        val pcm = android.widget.CheckBox(this).apply {
            text = L.t("فك صوت Dolby على البوكس (PCM)", "Decode Dolby sound on the box (PCM)")
            setTextColor(Color.WHITE); isChecked = pcmAudio
            setOnCheckedChangeListener { _, on ->
                pcmAudio = on
                getSharedPreferences("audio_out", MODE_PRIVATE).edit().putBoolean("pcm", on).apply()
                req?.let { r -> tried.clear(); startPlayback(r, ENGINE_EXO) }
            }
        }
        box.addView(pcm)
        AlertDialog.Builder(this).setTitle(L.t("🔊⏱ مزامنة الصوت مع الصورة", "🔊⏱ Audio / picture sync"))
            .setView(box).setPositiveButton("OK", null).show()
    }

    private fun showOsd(text: String, ms: Long = 1300) {
        osd.text = text
        osd.visibility = View.VISIBLE
        osdJob?.cancel()
        osdJob = lifecycleScope.launch { delay(ms); osd.visibility = View.GONE }
    }

    private fun volumePercent(): Int {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    private fun adjustVolume(dir: Int) {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (dir > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
        val v = volumePercent()
        showOsd((if (v == 0) "🔇 " else "🔊 ") + "$v%")
    }

    private fun toggleMute() {
        if (Build.VERSION.SDK_INT >= 23) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
            val muted = audio.isStreamMute(AudioManager.STREAM_MUSIC)
            showOsd(if (muted) L.t("🔇 كتم الصوت", "🔇 Muted") else "🔊 ${volumePercent()}%")
        } else {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            showOsd(L.t("🔇 كتم الصوت", "🔇 Muted"))
        }
    }

    private lateinit var dimView: View

    // ------------------------------------------------------------------ movie / episode bar (bottom)
    private lateinit var vodBar: LinearLayout
    private lateinit var vodPlay: Button
    private lateinit var vodSeek: android.widget.SeekBar
    private lateinit var vodTime: TextView
    private var vodDragging = false

    /** Bottom bar like YouTube: time line, ⏮ ⏪ ▶/❚❚ ⏩ ⏭ and exit. */
    private fun buildVodBar(root: FrameLayout) {
        vodBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            setPadding(dp(16), dp(6), dp(16), dp(10))
            visibility = View.GONE
        }
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        vodSeek = android.widget.SeekBar(this).apply {
            max = 1000; keyProgressIncrement = 10
            progressTintList = android.content.res.ColorStateList.valueOf(Color.RED)
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.RED)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val d = engine?.duration() ?: 0L
                    if (d > 0) { engine?.seekTo(d * p / 1000); scheduleHide() }
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar) { vodDragging = true }
                override fun onStopTrackingTouch(sb: android.widget.SeekBar) { vodDragging = false }
            })
        }
        vodTime = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; setPadding(dp(10), 0, 0, 0) }
        line.addView(vodSeek, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(vodTime)
        vodBar.addView(line)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun b(label: String, action: () -> Unit): Button = Button(this).apply {
            text = label; isAllCaps = false; textSize = 16f; setTextColor(Color.WHITE)
            background = android.graphics.drawable.StateListDrawable().apply {
                fun box(fill: Int, w: Int) = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(22).toFloat(); setColor(fill); if (w > 0) setStroke(w, 0xFFFFC107.toInt())
                }
                addState(intArrayOf(android.R.attr.state_focused), box(0x66FFD54F, dp(3)))
                addState(intArrayOf(), box(0x33FFFFFF, 0))
            }
            setPadding(dp(16), dp(4), dp(16), dp(4))
            setOnClickListener { scheduleHide(); action(); updateVodBar() }
            row.addView(this, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5); marginEnd = dp(5) })
        }
        b("⏮") { engine?.seekTo(0) }
        b("⏪ 30") { engine?.seekBy(-30_000) }
        b("⏪ 10") { engine?.seekBy(-10_000) }
        vodPlay = b("❚❚") { togglePlay() }
        b("10 ⏩") { engine?.seekBy(10_000) }
        b("30 ⏩") { engine?.seekBy(30_000) }
        b(L.t("⏭ التالية", "⏭ Next")) { zap(+1) }
        b(L.t("⏹ خروج", "⏹ Exit")) { finish() }
        vodBar.addView(row)
        root.addView(vodBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    private fun updateVodBar() {
        if (!::vodBar.isInitialized) return
        val e = engine ?: return
        val d = e.duration(); val p = e.position()
        if (!vodDragging && d > 0) vodSeek.progress = (p * 1000 / d).toInt()
        vodTime.text = fmt(p) + " / " + (if (d > 0) fmt(d) else "--:--") +
            (if (d > 0) L.t("   متبقٍ ", "   left ") + fmt(d - p) else "")
        vodPlay.text = if (e.isPlaying()) "❚❚" else "▶"
    }

    /** Picture brightness 30 % … 100 % (remembered for every channel). */
    private fun setVideoBrightness(delta: Float) {
        val b = (Math.round((ProfileStore.settings.value.videoBrightness + delta).coerceIn(0.3f, 1f) * 10) / 10f)
        ProfileStore.updateSettings { it.copy(videoBrightness = b) }
        dimView.alpha = 1f - b
        showOsd("☀ " + L.t("إضاءة الصورة ", "Picture brightness ") + "${(b * 100).toInt()}%")
    }

    private fun adjustBrightness(delta: Float) {
        val lp = window.attributes
        val current = if (lp.screenBrightness < 0) 0.5f else lp.screenBrightness
        lp.screenBrightness = (current + delta).coerceIn(0.02f, 1f)
        window.attributes = lp
        showOsd("☀ ${(lp.screenBrightness * 100).toInt()}%")
    }

    /** Zooms the picture between 50% and 300% (pinch, double tap, buttons or +/- keys); remembered for next time. */
    private fun setZoom(z: Float, save: Boolean = true) {
        zoom = (Math.round(z.coerceIn(0.5f, 3f) * 100) / 100f)
        container.scaleX = zoom
        container.scaleY = zoom
        if (save) ProfileStore.updateSettings { it.copy(videoScale = zoom) }
        showOsd("🔍 ${(zoom * 100).toInt()}%")
    }

    /** Picture frame: fit / fill the whole screen / zoom, and size a little smaller or bigger. */
    private fun frameDialog() {
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        fun opt(label: String, action: () -> Unit) { labels += label; actions += action }
        fun mode(i: Int) { resizeIdx = i; engine?.setResize(i); ProfileStore.updateSettings { it.copy(resizeMode = i) }; showOsd(resizeNames[i]) }
        opt(L.t("⬜ ملاءمة (بدون قص)", "⬜ Fit (no crop)") + if (resizeIdx == 0) "  ✓" else "") { mode(0) }
        opt(L.t("⛶ تعبئة كامل الشاشة (مطّ)", "⛶ Fill whole screen (stretch)") + if (resizeIdx == 1) "  ✓" else "") { mode(1) }
        opt(L.t("🔲 تعبئة كامل الشاشة (قص الأطراف)", "🔲 Fill whole screen (crop edges)") + if (resizeIdx == 2) "  ✓" else "") { mode(2) }
        for (pct in intArrayOf(85, 90, 95, 100, 105, 110, 120)) {
            val label = when {
                pct < 100 -> L.t("➖ تصغير قليلاً $pct%", "➖ A little smaller $pct%")
                pct > 100 -> L.t("➕ تكبير $pct%", "➕ Bigger $pct%")
                else -> L.t("↺ الحجم الطبيعي 100%", "↺ Normal size 100%")
            }
            opt(label + if (Math.round(zoom * 100) == pct) "  ✓" else "") { setZoom(pct / 100f) }
        }
        AlertDialog.Builder(this)
            .setTitle(L.t("📐 إطار وحجم الصورة (يُحفظ لكل القنوات)", "📐 Picture frame & size (kept for all channels)"))
            .setItems(labels.toTypedArray()) { _, i -> actions[i]() }
            .setNegativeButton(L.t("إغلاق", "Close"), null)
            .show()
    }

    // ------------------------------------------------------------------ actions
    private fun cycleResize() {
        resizeIdx = (resizeIdx + 1) % 4
        engine?.setResize(resizeIdx)
        ProfileStore.updateSettings { it.copy(resizeMode = resizeIdx) }
        Toast.makeText(this, resizeNames[resizeIdx], Toast.LENGTH_SHORT).show()
    }

    private fun toggleFav() {
        val (pid, e) = realOwner(entry ?: return) ?: return
        val added = ProfileStore.toggleFavorite(pid, e)
        Toast.makeText(this, if (added) L.t("أضيفت إلى المفضلة", "Added to favorites") else L.t("أزيلت من المفضلة", "Removed from favorites"), Toast.LENGTH_SHORT).show()
    }

    private fun recordDialog() {
        if (ProfileStore.settings.value.adminHidden) return
        val r = req ?: return
        if (r.url.startsWith("file:") || r.url.startsWith("/")) return
        recordingId?.let { id ->
            if (RecordingService.active.value.containsKey(id)) {
                RecordingService.stop(this, id)
                recordingId = null
                recButton?.text = L.t("تسجيل", "Record")
                updateInfo()
                Toast.makeText(this, L.t("تم إيقاف التسجيل", "Recording stopped"), Toast.LENGTH_SHORT).show()
                return
            }
        }
        val opts = intArrayOf(15, 30, 60, 90, 120, 180, 360)
        val labels = opts.map { if (it < 60) L.t("$it دقيقة", "$it min") else L.t("${it / 60.0} ساعة", "${it / 60.0} h").replace(".0", "") }
        AlertDialog.Builder(this)
            .setTitle(L.t("مدة التسجيل", "Recording duration"))
            .setItems(labels.toTypedArray()) { _, which ->
                recordingId = RecordingService.startNow(this, r, r.title, opts[which])
                recButton?.text = L.t("إيقاف التسجيل", "Stop REC")
                updateInfo()
                Toast.makeText(this, L.t("بدأ التسجيل", "Recording started"), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(L.t("إلغاء", "Cancel"), null)
            .show()
    }

    // --------------------------------------------------------------------- PiP
    private fun inPip(): Boolean = Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode

    private fun pipSupported() = Build.VERSION.SDK_INT >= 26 &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun pipParams(): PictureInPictureParams {
        val (w, h) = engine?.videoSize() ?: (0 to 0)
        var ratio = if (w > 0 && h > 0) w.toFloat() / h else 16f / 9f
        ratio = ratio.coerceIn(0.42f, 2.38f)
        return PictureInPictureParams.Builder().setAspectRatio(Rational((ratio * 1000).toInt(), 1000)).build()
    }

    private fun enterPip() {
        if (!pipSupported()) {
            Toast.makeText(this, L.t("الجهاز لا يدعم صورة في صورة", "Picture-in-picture not supported"), Toast.LENGTH_SHORT).show()
            return
        }
        hideOverlay()
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (ProfileStore.settings.value.autoPip && engine?.isPlaying() == true && pipSupported()) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) { hideOverlay(); zapInfo.visibility = View.GONE }
    }

    override fun onStart() {
        super.onStart()
        if (ready) engine?.setPlaying(true)
        // back from an external player tried automatically
        if (extQueue != null) window.decorView.post { onExternalReturned() }
    }

    override fun onStop() {
        super.onStop()
        if (extQueue != null) extLeft = true
        saveWatch()
        if (!inPip()) engine?.setPlaying(false)
    }

    override fun onDestroy() {
        stopTimeshift()
        saveWatch()
        startJob?.cancel(); keepAliveJob?.cancel(); sleepJob?.cancel(); prefetchJob?.cancel()
        errorDialog?.dismiss()
        engine?.release()
        engine = null
        super.onDestroy()
    }

    // ================================================================ ExoPlayer
    private inner class ExoEngine : Engine {
        override val name = "ExoPlayer"
        private val pv = PlayerView(this@PlayerActivity).apply {
            useController = false
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            keepScreenOn = true
            // PlayerView puts a black cover on the video until the player reports the first frame.
            // In the direct (tunneled) mode many boxes never report it -> picture plays under a
            // black cover with sound only. A transparent cover shows the picture as soon as it exists.
            setShutterBackgroundColor(Color.TRANSPARENT)
        }
        private var p: ExoPlayer? = null
        override val view: View get() = pv

        private val modes = intArrayOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_FILL,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM, AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH,
        )

        override fun play(r: PlayRequest) {
            val ua = r.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA }
            val http = OkHttpDataSource.Factory(Http.streamClient).setUserAgent(ua).setDefaultRequestProperties(r.headers)
            val dataSource = DefaultDataSource.Factory(this@PlayerActivity, http)
            uhd = isUhdTitle(r)
            // 4K: the same plain setup as the Doctor channel test (which shows the picture)
            val extractors = if (uhd) DefaultExtractorsFactory() else DefaultExtractorsFactory().setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
            )
            val msf = DefaultMediaSourceFactory(dataSource, extractors)
            val item = MediaItem.Builder().setUri(Uri.parse(r.url))
                .setMediaMetadata(MediaMetadata.Builder().setTitle(r.title).build())
            (if (forceHls) MimeTypes.APPLICATION_M3U8 else mimeFor(r.url))?.let { item.setMimeType(it) }
            if (r.drmLicense.isNotBlank()) {
                val scheme = r.drmScheme.lowercase()
                val uuid = when {
                    scheme.contains("clearkey") -> C.CLEARKEY_UUID
                    scheme.contains("playready") -> C.PLAYREADY_UUID
                    else -> C.WIDEVINE_UUID
                }
                if (r.drmLicense.startsWith("http")) {
                    item.setDrmConfiguration(MediaItem.DrmConfiguration.Builder(uuid).setLicenseUri(r.drmLicense).setLicenseRequestHeaders(r.headers).build())
                } else clearKeyJson(r.drmLicense)?.let { json ->
                    val mgr = DefaultDrmSessionManager.Builder()
                        .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                        .build(LocalMediaDrmCallback(json.toByteArray()))
                    msf.setDrmSessionManagerProvider { mgr }
                    item.setDrmConfiguration(MediaItem.DrmConfiguration.Builder(C.CLEARKEY_UUID).build())
                }
            }
            val minBuf = bufferMs
            // movies: ExoPlayer's own buffering (the setup that plays in the Doctor movie test)
            val load = if (!r.isLive) DefaultLoadControl()
            // 4K 10-bit live: more video before starting, so the slow decoder does not run late
            else if (uhd) DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 50_000, 3_000, 5_000).build()
            else DefaultLoadControl.Builder()
                .setBufferDurationsMs(minBuf, maxOf(minBuf * 2, 50_000), 1500, minOf(3000, minBuf))
                .build()
            val renderers = SmoothUhdRenderers(this@PlayerActivity, smooth = uhd, pcmOnly = pcmAudio)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                .setEnableDecoderFallback(true)
            // Tunneled video (decoder -> screen directly, like Vimu): needed on many Allwinner boxes for 4K / 8K
            tunneled = useTunnel || (isUhdTitle(r) && ProfileStore.settings.value.tunnelUhd)
            // ask adaptive streams (HLS with several qualities) only for what this box + TV can show
            val best = DeviceCaps.bestHeight(this@PlayerActivity)
            val selector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(this@PlayerActivity).apply {
                setParameters(if (uhd) buildUponParameters().setTunnelingEnabled(tunneled) else buildUponParameters()
                    .setTunnelingEnabled(tunneled)
                    .setMaxVideoSize(if (best >= 2160) 4096 else best * 16 / 9 + 64, best + 32)
                    .setExceedVideoConstraintsIfNecessary(true))
            }
            val player = ExoPlayer.Builder(this@PlayerActivity, renderers).setMediaSourceFactory(msf).setLoadControl(load)
                .setTrackSelector(selector)
                // phone: a call or another app's sound pauses the video, it plays again afterwards
                .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE).build(), isMobile)
                .setHandleAudioBecomingNoisy(isMobile)
                .build()
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    when (state) {
                        Player.STATE_READY -> { onBuffering(false); onReady() }
                        Player.STATE_BUFFERING -> onBuffering(true)
                        Player.STATE_ENDED -> {
                            if (isLive) liveEnded()
                            else watch?.let { w -> val d = duration(); if (d > 0) ProfileStore.putHistory(w.copy(position = d, duration = d)) }
                        }
                        else -> Unit
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    // the TV / soundbar refused the Dolby sound sent "as is": decode it on the box (PCM) and
                    // start ExoPlayer again, instead of going to VLC (black / broken 4K picture there)
                    if (error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED && !pcmAudio) {
                        pcmAudio = true
                        // remembered on this box: next channels start with PCM at once (no failed first
                        // try + restart, which left some channels with a black screen)
                        runCatching { getSharedPreferences("audio_out", MODE_PRIVATE).edit().putBoolean("pcm", true).apply() }
                        val r0 = req
                        com.newlife.tv.data.ErrorLog.log("player", "Audio bitstream refused -> PCM", r0?.title ?: "")
                        showOsd(L.t("🔊 تحويل الصوت إلى PCM…", "🔊 Switching sound to PCM…"))
                        engine?.release(); engine = null
                        lifecycleScope.launch { delay(1200); if (!isFinishing && r0 != null && req === r0) startPlayback(r0, ENGINE_EXO) }
                        return
                    }
                    // 4K channel cut by the network / server (IO_UNSPECIFIED…): reconnect ExoPlayer itself.
                    // Going to VLC there gave black or broken pictures and left its old picture on screen.
                    if (isLive && uhd && error.errorCode in 2000..2999 && liveIoRetries < 3) {
                        liveIoRetries++
                        val r0 = req
                        showOsd(L.t("🔄 إعادة الاتصال ($liveIoRetries/3)…", "🔄 Reconnecting ($liveIoRetries/3)…"))
                        engine?.release(); engine = null
                        spinner.visibility = View.VISIBLE
                        lifecycleScope.launch { delay(2000); if (!isFinishing && r0 != null && req === r0) startPlayback(r0, ENGINE_EXO) }
                        return
                    }
                    if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                        player.seekToDefaultPosition(); player.prepare(); return
                    }
                    val containerIssue = error.errorCode in setOf(
                        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
                    )
                    val http = (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode
                    onEngineError("ExoPlayer: ${error.errorCodeName}" + (http?.let { " (HTTP $it)" } ?: "") +
                        "\n${error.cause?.message ?: error.message ?: ""}", containerIssue)
                }

                override fun onTracksChanged(tracks: Tracks) {
                    tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }?.getTrackFormat(0)?.let { f ->
                        if (f.width > 0) matchDisplay(f.width, f.height)
                        val why = DeviceCaps.whyNot(f.sampleMimeType, f.width, f.height, f.frameRate, (f.colorInfo?.lumaBitdepth ?: 8) > 8)
                        if (why.isNotBlank()) beyondDevice(why)
                        if (f.width > 0 && !DeviceCaps.canDecode(f.sampleMimeType, f.width, f.height)) {
                            tooBig(f.width, f.height, f.sampleMimeType ?: "")
                        }
                    }
                    // "not listed by the device" (EXCEEDS_CAPABILITIES, e.g. HEVC 10-bit on Allwinner) still plays:
                    // the Doctor channel test shows its picture. Only a real "no decoder" goes to VLC.
                    // Audio or video present but no decoder for it (e.g. AC3 on some devices) -> let VLC try.
                    val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                    val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                    if ((audio.isNotEmpty() && audio.none { it.isSupported(true) }) || (video.isNotEmpty() && video.none { it.isSupported(true) })) {
                        onEngineError(L.t("صيغة الصوت/الصورة غير مدعومة في ExoPlayer", "Audio/video codec not supported by ExoPlayer"), false)
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) = onVideoSize(videoSize.width, videoSize.height)
                override fun onRenderedFirstFrame() { firstFrame = true }
            })
            player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                    name: String, initializedTimestampMs: Long, initializationDurationMs: Long,
                ) { decoderName = name }
            })
            pv.player = player
            p = player
            player.setMediaItem(item.build())
            player.prepare()
            player.playWhenReady = true
        }

        private var firstFrame = false
        private var uhd = false
        var tunneled = false
        /** Average brightness 0..1 of the picture on screen (null = cannot be read on this device). */
        fun sampleBrightness(cb: (Float?) -> Unit) {
            val sv = pv.videoSurfaceView as? android.view.SurfaceView
            if (Build.VERSION.SDK_INT < 24 || sv == null || sv.width == 0 || !sv.holder.surface.isValid) { cb(null); return }
            val bmp = android.graphics.Bitmap.createBitmap(64, 36, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                android.view.PixelCopy.request(sv, bmp, { res ->
                    if (res != android.view.PixelCopy.SUCCESS) { bmp.recycle(); cb(null); return@request }
                    var sum = 0.0
                    for (y in 0 until 36) for (x in 0 until 64) {
                        val c = bmp.getPixel(x, y)
                        sum += (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0
                    }
                    bmp.recycle()
                    cb((sum / (64 * 36)).toFloat())
                }, android.os.Handler(android.os.Looper.getMainLooper()))
            } catch (t: Throwable) { bmp.recycle(); cb(null) }
        }
        fun framesDrawn(): Int = p?.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount } ?: 0
        override fun sourceFps(): Float = p?.videoFormat?.frameRate?.takeIf { it > 0f } ?: 0f
        override fun framesCount(): Int = if (p?.videoDecoderCounters == null) -1 else framesDrawn()
        override fun stats(): String {
            val c = p?.videoDecoderCounters ?: return "ExoPlayer${if (tunneled) " (direct)" else ""} • " + L.t("لا فاك ترميز بعد", "no decoder yet")
            c.ensureUpdated()
            val f = p?.videoFormat
            return "ExoPlayer${if (tunneled) " (direct)" else ""} • ${decoderName.substringAfterLast('.').ifBlank { "-" }} • " +
                (f?.let { "${it.width}x${it.height} " } ?: "") +
                L.t("مرسومة ", "drawn ") + c.renderedOutputBufferCount + L.t(" • مُسقطة ", " • dropped ") + c.droppedBufferCount +
                L.t(" • متخطاة ", " • skipped ") + c.skippedOutputBufferCount + L.t(" • صورة ", " • picture ") + (if (firstFrame) "✓" else "✖")
        }
        private var decoderName = ""
        override fun decoderInfo(): String {
            val pl = p ?: return ""
            val f = pl.videoFormat ?: return L.t("فيديو: -", "Video: -")
            val color = f.colorInfo?.let { c ->
                when (c.colorTransfer) { 6 -> "HDR10/PQ"; 7 -> "HLG"; else -> "SDR" } + " ${c.lumaBitdepth.takeIf { it > 0 }?.let { "${it}bit" } ?: ""}"
            } ?: "SDR?"
            val why = DeviceCaps.whyNot(f.sampleMimeType, f.width, f.height, f.frameRate, (f.colorInfo?.lumaBitdepth ?: 8) > 8)
            return L.t("فيديو: ", "Video: ") + "${f.sampleMimeType} ${f.codecs ?: ""} ${f.width}x${f.height} ${if (f.frameRate > 0) "${f.frameRate.toInt()}fps" else ""} $color\n" +
                (if (why.isNotBlank()) L.t("⚠ أكبر من قدرة الجهاز: ", "⚠ Beyond this device: ") + why + "\n" else L.t("✅ ضمن قدرة الجهاز\n", "✅ Within device limits\n")) +
                L.t("فاك الترميز: ", "Decoder: ") + decoderName.ifBlank { "-" } + "  •  " + L.t("صورة: ", "Picture: ") + (if (firstFrame) "✓" else "✖")
        }
        override fun hasPicture(): Boolean {
            if (tunneled) return true   // not reported in tunneled mode on many boxes
            val pl = p ?: return true
            val hasVideo = pl.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            return firstFrame || framesDrawn() > 0 || !hasVideo
        }

        override fun release() { pv.player = null; p?.release(); p = null }
        override fun setPlaying(play: Boolean) { p?.playWhenReady = play }
        override fun isPlaying() = p?.playWhenReady == true
        override fun seekBy(ms: Long) { p?.let { it.seekTo((it.currentPosition + ms).coerceAtLeast(0)) } }
        override fun position() = p?.currentPosition ?: 0L
        override fun duration() = p?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        override fun setResize(idx: Int) { pv.resizeMode = modes[idx.coerceIn(0, modes.size - 1)] }
        override fun videoSize(): Pair<Int, Int> = p?.videoSize?.let { it.width to it.height } ?: (0 to 0)
        override fun seekTo(ms: Long) { p?.seekTo(ms.coerceAtLeast(0)) }
        override fun setSpeed(speed: Float) { p?.setPlaybackSpeed(speed) }
        override fun setAudioDelay(ms: Long) = ms == 0L
        override fun setSubtitleDelay(ms: Long) = ms == 0L

        override fun addSubtitle(file: File): Boolean {
            val player = p ?: return false
            val cur = player.currentMediaItem ?: return false
            val mime = when (file.extension.lowercase()) {
                "ass", "ssa" -> MimeTypes.TEXT_SSA
                "vtt" -> MimeTypes.TEXT_VTT
                "ttml", "dfxp", "xml" -> MimeTypes.APPLICATION_TTML
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            val sub = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                .setMimeType(mime).setLanguage("und").setSelectionFlags(C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED).build()
            val pos = player.currentPosition
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage("und").build()
            player.setMediaItem(cur.buildUpon().setSubtitleConfigurations(listOf(sub)).build(), pos)
            player.prepare()
            player.playWhenReady = true
            return true
        }

        override fun tracks(kind: Int) {
            val player = p ?: return
            val type = when (kind) { 0 -> C.TRACK_TYPE_VIDEO; 1 -> C.TRACK_TYPE_AUDIO; else -> C.TRACK_TYPE_TEXT }
            val title = when (kind) { 0 -> L.t("الجودة / الدقة", "Video quality"); 1 -> L.t("مسار الصوت", "Audio track"); else -> L.t("الترجمة", "Subtitles") }
            TrackSelectionDialogBuilder(this@PlayerActivity, title, player, type)
                .setAllowAdaptiveSelections(type == C.TRACK_TYPE_VIDEO)
                .build()
                .show()
        }
    }

    // ===================================================================== VLC
    private inner class VlcEngine : Engine {
        override val name = "VLC"
        private val layout = VLCVideoLayout(this@PlayerActivity)
        private val libVlc = LibVLC(this@PlayerActivity, arrayListOf(
            "--network-caching=$vlcCache",
            "--live-caching=$vlcCache",
            "--avcodec-skiploopfilter=1",
            "--audio-time-stretch",
            "--no-stats",
        ).apply {
            // interlaced channels (1080i / 576i): one picture per field = 50 / 60 real pictures a second
            if (ProfileStore.settings.value.motionMode != "off") { add("--deinterlace=-1"); add("--deinterlace-mode=yadif2x") }
        })
        private val mp = MediaPlayer(libVlc)
        private var attached = false
        private var pfd: ParcelFileDescriptor? = null
        override val view: View get() = layout

        private val scales = arrayOf(
            MediaPlayer.ScaleType.SURFACE_BEST_FIT, MediaPlayer.ScaleType.SURFACE_FILL,
            MediaPlayer.ScaleType.SURFACE_FIT_SCREEN, MediaPlayer.ScaleType.SURFACE_16_9,
        )

        override fun play(r: PlayRequest) {
            if (!attached) { mp.attachViews(layout, null, true, false); attached = true }
            mp.setEventListener(MediaPlayer.EventListener { ev ->
                runOnUiThread {
                    when (ev.type) {
                        MediaPlayer.Event.Playing -> { onBuffering(false); onReady() }
                        MediaPlayer.Event.Buffering -> onBuffering(ev.buffering < 100f && !ready)
                        MediaPlayer.Event.Vout -> {
                            if (ev.voutCount > 0) gotVout = true
                            runCatching { val (w, h) = videoSize(); if (w > 0) onVideoSize(w, h) }
                        }
                        MediaPlayer.Event.EncounteredError -> onEngineError(L.t("VLC لم يستطع فتح البث", "VLC could not open the stream"), false)
                        MediaPlayer.Event.EndReached -> {
                            if (isLive) liveEnded()
                            else watch?.let { w -> val d = duration(); if (d > 0) ProfileStore.putHistory(w.copy(position = d, duration = d)) }
                        }
                        else -> Unit
                    }
                }
            })
            val uri = Uri.parse(r.url)
            val media = if (uri.scheme == "content") {
                // local file chosen from the device / USB: VLC reads it through a file descriptor
                pfd = contentResolver.openFileDescriptor(uri, "r")
                Media(libVlc, pfd!!.fileDescriptor)
            } else Media(libVlc, uri)
            media.setHWDecoderEnabled(true, false)
            media.addOption(":network-caching=$vlcCache")
            if (r.isLive) media.addOption(":http-reconnect")
            media.addOption(":http-user-agent=" + r.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA })
            r.headers["Referer"]?.let { media.addOption(":http-referrer=$it") }
            mp.setMedia(media)
            media.release()
            mp.play()
        }

        override fun release() {
            runCatching { mp.setEventListener(null) }
            runCatching { if (attached) mp.detachViews() }
            attached = false
            // stop() can wait a long time on a server that does not answer: never on the main thread
            // (that froze the app until Android closed it)
            val p = mp; val lib = libVlc; val fd = pfd
            releasing = Thread({
                runCatching { p.stop() }
                runCatching { p.release() }
                runCatching { lib.release() }
                runCatching { fd?.close() }
            }, "vlc-release").also { it.start() }
        }

        override fun seekTo(ms: Long) { if (mp.isSeekable) mp.setTime(ms.coerceAtLeast(0)) }
        override fun setSpeed(speed: Float) { mp.setRate(speed) }
        override fun setAudioDelay(ms: Long): Boolean = mp.setAudioDelay(ms * 1000)
        override fun setSubtitleDelay(ms: Long): Boolean = mp.setSpuDelay(ms * 1000)
        override fun addSubtitle(file: File): Boolean = runCatching { mp.addSlave(0, Uri.fromFile(file), true) }.getOrDefault(false)

        override fun setPlaying(play: Boolean) { if (play) mp.play() else mp.pause() }
        override fun isPlaying() = mp.isPlaying
        override fun seekBy(ms: Long) { if (mp.isSeekable) mp.setTime((mp.time + ms).coerceAtLeast(0)) }
        override fun position() = mp.time.coerceAtLeast(0)
        private var gotVout = false
        override fun decoderInfo(): String = runCatching {
            val t = mp.currentVideoTrack
            L.t("فيديو: ", "Video: ") + (t?.let { "${it.codec} ${it.width}x${it.height}" } ?: "-") +
                "  •  " + L.t("نافذة صورة: ", "Video window: ") + (if (gotVout) "✓" else "✖")
        }.getOrDefault("")
        /** VLC opened no video window although the file has a picture track (black screen, sound only). */
        override fun hasPicture(): Boolean = gotVout || runCatching { mp.videoTracksCount <= 0 }.getOrDefault(true)
        override fun duration() = mp.length.coerceAtLeast(0)
        override fun setResize(idx: Int) { mp.setVideoScale(scales[idx.coerceIn(0, scales.size - 1)]) }

        override fun videoSize(): Pair<Int, Int> {
            val t = runCatching { mp.currentVideoTrack }.getOrNull() ?: return 0 to 0
            return t.width to t.height
        }
        override fun sourceFps(): Float = runCatching {
            val t = mp.currentVideoTrack ?: return 0f
            if (t.frameRateDen > 0) t.frameRateNum.toFloat() / t.frameRateDen else 0f
        }.getOrDefault(0f)

        override fun tracks(kind: Int) {
            if (kind == 0) {
                val (w, h) = videoSize()
                Toast.makeText(this@PlayerActivity,
                    (if (h > 0) "${w}×$h ${L.quality(h)}\n" else "") +
                        L.t("اختيار الجودة يدويًا متاح في ExoPlayer", "Manual quality selection is available in ExoPlayer"),
                    Toast.LENGTH_LONG).show()
                return
            }
            val list = (if (kind == 1) mp.audioTracks else mp.spuTracks)?.toList().orEmpty()
            if (list.isEmpty()) {
                Toast.makeText(this@PlayerActivity, L.t("لا توجد مسارات", "No tracks"), Toast.LENGTH_SHORT).show(); return
            }
            AlertDialog.Builder(this@PlayerActivity)
                .setTitle(if (kind == 1) L.t("مسار الصوت", "Audio track") else L.t("الترجمة", "Subtitles"))
                .setItems(list.map { it.name ?: "#${it.id}" }.toTypedArray()) { _, i ->
                    if (kind == 1) mp.setAudioTrack(list[i].id) else mp.setSpuTrack(list[i].id)
                }
                .show()
        }
    }

    // ------------------------------------------------------------------ helpers
    private fun mimeFor(url: String): String? {
        val u = url.lowercase()
        val path = u.substringBefore('?')
        return when {
            path.endsWith(".m3u8") || u.contains("extension=m3u8") || u.contains("output=m3u8") || u.contains("type=m3u8") -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") || u.contains("format=mpd") -> MimeTypes.APPLICATION_MPD
            path.endsWith(".ism/manifest") || path.endsWith(".isml/manifest") -> MimeTypes.APPLICATION_SS
            else -> null
        }
    }

    /** "kid:key[,kid:key]" (hex) -> ClearKey JSON for local licensing. */
    private fun clearKeyJson(spec: String): String? {
        val pairs = spec.split(',').mapNotNull { p ->
            val kid = p.substringBefore(':').trim(); val key = p.substringAfter(':', "").trim()
            if (kid.length == 32 && key.length == 32) kid to key else null
        }
        if (pairs.isEmpty()) return null
        fun b64(hex: String): String {
            val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }
        val keys = pairs.joinToString(",") { (kid, key) -> "{\"kty\":\"oct\",\"k\":\"${b64(key)}\",\"kid\":\"${b64(kid)}\"}" }
        return "{\"keys\":[$keys],\"type\":\"temporary\"}"
    }
}

/** Opens a stream in VLC / MX Player / Just Player or any installed video player. */
object ExternalPlayer {
    val KNOWN = listOf(
        "" to "Ask / اسأل كل مرة",
        "org.videolan.vlc" to "VLC",
        "net.gtvbox.videoplayer" to "Vimu Media Player",
        "com.mxtech.videoplayer.ad" to "MX Player",
        "com.mxtech.videoplayer.pro" to "MX Player Pro",
        "com.brouken.player" to "Just Player",
        "is.xyz.mpv" to "mpv",
        "org.xbmc.kodi" to "Kodi",
        "com.newin.nplayer.pro" to "nPlayer",
        "org.courville.nova" to "Nova Video Player",
        "com.bsplayer.bspandroid.free" to "BSPlayer",
        "com.kmplayer" to "KMPlayer",
        "video.player.videoplayer" to "XPlayer",
    )

    /** Players installed on this device (anything that opens a video link), known ones first. */
    fun installed(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val probe = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("http://example.com/v.m3u8"), "video/*")
        val found = runCatching {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(probe, 0).mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == ctx.packageName) null else pkg to ri.loadLabel(pm).toString()
            }
        }.getOrDefault(emptyList()).distinctBy { it.first }
        val known = KNOWN.filter { k -> k.first.isEmpty() || found.any { it.first == k.first } }
            .map { k -> if (k.first.isEmpty()) k else k.first to (k.second + " ✓") }
        val others = found.filter { f -> KNOWN.none { it.first == f.first } }.map { it.first to (it.second + " ✓") }
        val missing = KNOWN.filter { k -> k.first.isNotEmpty() && found.none { it.first == k.first } }
            .map { it.first to (it.second + " " + L.t("(غير مثبت)", "(not installed)")) }
        return known + others + missing
    }

    /** Order tried automatically when the app's own players show nothing. */
    val CHAIN = listOf("net.gtvbox.videoplayer", "com.brouken.player", "org.courville.nova", "org.videolan.vlc",
        "is.xyz.mpv", "com.mxtech.videoplayer.ad", "com.mxtech.videoplayer.pro")

    fun isInstalled(ctx: Context, pkg: String): Boolean =
        runCatching { ctx.packageManager.getLaunchIntentForPackage(pkg) != null || ctx.packageManager.getPackageInfo(pkg, 0) != null }.getOrDefault(false)

    fun label(pkg: String): String = KNOWN.firstOrNull { it.first == pkg }?.second ?: pkg

    /** Link for one given player (no new task: the app sees when it comes back). */
    fun intentFor(req: PlayRequest, pkg: String): Intent {
        val ua = req.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA }
        val headers = ArrayList<String>().apply {
            add("User-Agent"); add(ua)
            req.headers.forEach { (k, v) -> add(k); add(v) }
        }
        return Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(req.url), "video/*")
            .putExtra("title", req.title)
            .putExtra("headers", headers.toTypedArray())
            .putExtra("http-user-agent", ua)
            .putExtra("return_result", true)
            .setPackage(pkg)
    }

    fun open(ctx: Context, req: PlayRequest) {
        val ua = req.userAgent.ifBlank { DeviceIdentity.DEFAULT_PLAYER_UA }
        val headers = ArrayList<String>().apply {
            add("User-Agent"); add(ua)
            req.headers.forEach { (k, v) -> add(k); add(v) }
        }
        val base = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(req.url), "video/*")
            .putExtra("title", req.title)
            .putExtra("headers", headers.toTypedArray())
            .putExtra("http-user-agent", ua)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pkg = ProfileStore.settings.value.externalPackage
        if (pkg.isNotBlank()) {
            try { ctx.startActivity(Intent(base).setPackage(pkg)); return } catch (_: ActivityNotFoundException) {
                Toast.makeText(ctx, L.t("المشغل المختار غير مثبت", "Selected player is not installed"), Toast.LENGTH_SHORT).show()
            }
        }
        try {
            ctx.startActivity(Intent.createChooser(base, req.title.ifBlank { "NEW LIFE TV" }).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx, L.t("لا يوجد مشغل خارجي مثبت", "No external player installed"), Toast.LENGTH_LONG).show()
        }
    }
}
