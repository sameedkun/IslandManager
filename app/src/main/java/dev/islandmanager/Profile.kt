package dev.islandmanager

import android.app.NotificationManager
import android.content.Context
import android.content.pm.ApplicationInfo
import java.util.Calendar

/**
 * Profiles decide what may reach the island:
 *  - Normal: everything
 *  - Work:   calls, Normal and High priority apps, low-battery warnings
 *  - Gaming: calls, High priority apps, low-battery warnings
 *  - Quiet:  calls only
 * In Auto, the profile follows Do Not Disturb, the app on screen and the work schedule.
 */
object Profile {
    const val AUTO = -1
    const val NORMAL = 0
    const val WORK = 1
    const val GAMING = 2
    const val QUIET = 3

    val NAMES = mapOf(AUTO to "Auto", NORMAL to "Normal", WORK to "Work", GAMING to "Gaming", QUIET to "Quiet")
    val CHOICES = listOf(AUTO, NORMAL, WORK, GAMING, QUIET)

    enum class SystemKind { LOW_BATTERY, OTHER }

    fun current(ctx: Context, prefs: Prefs = Prefs(ctx)): Int {
        if (prefs.profile != AUTO) return prefs.profile
        if (prefs.autoDnd) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) return QUIET
        }
        if (prefs.autoGaming && isGameOnScreen(ctx)) return GAMING
        if (prefs.workSchedule && inWorkHours(prefs)) return WORK
        return NORMAL
    }

    /** May a mirrored message / ongoing item from an app with this priority show? */
    fun allowsApp(profile: Int, priority: Int) = when (profile) {
        QUIET -> false
        GAMING -> priority >= Prefs.PRIORITY_HIGH
        WORK -> priority >= Prefs.PRIORITY_NORMAL
        else -> true
    }

    fun allowsSystem(profile: Int, kind: SystemKind) = when (profile) {
        QUIET -> false
        GAMING, WORK -> kind == SystemKind.LOW_BATTERY
        else -> true
    }

    private fun isGameOnScreen(ctx: Context): Boolean {
        val pkg = Foreground.currentPackage(ctx) ?: return false
        return try {
            ctx.packageManager.getApplicationInfo(pkg, 0).category == ApplicationInfo.CATEGORY_GAME
        } catch (e: Exception) {
            false
        }
    }

    private fun inWorkHours(prefs: Prefs): Boolean {
        val now = Calendar.getInstance()
        val day = now.get(Calendar.DAY_OF_WEEK)
        if (prefs.workWeekdaysOnly && (day == Calendar.SATURDAY || day == Calendar.SUNDAY)) return false
        val h = now.get(Calendar.HOUR_OF_DAY)
        val (s, e) = prefs.workStart to prefs.workEnd
        return if (s <= e) h in s until e else h >= s || h < e
    }
}
