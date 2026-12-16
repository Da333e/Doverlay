package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.R
import com.example.overlay.TableOverlayView

class ScreenOverlayService : Service() {

  private var windowManager: WindowManager? = null
  private var overlayView: TableOverlayView? = null
  private var mediaProjection: MediaProjection? = null
  private var virtualDisplay: VirtualDisplay? = null
  private var imageReader: ImageReader? = null
  private var captureThread: HandlerThread? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_START -> {
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData = extractResultData(intent)
        if (resultCode != Activity.RESULT_OK || resultData == null) {
          stopSelf()
          return START_NOT_STICKY
        }
        startForegroundServiceNotification()
        startOverlayAndCapture(resultCode, resultData)
      }
      ACTION_STOP -> {
        cleanup()
        stopSelf()
      }
      else -> stopSelf()
    }
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    cleanup()
    super.onDestroy()
  }

  private fun startForegroundServiceNotification() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        CHANNEL_ID,
        getString(R.string.notif_channel_name),
        NotificationManager.IMPORTANCE_LOW,
      )
      getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_menu_view)
      .setContentTitle(getString(R.string.notif_title))
      .setContentText(getString(R.string.notif_text))
      .setOngoing(true)
      .build()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ServiceCompat.startForeground(
        this,
        NOTIFICATION_ID,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
      )
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }

  private fun startOverlayAndCapture(resultCode: Int, resultData: Intent) {
    cleanup()
    if (!Settings.canDrawOverlays(this)) {
      stopSelf()
      return
    }

    val projectionManager =
      getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    val projection = projectionManager.getMediaProjection(resultCode, resultData) ?: run {
      stopSelf()
      return
    }
    mediaProjection = projection

    val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    windowManager = wm

    val width: Int
    val height: Int
    val densityDpi = resources.displayMetrics.densityDpi.coerceAtLeast(DisplayMetrics.DENSITY_DEFAULT)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val bounds = wm.maximumWindowMetrics.bounds
      width = bounds.width().coerceAtLeast(1)
      height = bounds.height().coerceAtLeast(1)
    } else {
      val metrics = DisplayMetrics()
      @Suppress("DEPRECATION")
      wm.defaultDisplay.getRealMetrics(metrics)
      width = metrics.widthPixels.coerceAtLeast(1)
      height = metrics.heightPixels.coerceAtLeast(1)
    }

    val thread = HandlerThread("OverlayCaptureThread").apply { start() }
    captureThread = thread
    val handler = Handler(thread.looper)

    projection.registerCallback(object : MediaProjection.Callback() {
      override fun onStop() {
        cleanup()
        stopSelf()
      }
    }, handler)

    val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).apply {
      setOnImageAvailableListener({ ir ->
        ir.acquireLatestImage()?.close()
      }, handler)
    }
    imageReader = reader

    virtualDisplay = projection.createVirtualDisplay(
      "TableOverlayDisplay",
      width,
      height,
      densityDpi,
      DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
      reader.surface,
      null,
      handler,
    )

    val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
      @Suppress("DEPRECATION")
      WindowManager.LayoutParams.TYPE_PHONE
    }

    val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
      WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
      WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
      WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.MATCH_PARENT,
      WindowManager.LayoutParams.MATCH_PARENT,
      type,
      flags,
      PixelFormat.TRANSLUCENT,
    ).apply {
      gravity = Gravity.TOP or Gravity.START
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode =
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
      }
    }

    val view = TableOverlayView(this)
    wm.addView(view, params)
    overlayView = view
  }

  private fun cleanup() {
    overlayView?.let { v -> runCatching { windowManager?.removeViewImmediate(v) } }
    overlayView = null
    windowManager = null

    runCatching { virtualDisplay?.release() }
    virtualDisplay = null

    runCatching { imageReader?.close() }
    imageReader = null

    runCatching { mediaProjection?.stop() }
    mediaProjection = null

    captureThread?.quitSafely()
    captureThread = null
  }

  @Suppress("DEPRECATION")
  private fun extractResultData(intent: Intent): Intent? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
    } else {
      intent.getParcelableExtra(EXTRA_RESULT_DATA)
    }

  companion object {
    const val ACTION_START = "com.example.action.START"
    const val ACTION_STOP = "com.example.action.STOP"
    const val EXTRA_RESULT_CODE = "extra_result_code"
    const val EXTRA_RESULT_DATA = "extra_result_data"
    private const val CHANNEL_ID = "table_overlay_channel"
    private const val NOTIFICATION_ID = 1001

    fun createStartIntent(context: Context, resultCode: Int, data: Intent): Intent =
      Intent(context, ScreenOverlayService::class.java).apply {
        action = ACTION_START
        putExtra(EXTRA_RESULT_CODE, resultCode)
        putExtra(EXTRA_RESULT_DATA, data)
      }

    fun createStopIntent(context: Context): Intent =
      Intent(context, ScreenOverlayService::class.java).apply {
        action = ACTION_STOP
      }
  }
}
