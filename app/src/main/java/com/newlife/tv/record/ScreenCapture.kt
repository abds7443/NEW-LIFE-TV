package com.newlife.tv.record

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.newlife.tv.data.L
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Screen capture ("snipping tool"): 📸 a picture of the screen, or ⏺ a video of the screen until ⏹.
 * Android asks the user each time ("start recording / casting?") — that is the system's own protection.
 * Saved in Pictures/NewLifeTV and Movies/NewLifeTV. Protected (DRM) pictures stay black, as on every app.
 */
object ScreenCapture {
    const val SHOT = "shot"
    const val RECORD = "record"
    @Volatile var recording = false
        internal set

    /** Opens the system permission window, then takes the picture or starts the video. */
    fun start(ctx: Context, mode: String) {
        if (mode == RECORD && recording) { stop(ctx); return }
        ctx.startActivity(Intent(ctx, CaptureActivity::class.java).putExtra("mode", mode).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun stop(ctx: Context) {
        ctx.startService(Intent(ctx, ScreenCaptureService::class.java).setAction("stop"))
    }
}

/** Invisible window that only asks Android for the screen-capture permission. */
class CaptureActivity : Activity() {
    private var mode = ScreenCapture.SHOT
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra("mode") ?: ScreenCapture.SHOT
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        runCatching { startActivityForResult(mpm.createScreenCaptureIntent(), 77) }.onFailure {
            Toast.makeText(this, L.t("هذا الجهاز لا يدعم تصوير الشاشة", "This device cannot capture the screen"), Toast.LENGTH_LONG).show()
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 77 && resultCode == RESULT_OK && data != null) {
            ContextCompat.startForegroundService(this, Intent(this, ScreenCaptureService::class.java)
                .putExtra("mode", mode).putExtra("code", resultCode).putExtra("data", data))
        } else Toast.makeText(this, L.t("أُلغي تصوير الشاشة", "Screen capture cancelled"), Toast.LENGTH_SHORT).show()
        finish()
    }
}

class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var reader: ImageReader? = null
    private var videoUri: Uri? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { finishRecording(); return START_NOT_STICKY }
        val mode = intent?.getStringExtra("mode") ?: ScreenCapture.SHOT
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("data", Intent::class.java)
                            else @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
        val code = intent?.getIntExtra("code", 0) ?: 0
        goForeground(mode == ScreenCapture.RECORD)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = runCatching { mpm.getMediaProjection(code, data) }.getOrNull()
        val p = projection ?: run { toast(L.t("تعذّر تصوير الشاشة", "Screen capture failed")); stopSelf(); return START_NOT_STICKY }
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { main.post { finishRecording() } } }, main)
        // let the permission window disappear before the picture is taken
        main.postDelayed({ if (mode == ScreenCapture.RECORD) startVideo(p) else takeShot(p) }, 700)
        return START_NOT_STICKY
    }

    private fun metrics(): DisplayMetrics {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
        return m
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    // ---------------------------------------------------------------- 📸 picture
    private fun takeShot(p: MediaProjection) {
        val m = metrics()
        val w = m.widthPixels; val h = m.heightPixels
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2).also { reader = it }
        display = p.createVirtualDisplay("nl-shot", w, h, m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, main)
        var done = false
        r.setOnImageAvailableListener({ rd ->
            if (done) return@setOnImageAvailableListener
            val img = rd.acquireLatestImage() ?: return@setOnImageAvailableListener
            done = true
            try {
                val plane = img.planes[0]
                val rowPad = plane.rowStride - plane.pixelStride * w
                val bmp = Bitmap.createBitmap(w + rowPad / plane.pixelStride, h, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val out = Bitmap.createBitmap(bmp, 0, 0, w, h)
                val uri = savePicture(out)
                toast(if (uri != null) L.t("📸 حُفظت اللقطة في Pictures/NewLifeTV", "📸 Screenshot saved in Pictures/NewLifeTV")
                      else L.t("تعذّر حفظ اللقطة", "Could not save the screenshot"))
            } catch (t: Throwable) {
                toast(L.t("تعذّر حفظ اللقطة", "Could not save the screenshot"))
            } finally {
                img.close()
                main.post { release(); stopSelf() }
            }
        }, main)
    }

    private fun savePicture(b: Bitmap): Uri? {
        val name = "NewLifeTV_${stamp()}.png"
        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/NewLifeTV")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
        contentResolver.openOutputStream(uri)?.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: return null
        return uri
    }

    // ---------------------------------------------------------------- ⏺ video
    private fun startVideo(p: MediaProjection) {
        val m = metrics()
        // even sizes, at most 1920 wide (box encoders)
        var w = m.widthPixels; var h = m.heightPixels
        if (w > 1920) { h = h * 1920 / w; w = 1920 }
        w -= w % 2; h -= h % 2
        val name = "NewLifeTV_${stamp()}.mp4"
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/NewLifeTV")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
        val fd = uri?.let { contentResolver.openFileDescriptor(it, "w") }
        if (uri == null || fd == null) { toast(L.t("تعذّر إنشاء ملف الفيديو", "Could not create the video file")); release(); stopSelf(); return }
        videoUri = uri
        try {
            val rec = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()).also { recorder = it }
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setOutputFile(fd.fileDescriptor)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            rec.setVideoSize(w, h)
            rec.setVideoFrameRate(30)
            rec.setVideoEncodingBitRate(6_000_000)
            rec.prepare()
            display = p.createVirtualDisplay("nl-rec", w, h, m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, rec.surface, null, main)
            rec.start()
            fd.close()
            ScreenCapture.recording = true
            toast(L.t("⏺ بدأ تسجيل الشاشة — للإيقاف: من الإشعار أو زر ⏹", "⏺ Screen recording started — stop it from the notification or ⏹"))
        } catch (t: Throwable) {
            runCatching { fd.close() }
            runCatching { contentResolver.delete(uri, null, null) }
            videoUri = null
            toast(L.t("تعذّر بدء التسجيل: ", "Could not start recording: ") + (t.message ?: t.javaClass.simpleName))
            release(); stopSelf()
        }
    }

    private fun finishRecording() {
        val wasRecording = ScreenCapture.recording
        ScreenCapture.recording = false
        runCatching { recorder?.stop() }
        release()
        videoUri?.let { uri ->
            if (Build.VERSION.SDK_INT >= 29) runCatching {
                contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            }
            if (wasRecording) toast(L.t("⏹ حُفظ الفيديو في Movies/NewLifeTV", "⏹ Video saved in Movies/NewLifeTV"))
        }
        videoUri = null
        stopSelf()
    }

    private fun release() {
        runCatching { recorder?.reset(); recorder?.release() }; recorder = null
        runCatching { display?.release() }; display = null
        runCatching { reader?.close() }; reader = null
        runCatching { projection?.stop() }; projection = null
    }

    private fun goForeground(video: Boolean) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("capture", "Screen capture", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 5, Intent(this, ScreenCaptureService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n: Notification = NotificationCompat.Builder(this, "capture")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(if (video) L.t("⏺ تسجيل الشاشة", "⏺ Recording the screen") else L.t("📸 لقطة الشاشة", "📸 Screenshot"))
            .setOngoing(true)
            .apply { if (video) addAction(android.R.drawable.ic_media_pause, L.t("⏹ إيقاف", "⏹ Stop"), stop) }
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(42, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(42, n)
    }

    private fun toast(t: String) = main.post { Toast.makeText(applicationContext, t, Toast.LENGTH_LONG).show() }

    override fun onDestroy() { if (ScreenCapture.recording) finishRecording(); super.onDestroy() }
}
