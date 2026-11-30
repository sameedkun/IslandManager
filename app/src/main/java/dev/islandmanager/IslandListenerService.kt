package dev.islandmanager

import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Watches notifications from the apps the user enabled and re-posts them as island
 * notifications. Originals are never touched. Also hosts the battery / network
 * monitors, since this service stays bound by the system for as long as it has access.
 */
class IslandListenerService : NotificationListenerService() {

    /** Last mirrored content per original notification key, to skip repeat posts. */
    private val lastContent = HashMap<String, String>()
    private val iconCache = HashMap<String, Bitmap>()
    private var monitors: SystemMonitors? = null

    override fun onListenerConnected() {
        IslandPoster.ensureChannels(this)
        HistoryLog.listenerConnectedAt = System.currentTimeMillis()
        monitors = SystemMonitors(this).also { it.start() }
    }

    override fun onListenerDisconnected() {
        monitors?.stop()
        monitors = null
        HistoryLog.listenerConnectedAt = 0
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            mirror(sbn)
        } catch (t: Throwable) {
            Log.w(TAG, "mirror failed for ${sbn.packageName}", t)
            HistoryLog.add(this, sbn.packageName, appLabel(sbn.packageName), null, null,
                HistoryLog.ERROR, "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        // Smart dismiss: the island goes away with the notification it mirrors.
        if (lastContent.remove(sbn.key) != null) {
            IslandPoster.cancel(this, mirrorId(sbn))
        }
    }

    private fun mirror(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg == packageName) return

        val prefs = Prefs(this)
        if (!prefs.isEnabled(pkg)) return

        val n = sbn.notification
        val ex = n.extras
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (ex.containsKey("miui.focus.param")) return          // already a native island
        if (ex.containsKey(Notification.EXTRA_MEDIA_SESSION)) return // music: system island handles it

        val app = appLabel(pkg)
        val ranking = Ranking().takeIf { currentRanking?.getRanking(sbn.key, it) == true }
        ranking?.channel?.let { prefs.learnChannel(pkg, it.id, it.name?.toString() ?: it.id) }

        // Calls always get through for enabled apps, in every profile.
        if (isCall(n)) {
            mirrorCall(sbn, app, prefs)
            return
        }

        val (sender, message) = extractText(ex)
        fun skip(reason: String) =
            HistoryLog.add(this, pkg, app, sender, message, HistoryLog.FILTERED, reason)

        val ongoing = n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0
        when (prefs.mode(pkg)) {
            Prefs.MODE_MESSAGES -> if (ongoing) return skip("ongoing (app is set to Messages)")
            Prefs.MODE_ONGOING -> if (!ongoing) return skip("message (app is set to Ongoing)")
        }

        val profile = Profile.current(this, prefs)
        if (!Profile.allowsApp(profile, prefs.priority(pkg))) {
            return skip("${Profile.NAMES[profile]} profile")
        }

        val channelId = ranking?.channel?.id ?: n.channelId
        if (channelId != null && channelId in prefs.blockedChannels(pkg)) {
            return skip("blocked type: ${ranking?.channel?.name ?: channelId}")
        }
        if (prefs.ignoreSilent && !ongoing && ranking != null &&
            ranking.importance < NotificationManager.IMPORTANCE_DEFAULT
        ) return skip("silent notification")
        if (prefs.ignorePromo && isPromo(n, ranking)) return skip("promotional")

        val haystack = "${sender.orEmpty()} ${message.orEmpty()}".lowercase()
        prefs.keywordList().firstOrNull { it in haystack }?.let { return skip("keyword \"$it\"") }

        if (prefs.quietWhenOpen && Foreground.currentPackage(this) == pkg) return skip("app is open")

        val progressMax = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progress = if (progressMax > 0 && !ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) {
            (ex.getInt(Notification.EXTRA_PROGRESS) * 100L / progressMax).toInt()
        } else null
        val title = sender ?: app
        val body = message ?: if (progress != null) "$progress%" else return skip("no text")

        // Skip re-posts with identical content (apps re-post the same notification often).
        val signature = "$title|$body|$progress"
        if (lastContent[sbn.key] == signature) return
        lastContent[sbn.key] = signature

        val right = if (progress != null) {
            IslandPoster.Right.Progress(progress, "$progress%")
        } else {
            IslandPoster.Right.Text(body)
        }
        IslandPoster.post(this, IslandPoster.Spec(
            id = mirrorId(sbn),
            channel = if (ongoing) IslandPoster.CH_ONGOING else IslandPoster.CH_MESSAGES,
            pic = picFor(sbn, pkg),
            left = title,
            right = right,
            title = title,
            text = body,
            chatLayout = !ongoing,
            sourcePkg = pkg,
            contentIntent = n.contentIntent,
            actions = if (ongoing) n.actions.orEmpty().take(2) else emptyList(),
            timeoutMs = if (ongoing) null else prefs.durationSec * 1000L,
            ongoing = ongoing,
            popOpen = !ongoing && prefs.shouldPopOpen(pkg),
            accent = Prefs.ACCENTS[prefs.accent(pkg)].second,
            hideInShade = prefs.hideDuplicate,
        ))
        HistoryLog.add(this, pkg, app, title, body, HistoryLog.SHOWN, if (ongoing) "ongoing" else "message")
    }

    // --- calls -------------------------------------------------------------------

    private fun isCall(n: Notification) =
        n.category == Notification.CATEGORY_CALL || n.extras.containsKey(Notification.EXTRA_CALL_TYPE)

    private fun mirrorCall(sbn: StatusBarNotification, app: String, prefs: Prefs) {
        val n = sbn.notification
        val ex = n.extras
        val callType = ex.getInt(Notification.EXTRA_CALL_TYPE, 0)
        val person = ex.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java)?.name
        val name = (person ?: ex.getCharSequence(Notification.EXTRA_TITLE))?.toString() ?: app
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()

        // A running chronometer (or an "ongoing" CallStyle) means the call is connected.
        val connected = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) ||
            callType == Notification.CallStyle.CALL_TYPE_ONGOING
        val incoming = callType == Notification.CallStyle.CALL_TYPE_INCOMING ||
            (!connected && text?.contains("incoming", ignoreCase = true) == true)
        val label = when {
            incoming -> "Incoming call"
            callType == Notification.CallStyle.CALL_TYPE_SCREENING -> "Screening call"
            connected -> text ?: "$app call"
            else -> text ?: "Calling…"
        }
        val startMs = if (connected && n.`when` > 0) n.`when` else null

        // The call's own buttons (Answer / Decline / Hang up), passed straight through.
        val actions = n.actions.orEmpty().filter { it.actionIntent != null }.take(3)

        val signature = "call|$name|$label|$startMs|${actions.joinToString { it.title.toString() }}"
        if (lastContent[sbn.key] == signature) return
        lastContent[sbn.key] = signature

        IslandPoster.post(this, IslandPoster.Spec(
            id = mirrorId(sbn),
            channel = IslandPoster.CH_ONGOING,
            pic = picFor(sbn, sbn.packageName),
            left = name,
            right = if (startMs != null) IslandPoster.Right.Timer(1, startMs) else IslandPoster.Right.Text(label),
            title = name,
            text = label,
            chatLayout = true,
            sourcePkg = sbn.packageName,
            contentIntent = n.contentIntent,
            actions = actions,
            ongoing = true,
            popOpen = incoming,
            accent = Prefs.ACCENTS[prefs.accent(sbn.packageName)].second,
            hideInShade = prefs.hideDuplicate,
            business = "island_manager_call",
        ))
        HistoryLog.add(this, sbn.packageName, app, name, label, HistoryLog.SHOWN, "call")
    }

    // --- helpers -------------------------------------------------------------------

    private fun isPromo(n: Notification, ranking: Ranking?): Boolean {
        if (n.category == Notification.CATEGORY_RECOMMENDATION) return true
        val ch = "${ranking?.channel?.id.orEmpty()} ${ranking?.channel?.name ?: ""}".lowercase()
        return PROMO_WORDS.any { it in ch }
    }

    /** Sender and text. Prefers the newest MessagingStyle message when present. */
    private fun extractText(ex: Bundle): Pair<String?, String?> {
        val messages: Array<Parcelable>? =
            ex.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
        val last = messages?.lastOrNull() as? Bundle
        if (last != null) {
            val text = last.getCharSequence("text")?.toString()
            val sender = last.getCharSequence("sender")?.toString()
                ?: last.getParcelable("sender_person", Person::class.java)?.name?.toString()
            val convo = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            val who = when {
                convo != null && sender != null -> "$convo: $sender"
                else -> sender ?: convo ?: ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            }
            if (!text.isNullOrBlank()) return who to text
        }
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        return title?.takeIf { it.isNotBlank() } to text?.takeIf { it.isNotBlank() }
    }

    /** Contact photo if the notification has one, otherwise the app icon. */
    private fun picFor(sbn: StatusBarNotification, pkg: String): Bitmap {
        sbn.notification.getLargeIcon()?.loadDrawable(this)?.let {
            return IslandPoster.drawableToBitmap(it)
        }
        return iconCache.getOrPut(pkg) {
            IslandPoster.drawableToBitmap(packageManager.getApplicationIcon(pkg))
        }
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun mirrorId(sbn: StatusBarNotification) = sbn.key.hashCode()

    companion object {
        private const val TAG = "IslandManager"
        private val PROMO_WORDS = listOf(
            "promo", "marketing", "offer", "deal", "sale", "discount", "coupon",
            "recommend", "sponsor", "advert", "campaign", "newsletter",
        )
    }
}
