package com.pavlikeq.equalizer

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.pavlikeq.equalizer.data.ConfigStore
import com.pavlikeq.equalizer.ui.theme.AppLocaleHelper

class PavlikEqApp : Application() {
    val settings by lazy { ConfigStore(this) }

    companion object {
        const val CHANNEL_ID = "pavlikeq_service_channel"
    }

    override fun onCreate() {
        super.onCreate()
        updateNotificationChannelLocale()
    }

    fun localizedContext(): Context = AppLocaleHelper.wrapContext(this, settings.appLanguage.value)

    fun updateNotificationChannelLocale() {
        val localized = localizedContext()
        val channel = NotificationChannel(
            CHANNEL_ID,
            localized.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = localized.getString(R.string.notif_channel_desc)
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
}
