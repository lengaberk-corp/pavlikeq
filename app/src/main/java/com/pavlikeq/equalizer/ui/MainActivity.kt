package com.pavlikeq.equalizer.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import com.pavlikeq.equalizer.interception.ShizukuHelper
import com.pavlikeq.equalizer.service.EqualizerService
import com.pavlikeq.equalizer.ui.components.VisualizerPolicy
import com.pavlikeq.equalizer.ui.theme.AppLocaleHelper
import com.pavlikeq.equalizer.ui.theme.PavlikEqTheme
import com.pavlikeq.equalizer.ui.theme.buildPavlikColors
import com.pavlikeq.equalizer.ui.theme.resolveIsDark
import rikka.shizuku.Shizuku

/**
 * Main entry-point activity for PavlikEQ.
 *
 * Manages runtime permissions (POST_NOTIFICATIONS on Android 13+),
 * attaches Shizuku lifecycle listeners, initializes [EqualizerService],
 * and sets up the modern Material 3 Compose UI layer.
 */
class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"
    }

    private val viewModel: EqualizerViewModel by viewModels()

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

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "MainActivity onCreate")

        // Keep system-managed display refresh rate instead of forcing 90 Hz globally.
        // Debug/benchmark builds may supply an optional visualizer FPS override for profiling.
        val isProfilingPackage = packageName.endsWith(".debug") || packageName.endsWith(".benchmark")
        if (isProfilingPackage) {
            val overrideFps = intent?.getIntExtra(VisualizerPolicy.EXTRA_DEBUG_VIZ_FPS, -1) ?: -1
            VisualizerPolicy.debugTargetFpsOverride = overrideFps.takeIf { it > 0 }
        } else {
            VisualizerPolicy.debugTargetFpsOverride = null
        }

        window.statusBarColor = 0xFF171816.toInt()
        window.navigationBarColor = 0xFF232421.toInt()
        EqualizerService.start(this)

        // Register Shizuku lifecycle listeners
        ShizukuHelper.registerListeners(
            onBinderReceived = shizukuBinderReceivedListener,
            onBinderDead = shizukuBinderDeadListener,
            onPermissionResult = shizukuPermissionListener
        )

        setContent {
            val themeMode by viewModel.settings.themeMode.collectAsState()
            val accentColorHex by viewModel.settings.accentColorHex.collectAsState()
            val isDark = resolveIsDark(themeMode, isSystemInDarkTheme())
            val palette = buildPavlikColors(isDark = isDark, accentHex = accentColorHex)
            LaunchedEffect(isDark, palette.background, palette.surface) {
                window.statusBarColor = palette.background.toArgb()
                window.navigationBarColor = palette.surface.toArgb()
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }
            PavlikEqTheme(themeMode = themeMode, accentColorHex = accentColorHex) {
                EqualizerScreen(viewModel = viewModel)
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
}
