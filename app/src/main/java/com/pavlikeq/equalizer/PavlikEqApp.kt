package com.pavlikeq.equalizer

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.pavlikeq.equalizer.data.ConfigStore

class PavlikEqApp : Application() {
    val settings by lazy { ConfigStore(this) }

    companion object {
        const val CHANNEL_ID = "pavlikeq_service_channel"
        const val CHANNEL_NAME = "PavlikEQ Audio Engine"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW)
        channel.description = "Состояние и управление эквалайзером"
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
}
