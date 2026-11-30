package dev.islandmanager

import android.content.Context
import org.json.JSONObject

/** All user settings, stored in one SharedPreferences file. */
class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("island_manager", Context.MODE_PRIVATE)

    private fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)
    private fun setBool(key: String, v: Boolean) = sp.edit().putBoolean(key, v).apply()
    private fun int(key: String, def: Int) = sp.getInt(key, def)
    private fun setInt(key: String, v: Int) = sp.edit().putInt(key, v).apply()

    // --- per app -----------------------------------------------------------

    fun isEnabled(pkg: String) = bool("enabled_$pkg", false)
    fun setEnabled(pkg: String, on: Boolean) = setBool("enabled_$pkg", on)

    /** Which notifications of an app get mirrored (calls always do). */
    fun mode(pkg: String) = int("mode_$pkg", MODE_MESSAGES)
    fun setMode(pkg: String, v: Int) = setInt("mode_$pkg", v)

    /** LOW / NORMAL / HIGH. Profiles use it to decide what still gets through. */
    fun priority(pkg: String) = int("priority_$pkg", PRIORITY_NORMAL)
    fun setPriority(pkg: String, v: Int) = setInt("priority_$pkg", v)

    /** POP_DEFAULT follows the global setting. */
    fun popOpen(pkg: String) = int("pop_$pkg", POP_DEFAULT)
    fun setPopOpen(pkg: String, v: Int) = setInt("pop_$pkg", v)

    /** Index into ACCENTS; 0 = none. */
    fun accent(pkg: String) = int("accent_$pkg", 0)
    fun setAccent(pkg: String, v: Int) = setInt("accent_$pkg", v)

    fun blockedChannels(pkg: String): Set<String> = sp.getStringSet("blockedch_$pkg", emptySet())!!
    fun setChannelBlocked(pkg: String, channelId: String, blocked: Boolean) {
        val s = blockedChannels(pkg).toMutableSet()
        if (blocked) s.add(channelId) else s.remove(channelId)
        sp.edit().putStringSet("blockedch_$pkg", s).apply()
    }

    /** Notification channels seen from an app: id -> user-visible name. */
    fun seenChannels(pkg: String): Map<String, String> {
        val o = JSONObject(sp.getString("seench_$pkg", "{}")!!)
        return o.keys().asSequence().associateWith { o.getString(it) }
    }
    fun learnChannel(pkg: String, id: String, name: String) {
        val o = JSONObject(sp.getString("seench_$pkg", "{}")!!)
        if (o.optString(id) == name) return
        o.put(id, name)
        sp.edit().putString("seench_$pkg", o.toString()).apply()
    }

    fun shouldPopOpen(pkg: String) = when (popOpen(pkg)) {
        POP_ALWAYS -> true
        POP_NEVER -> false
        else -> expandFirst
    }

    // --- display -------------------------------------------------------------

    /** How long a message island stays, in seconds. */
    var durationSec: Int
        get() = int("duration", 5)
        set(v) = setInt("duration", v)

    var quietWhenOpen: Boolean
        get() = bool("quiet", true)
        set(v) = setBool("quiet", v)

    /** Pop the island open into the big card when something new arrives. */
    var expandFirst: Boolean
        get() = bool("expand_first", false)
        set(v) = setBool("expand_first", v)

    /** Keep our mirrored copy out of the notification shade (island only). */
    var hideDuplicate: Boolean
        get() = bool("hide_duplicate", true)
        set(v) = setBool("hide_duplicate", v)

    // --- filters -------------------------------------------------------------

    var ignoreSilent: Boolean
        get() = bool("ignore_silent", true)
        set(v) = setBool("ignore_silent", v)

    var ignorePromo: Boolean
        get() = bool("ignore_promo", true)
        set(v) = setBool("ignore_promo", v)

    /** Comma-separated words; a notification containing any of them is skipped. */
    var blockKeywords: String
        get() = sp.getString("block_keywords", "")!!
        set(v) = sp.edit().putString("block_keywords", v).apply()

    fun keywordList() = blockKeywords.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    // --- system islands --------------------------------------------------------

    var batteryLow: Boolean
        get() = bool("battery_low", true)
        set(v) = setBool("battery_low", v)

    var batteryLowLevel: Int
        get() = int("battery_low_level", 15)
        set(v) = setInt("battery_low_level", v)

    var batteryFull: Boolean
        get() = bool("battery_full", true)
        set(v) = setBool("battery_full", v)

    var chargingSpeed: Boolean
        get() = bool("charging_speed", false)
        set(v) = setBool("charging_speed", v)

    var vpnIsland: Boolean
        get() = bool("vpn_island", true)
        set(v) = setBool("vpn_island", v)

    var networkChanges: Boolean
        get() = bool("network_changes", false)
        set(v) = setBool("network_changes", v)

    // --- profiles ------------------------------------------------------------

    /** Profile.AUTO or a fixed profile. */
    var profile: Int
        get() = int("profile", Profile.AUTO)
        set(v) = setInt("profile", v)

    var autoGaming: Boolean
        get() = bool("auto_gaming", true)
        set(v) = setBool("auto_gaming", v)

    var autoDnd: Boolean
        get() = bool("auto_dnd", true)
        set(v) = setBool("auto_dnd", v)

    var workSchedule: Boolean
        get() = bool("work_schedule", false)
        set(v) = setBool("work_schedule", v)

    /** Hours of the day (0-23). */
    var workStart: Int
        get() = int("work_start", 9)
        set(v) = setInt("work_start", v)

    var workEnd: Int
        get() = int("work_end", 17)
        set(v) = setInt("work_end", v)

    /** Work schedule applies Monday-Friday only. */
    var workWeekdaysOnly: Boolean
        get() = bool("work_weekdays", true)
        set(v) = setBool("work_weekdays", v)

    // --- timers (managed by Timers.kt) ----------------------------------------

    var timersJson: String
        get() = sp.getString("timers", "[]")!!
        set(v) = sp.edit().putString("timers", v).apply()

    var nextTimerId: Int
        get() = int("next_timer_id", 1)
        set(v) = setInt("next_timer_id", v)

    companion object {
        const val MODE_MESSAGES = 0
        const val MODE_ONGOING = 1
        const val MODE_BOTH = 2
        val MODE_LABELS = listOf("Messages", "Ongoing", "Both")

        const val PRIORITY_LOW = 0
        const val PRIORITY_NORMAL = 1
        const val PRIORITY_HIGH = 2
        val PRIORITY_LABELS = listOf("Low", "Normal", "High")

        const val POP_DEFAULT = 0
        const val POP_ALWAYS = 1
        const val POP_NEVER = 2
        val POP_LABELS = listOf("Use global setting", "Always pop open", "Never pop open")

        /** Accent colors for the island text. First entry = no accent. */
        val ACCENTS = listOf(
            "None" to null,
            "Blue" to "#0A84FF",
            "Green" to "#30D158",
            "Orange" to "#FF9F0A",
            "Red" to "#FF453A",
            "Purple" to "#BF5AF2",
            "Pink" to "#FF375F",
            "Teal" to "#64D2FF",
            "Yellow" to "#FFD60A",
        )

        val DURATIONS = listOf(3, 5, 8, 10, 15)
        val BATTERY_LEVELS = listOf(5, 10, 15, 20, 25, 30)
    }
}
