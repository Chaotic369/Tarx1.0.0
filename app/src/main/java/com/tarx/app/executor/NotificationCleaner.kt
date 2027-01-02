package com.tarx.app.executor

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

/** Direct notification controls (clear all/per-app, open, inline reply, action buttons, snooze, count, expand). */
class NotificationCleaner : NotificationListenerService() {
    companion object {
        @Volatile var instance: NotificationCleaner? = null

        /** Android can drop the listener while access stays on: ask for it back and wait briefly. Never call on the main thread. */
        fun reconnect(c: Context): NotificationCleaner? {
            val on = android.provider.Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty()
            if (!on.contains(c.packageName + "/")) return null
            runCatching { requestRebind(android.content.ComponentName(c, NotificationCleaner::class.java)) }
            var waited = 0
            while (instance == null && waited < 2500) { Thread.sleep(100); waited += 100 }
            return instance
        }

        private fun listener(c: Context): NotificationCleaner? = instance ?: reconnect(c)

        private fun appLabel(c: Context, pkg: String): String =
            runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

        private fun visibleNotifications(c: Context, n: NotificationCleaner): List<StatusBarNotification> =
            runCatching { n.activeNotifications.toList() }.getOrDefault(emptyList())
                .filter { !it.isOngoing && it.packageName != c.packageName && (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 }
                .sortedByDescending { it.postTime }

        private fun matchesQuery(c: Context, sbn: StatusBarNotification, query: String): Boolean {
            val q = query.trim().lowercase()
            if (q.isEmpty() || q == "latest" || q == "last" || q == "first" || q == "top") return true
            val lbl = appLabel(c, sbn.packageName).lowercase()
            val ex = sbn.notification.extras
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.lowercase().orEmpty()
            val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.lowercase().orEmpty()
            return lbl.contains(q) || sbn.packageName.lowercase().contains(q) || title.contains(q) || text.contains(q)
        }

        /** Count of current notifications grouped by app. */
        fun count(c: Context): String {
            val n = listener(c) ?: return "FAILED: Notification access is off."
            val list = visibleNotifications(c, n)
            if (list.isEmpty()) return "You have no notifications."
            val byApp = list.groupingBy { appLabel(c, it.packageName) }.eachCount()
                .entries.sortedByDescending { it.value }.take(5)
                .joinToString(", ") { "${it.key} (${it.value})" }
            return "You have ${list.size} notification${if (list.size == 1) "" else "s"}: $byApp."
        }

        /** Clears notifications matching [query] (app name or sender), or all if blank. */
        fun clearMatching(c: Context, query: String): String {
            val n = listener(c) ?: return "FAILED: Notification access is off."
            val q = query.trim()
            if (q.isEmpty() || q.equals("all", true)) {
                val before = visibleNotifications(c, n).size
                n.cancelAllNotifications()
                return "Cleared $before notification${if (before == 1) "" else "s"}."
            }
            val hits = visibleNotifications(c, n).filter { matchesQuery(c, it, q) }
            if (hits.isEmpty()) return "No notifications found for $q."
            hits.forEach { runCatching { n.cancelNotification(it.key) } }
            return "Cleared ${hits.size} notification${if (hits.size == 1) "" else "s"} for $q."
        }

        /** Opens the matching (or latest) notification directly via its PendingIntent. */
        fun openMatching(c: Context, query: String): String {
            val n = listener(c) ?: return "FAILED: Notification access is off."
            val hit = visibleNotifications(c, n).firstOrNull { matchesQuery(c, it, query) }
                ?: return if (query.isBlank()) "No notifications to open." else "No notification found for $query."
            val pi = hit.notification.contentIntent ?: return "That notification cannot be opened directly."
            val lbl = appLabel(c, hit.packageName)
            return if (runCatching { pi.send() }.isSuccess) "Opened $lbl notification."
            else "Could not open $lbl notification."
        }

        /** Sends an inline RemoteInput reply directly from the notification without opening the app. */
        fun replyMatching(c: Context, query: String, message: String): String {
            if (message.isBlank()) return "FAILED: Reply message is empty."
            val n = listener(c) ?: return "FAILED: Notification access is off."
            val hit = visibleNotifications(c, n).firstOrNull { matchesQuery(c, it, query) }
                ?: return if (query.isBlank()) "No notification to reply to." else "No notification found for $query."
            val actions = hit.notification.actions ?: return "That notification does not support quick reply."
            val replyAct = actions.firstOrNull { !it.remoteInputs.isNullOrEmpty() && it.actionIntent != null }
                ?: return "No quick-reply button found on ${appLabel(c, hit.packageName)} notification."
            val fill = Intent()
            val bundle = Bundle()
            replyAct.remoteInputs.forEach { ri -> bundle.putCharSequence(ri.resultKey, message) }
            RemoteInput.addResultsToIntent(replyAct.remoteInputs, fill, bundle)
            val who = hit.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.ifBlank { appLabel(c, hit.packageName) } ?: appLabel(c, hit.packageName)
            return if (runCatching { replyAct.actionIntent.send(c, 0, fill) }.isSuccess) "Replied to $who: $message"
            else "Could not send quick reply to $who."
        }

        /** Triggers a notification action button such as "mark as read", "archive", "delete", "mute", or "like". */
        fun actionMatching(c: Context, query: String, actionKeyword: String): String {
            val n = listener(c) ?: return "FAILED: Notification access is off."
            val hit = visibleNotifications(c, n).firstOrNull { matchesQuery(c, it, query) }
                ?: return if (query.isBlank()) "No notification found." else "No notification found for $query."
            val actions = hit.notification.actions ?: return "That notification has no action buttons."
            val kw = actionKeyword.trim().lowercase()
            val act = actions.firstOrNull { a ->
                val t = a.title?.toString()?.lowercase().orEmpty()
                t.contains(kw) || (kw == "read" && t.contains("mark as read"))
            } ?: return "No \"$actionKeyword\" button on ${appLabel(c, hit.packageName)} notification."
            val pi = act.actionIntent ?: return "Action cannot be triggered."
            return if (runCatching { pi.send() }.isSuccess) "${act.title} done for ${appLabel(c, hit.packageName)}."
            else "Could not run ${act.title}."
        }

        /** Snoozes the matching (or latest) notification for [minutes] (Android 8+). */
        fun snoozeMatching(c: Context, query: String, minutes: Int): String {
            if (Build.VERSION.SDK_INT < 26) return "Notification snooze needs Android 8+."
            val n = listener(c) ?: return "FAILED: Notification access is off."
            val hit = visibleNotifications(c, n).firstOrNull { matchesQuery(c, it, query) }
                ?: return if (query.isBlank()) "No notification to snooze." else "No notification found for $query."
            val mins = minutes.coerceIn(1, 240)
            return if (runCatching { n.snoozeNotification(hit.key, mins * 60_000L) }.isSuccess)
                "Snoozed ${appLabel(c, hit.packageName)} notification for $mins min."
            else "Could not snooze notification."
        }

        /** Opens the notification shade and expands a specific (or top) notification card to reveal full text and actions. */
        suspend fun expandInShade(svc: AccessibilityService, driver: ScreenDriver, query: String): Boolean {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            delay(550)
            val roots = runCatching { svc.windows }.getOrDefault(emptyList()).mapNotNull { it.root }
                .filter { it.packageName?.toString()?.contains("systemui", true) == true }
            if (roots.isEmpty()) return false
            val q = query.trim().lowercase()
            val targetRow = if (q.isEmpty()) {
                roots.firstNotNullOfOrNull { findFirstNotifRow(it) }
            } else {
                roots.firstNotNullOfOrNull { findNotifRowFor(it, q) } ?: roots.firstNotNullOfOrNull { findFirstNotifRow(it) }
            } ?: return false

            // 1. Try clicking the notification's built-in expand chevron
            findExpandButton(targetRow)?.let { btn ->
                if (btn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    delay(250); return true
                }
            }
            // 2. Fallback: gentle downward pull on the notification card itself to expand it
            val r = Rect()
            targetRow.getBoundsInScreen(r)
            if (r.width() > 40 && r.height() > 20) {
                val cx = r.centerX()
                val y1 = r.centerY()
                val y2 = (r.bottom + (r.height() * 1.1f).toInt()).coerceAtMost(driver.screenSize().second - 80)
                return driver.swipeBy(cx, y1, cx, y2, 320)
            }
            return false
        }

        private fun findFirstNotifRow(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val id = n.viewIdResourceName.orEmpty().lowercase()
            if (id.contains("expandable_notification_row") || id.contains("notification_row")) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { findFirstNotifRow(it)?.let { hit -> return hit } }
            return null
        }

        private fun findNotifRowFor(n: AccessibilityNodeInfo, q: String): AccessibilityNodeInfo? {
            val id = n.viewIdResourceName.orEmpty().lowercase()
            if ((id.contains("expandable_notification_row") || id.contains("notification_row")) && subtreeContains(n, q)) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { findNotifRowFor(it, q)?.let { hit -> return hit } }
            return null
        }

        private fun subtreeContains(n: AccessibilityNodeInfo, q: String): Boolean {
            if (n.text?.toString()?.lowercase()?.contains(q) == true || n.contentDescription?.toString()?.lowercase()?.contains(q) == true) return true
            for (i in 0 until n.childCount) n.getChild(i)?.let { if (subtreeContains(it, q)) return true }
            return false
        }

        private fun findExpandButton(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val id = n.viewIdResourceName.orEmpty().lowercase()
            val d = n.contentDescription?.toString()?.lowercase().orEmpty()
            if ((id.contains("expand_button") || d == "expand" || d.contains("expand")) && n.isClickable) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { findExpandButton(it)?.let { hit -> return hit } }
            return null
        }
    }

    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { if (instance === this) instance = null }
}
