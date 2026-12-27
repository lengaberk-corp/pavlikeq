package com.pavlikeq.equalizer.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Known Android OEM families with aggressive background app killers / launch managers.
 */
enum class OemFamily(val requiresAutoStartGuidance: Boolean) {
    XIAOMI(requiresAutoStartGuidance = true),
    HUAWEI(requiresAutoStartGuidance = true),
    SAMSUNG(requiresAutoStartGuidance = true),
    ONEPLUS(requiresAutoStartGuidance = true),
    OPPO_REALME(requiresAutoStartGuidance = true),
    VIVO(requiresAutoStartGuidance = true),
    ASUS(requiresAutoStartGuidance = true),
    MEIZU(requiresAutoStartGuidance = true),
    TRANSSION(requiresAutoStartGuidance = true),
    GENERIC(requiresAutoStartGuidance = false);

    companion object {
        fun detect(
            manufacturer: String = Build.MANUFACTURER.orEmpty(),
            brand: String = Build.BRAND.orEmpty()
        ): OemFamily {
            val combined = "$manufacturer $brand".lowercase(Locale.ROOT)
            return when {
                "xiaomi" in combined || "redmi" in combined || "poco" in combined -> XIAOMI
                "huawei" in combined || "honor" in combined -> HUAWEI
                "samsung" in combined -> SAMSUNG
                "oneplus" in combined -> ONEPLUS
                "oppo" in combined || "realme" in combined -> OPPO_REALME
                "vivo" in combined || "iqoo" in combined -> VIVO
                "asus" in combined -> ASUS
                "meizu" in combined -> MEIZU
                "tecno" in combined || "infinix" in combined || "itel" in combined -> TRANSSION
                else -> GENERIC
            }
        }
    }
}

/**
 * Immutable snapshot of background-protection and optional runtime permission states.
 */
data class PermissionStatus(
    val notificationsGranted: Boolean = true,
    val ignoringBatteryOptimizations: Boolean = true,
    val backgroundRestricted: Boolean = false,
    val recordAudioGranted: Boolean = false,
    val bluetoothConnectGranted: Boolean = true,
    val hasDumpPermission: Boolean = false,
    val oemFamily: OemFamily = OemFamily.GENERIC,
    val oemAutoStartAcknowledged: Boolean = false
) {
    val oemAutoStartNeedsAttention: Boolean
        get() = oemFamily.requiresAutoStartGuidance && !oemAutoStartAcknowledged

    val missingEssentialCount: Int
        get() = listOf(
            !ignoringBatteryOptimizations,
            backgroundRestricted,
            oemAutoStartNeedsAttention,
            !notificationsGranted
        ).count { it }

    val hasSystemBackgroundWarning: Boolean
        get() = !ignoringBatteryOptimizations || backgroundRestricted || !notificationsGranted

    val allEssentialGranted: Boolean
        get() = missingEssentialCount == 0

    val supportsNotificationsPermission: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    val supportsBluetoothPermission: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
}

/**
 * Checks permission/power-saving states and safely resolves OEM launch-management settings.
 */
object BackgroundPermissionsHelper {

    fun check(
        context: Context,
        oemAutoStartAcknowledged: Boolean,
        hasDumpPermission: Boolean
    ): PermissionStatus {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

        val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val ignoringBattery = runCatching {
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: true
        }.getOrDefault(true)

        val backgroundRestricted = runCatching {
            activityManager?.isBackgroundRestricted ?: false
        }.getOrDefault(false)

        val recordAudioGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val bluetoothConnectGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        return PermissionStatus(
            notificationsGranted = notificationsGranted,
            ignoringBatteryOptimizations = ignoringBattery,
            backgroundRestricted = backgroundRestricted,
            recordAudioGranted = recordAudioGranted,
            bluetoothConnectGranted = bluetoothConnectGranted,
            hasDumpPermission = hasDumpPermission,
            oemFamily = OemFamily.detect(),
            oemAutoStartAcknowledged = oemAutoStartAcknowledged
        )
    }

    @SuppressLint("BatteryLife")
    fun openIgnoreBatteryOptimizationDialog(context: Context): Boolean {
        val packageUri = Uri.parse("package:${context.packageName}")
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)
        if (tryStartActivity(context, directIntent)) return true
        if (openBatteryOptimizationList(context)) return true
        return openAppDetails(context)
    }

    fun openBatteryOptimizationList(context: Context): Boolean {
        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        if (tryStartActivity(context, listIntent)) return true
        return openAppDetails(context)
    }

    fun openNotificationSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        if (tryStartActivity(context, intent)) return true
        return openAppDetails(context)
    }

    fun openAppDetails(context: Context): Boolean {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
        return tryStartActivity(context, intent)
    }

    /**
     * Attempts to open the OEM-specific auto-start / app launch management screen.
     * Returns `true` if a manufacturer screen opened, or `false` if it fell back to App Info.
     */
    fun openOemAutoStartSettings(context: Context, oemFamily: OemFamily): Boolean {
        val candidates = oemAutoStartIntents(context.packageName, oemFamily)
        for (intent in candidates) {
            if (tryStartActivity(context, intent)) {
                return true
            }
        }
        openAppDetails(context)
        return false
    }

    private fun oemAutoStartIntents(packageName: String, oemFamily: OemFamily): List<Intent> =
        when (oemFamily) {
            OemFamily.XIAOMI -> listOf(
                componentIntent(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                ),
                componentIntent(
                    "com.miui.powerkeeper",
                    "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
                ).apply {
                    putExtra("package_name", packageName)
                }
            )
            OemFamily.HUAWEI -> listOf(
                componentIntent(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                ),
                componentIntent(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"
                ),
                componentIntent(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.optimize.process.ProtectActivity"
                ),
                componentIntent(
                    "com.hihonor.systemmanager",
                    "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                )
            )
            OemFamily.SAMSUNG -> listOf(
                componentIntent(
                    "com.samsung.android.lool",
                    "com.samsung.android.sm.battery.ui.BatteryActivity"
                ),
                componentIntent(
                    "com.samsung.android.sm",
                    "com.samsung.android.sm.ui.battery.BatteryActivity"
                )
            )
            OemFamily.ONEPLUS -> listOf(
                componentIntent(
                    "com.oneplus.security",
                    "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"
                ),
                componentIntent(
                    "com.oplus.safecenter",
                    "com.oplus.safecenter.permission.startup.StartupAppListActivity"
                ),
                componentIntent(
                    "com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                )
            )
            OemFamily.OPPO_REALME -> listOf(
                componentIntent(
                    "com.oplus.safecenter",
                    "com.oplus.safecenter.permission.startup.StartupAppListActivity"
                ),
                componentIntent(
                    "com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                ),
                componentIntent(
                    "com.coloros.safecenter",
                    "com.coloros.safecenter.startupapp.StartupAppListActivity"
                ),
                componentIntent(
                    "com.oppo.safe",
                    "com.oppo.safe.permission.startup.StartupAppListActivity"
                )
            )
            OemFamily.VIVO -> listOf(
                componentIntent(
                    "com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
                ),
                componentIntent(
                    "com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                ),
                componentIntent(
                    "com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
                )
            )
            OemFamily.ASUS -> listOf(
                componentIntent(
                    "com.asus.mobilemanager",
                    "com.asus.mobilemanager.autostart.AutoStartActivity"
                ),
                componentIntent(
                    "com.asus.mobilemanager",
                    "com.asus.mobilemanager.entry.FunctionActivity"
                )
            )
            OemFamily.MEIZU -> listOf(
                Intent("com.meizu.safe.security.SHOW_APPSEC").apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    putExtra("packageName", packageName)
                }
            )
            OemFamily.TRANSSION -> listOf(
                componentIntent(
                    "com.transsion.phonemaster",
                    "com.cyin.himgr.autostart.AutoStartActivity"
                ),
                componentIntent(
                    "com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                )
            )
            OemFamily.GENERIC -> emptyList()
        }

    private fun componentIntent(pkg: String, cls: String): Intent = Intent().apply {
        component = ComponentName(pkg, cls)
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean {
        return runCatching {
            val resolved = intent.resolveActivity(context.packageManager) ?: return false
            if (resolved.packageName.isNullOrBlank()) return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
