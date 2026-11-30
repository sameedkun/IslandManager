package dev.islandmanager

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import dev.islandmanager.Ui.button
import dev.islandmanager.Ui.choiceRow
import dev.islandmanager.Ui.dp
import dev.islandmanager.Ui.hint
import dev.islandmanager.Ui.section
import dev.islandmanager.Ui.switchRow
import dev.islandmanager.Ui.text
import dev.islandmanager.Ui.vertical

/** Settings for one app: on/off, what to mirror, priority, look and blocked notification types. */
class AppSettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var pkg: String
    private lateinit var label: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        pkg = intent.getStringExtra("pkg") ?: return finish()
        label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        title = label
        setContentView(ScrollView(this).apply { addView(build()) })
    }

    private fun build() = vertical().apply {
        setPadding(dp(20), dp(40), dp(20), dp(32))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply {
                setImageDrawable(runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull())
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(text(label, 22f, bold = true).apply { setPadding(dp(14), 0, 0, 0) })
        })

        addView(switchRow("Show in the island", null, prefs.isEnabled(pkg)) { prefs.setEnabled(pkg, it) })

        addView(section("What to show"))
        addView(choiceRow("Notifications", Prefs.MODE_LABELS, prefs.mode(pkg),
            "Messages: new messages, shown briefly. Ongoing: progress, deliveries, rides, downloads. Calls always show.") {
            prefs.setMode(pkg, it)
        })
        addView(choiceRow("Priority", Prefs.PRIORITY_LABELS, prefs.priority(pkg),
            "Work profile shows Normal and High. Gaming profile shows only High.") { prefs.setPriority(pkg, it) })

        addView(section("Look"))
        addView(choiceRow("Pop open", Prefs.POP_LABELS, prefs.popOpen(pkg),
            "Whether a new message opens the big card first.") { prefs.setPopOpen(pkg, it) })
        addView(choiceRow("Accent colour", Prefs.ACCENTS.map { it.first }, prefs.accent(pkg),
            "Colours the text in the island.") { prefs.setAccent(pkg, it) })
        addView(hint("Preview: tap, then go to the home screen within 3 seconds."))
        addView(button("Preview") { preview() })

        addView(section("Notification types"))
        val channels = prefs.seenChannels(pkg)
        if (channels.isEmpty()) {
            addView(hint("Types appear here once $label sends notifications while it's switched on. Untick a type to keep it out of the island."))
        } else {
            addView(hint("Untick a type to keep it out of the island."))
            val blocked = prefs.blockedChannels(pkg)
            channels.entries.sortedBy { it.value.lowercase() }.forEach { (id, name) ->
                addView(CheckBox(context).apply {
                    text = name
                    isChecked = id !in blocked
                    setOnCheckedChangeListener { _, on -> prefs.setChannelBlocked(pkg, id, !on) }
                })
            }
        }
    }

    private fun preview() {
        Toast.makeText(this, "Go to the home screen now", Toast.LENGTH_SHORT).show()
        val icon = IslandPoster.drawableToBitmap(packageManager.getApplicationIcon(pkg))
        Handler(Looper.getMainLooper()).postDelayed({
            IslandPoster.post(this, IslandPoster.Spec(
                id = 2,
                channel = IslandPoster.CH_MESSAGES,
                pic = icon,
                left = label,
                right = IslandPoster.Right.Text("Preview message"),
                title = label,
                text = "This is how $label looks in the island.",
                sourcePkg = pkg,
                timeoutMs = prefs.durationSec * 1000L + 3000L,
                popOpen = prefs.shouldPopOpen(pkg),
                accent = Prefs.ACCENTS[prefs.accent(pkg)].second,
                hideInShade = prefs.hideDuplicate,
            ))
        }, 3000)
    }
}
