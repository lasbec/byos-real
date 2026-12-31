package org.byosreal.app

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

private const val channel = "daily"
private const val action = "org.byosreal.app.PROMPT"
private const val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

internal class Reminders(private val context: Context) {
    private val store = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    fun replace(starts: List<Long>, force: Boolean = false) {
        val next = starts.distinct().sorted().take(30).joinToString(",")
        if (!force && next == store.getString("starts", null)) return
        store.edit().putString("starts", next).apply()
        if (next.isEmpty()) notifications?.cancel(1)
        val now = System.currentTimeMillis() / 1000
        val future = saved().filter { it > now }
        repeat(30) { slot ->
            val start = future.getOrNull(slot)
            val intent = Intent(context, ReminderReceiver::class.java).setAction(action)
                .putExtra("start", start ?: 0L)
            val alarm = PendingIntent.getBroadcast(context, slot, intent, flags)
            if (start == null) alarms?.cancel(alarm)
            else alarms?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, start * 1000L, alarm)
        }
    }

    private fun saved() = store.getString("starts", "").orEmpty().split(",").mapNotNull { it.toLongOrNull() }

    fun restore() = replace(saved(), force = true)

    fun notify(start: Long) {
        val now = System.currentTimeMillis() / 1000
        if (start < now - 86_400 || saved().lastOrNull { it <= now } != start) return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val name = context.getString(R.string.reminders)
        notifications?.createNotificationChannel(NotificationChannel(channel, name, NotificationManager.IMPORTANCE_HIGH))
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val notification = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.chicken_outline)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.prompt))
            .setContentIntent(PendingIntent.getActivity(context, 0, intent, flags))
            .setAutoCancel(true)
            .build()
        notifications?.notify(1, notification)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminders = Reminders(context)
        when (intent.action) {
            action -> reminders.notify(intent.getLongExtra("start", 0))
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED ->
                reminders.restore()
        }
    }
}
