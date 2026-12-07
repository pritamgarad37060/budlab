package com.spizganed.quickbuds.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.*
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.spizganed.quickbuds.CrashLogger
import com.spizganed.quickbuds.R
import com.spizganed.quickbuds.bluetooth.BudsConnectionManager
import com.spizganed.quickbuds.bluetooth.BudsDevice
import com.spizganed.quickbuds.bluetooth.BudsService
import com.spizganed.quickbuds.bluetooth.PacketLogger
import com.spizganed.quickbuds.protocol.AncModes
import com.spizganed.quickbuds.protocol.ModelCatalog
import com.spizganed.quickbuds.protocol.Capabilities
import com.spizganed.quickbuds.protocol.RowRules
import com.spizganed.quickbuds.protocol.Feature
import com.spizganed.quickbuds.widget.WidgetSettings
import com.spizganed.quickbuds.widget.WidgetStateStore

/** Single BudLab presentation. Hardware and protocol operations stay in the native service. */
class MainActivity : Activity(), BudsConnectionManager.Listener {
    private lateinit var manager: BudsConnectionManager
    private lateinit var devicesPanel: BudLabDevicesPanel
    private var webUi: BudLabWebUi? = null
    private var selectedTab = 0
    private var tabBackCallback: android.window.OnBackInvokedCallback? = null
    private val REQUEST_PERMISSIONS = 1001
    private var isBound = false
    private var bindingRequested = false
    private val ancModes get() = AncModes.of(this)
    private val ancSegments get() = ANC_SEGMENTS.filter { if (it.first == "ANC") ancModes.levels.isNotEmpty() else ancModes.supports(it.first) }
    private val activeAncMode get() = WidgetStateStore.read(this).ancMode
    private val storeListener: (WidgetStateStore.State) -> Unit = { state ->
        if (state.ancMode in ancModes.levels) lastAncLevel = state.ancMode
        pushWebState()
    }
    private fun animatorScale() = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    @SuppressLint("MissingPermission")
    private fun currentName(): String = runCatching { BudsDevice.find(this)?.name }.getOrNull()
        ?: ModelCatalog.current(this)?.name ?: getString(R.string.default_device_name)
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeRes.select(this)
        super.onCreate(savedInstanceState)
        UpdateChecker.clearDownload(this)
        if (!SetupActivity.done(this) && SetupActivity.start(this)) { finish(); return }
        selectedTab = (savedInstanceState?.getInt("budlabTab") ?: 0).coerceIn(0, 3)
        devicesPanel = BudLabDevicesPanel(this, { checkPermissions() }) { device ->
            val saved = BudsDevice.savedAddress(this)
            if (device.address != saved && ::manager.isInitialized && manager.isConnected()) {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            } else {
                BudsDevice.remember(this, device)
                if (::manager.isInitialized && !manager.isConnected()) toggleConnection(false)
                else if (!isBound) startAndBindServiceIfPermitted()
                pushWebState()
            }
        }
        val ui = BudLabWebUi(this, ::webAction) { pushWebState() }
        webUi = ui
        devicesPanel.onChange = { pushWebState() }
        val frame = android.widget.FrameLayout(this)
        frame.addView(ui.view, android.widget.FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(frame)
        WidgetStateStore.addListener(storeListener)
        if (Build.VERSION.SDK_INT >= 33) updateTabBack()
        ui.load(selectedTab)
        checkPermissions()
    }
    private fun selectTab(index: Int) {
        if (selectedTab == 1 && index != 1) devicesPanel.stop()
        selectedTab = index
        if (index == 1) devicesPanel.refresh()
    }
    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) unregisterTabBack()
        webUi?.release()
        webUi = null
        if (::devicesPanel.isInitialized) devicesPanel.release()
        WidgetStateStore.removeListener(storeListener)
        unbind()
        super.onDestroy()
    }
    override fun onResume() {
        super.onResume()
        BudLabEvents.foreground = true
        if (webUi == null) return
        if (ThemeRes.isStale(this)) { recreate(); return }
        startAndBindServiceIfPermitted()
        devicesPanel.refresh()
        refreshCodecRow()
        webUi?.resume()
        pushWebState()
        val filter = IntentFilter(android.bluetooth.BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(a2dpReceiver, filter, RECEIVER_EXPORTED) else registerReceiver(a2dpReceiver, filter)
    }
    override fun onPause() {
        BudLabEvents.foreground = false
        webUi?.pause()
        if (::devicesPanel.isInitialized) devicesPanel.stop()
        try { unregisterReceiver(a2dpReceiver) } catch (_: IllegalArgumentException) {}
        super.onPause()
    }
    private val a2dpReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            window.decorView.postDelayed({ refreshCodecRow() }, 500)
        }
    }
    private fun refreshCodecRow() {
        if (!::manager.isInitialized || !WidgetStateStore.read(this).connected || !rowSupported(this, "hires")) return
        manager.refreshCodec()
        window.decorView.postDelayed({ pushWebState() }, 400)
    }
    private fun toggleConnection(connected: Boolean) {
        if (!hasBluetoothPermissions()) { checkPermissions(); return }
        if (!connected && getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != true) {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); return
        }
        startService(Intent(this, BudsService::class.java).setAction(
            if (connected) BudsService.ACTION_FORCE_DISCONNECT else BudsService.ACTION_FORCE_CONNECT
        ).putExtra(BudsService.EXTRA_WITH_AUDIO, true).putExtra(BudsService.EXTRA_USER_CONNECT, true))
    }
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as BudsService.LocalBinder
            manager = binder.getService().manager!!
            manager.addListener(this@MainActivity)
            isBound = true
            onFeatureStates(manager.featureStates)
            connectDirectly()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBound = false
        }
    }
    private fun startAndBindServiceIfPermitted() {
        if (!hasBluetoothPermissions()) return
        if (isBound || bindingRequested) return
        val serviceIntent = Intent(this, BudsService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        bindingRequested = bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    /** True when every runtime permission the RFCOMM link needs is granted. */
    private fun hasBluetoothPermissions(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            // Pre-12: the FGS type only needs the manifest permissions.
            return true
        }
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
    }

    private var unboundOnStop = false

    override fun onStart() {
        super.onStart()
        if (unboundOnStop) {
            unboundOnStop = false
            startAndBindServiceIfPermitted()
        }
    }

    override fun onStop() {
        // Background service off: a bound main screen kept the service (and the link) alive after
        // Home, and on Android 12+ Back does not destroy it either. Let go here; QuickBudsApp stops
        // the service once no screen is visible, and onStart binds (and connects) again.
        if (bindingRequested && !BudsService.backgroundAllowed(this)) {
            unbind()
            unboundOnStop = true
        }
        super.onStop()
    }

    private fun unbind() {
        if (!bindingRequested) return
        try {
            if (::manager.isInitialized) manager.removeListener(this)
            unbindService(serviceConnection)
        } catch (_: IllegalArgumentException) {
            // Already unbound (double onDestroy); nothing to do.
        }
        isBound = false
        bindingRequested = false
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("budlabTab", selectedTab)
        super.onSaveInstanceState(outState)
    }

    // Predictive system back is registered only away from Home; on Home the
    // system itself owns the back gesture, so exiting the app stays standard.
    @androidx.annotation.RequiresApi(33)
    private fun updateTabBack() {
        if (selectedTab == 0 && webUi == null) { unregisterTabBack(); return }
        if (tabBackCallback != null) return
        val cb = android.window.OnBackInvokedCallback { webUi?.back() ?: selectTab(0) }
        tabBackCallback = cb
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
    }

    @androidx.annotation.RequiresApi(33)
    private fun unregisterTabBack() {
        tabBackCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        tabBackCallback = null
    }

    @SuppressLint("GestureBackNavigation") // Legacy Android; API 33+ uses OnBackInvokedDispatcher.
    @Deprecated("Platform back navigation")
    override fun onBackPressed() { webUi?.back() ?: super.onBackPressed() }
    @SuppressLint("MissingPermission")
    private fun pushWebState() {
        val ui = webUi ?: return
        if (!::devicesPanel.isInitialized) return
        val state = WidgetStateStore.read(this)
        val prefs = getSharedPreferences(ThemeRes.PREFS_NAME, MODE_PRIVATE)
        val data = devicesPanel.snapshot()
        val caps = if (state.connected && isBound) rowsOf(this) else emptySet()
        val device = if (hasBluetoothPermissions()) runCatching { BudsDevice.find(this) }.getOrNull() else null
        val name = device?.let { prefs.getString("budAlias:"+it.address, null) ?: it.name }
        val eventPrefs = org.json.JSONObject()
        BudLabEvents.defaults.forEach { (key, fallback) -> eventPrefs.put(key, prefs.getBoolean(key, fallback)) }
        val eq = if (isBound && state.connected && "eq" in caps) manager.eq else null
        val preset = eq?.custom?.firstOrNull { it.selected }
        val eqData = org.json.JSONObject().put("name", preset?.name ?: eq?.current?.let { "Preset #"+it } ?: "")
            .put("freqs", org.json.JSONArray(preset?.freqs.orEmpty())).put("gains", org.json.JSONArray(preset?.gains.orEmpty()))
            .put("custom", org.json.JSONArray(eq?.custom?.map { org.json.JSONObject().put("id", it.id).put("name", it.name).put("selected", it.selected) }.orEmpty()))
        val last = BudLabEvents.lastSeen(this, device?.address)
        val route = runCatching { getSystemService(android.media.MediaRouter::class.java)?.getSelectedRoute(android.media.MediaRouter.ROUTE_TYPE_LIVE_AUDIO)?.name?.toString() }.getOrNull()
        val audio = getSystemService(android.media.AudioManager::class.java)
        val maxVolume = audio?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1
        val vol = (audio?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) ?: 0) * 100 / maxVolume
        val theme = ThemeRes.appearance(this)
        val sysDark = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val reduced = prefs.getBoolean("budlabApprovedReduceMotion", false) || animatorScale() == 0f
        val features = org.json.JSONObject().put("game", state.gameMode)
        if (isBound && ::manager.isInitialized && state.connected) {
            features.put("spatial", runCatching { spatialOn() }.getOrDefault(false))
                .put("wind", featureOn(Feature.WIND_NOISE)).put("hires", featureOn(Feature.HIRES_CODEC)).put("golden", featureOn(Feature.GOLDEN_SOUND))
                .put("codecPicker", codecPicker()).put("spatialType", spatialHeadTracking())
        }
        data.put("connected", state.connected).put("name", name ?: if (state.connected) currentName() else "")
            .put("battery", org.json.JSONArray(listOf(state.leftBattery, state.caseBattery, state.rightBattery)))
            .put("deviceId", device?.address ?: "").put("charging", org.json.JSONArray(listOf(state.leftCharging, state.caseCharging, state.rightCharging)))
            .put("eventPrefs", eventPrefs).put("popupStyle", prefs.getString("budPopupStyle", "Full"))
            .put("eq", eqData).put("route", route ?: "Android media routing").put("lastSeen", last)
            .put("overlay", Settings.canDrawOverlays(this)).put("location", BudLabEvents.locationAllowed(this))
            .put("lidClosed", state.caseLidClosed).put("caseBatteryAt", state.caseBatteryAt)
            .put("caps", org.json.JSONArray(caps.toList())).put("modes", org.json.JSONArray(ancSegments.map { it.first }))
            .put("levels", org.json.JSONArray(ancModes.levels)).put("mode", state.ancMode)
            .put("theme", theme).put("dark", sysDark).put("reduce", reduced)
            .put("haptic", prefs.getBoolean(SettingsActivity.KEY_HAPTICS, true))
            .put("popup", prefs.getBoolean(BudLabConnectionSheet.KEY_ENABLED, true))
            .put("ancPick", prefs.getBoolean(SettingsActivity.KEY_ANC_PICK_FIRST, false))
            .put("volume", vol).put("feature", features)
        ui.update(data, theme == "Dark" || theme == "System" && sysDark)
    }

    @SuppressLint("MissingPermission")
    private fun webAction(action: String, value: String) {
        val prefs = getSharedPreferences(ThemeRes.PREFS_NAME, MODE_PRIVATE)
        val connected = WidgetStateStore.read(this).connected
        fun launch(cls: Class<*>) = startActivity(Intent(this, cls))
        fun support(key: String) = isBound && connected && key in rowsOf(this)
        when (action) {
            "overlayPermission" -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            "locationPermission" -> if (Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1007)
            "directions" -> {
                val last = BudLabEvents.lastSeen(this, BudsDevice.savedAddress(this))
                if (last.has("lat") && last.has("lon")) {
                    val lat = last.getDouble("lat"); val lon = last.getDouble("lon")
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon"))) }.onFailure { Toast.makeText(this, "No map app available", Toast.LENGTH_SHORT).show() }
                }
            }
            "rename" -> BudsDevice.savedAddress(this)?.let { id -> prefs.edit().putString("budAlias:"+id, value.trim().take(40).ifBlank { null }).apply() }
            "popupStyle" -> if (value in listOf("Full", "Subtle")) prefs.edit().putString("budPopupStyle",value).apply()
            "eqPreset" -> if (support(RowRules.EQ)) manager.eq.custom.firstOrNull { it.id.toString() == value }?.let { manager.selectCustomEq(it) }
            "gesture" -> if (support(RowRules.CONTROLS)) launch(if (soundcore()) SoundcoreSettingsActivity::class.java else GestureActivity::class.java)
            "findTone" -> if (support(RowRules.FIND) && !soundcore()) manager.setFindTone(value == "on")
            "rememberLocation" -> if (connected) BudLabEvents.record(this, BudsDevice.savedAddress(this))
            "resetAll" -> {
                val e = prefs.edit()
                BudLabEvents.defaults.keys.forEach { e.remove(it) }
                e.remove("budPopupStyle").remove("budlabApprovedReduceMotion").remove(SettingsActivity.KEY_HAPTICS).remove(BudLabConnectionSheet.KEY_ENABLED).apply()
                ThemeRes.setAppearance(this, "System")
            }
            "tab" -> {
                val index = listOf("home", "devices", "sound", "settings").indexOf(value)
                if (index >= 0) selectTab(index)
            }
            "scan" -> devicesPanel.scan()
            "pair" -> devicesPanel.choose(value, true)
            "select" -> devicesPanel.choose(value, false)
            "permission" -> if (!hasBluetoothPermissions()) checkPermissions() else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            "systemBluetooth" -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            "appPermissions" -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            "connect" -> if (!hasBluetoothPermissions()) checkPermissions() else if (BudsDevice.candidates(this).isEmpty()) startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) else if (!isBound) startAndBindServiceIfPermitted() else toggleConnection(false)
            "disconnect" -> if (connected) ConfirmDialog.show(this, getString(R.string.disconnect_title, currentName()), getString(R.string.disconnect_body), getString(R.string.conn_action_disconnect)) { toggleConnection(true) }
            "mode" -> if (support(RowRules.ANC) && ancSegments.any { it.first == value }) {
                if (value == "ANC") { if (activeAncMode !in ancModes.levels && lastAncLevel in ancModes.levels && !prefs.getBoolean(SettingsActivity.KEY_ANC_PICK_FIRST, false)) selectAnc(lastAncLevel) }
                else selectAnc(value)
            }
            "level" -> if (support(RowRules.ANC) && value in ancModes.levels) selectAnc(value)
            "toggle" -> when (value) {
                in BudLabEvents.defaults.keys -> prefs.edit().putBoolean(value, !prefs.getBoolean(value, BudLabEvents.defaults.getValue(value))).apply()
                "popup" -> prefs.edit().putBoolean(BudLabConnectionSheet.KEY_ENABLED, !prefs.getBoolean(BudLabConnectionSheet.KEY_ENABLED, true)).apply()
                "haptic" -> prefs.edit().putBoolean(SettingsActivity.KEY_HAPTICS, !prefs.getBoolean(SettingsActivity.KEY_HAPTICS, true)).apply()
                "reduce" -> prefs.edit().putBoolean("budlabApprovedReduceMotion", !prefs.getBoolean("budlabApprovedReduceMotion", false)).apply()
                "game" -> if (::manager.isInitialized && support(RowRules.GAME)) toggleGameMode(!WidgetStateStore.read(this).gameMode)
                "spatial" -> if (::manager.isInitialized && support(RowRules.SPATIAL)) requestSpatial(!spatialOn())
                "wind" -> if (::manager.isInitialized && support(RowRules.WIND)) requestWind(!featureOn(Feature.WIND_NOISE))
                "golden" -> if (isBound && support(RowRules.GOLDEN)) requestGolden(!featureOn(Feature.GOLDEN_SOUND))
                "hires" -> if (::manager.isInitialized && support(RowRules.HIRES)) requestHires(!featureOn(Feature.HIRES_CODEC))
            }
            "theme" -> if (value in listOf("System", "Light", "Dark")) ThemeRes.setAppearance(this, value)
            "resetAppearance" -> { ThemeRes.setAppearance(this, "System"); prefs.edit().remove("budlabApprovedReduceMotion").apply() }
            "volume" -> value.toIntOrNull()?.coerceIn(0, 100)?.let { v ->
                val a = getSystemService(android.media.AudioManager::class.java)
                if (a != null) runCatching { a.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (v * a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) + 50) / 100, 0) }
            }
            "find" -> if (support(RowRules.FIND)) {
                if (soundcore()) launch(SoundcoreSettingsActivity::class.java)
                else startActivity(Intent(this, EarbudSettingsActivity::class.java).putExtra(EarbudSettingsActivity.EXTRA_OPEN_FIND, true))
            }
            "equalizer" -> if (support(RowRules.EQ)) launch(if (soundcore()) SoundcoreEqActivity::class.java else EqActivity::class.java)
            "dual" -> if (support(RowRules.DUAL)) launch(if (soundcore()) SoundcoreDualActivity::class.java else DualDeviceActivity::class.java)
            "earbuds" -> if (support(RowRules.EARBUDS) || support(RowRules.CONTROLS)) launch(if (soundcore()) SoundcoreSettingsActivity::class.java else EarbudSettingsActivity::class.java)
            "codec" -> if (isBound && support(RowRules.HIRES)) codecSheet()
            "spatialType" -> if (isBound && support(RowRules.SPATIAL)) spatialSheet()
            "nativeSettings" -> launch(SettingsActivity::class.java)
            "notifications" -> launch(NotificationSettingsActivity::class.java)
            "widgets" -> launch(WidgetPageActivity::class.java)
            "language" -> launch(LanguageActivity::class.java)
            "knownIssues" -> launch(KnownIssuesActivity::class.java)
            "about" -> launch(AboutActivity::class.java)
            "setup" -> startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_AGAIN, true))
            "exitBack" -> moveTaskToBack(true)
        }
        if (action != "exitBack") pushWebState()
    }

    

    private var lastAncLevel: String
        get() = getSharedPreferences(ThemeRes.PREFS_NAME, MODE_PRIVATE).getString(KEY_ANC_LEVEL, null)
            ?.takeIf { it in ancModes.levels } ?: ancModes.levels.filter { it != AncModes.SMART }.let { it.getOrElse(it.size / 2) { AncModes.LEVELS[1] } }
        set(v) { getSharedPreferences(ThemeRes.PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_ANC_LEVEL, v).apply() }

    private fun selectAnc(mode: String) {
        if (!isBound || !::manager.isInitialized) return
        manager.sendAnc(mode)
        WidgetStateStore.update(this) { it.ancMode = mode }
    }
    private fun toggleGameMode(next: Boolean) {
        if (!::manager.isInitialized) return
        manager.setFeature(Capabilities.gameModeId(this), next)
    }

    /** A tap on the Golden Sound switch asks for [wantOn]; the buds' own report moves it. */
    private fun requestGolden(wantOn: Boolean) {
        if (!::manager.isInitialized) return
        manager.setFeature(Feature.GOLDEN_SOUND, wantOn)
    }

    /** A tap on the wind noise switch asks for [wantOn]; the buds' own report moves it. */
    private fun requestWind(wantOn: Boolean) {
        if (!::manager.isInitialized) return
        manager.setFeature(Feature.WIND_NOISE, wantOn)
    }

    /**
     * A tap on the plain 3D audio switch. On with Hi-Res on is ONE operation: spatial first, then
     * Hi-Res off, and the link restarts (HeyMelody's order). Models with a spatial type stay old.
     */
    private fun requestSpatial(wantOn: Boolean) {
        if (!::manager.isInitialized) return
        if (spatialByType()) return setSpatial(if (wantOn) 1 else 0)
        if (MainActivity.phoneSpatial(this)) {
            // Phone-made 3D audio excludes Hi-Res too: turning it on asks first, then Hi-Res goes off after it.
            val dropHires = wantOn && featureOn(Feature.HIRES_CODEC) && !spatialSwitchOnly()
            if (!dropHires) return requestPhoneSpatial(wantOn)
            return confirmReconnect(R.string.codec_msg_spatial_drops_hires) {
                requestPhoneSpatial(true)
                manager.setFeature(Feature.HIRES_CODEC, false)
            }
        }
        if (wantOn == spatialOn()) return
        val dropHires = wantOn && featureOn(Feature.HIRES_CODEC) && !spatialSwitchOnly()
        // The manager adds the Hi-Res write when it drops it; the dialog warns first.
        val write = { manager.setFeature(Feature.SPATIAL_SOUND, wantOn) }
        if (dropHires) confirmReconnect(R.string.codec_msg_spatial_drops_hires, write) else write()
    }

    /**
     * Phone-made 3D audio: the phone's spatializer, not a buds write. A phone that ignores the switch from a
     * normal app opens its own Holo Audio settings, where the user turns it on.
     */
    private fun requestPhoneSpatial(wantOn: Boolean) {
        val phone = com.spizganed.quickbuds.bluetooth.PhoneSpatial
        if (!phone.writable()) { phone.openSettings(this); return }
        phone.set(this, wantOn)
        window.decorView.postDelayed({
            if (phone.isOn(this) != wantOn) phone.openSettings(this)
            pushWebState()
        }, 600)
    }

    /**
     * A tap on the Hi-Res switch asks for [wantOn]. On codec-picker models the switch moves at
     * once. On the other models the buds' report moves it. Every dialog, the codec guard and the
     * codec refresh are as before.
     */
    private fun requestHires(wantOn: Boolean) {
        if (!::manager.isInitialized) return
        
        if (codecPicker()) {
            val codec = manager.codec ?: return
            confirmReconnect(R.string.codec_msg_reconnect) {
                
                manager.setCodec(codec, wantOn)
            }
            return
        }
        val apply = fun() {
            // Buds that offer a codec list refuse this switch unless the phone plays LDAC or LHDC (status 2, reports #33 #42 #44).
            // A model with no high-quality codec in `codecs` gets no guard: the known issue explains why.
            val played = manager.codec
            val best = hiresBestCodec()
            if (wantOn && best != null && manager.codecs.isNotEmpty() && played != null && played != 3 && played != 7 && played != 8) {
                Toast.makeText(this, getString(R.string.hires_needs_codec, codecName(played), best), Toast.LENGTH_LONG).show()
                return
            }
            val dropSpatial = wantOn && spatialOn() && !spatialSwitchOnly()
            confirmReconnect(
                if (dropSpatial) R.string.codec_msg_hires_drops_spatial else R.string.codec_msg_reconnect
            ) {
                if (dropSpatial && spatialByType()) {
                    manager.setSpatialType(0)
                    pushWebState()
                    window.decorView.postDelayed({ manager.setFeature(Feature.HIRES_CODEC, true) }, 300)
                } else if (dropSpatial && MainActivity.phoneSpatial(this)) {
                    // Phone-made 3D audio: the phone's spatializer goes off, then Hi-Res goes on.
                    requestPhoneSpatial(false)
                    manager.setFeature(Feature.HIRES_CODEC, true)
                } else {
                    // The manager adds the 3D audio write when it drops it.
                    manager.setFeature(Feature.HIRES_CODEC, wantOn)
                }
            }
        }
        // The phone can switch codec after the connect: read it again before the guard looks at it.
        if (wantOn && manager.codecs.isNotEmpty()) {
            manager.refreshCodec()
            window.decorView.postDelayed(apply, 400)
        } else apply()
    }

    private fun soundcore() = com.spizganed.quickbuds.protocol.Soundcore.active(this)

    private fun featureOn(id: Int) = manager.featureStates[id] == 1

    private fun spatialByType() = MainActivity.spatialByType(this)
    private fun spatialSwitchOnly() = MainActivity.spatialSwitchOnly(this)
    private fun spatialHeadTracking() = MainActivity.spatialHeadTracking(this)

    private fun spatialOn() = when {
        spatialByType() -> (manager.spatialType ?: 0) != 0
        MainActivity.phoneSpatial(this) -> com.spizganed.quickbuds.bluetooth.PhoneSpatial.isOn(this)
        else -> featureOn(Feature.SPATIAL_SOUND)
    }

    /** Spatial and Hi-Res never coexist: turning spatial on with Hi-Res on asks first, then drops Hi-Res. */
    private fun setSpatial(type: Int) {
        val dropHires = type != 0 && featureOn(Feature.HIRES_CODEC) && !spatialSwitchOnly()
        val write = {
            if (spatialByType()) {
                manager.setSpatialType(type)
                pushWebState()
                // Spatial first, then the codec, as HeyMelody sends them.
                if (dropHires) window.decorView.postDelayed({ manager.setFeature(Feature.HIRES_CODEC, false) }, 300)
            } else manager.setFeature(Feature.SPATIAL_SOUND, type != 0)
        }
        if (!dropHires) return write()
        confirmReconnect(R.string.codec_msg_spatial_drops_hires, write)
    }

    private fun codecPicker() = MainActivity.codecPicker(this)

    private fun codecName(codec: Int) =
        listOf("SBC", "AAC", "LDAC", "aptX", "aptX HD", "aptX Adaptive", "LHDC", "LHDC").getOrNull(codec - 1) ?: "#$codec"

    /** The best codec of the model or of the buds' offered list; null when neither names one. */
    private fun hiresBestCodec() = ModelCatalog.hiresBestCodec(this, manager.codecs)

    private fun codecSheet() {
        val current = manager.codec
        // HeyMelody's order: LHDC V5, LHDC, LDAC, aptX Adaptive, aptX HD, aptX, AAC, SBC.
        val codecs = listOf(8, 7, 3, 6, 5, 4, 2, 1).filter { it in manager.codecs }
        BottomSheetDialog(this)
            .title(getString(R.string.row_hires_title))
            .message(getString(R.string.hires_sheet_body))
            .items(codecs.map { codec ->
                BottomSheetDialog.Item(codecName(codec), codec == current) {
                    if (codec != current) confirmReconnect(R.string.codec_msg_reconnect) {
                        manager.setCodec(codec, featureOn(Feature.HIRES_CODEC))
                    }
                }
            })
            .show()
    }

    private fun spatialLabel(type: Int) = getString(when (type) {
        1 -> R.string.spatial_fixed
        2 -> R.string.spatial_head_tracking
        else -> R.string.anc_seg_off
    })

    private fun spatialSheet() {
        val current = manager.spatialType ?: 0
        BottomSheetDialog(this)
            .title(getString(R.string.row_spatial_title))
            .message(getString(R.string.spatial_sheet_body))
            .items(listOf(0, 1, 2).map { type ->
                BottomSheetDialog.Item(spatialLabel(type), type == current) { setSpatial(type) }
            })
            .show()
    }
    /** HeyMelody-style warning before any write that makes the buds reconnect. Dismiss = decline. */
    private fun confirmReconnect(messageRes: Int, onAccept: () -> Unit) {
        val sheet = BottomSheetDialog(this)
        sheet.title(getString(R.string.codec_dialog_title))
            .message(getString(messageRes))
            .confirm(getString(R.string.codec_dialog_accept)) { sheet.close(); onAccept() }
            .cancel(getString(R.string.codec_dialog_deny)) { sheet.close() }
            .show()
    }
    override fun onEqState() = pushWebState()
    override fun onFeatureStates(states: Map<Int, Int>) = pushWebState()
    override fun onSettingBusy(key: Int, on: Boolean) = pushWebState()
    override fun onCapabilities() = pushWebState()
    override fun onSmartLevel() = pushWebState()
    private fun checkPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        if (needed.isEmpty()) {
            // Nothing to ask for — normal launch path.
            startAndBindServiceIfPermitted()
        } else {
            requestPermissions(needed.toTypedArray(), REQUEST_PERMISSIONS)
        }
    }

    /**
     * Permission dialog result.
     *
     * Starts the service as soon as the Bluetooth permissions are available, so
     * the app becomes usable immediately after the user accepts, rather than
     * needing a restart. If they were denied, the service stays down and the
     * feature rows will simply report no connection — the app no longer dies.
     */
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == BudLabDevicesPanel.LOCATION_REQUEST) {
            if (::devicesPanel.isInitialized && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) devicesPanel.scan()
            return
        }
        if (requestCode == 1007) { if (WidgetStateStore.read(this).connected) BudLabEvents.record(this, BudsDevice.savedAddress(this)); pushWebState(); return }
        if (requestCode != REQUEST_PERMISSIONS) return

        if (hasBluetoothPermissions()) {
            startAndBindServiceIfPermitted()
            if (::devicesPanel.isInitialized) devicesPanel.refresh()
            pushWebState()
        } else {
            // Denied. Say so once, in plain language, and point at the fix rather
            // than leaving a screen where every control silently does nothing.
            ConfirmDialog.show(
                this, getString(R.string.perm_title), getString(R.string.perm_body),
                getString(R.string.perm_action), cancelRes = R.string.dialog_close
            ) {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.parse("package:$packageName"))
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectDirectly() {
        if (!isBound) {
            toast("Service not bound yet.")
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            toast("Bluetooth is off.")
            return
        }
        val device = BudsDevice.find(this)
        if (device == null) {
            toast(getString(R.string.no_buds_paired))
            return
        }
        // App open: an automatic connect, only with the live audio link.
        if (getSharedPreferences(ThemeRes.PREFS_NAME, MODE_PRIVATE).getBoolean("budAutoReconnect", true)) manager.autoConnect(device, withAudio = true)
    }

    /**
     * Toast helper, kept for genuinely exceptional events only.
     *
     * The connect/disconnect toasts are GONE at his request — routine events should
     * not interrupt. This remains so a future fatal case has somewhere to go that is
     * not a view on a packet path; the 800ms debounce is the guard that stopped an
     * earlier version producing a toast storm when it was wired to a per-packet callback.
     */
    private var lastToastAt = 0L

    private fun toast(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastToastAt < 800) return
        lastToastAt = now
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // ==================== BudsConnectionManager.Listener ====================

    override fun onConnected(connected: Boolean) {
        // The connection state is rendered from WidgetStateStore in renderWear
        // (header pill + setConnectedUi), so there is one source for it.
    }

    override fun onBattery(
        left: Int?, case: Int?, right: Int?,
        chargingLeft: Boolean, chargingCase: Boolean, chargingRight: Boolean
    ) {
        // The store is the single source of truth for the panel; letting battery
        // callbacks paint the bars directly would race with it on every packet.
        // Nothing to do here beyond letting the store listener above handle it.
    }

    override fun onWearState(left: Int, right: Int, caseSt: Int) {}

    override fun onGameModeState(on: Boolean) {
        // Routed through the store, not painted here, for the same reason ANC is.
    }

    override fun onAncModeState(mode: String) {
        // Routed through the store, not painted here, for the same reason game mode is.
    }

    companion object {
        /** Noise-control segments, left to right: the tap name onAncCircleTapped() takes, label, icon. */
        val ANC_SEGMENTS = listOf(
            Triple("Off", R.string.anc_seg_off, R.drawable.ic_noise_off),
            Triple("ANC", R.string.anc_seg_anc, R.drawable.ic_mode_anc_medium),
            Triple("Adaptive", R.string.anc_seg_adapt, R.drawable.ic_adaptive),
            Triple("Transparency", R.string.anc_seg_trans, R.drawable.ic_transparency)
        )

        private const val KEY_ANC_LEVEL = "homeAncLevel"
        /** The level chooser moves as fast as the ANC selector's own motion (AncSegmentedView): 200 ms in, 150 ms out. */
        private const val LEVELS_OPEN_MS = 200L
        private const val LEVELS_CLOSE_MS = 150L
        /** Home screen sound-settings rows: order and hidden set, by row key (Settings › Home layout). */
        const val KEY_ROW_ORDER = "homeRowOrder"
        const val KEY_ROW_HIDDEN = "homeRowHidden"

        /**
         * Whether the connected buds have a row's feature at all ([RowRules]): a `0x0403`
         * switch must be in their `0x810D` reply, a command in their `0x8100` bitmap. Nothing read
         * yet = no conditional row. Every screen, widget and tile asks the same rules. [ModelTest] lists the same rows.
         */
        fun rowSupported(c: Context, key: String): Boolean = key in rowsOf(c)

        /** The rows the buds' own answers support: [Rows.of]. */
        fun rowsOf(c: Context): Set<String> = Rows.of(c)

        /** These buds' 3D effect comes from this phone's spatializer, not from the buds (OPPO-PROTOCOL.md section 18). */
        fun phoneSpatial(c: Context) =
            RowRules.phoneSpatial(ModelCatalog.current(c)?.json, Capabilities.commands(c)) &&
                com.spizganed.quickbuds.bluetooth.PhoneSpatial.supported(c)

        /**
         * Spatial audio as HeyMelody picks it (OPPO-PROTOCOL.md §18): buds whose bitmap has `0x012A` (or a
         * model with head tracking) take a type through `0x0422`, the rest feature `0x1B`.
         */
        fun spatialByType(c: Context) =
            RowRules.spatialByType(ModelCatalog.current(c)?.json, Capabilities.commands(c))

        /**
         * Our own key `spatialToggle` (realme Link data, OPPO-PROTOCOL.md §18): spatial is feature `1B` alone and
         * Hi-Res `18` alone, never written together, whatever the bitmap says.
         */
        fun spatialSwitchOnly(c: Context) = ModelCatalog.profile(c).spatialToggle

        /** `spatialModes` holds `2`: Off / Fixed / Head tracking instead of a plain switch. */
        fun spatialHeadTracking(c: Context) =
            RowRules.spatialHeadTracking(ModelCatalog.current(c)?.json)

        /**
         * `[VENDOR]` HeyMelody's "High-quality audio" screen on `hiRes` models (OPPO-PROTOCOL.md §18): the row
         * picks the codec, and the switch (Hi-Res) is live only with LDAC or LHDC V5, as there.
         */
        fun codecPicker(c: Context) =
            RowRules.codecPicker(ModelCatalog.current(c)?.json, Capabilities.commands(c))

        /** Saved row order, completed with any key it does not name, in [defaults] order. */
        fun rowOrder(prefs: android.content.SharedPreferences, defaults: List<String>): List<String> {
            val saved = prefs.getString(KEY_ROW_ORDER, null)?.split(',').orEmpty().filter { it in defaults }
            return (saved + defaults.filter { it !in saved }).distinct()
        }
    }
}


