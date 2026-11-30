package dev.islandmanager

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Icon
import org.json.JSONArray
import org.json.JSONObject

/**
 * Countdown timers and stopwatches that live in the island. The island draws the
 * running clock itself (Xiaomi chronometer), so nothing needs to tick in the app.
 * A countdown's end is scheduled with an exact alarm.
 */
object Timers {

    const val COUNTDOWN = "countdown"
    const val STOPWATCH = "stopwatch"

    data class Timer(
        val id: Int,
        val type: String,
        val label: String,
        val startMs: Long,
        /** Countdown only: when it ends. */
        val endMs: Long,
    )

    fun all(ctx: Context): List<Timer> {
        val arr = JSONArray(Prefs(ctx).timersJson)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Timer(o.getInt("id"), o.getString("type"), o.getString("label"), o.getLong("start"), o.optLong("end"))
        }
    }

    private fun save(ctx: Context, list: List<Timer>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("type", it.type).put("label", it.label)
                .put("start", it.startMs).put("end", it.endMs))
        }
        Prefs(ctx).timersJson = arr.toString()
    }

    private fun newId(ctx: Context): Int {
        val p = Prefs(ctx)
        val id = p.nextTimerId
        p.nextTimerId = if (id >= 999) 1 else id + 1
        return id
    }

    fun startCountdown(ctx: Context, minutes: Int, label: String) {
        val now = System.currentTimeMillis()
        val t = Timer(newId(ctx), COUNTDOWN, label.ifBlank { "$minutes min timer" }, now, now + minutes * 60_000L)
        save(ctx, all(ctx) + t)
        show(ctx, t)
        scheduleEnd(ctx, t)
    }

    fun startStopwatch(ctx: Context, label: String) {
        val t = Timer(newId(ctx), STOPWATCH, label.ifBlank { "Stopwatch" }, System.currentTimeMillis(), 0)
        save(ctx, all(ctx) + t)
        show(ctx, t)
    }

    fun addMinute(ctx: Context, id: Int) {
        val t = all(ctx).find { it.id == id && it.type == COUNTDOWN } ?: return
        val updated = t.copy(endMs = maxOf(t.endMs, System.currentTimeMillis()) + 60_000L)
        save(ctx, all(ctx).map { if (it.id == id) updated else it })
        show(ctx, updated)
        scheduleEnd(ctx, updated)
    }

    fun stop(ctx: Context, id: Int) {
        save(ctx, all(ctx).filter { it.id != id })
        IslandPoster.cancel(ctx, notifId(id))
        IslandPoster.cancel(ctx, doneId(id))
        ctx.getSystemService(AlarmManager::class.java).cancel(pending(ctx, ACTION_DONE, id))
    }

    /** Re-post every running timer, e.g. after the app was updated. */
    fun restoreAll(ctx: Context) {
        val now = System.currentTimeMillis()
        all(ctx).forEach { t ->
            if (t.type == COUNTDOWN && t.endMs <= now) finish(ctx, t.id) else {
                show(ctx, t)
                if (t.type == COUNTDOWN) scheduleEnd(ctx, t)
            }
        }
    }

    fun finish(ctx: Context, id: Int) {
        val t = all(ctx).find { it.id == id }
        save(ctx, all(ctx).filter { it.id != id })
        IslandPoster.cancel(ctx, notifId(id))
        IslandPoster.post(ctx, IslandPoster.Spec(
            id = doneId(id),
            channel = IslandPoster.CH_ALERT,
            pic = IslandPoster.glyph("⏰", Color.rgb(255, 159, 10)),
            left = "Time's up",
            right = IslandPoster.Right.Text(t?.label ?: "Timer"),
            title = "Time's up",
            text = t?.label ?: "Timer finished",
            chatLayout = false,
            actions = listOf(action(ctx, "Dismiss", ACTION_DISMISS, id)),
            timeoutMs = 60_000,
            popOpen = true,
            hideInShade = false,
            business = "island_manager_timer",
        ))
        HistoryLog.add(ctx, ctx.packageName, "Timer", "Time's up", t?.label, HistoryLog.SHOWN, "timer")
    }

    private fun show(ctx: Context, t: Timer) {
        val countdown = t.type == COUNTDOWN
        val actions = buildList {
            if (countdown) add(action(ctx, "+1 min", ACTION_ADD_MINUTE, t.id))
            add(action(ctx, "Stop", ACTION_STOP, t.id))
        }
        IslandPoster.post(ctx, IslandPoster.Spec(
            id = notifId(t.id),
            channel = IslandPoster.CH_SYSTEM,
            pic = IslandPoster.glyph(if (countdown) "⏱" else "SW", if (countdown) Color.rgb(255, 159, 10) else Color.rgb(48, 209, 88)),
            left = t.label,
            right = if (countdown) {
                IslandPoster.Right.Timer(-1, t.endMs, t.endMs - t.startMs)
            } else {
                IslandPoster.Right.Timer(1, t.startMs)
            },
            title = t.label,
            text = if (countdown) "Countdown" else "Stopwatch",
            chatLayout = true,
            actions = actions,
            ongoing = true,
            hideInShade = Prefs(ctx).hideDuplicate,
            business = "island_manager_timer",
        ))
    }

    private fun scheduleEnd(ctx: Context, t: Timer) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = pending(ctx, ACTION_DONE, t.id)
        if (am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.endMs, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.endMs, pi)
        }
    }

    private fun action(ctx: Context, title: String, act: String, id: Int) =
        Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_launcher), title, pending(ctx, act, id)).build()

    private fun pending(ctx: Context, act: String, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, act.hashCode() * 1000 + id,
            Intent(ctx, TimerReceiver::class.java).setAction(act).putExtra("id", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun notifId(id: Int) = 70_000 + id
    private fun doneId(id: Int) = 71_000 + id

    const val ACTION_DONE = "dev.islandmanager.TIMER_DONE"
    const val ACTION_STOP = "dev.islandmanager.TIMER_STOP"
    const val ACTION_ADD_MINUTE = "dev.islandmanager.TIMER_ADD_MINUTE"
    const val ACTION_DISMISS = "dev.islandmanager.TIMER_DISMISS"
}

/** Handles timer buttons and the countdown alarm. */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        when (intent.action) {
            Timers.ACTION_DONE -> Timers.finish(ctx, id)
            Timers.ACTION_STOP -> Timers.stop(ctx, id)
            Timers.ACTION_ADD_MINUTE -> Timers.addMinute(ctx, id)
            Timers.ACTION_DISMISS -> Timers.stop(ctx, id)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                IslandPoster.ensureChannels(ctx)
                Timers.restoreAll(ctx)
            }
        }
    }
}
