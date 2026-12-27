package com.glasswave.player

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.glasswave.player.data.CloudSyncRepository
import com.glasswave.player.playback.GlassWavePlaybackService
import com.glasswave.player.ui.screens.GlassWaveRootScreen
import com.glasswave.player.ui.theme.GlassWaveTheme
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        CloudSyncRepository.init(applicationContext)
        intent?.data?.takeIf { it.scheme == "glasswave" }?.let {
            CloudSyncRepository.completeAuthFromDeepLink(it)
        }

        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }

        setContent {
            GlassWaveTheme {
                GlassWaveRootScreen(
                    onMinimizeToBackground = { moveTaskToBack(true) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.takeIf { it.scheme == "glasswave" }?.let {
            CloudSyncRepository.completeAuthFromDeepLink(it)
        }
    }

    override fun onStart() {
        super.onStart()
        val sessionToken = SessionToken(this, ComponentName(this, GlassWavePlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
    }

    override fun onResume() {
        super.onResume()
        CloudSyncRepository.setAppInForeground(true)
    }

    override fun onPause() {
        CloudSyncRepository.setAppInForeground(false)
        super.onPause()
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }
}
