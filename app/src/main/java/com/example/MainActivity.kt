package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.service.ScreenOverlayService

class MainActivity : ComponentActivity() {

  private var pendingStart = false

  private val overlayPermissionLauncher =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
      if (Settings.canDrawOverlays(this) && pendingStart) {
        pendingStart = false
        launchScreenCapture()
      } else {
        pendingStart = false
      }
    }

  private val projectionLauncher =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      val data = result.data
      if (result.resultCode == Activity.RESULT_OK && data != null) {
        val intent = ScreenOverlayService.createStartIntent(this, result.resultCode, data)
        ContextCompat.startForegroundService(this, intent)
      }
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
      ) {
        Button(onClick = {
          if (!Settings.canDrawOverlays(this@MainActivity)) {
            pendingStart = true
            overlayPermissionLauncher.launch(
              Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
              ),
            )
          } else {
            launchScreenCapture()
          }
        }) {
          Text(stringResource(R.string.btn_start))
        }

        Button(onClick = {
          pendingStart = false
          startService(ScreenOverlayService.createStopIntent(this@MainActivity))
        }) {
          Text(stringResource(R.string.btn_stop))
        }
      }
    }
  }

  private fun launchScreenCapture() {
    val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    projectionLauncher.launch(manager.createScreenCaptureIntent())
  }
}
