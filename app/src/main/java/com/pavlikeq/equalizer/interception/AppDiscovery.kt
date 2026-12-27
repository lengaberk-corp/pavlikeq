package com.pavlikeq.equalizer.interception

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.graphics.drawable.toBitmap

/**
 * Metadata for a discoverable media/audio application or stale persisted rule.
 */
data class DiscoveredApp(
    val packageName: String,
    val label: String,
    val icon: Drawable? = null,
    val iconBitmap: Bitmap? = null,
    val isInstalled: Boolean = true
)

private fun Drawable?.toIconBitmap(): Bitmap? =
    this?.let { runCatching { it.toBitmap(64, 64) }.getOrNull() }

/**
 * Discovers relevant media/audio applications using Android's targeted `<queries>`
 * package visibility declarations (no `QUERY_ALL_PACKAGES` permission).
 */
object AppDiscovery {

    fun loadApps(
        context: Context,
        configuredPackages: Set<String>
    ): List<DiscoveredApp> {
        val pm = context.packageManager
        val discovered = LinkedHashMap<String, DiscoveredApp>()
        val ownPackage = context.packageName

        val targetedIntents = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC),
            Intent(Intent.ACTION_MEDIA_BUTTON),
            Intent("android.media.action.OPEN_AUDIO_EFFECT_CONTROL_SESSION"),
            Intent("android.media.browse.MediaBrowserService")
        )

        for (intent in targetedIntents) {
            try {
                val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
                for (ri in activities) {
                    val pkg = ri.activityInfo?.packageName ?: continue
                    if (pkg == ownPackage || discovered.containsKey(pkg)) continue
                    val label = runCatching { ri.loadLabel(pm)?.toString() }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: pkg
                    val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
                    val bmp = icon.toIconBitmap()
                    discovered[pkg] = DiscoveredApp(pkg, label, if (bmp == null) icon else null, bmp, isInstalled = true)
                }
            } catch (_: Exception) {
                // Ignore query restrictions gracefully.
            }

            try {
                val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentServices(intent, 0)
                }
                for (ri in services) {
                    val pkg = ri.serviceInfo?.packageName ?: continue
                    if (pkg == ownPackage || discovered.containsKey(pkg)) continue
                    val label = runCatching { ri.loadLabel(pm)?.toString() }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: pkg
                    val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
                    val bmp = icon.toIconBitmap()
                    discovered[pkg] = DiscoveredApp(pkg, label, if (bmp == null) icon else null, bmp, isInstalled = true)
                }
            } catch (_: Exception) {
                // Ignore query restrictions gracefully.
            }

            try {
                val receivers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryBroadcastReceivers(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryBroadcastReceivers(intent, 0)
                }
                for (ri in receivers) {
                    val pkg = ri.activityInfo?.packageName ?: continue
                    if (pkg == ownPackage || discovered.containsKey(pkg)) continue
                    val label = runCatching { ri.loadLabel(pm)?.toString() }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: pkg
                    val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
                    val bmp = icon.toIconBitmap()
                    discovered[pkg] = DiscoveredApp(pkg, label, if (bmp == null) icon else null, bmp, isInstalled = true)
                }
            } catch (_: Exception) {
                // Ignore query restrictions gracefully.
            }
        }

        // Resolve any already-configured packages (marks uninstalled apps honestly as stale).
        for (pkg in configuredPackages) {
            if (discovered.containsKey(pkg)) continue
            val appInfo = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkg, 0)
                }
            } catch (_: Exception) {
                null
            }
            if (appInfo != null) {
                val label = runCatching { pm.getApplicationLabel(appInfo)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg
                val icon = runCatching { pm.getApplicationIcon(appInfo) }.getOrNull()
                val bmp = icon.toIconBitmap()
                discovered[pkg] = DiscoveredApp(pkg, label, if (bmp == null) icon else null, bmp, isInstalled = true)
            } else {
                discovered[pkg] = DiscoveredApp(pkg, pkg, icon = null, isInstalled = false)
            }
        }

        return discovered.values.sortedWith(
            compareBy<DiscoveredApp>({ !it.isInstalled }, { it.label.lowercase() }, { it.packageName })
        )
    }
}
