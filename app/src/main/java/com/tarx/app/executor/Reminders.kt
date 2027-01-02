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
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Notifications for timed tasks, reminders and the timer. Android's AlarmManager holds them, so they fire with the
 * app closed. They are set again after a restart, an update or a clock change.
 */
object Reminders {
    private const val CHANNEL = "reminders"
    private const val TIMER = "timer"
    @Volatile private var app: Context? = null

    /** Set while the service shuts down: the timer it closes must still ring. */
    @Volatile var keepTimer = false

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
            if (exact) am.setAlarmClock(AlarmManager.AlarmClockInfo(at, open(c)), pi)   // on time even in Doze
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }.onFailure { runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) } }
    }

    private fun disarm(c: Context, id: String) = c.getSystemService(AlarmManager::class.java).cancel(pending(c, id, ""))

    private fun open(c: Context) = PendingIntent.getActivity(
        c, 0, Intent(c, com.tarx.app.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
    )

    /** A one-off reminder ("remind me in 20 minutes"). */
    @Synchronized
    fun add(c: Context, text: String, at: Long) {
        val id = "r$at-${text.hashCode()}"
        prefs(c).edit().putString("own", saved(c).put(id, JSONObject().put("title", text).put("at", at)).toString()).apply()
        arm(c, id, text, at)
    }

    /** Sets every alarm again from what is saved: timed tasks and one-off reminders. */
    fun sync(c: Context) {
        // read the tasks before locking: saving a task calls this while holding the task lock
        val json = runCatching { com.tarx.app.assistant.TodoStore.jsonString(c) }.getOrNull() ?: return
        synchronized(this) { apply(c, json) }
    }

    private fun apply(c: Context, json: String) {
        runCatching {
            val p = prefs(c)
            p.getStringSet("tasks", emptySet())?.forEach { disarm(c, it) }
            val now = System.currentTimeMillis()
            val set = HashSet<String>()
            val tasks = JSONObject(json).optJSONArray("tasks") ?: JSONArray()
            for (i in 0 until tasks.length()) {
                val t = tasks.optJSONObject(i) ?: continue
                val daily = t.optString("day").equals("Everyday", true)
                if (t.optBoolean("done") && !daily) continue
                val at = next(t.optString("dueDate"), t.optString("time"), daily, now) ?: continue
                val id = "t" + t.optString("id")
                arm(c, id, t.optString("title"), at); set.add(id)
            }
            val own = saved(c)
            own.keys().asSequence().toList().forEach { id ->
                val r = own.getJSONObject(id)
                // one missed while the phone was off is shown right away, if it is less than a day old
                if (r.getLong("at") < now - 86_400_000L) own.remove(id)
                else arm(c, id, r.getString("title"), maxOf(r.getLong("at"), now + 2_000L))
            }
            p.edit().putStringSet("tasks", set).putString("own", own.toString()).apply()
        }
    }

    /** When a task is next due, or null when it has no clock time or the time has passed. */
    private fun next(date: String, time: String, daily: Boolean, now: Long): Long? {
        val clock = listOf("h:mm a", "H:mm").firstNotNullOfOrNull { f -> runCatching { SimpleDateFormat(f, Locale.US).parse(time) }.getOrNull() } ?: return null
        val hm = Calendar.getInstance().apply { this.time = clock }
        val day = Calendar.getInstance()
        if (!daily && date.isNotBlank()) day.time = runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date) }.getOrNull() ?: return null
        day.set(Calendar.HOUR_OF_DAY, hm.get(Calendar.HOUR_OF_DAY)); day.set(Calendar.MINUTE, hm.get(Calendar.MINUTE))
        day.set(Calendar.SECOND, 0); day.set(Calendar.MILLISECOND, 0)
        if (daily && day.timeInMillis <= now) day.add(Calendar.DAY_OF_YEAR, 1)
        return day.timeInMillis.takeIf { it > now }
    }

    /** Follows Tarx's countdown timer, so it still rings if the app is closed before it ends. */
    fun timer() {
        val c = app ?: return
        if (keepTimer) return
        val o = BlackoutOverlay
        disarm(c, TIMER)
        if (!o.hasTimer || o.timerType != "timer" || o.timerPausedAtMs > 0L) return
        val end = o.timerFromMs + o.timerLenMs
        if (end > System.currentTimeMillis()) arm(c, TIMER, o.timerLabel.ifBlank { "Timer finished" }, end)
    }

    fun fired(c: Context, id: String, title: String) {
        if (id == TIMER && BlackoutOverlay.hasTimer) return   // the app is open and rings by itself
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders and timers", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true)
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        })
        val n = Notification.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(title)
            .setContentText("Tarx reminder").setCategory(Notification.CATEGORY_ALARM).setContentIntent(open(c)).setAutoCancel(true).build()
        runCatching { nm.notify(id.hashCode(), n) }
        synchronized(this) { saved(c).let { own -> own.remove(id); prefs(c).edit().putString("own", own.toString()).apply() } }
        if (id.startsWith("t") && id != TIMER) sync(c)   // a daily task moves to tomorrow
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Reminders.init(c)
        Reminders.fired(c, i.getStringExtra("id") ?: return, i.getStringExtra("title").orEmpty())
    }
}
