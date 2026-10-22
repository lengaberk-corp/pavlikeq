package com.pavlikeq.equalizer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.pavlikeq.equalizer.interception.ShizukuHelper
import com.pavlikeq.equalizer.service.EqualizerService
import com.pavlikeq.equalizer.ui.poweramp.PowerampEqScreen
import com.pavlikeq.equalizer.ui.theme.PavlikEqTheme
import rikka.shizuku.Shizuku

/**
 * Main entry-point activity for PavlikEQ.
 *
 * Manages runtime permissions (RECORD_AUDIO and POST_NOTIFICATIONS on Android 13+),
 * attaches Shizuku lifecycle listeners, initializes [EqualizerService],
 * and sets up the modern Material 3 Compose UI layer.
 */
class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"
    }

    private val viewModel: EqualizerViewModel by viewModels()

    private val permissionRequestLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val recordAudioGranted = results[Manifest.permission.RECORD_AUDIO] ?: false
        val postNotificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            results[Manifest.permission.POST_NOTIFICATIONS] ?: false
        } else true

        Log.i(TAG, "Permissions result: RECORD_AUDIO=$recordAudioGranted, POST_NOTIFICATIONS=$postNotificationsGranted")
        viewModel.refreshPermissions()
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuHelper.SHIZUKU_REQUEST_CODE) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            Log.i(TAG, "Shizuku permission request result: granted=$granted")
            viewModel.refreshPermissions()
        }
    }

    private val shizukuBinderReceivedListener = Shizuku.OnBinderReceivedListener {
        Log.i(TAG, "Shizuku binder received")
        viewModel.refreshPermissions()
    }

    private val shizukuBinderDeadListener = Shizuku.OnBinderDeadListener {
        Log.i(TAG, "Shizuku binder dead")
        viewModel.refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "MainActivity onCreate")

        // Start Equalizer Foreground Service
        EqualizerService.start(this)

        // Request runtime permissions if missing
        requestAppPermissions()

        // Register Shizuku lifecycle listeners
        ShizukuHelper.registerListeners(
            onBinderReceived = shizukuBinderReceivedListener,
            onBinderDead = shizukuBinderDeadListener,
            onPermissionResult = shizukuPermissionListener
        )

        setContent {
            PavlikEqTheme {
                PowerampEqScreen(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }

    override fun onDestroy() {
        ShizukuHelper.unregisterListeners(
            onBinderReceived = shizukuBinderReceivedListener,
            onBinderDead = shizukuBinderDeadListener,
            onPermissionResult = shizukuPermissionListener
        )
        super.onDestroy()
    }

    private fun requestAppPermissions() {
        val permissionsToRequest = mutableListOf<String>()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionsToRequest.add(Manifest.permission.RECORD_AUDIO)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (permissionsToRequest.isNotEmpty()) {
            permissionRequestLauncher.launch(permissionsToRequest.toTypedArray())
        }
    }
}
