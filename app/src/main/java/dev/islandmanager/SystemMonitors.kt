package dev.islandmanager

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import kotlin.math.abs

/**
 * Battery and network islands. Runs inside the notification listener service, so it
 * lives exactly as long as Island Manager has notification access.
 */
class SystemMonitors(private val ctx: Context) {

    private val main = Handler(Looper.getMainLooper())
    private val prefs get() = Prefs(ctx)
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)

    // --- battery ---------------------------------------------------------------

    private var lowAlerted = false
    private var fullAlerted = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                // The first, sticky broadcast only seeds the state: no "fully charged"
                // island every time the service (re)starts on a phone left on the charger.
                Intent.ACTION_BATTERY_CHANGED -> if (isInitialStickyBroadcast) seedBattery(i) else onBattery(i)
                Intent.ACTION_POWER_CONNECTED -> main.postDelayed({ showChargingSpeed() }, 5000)
            }
        }
    }

    private fun seedBattery(i: Intent) {
        val pct = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        fullAlerted = plugged && pct >= 100
        lowAlerted = !plugged && pct <= prefs.batteryLowLevel
    }

    private fun onBattery(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0) return
        val pct = level * 100 / scale
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val p = prefs

        if (plugged || pct > p.batteryLowLevel + 5) lowAlerted = false
        if (!plugged) fullAlerted = false

        if (p.batteryLow && !plugged && !lowAlerted && pct <= p.batteryLowLevel &&
            Profile.allowsSystem(Profile.current(ctx, p), Profile.SystemKind.LOW_BATTERY)
        ) {
            lowAlerted = true
            alert(ID_BATTERY, "$pct%", Color.rgb(255, 69, 58), "Battery", "$pct%",
                "Battery low", "$pct% left. Plug in soon.")
        }
        if (p.batteryFull && plugged && !fullAlerted && pct >= 100 &&
            Profile.allowsSystem(Profile.current(ctx, p), Profile.SystemKind.OTHER)
        ) {
            fullAlerted = true
            alert(ID_BATTERY, "100", Color.rgb(48, 209, 88), "Battery", "Full",
                "Fully charged", "You can unplug now.")
        }
    }

    private fun showChargingSpeed() {
        val p = prefs
        if (!p.chargingSpeed) return
        if (!Profile.allowsSystem(Profile.current(ctx, p), Profile.SystemKind.OTHER)) return
        val sticky = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        if (sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0) return
        val mv = sticky.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val raw = ctx.getSystemService(BatteryManager::class.java)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        // Most devices report microamps; some report milliamps.
        val amps = abs(raw).let { if (it < 20_000) it / 1000.0 else it / 1_000_000.0 }
        val watts = amps * mv / 1000.0
        if (watts < 0.5) return
        val w = String.format("%.1f W", watts)
        alert(ID_BATTERY, "⚡", Color.rgb(48, 209, 88), "Charging", w, "Charging", "Currently charging at about $w.")
    }

    // --- network -----------------------------------------------------------------

    private var vpnSince = 0L
    private var lastTransport: String? = null
    private var firstDefaultCallback = true
    private val offlineCheck = Runnable {
        if (cm.activeNetwork == null && prefs.networkChanges && allowsOther()) {
            lastTransport = null
            alert(ID_NETWORK, "✕", Color.rgb(142, 142, 147), "Network", "Offline", "No internet", "You're offline.")
        }
    }

    private val vpnCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = main.post { onVpn(true) }.let { }
        override fun onLost(network: Network) = main.post { onVpn(false) }.let { }
    }

    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val t = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> return
            }
            main.post {
                main.removeCallbacks(offlineCheck)
                val previous = lastTransport
                lastTransport = t
                if (firstDefaultCallback) { firstDefaultCallback = false; return@post }
                if (previous != t && prefs.networkChanges && allowsOther()) {
                    val glyph = if (t == "Wi-Fi") "W" else if (t == "Mobile data") "4G" else "E"
                    alert(ID_NETWORK, glyph, Color.rgb(10, 132, 255), "Network", t, "Connected", "Now using $t.")
                }
            }
        }

        override fun onLost(network: Network) {
            main.postDelayed(offlineCheck, 3000)
        }
    }

    private fun onVpn(up: Boolean) {
        val p = prefs
        if (up) {
            if (vpnSince != 0L) return
            vpnSince = System.currentTimeMillis()
            if (!p.vpnIsland || !allowsOther()) return
            IslandPoster.post(ctx, IslandPoster.Spec(
                id = ID_VPN,
                channel = IslandPoster.CH_SYSTEM,
                pic = IslandPoster.glyph("VPN", Color.rgb(94, 92, 230)),
                left = "VPN",
                right = IslandPoster.Right.Timer(1, vpnSince),
                title = "VPN connected",
                text = "Protected connection",
                chatLayout = true,
                ongoing = true,
                hideInShade = p.hideDuplicate,
                business = "island_manager_vpn",
            ))
        } else {
            if (vpnSince == 0L) return
            val minutes = (System.currentTimeMillis() - vpnSince) / 60000
            vpnSince = 0L
            IslandPoster.cancel(ctx, ID_VPN)
            if (p.vpnIsland && allowsOther()) {
                alert(ID_NETWORK, "VPN", Color.rgb(142, 142, 147), "VPN", "Off",
                    "VPN disconnected", "Was connected for $minutes min.")
            }
        }
    }

    // --- lifecycle -----------------------------------------------------------------

    fun start() {
        ctx.registerReceiver(
            batteryReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        cm.registerNetworkCallback(
            NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build(),
            vpnCallback,
        )
        cm.registerDefaultNetworkCallback(defaultCallback)
    }

    fun stop() {
        runCatching { ctx.unregisterReceiver(batteryReceiver) }
        runCatching { cm.unregisterNetworkCallback(vpnCallback) }
        runCatching { cm.unregisterNetworkCallback(defaultCallback) }
        main.removeCallbacksAndMessages(null)
    }

    private fun allowsOther() = Profile.allowsSystem(Profile.current(ctx), Profile.SystemKind.OTHER)

    /** A short-lived system island. */
    private fun alert(id: Int, glyph: String, color: Int, left: String, right: String, title: String, text: String) {
        IslandPoster.post(ctx, IslandPoster.Spec(
            id = id,
            channel = IslandPoster.CH_SYSTEM,
            pic = IslandPoster.glyph(glyph, color),
            left = left,
            right = IslandPoster.Right.Text(right),
            title = title,
            text = text,
            chatLayout = false,
            timeoutMs = 6000,
            hideInShade = prefs.hideDuplicate,
            business = "island_manager_system",
        ))
        HistoryLog.add(ctx, ctx.packageName, "System", title, text, HistoryLog.SHOWN, left.lowercase())
    }

    companion object {
        const val ID_BATTERY = 60_001
        const val ID_NETWORK = 60_002
        const val ID_VPN = 60_003
    }
}
