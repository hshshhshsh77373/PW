package com.appforge.builder

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class AppForgeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "build_status",
                "Build Status",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Notifications for APK build completion" }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }
}
