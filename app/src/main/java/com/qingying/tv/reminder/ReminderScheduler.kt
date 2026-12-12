package com.qingying.tv.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.qingying.tv.R
import com.qingying.tv.data.model.EpgProgramme
import com.qingying.tv.ui.MainActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 节目开播预约提醒 */
object ReminderScheduler {

    const val CHANNEL_ID = "tvlive_reminders"
    private const val NOTIF_ID_BASE = 0x1000

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(
                CHANNEL_ID, "节目开播提醒", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "预约的节目开播时提醒"
                enableVibration(true)
            }
            nm.createNotificationChannel(ch)
        }
    }

    fun canScheduleExact(context: Context): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return if (Build.VERSION.SDK_INT >= 31) am.canScheduleExactAlarms() else true
    }

    /**
     * 通知权限（Android 13 / API 33+ 起为运行时危险权限）。
     * Manifest 里声明 POST_NOTIFICATIONS 只是“我有资格申请”，并不会自动授予，
     * 必须在使用点运行时申请；低于 33 的系统声明即默认授予。
     */
    fun hasNotificationPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    /** 精确闹钟权限：Android 12 / API 31+ 起无法用运行时弹窗申请，只能引导到系统设置页 */
    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** 设置提醒。返回 false 表示时间已过或调度失败 */
    fun set(context: Context, channelId: String, channelName: String, programme: EpgProgramme): Boolean {
        val triggerAt = programme.startMs - 30_000L // 提前 30 秒提醒
        if (triggerAt <= System.currentTimeMillis()) return false

        ensureChannel(context)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = "com.qingying.tv.ACTION_REMINDER"
            putExtra(ReminderReceiver.EXTRA_CHANNEL_ID, channelId)
            putExtra(ReminderReceiver.EXTRA_CHANNEL_NAME, channelName)
            putExtra(ReminderReceiver.EXTRA_TITLE, programme.title)
        }
        val requestCode = (programme.startMs / 1000).toInt() and 0x0FFFFFFF
        val pi = PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canExact = canScheduleExact(context)
        if (Build.VERSION.SDK_INT >= 31 && canExact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
        return true
    }

    fun cancel(context: Context, programme: EpgProgramme) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = "com.qingying.tv.ACTION_REMINDER"
        }
        val requestCode = (programme.startMs / 1000).toInt() and 0x0FFFFFFF
        val pi = PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
    }

    fun fire(context: Context, channelName: String, title: String, channelId: String) {
        ensureChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("play_channel_id", channelId)
        }
        val pi = PendingIntent.getActivity(
            context, channelId.hashCode(), openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_epg)
            .setContentTitle("$channelName 节目即将开播")
            .setContentText("$time 《$title》")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify((channelId + title).hashCode() and 0x0FFFFFFF or NOTIF_ID_BASE, notif)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val channelId = intent.getStringExtra(EXTRA_CHANNEL_ID) ?: return
        val channelName = intent.getStringExtra(EXTRA_CHANNEL_NAME) ?: ""
        val title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        ReminderScheduler.fire(context, channelName, title, channelId)
    }

    companion object {
        const val EXTRA_CHANNEL_ID = "channel_id"
        const val EXTRA_CHANNEL_NAME = "channel_name"
        const val EXTRA_TITLE = "title"
    }
}
