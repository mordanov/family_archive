package com.familyarchive.uploader.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import com.familyarchive.core.i18n.localized
import com.familyarchive.uploader.R

object Notifications {
    private const val CHANNEL_PROGRESS = "uploads"
    private const val CHANNEL_ALERTS = "alerts"
    private const val ID_PROGRESS = 1
    private const val ID_SIGN_IN = 2

    fun createChannels(context: Context) {
        val res = context.localized()
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_PROGRESS, res.getString(R.string.channel_uploads), NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CHANNEL_ALERTS, res.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    fun foregroundInfo(context: Context, done: Int, total: Int): ForegroundInfo {
        val res = context.localized()
        val notification = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(res.getString(R.string.notification_uploading))
            .setContentText(res.getString(R.string.notification_progress, done + 1, total))
            .setProgress(total, done, false)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(ID_PROGRESS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    @SuppressLint("MissingPermission") // checked below
    fun signInAgain(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val res = context.localized()
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(res.getString(R.string.notification_sign_in_title))
            .setContentText(res.getString(R.string.notification_sign_in_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(ID_SIGN_IN, notification)
    }
}
