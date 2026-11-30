package dev.islandmanager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds and posts notifications that HyperOS SystemUI renders in the Super Island.
 *
 * The island reads three extras:
 *  - "miui.focus.param": JSON. Field names come from SystemUI's models:
 *      Template (param_v2), IslandTemplate (param_island), BigIslandArea, SmallIslandArea,
 *      ImageTextInfo, PicInfo, TextInfo, SameWidthDigitInfo, ProgressTextInfo, ProgressInfo,
 *      TimerInfo, ChatInfo, BaseInfo, ActionInfo.
 *  - "miui.focus.pics":    Bundle of Icons, referenced by key from the JSON.
 *  - "miui.focus.actions": Bundle of Notification.Actions, referenced by key from "actions".
 *
 * HyperOS hides an app's own island while that app is on screen, so islands posted
 * while Island Manager is open only appear after leaving it.
 */
object IslandPoster {

    const val CH_MESSAGES = "mirror_messages"
    const val CH_ONGOING = "mirror_ongoing"
    const val CH_SYSTEM = "system_islands"
    const val CH_ALERT = "timer_alerts"

    private const val PIC_MAIN = "miui.focus.pic_main"

    /** What sits on the right side of the island. */
    sealed class Right {
        data class Text(val text: String) : Right()
        /** type 1 = count up from whenMs; -1 = count down to whenMs. */
        data class Timer(val type: Int, val whenMs: Long, val totalMs: Long = 0) : Right()
        data class Progress(val percent: Int, val label: String) : Right()
    }

    data class Spec(
        val id: Int,
        val channel: String,
        val pic: Bitmap,
        /** Short text next to the icon (sender, app, "VPN"). */
        val left: String,
        val right: Right,
        /** Expanded card and notification text. */
        val title: String,
        val text: String,
        /** Chat layout (photo + app badge) vs plain layout for the expanded card. */
        val chatLayout: Boolean = true,
        val sourcePkg: String? = null,
        val contentIntent: PendingIntent? = null,
        val actions: List<Notification.Action> = emptyList(),
        val timeoutMs: Long? = null,
        val ongoing: Boolean = false,
        val popOpen: Boolean = false,
        /** "#RRGGBB" used for the island text. */
        val accent: String? = null,
        val hideInShade: Boolean = true,
        val business: String = "island_manager",
    )

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        listOf(
            CH_MESSAGES to "Mirrored messages",
            CH_ONGOING to "Mirrored calls and ongoing activity",
            CH_SYSTEM to "Battery, network and timer islands",
        ).forEach { (id, name) ->
            // High importance so SystemUI treats them as focus notifications,
            // but silent: the original app already made the sound.
            nm.createNotificationChannel(
                NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "Timer finished", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
                )
                enableVibration(true)
                setShowBadge(false)
            }
        )
    }

    fun post(ctx: Context, s: Spec) {
        val icon = Icon.createWithBitmap(s.pic)
        val actionKeys = s.actions.indices.map { "miui.focus.action_${it + 1}" }
        val extras = Bundle().apply {
            putString("miui.focus.param", buildParam(s, actionKeys).toString())
            putBundle("miui.focus.pics", Bundle().apply { putParcelable(PIC_MAIN, icon) })
            if (s.actions.isNotEmpty()) {
                putBundle("miui.focus.actions", Bundle().apply {
                    s.actions.forEachIndexed { i, a -> putParcelable(actionKeys[i], a) }
                })
            }
        }
        val b = Notification.Builder(ctx, s.channel)
            .setSmallIcon(icon)
            .setContentTitle(s.title)
            .setContentText(s.text)
            .setOnlyAlertOnce(s.channel != CH_ALERT)
            .setOngoing(s.ongoing)
            .setAutoCancel(!s.ongoing)
            .setCategory(if (s.ongoing) Notification.CATEGORY_PROGRESS else Notification.CATEGORY_MESSAGE)
            .addExtras(extras)
        s.actions.forEach { b.addAction(it) }
        s.contentIntent?.let { b.setContentIntent(it) }
        s.timeoutMs?.let { b.setTimeoutAfter(it) }
        (s.right as? Right.Timer)?.let {
            b.setWhen(it.whenMs).setUsesChronometer(true).setChronometerCountDown(it.type < 0)
        }
        (s.right as? Right.Progress)?.let { b.setProgress(100, it.percent, false) }
        ctx.getSystemService(NotificationManager::class.java).notify(s.id, b.build())
    }

    fun cancel(ctx: Context, id: Int) =
        ctx.getSystemService(NotificationManager::class.java).cancel(id)

    // --- JSON ------------------------------------------------------------------

    private fun buildParam(s: Spec, actionKeys: List<String>): JSONObject {
        val pic = JSONObject().put("type", 1).put("pic", PIC_MAIN)
        val accent = s.accent != null
        val timer = (s.right as? Right.Timer)?.let { timerJson(it) }

        val big = JSONObject().put("imageTextInfoLeft", JSONObject()
            .put("type", 1)
            .put("picInfo", pic)
            .put("textInfo", JSONObject().put("title", s.left.clip(14))))
        when (val r = s.right) {
            is Right.Text -> big.put("imageTextInfoRight", JSONObject()
                .put("type", 2)
                .put("textInfo", JSONObject()
                    .put("title", r.text.clip(40))
                    .put("showHighlightColor", accent)))
            is Right.Timer -> big.put("sameWidthDigitInfo", JSONObject()
                .put("timerInfo", timer)
                .put("showHighlightColor", accent))
            is Right.Progress -> big.put("progressTextInfo", JSONObject()
                .put("progressInfo", JSONObject()
                    .put("progress", r.percent.coerceIn(0, 100))
                    .apply { s.accent?.let { put("colorReach", it) } })
                .put("textInfo", JSONObject().put("title", r.label.clip(8)).put("showHighlightColor", accent)))
        }

        val island = JSONObject()
            .put("islandProperty", 1)
            .put("bigIslandArea", big)
            .put("smallIslandArea", JSONObject().put("picInfo", pic))
        s.accent?.let { island.put("highlightColor", it) }

        val v2 = JSONObject()
            .put("protocol", 1)
            .put("business", s.business)
            .put("enableFloat", false)
            .put("updatable", true)
            .put("islandFirstFloat", s.popOpen)
            .put("isShowNotification", !s.hideInShade)
            .put("ticker", s.title)
            .put("tickerPic", PIC_MAIN)
            .put("aodTitle", s.title)
            .put("param_island", island)

        if (s.chatLayout) {
            val chat = JSONObject().put("picProfile", PIC_MAIN).put("title", s.title).put("content", s.text)
            timer?.let { chat.put("timerInfo", it) }
            s.sourcePkg?.let { chat.put("appIconPkg", it) }
            v2.put("chatInfo", chat)
        } else {
            v2.put("baseInfo", JSONObject()
                .put("type", 2)
                .put("title", s.title)
                .put("content", s.text)
                .put("picFunction", PIC_MAIN))
        }
        (s.right as? Right.Progress)?.let { p ->
            v2.put("progressInfo", JSONObject()
                .put("progress", p.percent.coerceIn(0, 100))
                .apply { s.accent?.let { put("colorProgress", it) } })
        }
        if (actionKeys.isNotEmpty()) {
            val arr = JSONArray()
            s.actions.forEachIndexed { i, a -> arr.put(actionJson(actionKeys[i], a.title?.toString().orEmpty())) }
            v2.put("actions", arr)
        }
        return JSONObject().put("param_v2", v2)
    }

    private fun timerJson(t: Right.Timer) = JSONObject()
        .put("timerType", t.type)
        .put("timerWhen", t.whenMs)
        .put("timerTotal", t.totalMs)
        .put("timerSystemCurrent", System.currentTimeMillis())

    /** Red for decline / hang up / stop, green for answer, grey otherwise. */
    private fun actionJson(key: String, title: String): JSONObject {
        val t = title.lowercase()
        val bg = when {
            listOf("decline", "reject", "hang", "end", "stop", "dismiss").any { it in t } -> "#FF3B30"
            listOf("answer", "accept").any { it in t } -> "#34C759"
            else -> "#3A3A3C"
        }
        return JSONObject()
            .put("action", key)
            .put("actionTitle", title)
            .put("actionBgColor", bg)
            .put("actionBgColorDark", bg)
            .put("actionTitleColor", "#FFFFFF")
            .put("actionTitleColorDark", "#FFFFFF")
    }

    private fun String.clip(max: Int) = if (length <= max) this else take(max - 1) + "…"

    // --- bitmaps ------------------------------------------------------------------

    fun drawableToBitmap(d: Drawable, size: Int = 96): Bitmap {
        if (d is BitmapDrawable && d.bitmap != null) {
            return Bitmap.createScaledBitmap(d.bitmap, size, size, true)
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, size, size)
        d.draw(c)
        return bmp
    }

    /** A colored circle with a short label or symbol, for system islands. */
    fun glyph(label: String, color: Int, size: Int = 96): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        c.drawCircle(size / 2f, size / 2f, size / 2f, p)
        p.color = Color.WHITE
        p.textAlign = Paint.Align.CENTER
        p.isFakeBoldText = true
        p.textSize = if (label.length <= 2) size * 0.48f else size * 0.30f
        val y = size / 2f - (p.descent() + p.ascent()) / 2
        c.drawText(label, size / 2f, y, p)
        return bmp
    }
}
