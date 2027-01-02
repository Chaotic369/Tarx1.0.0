package com.tarx.app.executor

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import org.json.JSONObject

/** One-off reminders via Android AlarmManager so they fire even with the app closed. */
object Reminders {
    private const val CHANNEL = "reminders"
    @Volatile private var app: Context? = null

    fun init(c: Context) { app = c.applicationContext }

    private fun prefs(c: Context) = c.getSharedPreferences("tarx_reminders", Context.MODE_PRIVATE)
    private fun saved(c: Context) = JSONObject(prefs(c).getString("own", "{}") ?: "{}")

    private fun pending(c: Context, id: String, title: String) = PendingIntent.getBroadcast(
        c, 0, Intent(c, ReminderReceiver::class.java).setData(Uri.parse("tarx://reminder/$id")).putExtra("id", id).putExtra("title", title),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun arm(c: Context, id: String, title: String, at: Long) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = pending(c, id, title)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        runCatching {
            if (exact) am.setAlarmClock(AlarmManager.AlarmClockInfo(at, open(c)), pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }.onFailure { runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) } }
    }

    private fun open(c: Context) = PendingIntent.getActivity(
        c, 0, Intent(c, com.tarx.app.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
    )

    @Synchronized
    fun add(c: Context, text: String, at: Long) {
        val id = "r$at-${text.hashCode()}"
        prefs(c).edit().putString("own", saved(c).put(id, JSONObject().put("title", text).put("at", at)).toString()).apply()
        arm(c, id, text, at)
    }

    @Synchronized
    fun sync(c: Context) {
        runCatching {
            val now = System.currentTimeMillis()
            val own = saved(c)
            own.keys().asSequence().toList().forEach { id ->
                val r = own.getJSONObject(id)
                if (r.getLong("at") < now - 86_400_000L) own.remove(id)
                else arm(c, id, r.getString("title"), maxOf(r.getLong("at"), now + 2_000L))
            }
            prefs(c).edit().putString("own", own.toString()).apply()
        }
    }

    fun fired(c: Context, id: String, title: String) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true)
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        })
        val n = Notification.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(title)
            .setContentText("Tarx reminder").setCategory(Notification.CATEGORY_ALARM).setContentIntent(open(c)).setAutoCancel(true).build()
        runCatching { nm.notify(id.hashCode(), n) }
        synchronized(this) { saved(c).let { own -> own.remove(id); prefs(c).edit().putString("own", own.toString()).apply() } }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Reminders.init(c)
        Reminders.fired(c, i.getStringExtra("id") ?: return, i.getStringExtra("title").orEmpty())
    }
}
