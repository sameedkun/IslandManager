package dev.islandmanager

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import dev.islandmanager.Ui.button
import dev.islandmanager.Ui.choiceRow
import dev.islandmanager.Ui.dp
import dev.islandmanager.Ui.hint
import dev.islandmanager.Ui.inputRow
import dev.islandmanager.Ui.pill
import dev.islandmanager.Ui.section
import dev.islandmanager.Ui.switchRow
import dev.islandmanager.Ui.text
import dev.islandmanager.Ui.vertical
import java.util.concurrent.Executors

/** Main screen: tabs for Apps, Features, Timers, History and Setup. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var content: FrameLayout
    private val tabViews = mutableListOf<TextView>()
    private var tab = TAB_APPS
    private val main = Handler(Looper.getMainLooper())

    private val apps = mutableListOf<AppRow>()
    private val appAdapter = AppAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        IslandPoster.ensureChannels(this)
        tab = savedInstanceState?.getInt("tab") ?: if (needsSetup()) TAB_SETUP else TAB_APPS

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(text("Island Manager", 24f, bold = true).apply { setPadding(dp(20), dp(40), dp(20), dp(8)) })
        root.addView(buildTabs())
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        loadApps()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("tab", tab)
    }

    override fun onResume() {
        super.onResume()
        showTab(tab)
    }

    // --- tabs ----------------------------------------------------------------------

    private fun buildTabs() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(12), 0, dp(12), dp(8))
        TAB_NAMES.forEachIndexed { i, name ->
            val tv = text(name, 14f).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener { showTab(i) }
            }
            tabViews.add(tv)
            addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun showTab(i: Int) {
        tab = i
        tabViews.forEachIndexed { idx, tv ->
            tv.background = if (idx == i) pill(Color.argb(60, 10, 132, 255)) else null
            tv.alpha = if (idx == i) 1f else 0.7f
        }
        content.removeAllViews()
        content.addView(
            when (i) {
                TAB_APPS -> appsPage()
                TAB_FEATURES -> scroll(featuresPage())
                TAB_TIMERS -> scroll(timersPage())
                TAB_HISTORY -> scroll(historyPage())
                else -> scroll(setupPage())
            }
        )
    }

    private fun scroll(v: View) = ScrollView(this).apply { addView(v) }

    private fun refresh() = showTab(tab)

    // --- Apps ----------------------------------------------------------------------

    private class AppRow(val pkg: String, val label: String, var icon: Bitmap? = null)

    private var filter = ""

    private fun appsPage(): View {
        val list = ListView(this).apply {
            divider = null
            adapter = appAdapter
            setOnItemClickListener { _, _, pos, _ ->
                val row = appAdapter.getItem(pos - headerViewsCount) ?: return@setOnItemClickListener
                startActivity(Intent(this@MainActivity, AppSettingsActivity::class.java).putExtra("pkg", row.pkg))
            }
        }
        val header = vertical().apply {
            setPadding(dp(20), 0, dp(20), dp(8))
            val status = if (needsSetup()) "⚠  Setup isn't finished: open the Setup tab." else
                "Profile now: ${Profile.NAMES[Profile.current(context, prefs)]}"
            addView(text(status, 14f).apply { setPadding(0, 0, 0, dp(8)) })
            addView(hint("Switch an app on to mirror it. Tap an app for its own settings: what to show, priority, colour and notification types. Calls always show."))
            addView(EditText(context).apply {
                hint = "Search apps"
                isSingleLine = true
                setText(filter)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        filter = s.toString()
                        appAdapter.notifyDataSetChanged()
                    }
                })
            })
        }
        list.addHeaderView(header, null, false)
        appAdapter.notifyDataSetChanged()
        return list
    }

    private fun loadApps() {
        Executors.newSingleThreadExecutor().execute {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val rows = packageManager.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.packageName }
                .distinct()
                .filter { it != packageName }
                .mapNotNull { pkg ->
                    runCatching {
                        AppRow(pkg, packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString())
                    }.getOrNull()
                }
            rows.forEach { it.icon = IslandPoster.drawableToBitmap(packageManager.getApplicationIcon(it.pkg), dp(40)) }
            main.post {
                apps.clear()
                apps.addAll(rows)
                appAdapter.notifyDataSetChanged()
            }
        }
    }

    private fun appSummary(pkg: String): String {
        if (!prefs.isEnabled(pkg)) return "Off"
        val parts = mutableListOf(Prefs.MODE_LABELS[prefs.mode(pkg)], "${Prefs.PRIORITY_LABELS[prefs.priority(pkg)]} priority")
        val blocked = prefs.blockedChannels(pkg).size
        if (blocked > 0) parts.add("$blocked type${if (blocked > 1) "s" else ""} blocked")
        return parts.joinToString(" · ")
    }

    private inner class AppAdapter : BaseAdapter() {
        private fun visible(): List<AppRow> = apps
            .filter { filter.isBlank() || it.label.contains(filter, ignoreCase = true) }
            .sortedWith(compareBy({ !prefs.isEnabled(it.pkg) }, { it.label.lowercase() }))

        override fun getCount() = visible().size
        override fun getItem(position: Int): AppRow? = visible().getOrNull(position)
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = visible()[position]
            val v = (convertView as? LinearLayout) ?: newRowView()
            val icon = v.getChildAt(0) as ImageView
            val texts = v.getChildAt(1) as LinearLayout
            val sw = v.getChildAt(2) as Switch
            icon.setImageBitmap(row.icon)
            (texts.getChildAt(0) as TextView).text = row.label
            val summary = texts.getChildAt(1) as TextView
            summary.text = appSummary(row.pkg)
            sw.setOnCheckedChangeListener(null)
            sw.isChecked = prefs.isEnabled(row.pkg)
            sw.setOnCheckedChangeListener { _, on ->
                prefs.setEnabled(row.pkg, on)
                summary.text = appSummary(row.pkg)
            }
            return v
        }

        private fun newRowView() = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(12), dp(8))
            addView(ImageView(context), LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, dp(8), 0)
                addView(text("", 16f).apply { maxLines = 1 })
                addView(text("", 12f, dim = true).apply { maxLines = 1 })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Switch(context).apply { isFocusable = false })
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
    }

    // --- Features --------------------------------------------------------------------

    private fun featuresPage() = vertical().apply {
        addView(section("Display"))
        addView(choiceRow("Message islands stay for", Prefs.DURATIONS.map { "$it seconds" },
            Prefs.DURATIONS.indexOf(prefs.durationSec).coerceAtLeast(0)) { prefs.durationSec = Prefs.DURATIONS[it] })
        addView(switchRow("Pop open on new messages", "Show the big card first, then shrink to the small island. Apps can override this.",
            prefs.expandFirst) { prefs.expandFirst = it })
        addView(switchRow("Island only (no duplicate in the shade)", "Keep Island Manager's copy out of the notification shade.",
            prefs.hideDuplicate) { prefs.hideDuplicate = it })
        addView(switchRow("Stay quiet while that app is open", "Don't mirror WhatsApp while you're in WhatsApp. Needs Usage access.",
            prefs.quietWhenOpen) { prefs.quietWhenOpen = it })

        addView(section("Filters"))
        addView(switchRow("Ignore silent notifications", "Skip notifications the app posts without sound.",
            prefs.ignoreSilent) { prefs.ignoreSilent = it })
        addView(switchRow("Ignore promotional notifications", "Skip offers, deals and recommendations (judged by the notification type).",
            prefs.ignorePromo) { prefs.ignorePromo = it })
        addView(inputRow("Block keywords", prefs.blockKeywords, "e.g. otp, sale, backup") {
            prefs.blockKeywords = it
            toast("Keywords saved")
        })
        addView(hint("Comma-separated. A notification containing any of these words never reaches the island."))

        addView(section("Profiles"))
        val profileIdx = Profile.CHOICES.indexOf(prefs.profile).coerceAtLeast(0)
        addView(choiceRow("Profile", Profile.CHOICES.map { Profile.NAMES[it]!! }, profileIdx,
            "Normal: everything. Work: calls + Normal/High apps. Gaming: calls + High apps. Quiet: calls only.") {
            prefs.profile = Profile.CHOICES[it]
        })
        addView(text("Active now: ${Profile.NAMES[Profile.current(context, prefs)]}", 14f).apply { setPadding(0, 0, 0, dp(8)) })
        addView(switchRow("Auto: Quiet during Do Not Disturb", null, prefs.autoDnd) { prefs.autoDnd = it })
        addView(switchRow("Auto: Gaming while a game is open", "Uses Usage access to see which app is on screen.",
            prefs.autoGaming) { prefs.autoGaming = it })
        addView(switchRow("Auto: Work during work hours", null, prefs.workSchedule) { prefs.workSchedule = it })
        val hours = (0..23).map { String.format("%02d:00", it) }
        addView(choiceRow("Work starts", hours, prefs.workStart) { prefs.workStart = it })
        addView(choiceRow("Work ends", hours, prefs.workEnd) { prefs.workEnd = it })
        addView(switchRow("Weekdays only", null, prefs.workWeekdaysOnly) { prefs.workWeekdaysOnly = it })

        addView(section("Battery"))
        addView(switchRow("Low battery warning", null, prefs.batteryLow) { prefs.batteryLow = it })
        addView(choiceRow("Warn at", Prefs.BATTERY_LEVELS.map { "$it%" },
            Prefs.BATTERY_LEVELS.indexOf(prefs.batteryLowLevel).coerceAtLeast(0)) { prefs.batteryLowLevel = Prefs.BATTERY_LEVELS[it] })
        addView(switchRow("Fully charged", "When the battery reaches 100% on the charger.", prefs.batteryFull) { prefs.batteryFull = it })
        addView(switchRow("Charging speed", "Shows the charging power in watts a few seconds after you plug in. Xiaomi's own charging island still appears.",
            prefs.chargingSpeed) { prefs.chargingSpeed = it })

        addView(section("Network"))
        addView(switchRow("VPN island", "Shows while a VPN is connected, with how long it's been on.",
            prefs.vpnIsland) { prefs.vpnIsland = it })
        addView(switchRow("Network changes", "Brief island when you switch between Wi-Fi and mobile data, or go offline.",
            prefs.networkChanges) { prefs.networkChanges = it })

        addView(section("Try it"))
        addView(hint("HyperOS hides Island Manager's islands while this screen is open. Tap, then go to the home screen within 3 seconds."))
        addView(button("Send a test island") { sendTest() })
    }

    private fun sendTest() {
        toast("Go to the home screen now")
        main.postDelayed({
            IslandPoster.post(this, IslandPoster.Spec(
                id = 1,
                channel = IslandPoster.CH_MESSAGES,
                pic = IslandPoster.drawableToBitmap(packageManager.getApplicationIcon(packageName)),
                left = "Island",
                right = IslandPoster.Right.Text("Manager works"),
                title = "Test island",
                text = "Island Manager is set up.",
                sourcePkg = packageName,
                timeoutMs = prefs.durationSec * 1000L + 3000L,
                popOpen = prefs.expandFirst,
                hideInShade = prefs.hideDuplicate,
            ))
        }, 3000)
    }

    // --- Timers -----------------------------------------------------------------------

    private var timerLabel = ""

    private fun timersPage() = vertical().apply {
        addView(hint("Timers run in the island with a live clock. They appear once you leave this screen."))
        addView(inputRow("Label (optional)", timerLabel, "e.g. Tea") { timerLabel = it; toast("Label set") })

        addView(section("Countdown"))
        val quick = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(1, 3, 5, 10, 15, 30).forEach { m ->
            quick.addView(button("$m m") { Timers.startCountdown(context, m, timerLabel); refresh() },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(quick)
        addView(inputRow("Custom minutes", "", "e.g. 45", numeric = true) {
            val m = it.toIntOrNull()
            if (m == null || m <= 0 || m > 24 * 60) toast("Enter 1 to 1440 minutes") else {
                Timers.startCountdown(context, m, timerLabel); refresh()
            }
        })

        addView(section("Stopwatch"))
        addView(button("Start stopwatch") { Timers.startStopwatch(context, timerLabel); refresh() })

        addView(section("Running"))
        val running = Timers.all(context)
        if (running.isEmpty()) addView(hint("No timers running."))
        running.forEach { t ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val desc = if (t.type == Timers.COUNTDOWN) {
                "ends ${DateFormat.getTimeFormat(context).format(t.endMs)}"
            } else {
                "started ${DateFormat.getTimeFormat(context).format(t.startMs)}"
            }
            row.addView(text("${t.label}\n$desc", 15f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(button("Stop") { Timers.stop(context, t.id); refresh() })
            addView(row)
        }
        if (!getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) {
            addView(hint("⚠  Exact alarms are off, so a timer may finish a little late. Turn on \"Alarms & reminders\" in the Setup tab."))
        }
    }

    // --- History -----------------------------------------------------------------------

    private fun historyPage() = vertical().apply {
        addView(section("Status"))
        val since = HistoryLog.listenerConnectedAt
        addView(text(buildString {
            append("Service: ")
            append(if (since > 0) "running since ${DateFormat.getTimeFormat(context).format(since)}" else "not connected")
            append("\nProfile now: ${Profile.NAMES[Profile.current(context, prefs)]}")
            append("\nApps enabled: ${apps.count { prefs.isEnabled(it.pkg) }}")
            append("\nTimers running: ${Timers.all(context).size}")
            append("\nVersion: ${packageManager.getPackageInfo(packageName, 0).versionName}")
            HistoryLog.lastError?.let { append("\nLast error: $it") }
        }, 14f))

        addView(section("Recent"))
        val entries = HistoryLog.entries(context)
        if (entries.isEmpty()) addView(hint("Nothing yet. Shown, filtered and failed islands appear here."))
        addView(button("Clear history") { HistoryLog.clear(context); refresh() })
        entries.forEach { e ->
            val color = when (e.outcome) {
                HistoryLog.SHOWN -> Color.rgb(48, 209, 88)
                HistoryLog.FILTERED -> Color.rgb(142, 142, 147)
                else -> Color.rgb(255, 69, 58)
            }
            val time = DateFormat.format("HH:mm:ss", e.time)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
                addView(text("$time  ${e.app}", 13f, dim = true))
                addView(text(listOf(e.title, e.text).filter { it.isNotBlank() }.joinToString(": ").ifBlank { "(no text)" }, 15f)
                    .apply { maxLines = 2 })
                addView(text("${e.outcome}${if (e.detail.isNotBlank()) ": ${e.detail}" else ""}", 13f).apply { setTextColor(color) })
            })
        }
    }

    // --- Setup --------------------------------------------------------------------------

    private fun needsSetup(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        return !nm.isNotificationListenerAccessGranted(ComponentName(this, IslandListenerService::class.java)) ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    }

    private fun setupPage() = vertical().apply {
        val nm = getSystemService(NotificationManager::class.java)
        val pm = getSystemService(PowerManager::class.java)
        val am = getSystemService(AlarmManager::class.java)

        addView(hint("Anything with a red ✗ needs fixing. Tap it to open the right settings page."))
        addCheck(this, "Notification access",
            nm.isNotificationListenerAccessGranted(ComponentName(context, IslandListenerService::class.java)),
            "Needed to read notifications from the apps you pick. If Android says \"restricted setting\": " +
                "App info → ⋮ (top right) → Allow restricted settings, then try again.") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        addCheck(this, "Show notifications",
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
            "Needed to post the islands.") {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        addCheck(this, "Battery: no restrictions", pm.isIgnoringBatteryOptimizations(packageName),
            "Stops HyperOS from killing the app in the background.") {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        addCheck(this, "Autostart", null, "Xiaomi-only switch that can't be checked from here. Turn it on once.") { openAutostart() }
        addCheck(this, "Usage access", Foreground.hasAccess(context),
            "Needed for \"stay quiet while that app is open\" and automatic Gaming profile.") {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        addCheck(this, "Alarms & reminders", am.canScheduleExactAlarms(), "Lets countdown timers finish exactly on time.") {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
        }
    }

    /** ok = null means the state can't be detected. */
    private fun addCheck(parent: LinearLayout, label: String, ok: Boolean?, hint: String, fix: () -> Unit) {
        val mark = when (ok) { true -> "✓"; false -> "✗"; null -> "•" }
        val color = when (ok) { true -> Color.rgb(52, 199, 89); false -> Color.rgb(255, 69, 58); null -> Color.GRAY }
        parent.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            if (ok != true) {
                isClickable = true
                setOnClickListener { fix() }
            }
            addView(text("$mark  $label${if (ok != true) "  (tap to set)" else ""}", 16f).apply { setTextColor(color) })
            addView(text(hint, 13f, dim = true))
        })
    }

    private fun openAutostart() {
        val xiaomi = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        )
        try {
            startActivity(xiaomi)
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

    companion object {
        private const val TAB_APPS = 0
        private const val TAB_FEATURES = 1
        private const val TAB_TIMERS = 2
        private const val TAB_HISTORY = 3
        private const val TAB_SETUP = 4
        private val TAB_NAMES = listOf("Apps", "Features", "Timers", "History", "Setup")
    }
}
