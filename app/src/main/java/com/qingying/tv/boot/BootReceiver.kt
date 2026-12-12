package com.qingying.tv.boot

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.qingying.tv.R
import com.qingying.tv.data.repo.PrefsRepository
import com.qingying.tv.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 开机自启：收到 BOOT_COMPLETED 后，若用户已开启开关则拉起应用。
 *
 * 主方案：直接 startActivity 拉起主界面（TV 设备多为系统应用/已豁免后台启动限制）。
 * 备用方案：Android 12+ 对后台启动 Activity 有限制，若被系统拦截/不满足条件，
 *          改发高优先级通知，用户点通知即可进入——保证"开机后能方便回到应用"这条体验不落空。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != "android.intent.action.LOCKED_BOOT_COMPLETED"
        ) return

        // 开关默认关：尊重用户选择，只有明确开启过才自启。
        // 广播回调无 lifecycle 作用域，用 runBlocking 读一次 DataStore（IO 极短）。
        val enabled = try {
            runBlocking { PrefsRepository(context.applicationContext).bootStart.first() }
        } catch (t: Throwable) {
            Log.w("TvLive", "BootReceiver 读取开关失败，跳过自启: ${t.message}")
            return
        }
        if (!enabled) {
            Log.d("TvLive", "BootReceiver: 开机自启未开启，跳过")
            return
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        else PendingIntent.FLAG_UPDATE_CURRENT
        val pi = PendingIntent.getActivity(context, 0, launchIntent, piFlags)

        // 主方案：直接拉起。Android 12+ 若应用在前台或属豁免场景通常允许。
        val canStartActivity = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || canBackgroundStart(context)
        if (canStartActivity) {
            try {
                context.startActivity(launchIntent)
                Log.d("TvLive", "BootReceiver: 已直接拉起 MainActivity")
                return
            } catch (t: Throwable) {
                Log.w("TvLive", "BootReceiver: 直接拉起失败，改走通知兜底: ${t.message}")
            }
        }

        // 备用方案：后台启动受限或被拒，发高优先级通知引导用户点开。
        postNotification(context, pi)
    }

    /** 粗略判断能否后台启动 Activity：有通知权限或系统豁免时可行。 */
    private fun canBackgroundStart(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun postNotification(context: Context, pi: PendingIntent) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID, "开机自启", NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(ch)
        }
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tv)
            .setContentTitle("轻映TV 已就绪")
            .setContentText("点击打开直播")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            nm.notify(NOTIF_ID, n)
            Log.d("TvLive", "BootReceiver: 已发开机通知兜底")
        } catch (t: Throwable) {
            Log.w("TvLive", "BootReceiver: 通知也失败（可能无通知权限）: ${t.message}")
        }
    }

    companion object {
        private const val CHANNEL_ID = "tvlive_boot"
        private const val NOTIF_ID = 0x2001
    }
}
