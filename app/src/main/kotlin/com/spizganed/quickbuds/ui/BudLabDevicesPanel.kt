package com.spizganed.quickbuds.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.spizganed.quickbuds.R
import com.spizganed.quickbuds.bluetooth.BudsDevice
import com.spizganed.quickbuds.widget.WidgetStateStore

/** Actual Android Classic discovery and bonding. Unsupported accessories use system audio settings. */
@SuppressLint("MissingPermission")
internal class BudLabDevicesPanel(
    private val activity: Activity,
    private val requestNearby: () -> Unit,
    private val select: (BluetoothDevice) -> Unit
) {
    val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    var onChange: (() -> Unit)? = null
    private val found = LinkedHashMap<String, BluetoothDevice>()
    private var scanning = false
    private var registered = false
    private var finishedScan = false
    private var failure = false
    private val adapter get() = activity.getSystemService(BluetoothManager::class.java)?.adapter
    private fun allowed() = Build.VERSION.SDK_INT < 31 ||
        activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
        activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    private fun systemSettings() { activity.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!allowed()) return
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    if (!scanning) return
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                    if (device.bondState != BluetoothDevice.BOND_BONDED) { found[device.address] = device; refresh() }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> { if (scanning) { scanning = false; finishedScan = true; refresh() } }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (device != null && device.bondState == BluetoothDevice.BOND_BONDED) found.remove(device.address)
                    refresh()
                }
            }
        }
    }
    private fun register() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else activity.registerReceiver(receiver, filter)
        registered = true
    }
    fun scan() {
        if (!allowed()) { requestNearby(); return }
        if (adapter?.isEnabled != true) { systemSettings(); return }
        if (Build.VERSION.SDK_INT <= 30 && activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), LOCATION_REQUEST)
            return
        }
        if (scanning) { stop(); refresh(); return }
        register()
        found.clear(); failure = false; finishedScan = false
        scanning = runCatching { adapter?.startDiscovery() == true }.getOrDefault(false)
        if (!scanning) failure = true
        refresh()
    }
    fun stop() {
        val wasScanning = scanning
        scanning = false
        if (wasScanning && allowed()) runCatching { adapter?.cancelDiscovery() }
        if (registered) { runCatching { activity.unregisterReceiver(receiver) }; registered = false }
    }
    fun release() = stop()
    fun choose(address: String, nearby: Boolean) {
        if (!allowed()) { requestNearby(); return }
        val device = if (nearby) found[address] else adapter?.bondedDevices?.firstOrNull { it.address == address }
        if (device == null) return
        if (nearby) pair(device)
        else if (BudsDevice.isBuds(activity, device)) select(device) else systemSettings()
    }

    fun snapshot(): org.json.JSONObject {
        val permitted = allowed()
        val enabled = permitted && runCatching { adapter?.isEnabled == true }.getOrDefault(false)
        val saved = org.json.JSONArray()
        val nearby = org.json.JSONArray()
        if (enabled) runCatching {
            fun item(d: BluetoothDevice): org.json.JSONObject = org.json.JSONObject()
                .put("id", d.address).put("name", d.name ?: "Bluetooth device")
                .put("supported", BudsDevice.isBuds(activity, d))
                .put("connected", WidgetStateStore.read(activity).connected && BudsDevice.savedAddress(activity) == d.address)
            adapter?.bondedDevices.orEmpty().sortedBy { it.name ?: it.address }.forEach { saved.put(item(it)) }
            found.values.filter { it.bondState != BluetoothDevice.BOND_BONDED }.forEach { nearby.put(item(it)) }
        }
        return org.json.JSONObject().put("perm", permitted).put("bt", enabled)
            .put("saved", saved).put("nearby", nearby)
            .put("scan", when { scanning -> "scanning"; failure -> "failed"; finishedScan -> "finished"; else -> "idle" })
    }

    private fun pair(device: BluetoothDevice) {
        if (!allowed()) { requestNearby(); return }
        if (scanning) { scanning = false; runCatching { adapter?.cancelDiscovery() } }
        register()
        val started = runCatching { device.createBond() }.getOrDefault(false)
        if (started) Toast.makeText(activity, R.string.budlab_pairing, Toast.LENGTH_SHORT).show()
        else systemSettings()
        refresh()
    }
    private fun deviceRow(device: BluetoothDevice, bonded: Boolean): LinearLayout {
        val supported = BudsDevice.isBuds(activity, device)
        val selected = bonded && device.address == BudsDevice.savedAddress(activity) && WidgetStateStore.read(activity).connected
        val title = device.name ?: activity.getString(R.string.default_device_name)
        val subtitle = if (selected) activity.getString(R.string.budlab_control_connected) else activity.getString(
            if (bonded && !supported) R.string.budlab_generic_device else if (supported) R.string.budlab_supported_device else R.string.budlab_nearby)
        return LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ThemeRes.dp(activity, 68f)
            setPadding(ThemeRes.dp(activity, 14f), ThemeRes.dp(activity, 8f), ThemeRes.dp(activity, 14f), ThemeRes.dp(activity, 8f))
            addView(android.widget.ImageView(activity).apply {
                setImageDrawable(ThemeRes.tint(activity, R.drawable.ic_earbud, ThemeRes.palette(activity).accent))
            }, LinearLayout.LayoutParams(ThemeRes.dp(activity, 28f), ThemeRes.dp(activity, 28f)))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ThemeRes.dp(activity, 12f), 0, 0, 0)
                addView(TextView(activity).apply { text = title; textSize = 17f; setTextColor(ThemeRes.palette(activity).text); typeface = ThemeRes.medium(activity) })
                addView(TextView(activity).apply { text = subtitle; textSize = 13f; setTextColor(ThemeRes.palette(activity).textSecondary) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(SettingRowFactory.buildChevron(activity))
            isClickable = true; isFocusable = true
            setOnClickListener {
                if (!bonded) pair(device)
                else if (supported) select(device) else systemSettings()
            }
        }
    }
    fun refresh() {
        onChange?.invoke()
        view.removeAllViews()
        if (!allowed()) {
            view.addView(BudLabTabSettings.note(activity, R.string.budlab_bluetooth_permission))
            view.addView(BudLabTabSettings.action(activity, R.string.budlab_allow, requestNearby))
            return
        }
        if (adapter?.isEnabled != true) {
            view.addView(BudLabTabSettings.note(activity, R.string.budlab_bluetooth_off))
            view.addView(BudLabTabSettings.action(activity, R.string.budlab_system_bluetooth, ::systemSettings))
            return
        }
        val bonded = runCatching { adapter?.bondedDevices.orEmpty().sortedBy { it.name ?: it.address } }.getOrDefault(emptyList())
        view.addView(SettingRowFactory.sectionLabel(activity, R.string.budlab_saved))
        val savedCard = SettingRowFactory.card(activity)
        if (bonded.isEmpty()) savedCard.addView(BudLabTabSettings.note(activity, R.string.budlab_no_paired))
        else bonded.forEach { SettingRowFactory.addRow(savedCard, deviceRow(it, true)) }
        view.addView(savedCard)
        view.addView(SettingRowFactory.sectionLabel(activity, R.string.budlab_nearby))
        val nearCard = SettingRowFactory.card(activity)
        if (found.isEmpty()) nearCard.addView(BudLabTabSettings.note(activity, when {
            scanning -> R.string.budlab_scanning
            failure -> R.string.budlab_scan_failed
            finishedScan -> R.string.budlab_scan_empty
            else -> R.string.budlab_scan_ready
        }))
        else found.values.filter { it.bondState != BluetoothDevice.BOND_BONDED }.forEach { SettingRowFactory.addRow(nearCard, deviceRow(it, false)) }
        view.addView(nearCard)
        view.addView(BudLabTabSettings.action(activity, if (scanning) R.string.budlab_scan_cancel else R.string.budlab_scan, ::scan).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeRes.dp(activity, 12f) }
        })
        view.addView(BudLabTabSettings.action(activity, R.string.budlab_system_bluetooth, ::systemSettings).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeRes.dp(activity, 8f) }
        })
    }
    companion object { const val LOCATION_REQUEST = 729 }
}
