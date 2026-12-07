package com.spizganed.quickbuds.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.spizganed.quickbuds.bluetooth.BudsDevice
import com.spizganed.quickbuds.widget.WidgetStateStore
import org.json.JSONObject

/** Real service events; no synthetic proximity, location, battery or pairing reports. */
internal class BudLabEvents(private val context: Context) {
    companion object {
        @Volatile var foreground = false
        val defaults = mapOf("budAutoReconnect" to true, "budNew" to true, "budCase" to true, "budLow" to true, "budSounds" to false,
            "budNotifyConnect" to false, "budNotifyDisconnect" to false, "budNotifyCharge" to false,
            "backgroundService" to true, "clearMissingBattery" to false)
        fun locationAllowed(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        private fun history(c: Context) = c.getSharedPreferences("budlabConnectionHistory", Context.MODE_PRIVATE)
        @SuppressLint("MissingPermission")
        fun record(c: Context, address: String?) {
            if (address == null) return
            val p = history(c)
            val edit = p.edit().putLong("$address:seen", System.currentTimeMillis())
            // A location fix is optional, only available while the app is visible. Never claim live tracking.
            if (foreground && locationAllowed(c)) {
                val location = runCatching {
                    val lm = c.getSystemService(LocationManager::class.java)
                    lm?.getProviders(true)?.mapNotNull { provider -> runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
                        ?.maxByOrNull { it.time }
                }.getOrNull()
                if (location != null && System.currentTimeMillis() - location.time in 0..300000) {
                    edit.putString("$address:lat", location.latitude.toString()).putString("$address:lon", location.longitude.toString())
                        .putLong("$address:fix", location.time)
                }
            }
            edit.apply()
        }
        fun lastSeen(c: Context, address: String?): JSONObject {
            val out = JSONObject()
            if (address == null) return out
            val p = history(c)
            out.put("time", p.getLong("$address:seen", 0L))
            if (locationAllowed(c)) {
                p.getString("$address:lat", null)?.toDoubleOrNull()?.let { out.put("lat", it) }
                p.getString("$address:lon", null)?.toDoubleOrNull()?.let { out.put("lon", it) }
                out.put("fix", p.getLong("$address:fix", 0L))
            }
            return out
        }
    }
    private val handler = Handler(Looper.getMainLooper())
    private val prefs get() = context.getSharedPreferences(ThemeRes.PREFS_NAME, Context.MODE_PRIVATE)
    private fun enabled(key: String) = prefs.getBoolean(key, defaults[key] ?: true)
    private var previous = WidgetStateStore.State()
    private var initial = true
    private var view: LinearLayout? = null
    private var lastPopup = 0L
    @SuppressLint("MissingPermission")
    fun observe(s: WidgetStateStore.State) {
        val before = previous
        previous = s.copy()
        val address = BudsDevice.savedAddress(context)
        val name = runCatching { BudsDevice.find(context)?.name }.getOrNull() ?: "Earbuds"
        if (s.connected && (!before.connected || initial)) record(context, address)
        if (initial) { initial = false; if (!s.connected) return }
        val connected = s.connected && !before.connected
        val caseOpen = s.connected && before.connected && before.caseLidClosed && !s.caseLidClosed &&
            s.caseBatteryAt > before.caseBatteryAt
        val low = s.connected && listOf(s.leftBattery to before.leftBattery, s.rightBattery to before.rightBattery)
            .any { (n, o) -> n in 0..20 && (o < 0 || o > 20) }
        val charging = s.connected && ((!before.leftCharging && s.leftCharging) ||
            (!before.caseCharging && s.caseCharging) || (!before.rightCharging && s.rightCharging))
        if (connected && enabled("budNotifyConnect")) notification(name, "Connected")
        if (!s.connected && before.connected && enabled("budNotifyDisconnect")) notification(name, "Disconnected")
        if (charging && enabled("budNotifyCharge")) notification(name, "Charging")
        if (!s.connected) { close(); return }
        val title = when {
            connected && prefs.getBoolean(BudLabConnectionSheet.KEY_ENABLED, true) -> "Connected"
            caseOpen && enabled("budCase") -> "Case opened"
            low && enabled("budLow") -> "Low battery"
            else -> return
        }
        if (!foreground && Settings.canDrawOverlays(context) && System.currentTimeMillis() - lastPopup > 2500 &&
            context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != true) {
            show(name, if (caseOpen) "Case opened · connected" else title, s)
        }
    }
    @SuppressLint("MissingPermission")
    private fun notification(name: String, message: String) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("budlab_events", "Earbud events", NotificationManager.IMPORTANCE_DEFAULT))
            Notification.Builder(context, "budlab_events")
        } else Notification.Builder(context)
        runCatching { manager.notify(6078, builder.setSmallIcon(com.spizganed.quickbuds.R.drawable.ic_stat_buds)
            .setContentTitle(name).setContentText(message).setAutoCancel(true).build()) }
    }
    private fun show(name: String, message: String, s: WidgetStateStore.State) {
        if (Build.VERSION.SDK_INT < 26) return
        close()
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        val density = context.resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val dark = ThemeRes.appearance(context) == "Dark" || ThemeRes.appearance(context) == "System" &&
            context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val color = if (dark) Color.WHITE else Color.rgb(28,28,30)
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(24),dp(18),dp(24),dp(18))
            background = GradientDrawable().apply { setColor(if (dark) Color.rgb(32,32,35) else Color.rgb(248,248,250)); cornerRadius = dp(30).toFloat(); setStroke(dp(1), if (dark) 0xFF4A4A4D.toInt() else 0xFFE2E2E6.toInt()) }
            elevation = dp(12).toFloat()
        }
        fun label(t: String, size: Float, bold: Boolean = false) = TextView(context).apply {
            text = t; textSize = size; setTextColor(color); gravity = Gravity.CENTER
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0,dp(4),0,dp(4))
        }
        panel.addView(label(name, 22f, true)); panel.addView(label(message, 15f))
        val compact = prefs.getString("budPopupStyle", "Full") == "Subtle"
        if (!compact) {
            val levels = listOf("Left" to s.leftBattery, "Case" to s.caseBattery, "Right" to s.rightBattery)
            panel.addView(label(levels.joinToString("   ") { (part, value) -> "$part "+if (value in 0..100) "$value%" else "—" }, 14f))
        }
        panel.addView(label("Dismiss", 15f, true).apply { setOnClickListener { close() } })
        val params = WindowManager.LayoutParams((context.resources.displayMetrics.widthPixels - dp(32)).coerceAtMost(dp(400)),
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply { gravity = (if (compact) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL; y = dp(30) }
        runCatching {
            wm.addView(panel, params); view = panel; lastPopup = System.currentTimeMillis()
            panel.alpha = 0f; panel.translationY = dp(if (compact) -16 else 32).toFloat()
            panel.animate().alpha(1f).translationY(0f).setDuration(240).start()
            handler.postDelayed({ close() }, 7000)
        }
    }
    fun close() {
        handler.removeCallbacksAndMessages(null)
        view?.let { runCatching { context.getSystemService(WindowManager::class.java)?.removeView(it) } }
        view = null
    }
}
