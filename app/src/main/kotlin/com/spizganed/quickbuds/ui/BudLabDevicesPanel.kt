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
    var onChange: (() -> Unit)? = null
    private val found = LinkedHashMap<String, BluetoothDevice>()
    private var scanning = false
    private var registered = false
    private var finishedScan = false
    private var failure = false
    private var pairing: String? = null
    private var pairingName = ""
    private var pairState = "idle"
    private val signals = HashMap<String, Int>()
    private val bleCallback = object : android.bluetooth.le.ScanCallback() {
        override fun onScanResult(callbackType: Int, result: android.bluetooth.le.ScanResult) {
            activity.runOnUiThread {
                if (!scanning || !allowed()) return@runOnUiThread
                val d = result.device
                signals[d.address] = result.rssi
                if (d.bondState != BluetoothDevice.BOND_BONDED && !d.name.isNullOrBlank()) found[d.address] = d
                refresh()
            }
        }
    }
    private fun stopBle() { runCatching { adapter?.bluetoothLeScanner?.stopScan(bleCallback) } }
    private val timer = android.os.Handler(android.os.Looper.getMainLooper())
    private val timeout = Runnable { if (scanning) { stop(); finishedScan = true; refresh() } }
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
                    signals[device.address] = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                    if (device.bondState != BluetoothDevice.BOND_BONDED) found[device.address] = device
                    refresh()
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> { if (scanning) { scanning = false; stopBle(); timer.removeCallbacks(timeout); finishedScan = true; refresh() } }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (device != null && device.address == pairing) {
                        when (device.bondState) {
                            BluetoothDevice.BOND_BONDED -> {
                                found.remove(device.address); pairing = null; pairState = "paired"
                                if (BudsDevice.isBuds(activity, device)) select(device)
                            }
                            BluetoothDevice.BOND_NONE -> { pairing = null; pairState = "failed" }
                        }
                    }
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
        found.clear(); signals.clear(); failure = false; finishedScan = false; pairState = "idle"
        scanning = runCatching { adapter?.startDiscovery() == true }.getOrDefault(false)
        if (scanning) {
            runCatching { adapter?.bluetoothLeScanner?.startScan(bleCallback) }
            timer.postDelayed(timeout, 20000)
        } else failure = true
        refresh()
    }
    fun stop() {
        timer.removeCallbacks(timeout); stopBle()
        val wasScanning = scanning
        scanning = false
        if (wasScanning && allowed()) runCatching { adapter?.cancelDiscovery() }
        if (registered && pairing == null) { runCatching { activity.unregisterReceiver(receiver) }; registered = false }
    }
    fun release() { pairing = null; stop() }
    fun choose(address: String, nearby: Boolean) {
        if (!allowed()) { requestNearby(); return }
        val device = if (nearby) found[address] else adapter?.bondedDevices?.firstOrNull { it.address == address }
        if (device == null) return
        if (nearby && pairing == null) pair(device)
        else if (BudsDevice.isBuds(activity, device)) select(device) else systemSettings()
    }

    fun snapshot(): org.json.JSONObject {
        val permitted = allowed()
        val enabled = permitted && runCatching { adapter?.isEnabled == true }.getOrDefault(false)
        val saved = org.json.JSONArray()
        val nearby = org.json.JSONArray()
        if (enabled) runCatching {
            fun item(d: BluetoothDevice): org.json.JSONObject = org.json.JSONObject()
                .put("id", d.address).put("name", activity.getSharedPreferences(ThemeRes.PREFS_NAME, Context.MODE_PRIVATE).getString("budAlias:"+d.address, null) ?: d.name ?: "Bluetooth device")
                .put("rssi", signals[d.address] ?: -999)
                .put("supported", BudsDevice.isBuds(activity, d))
                .put("connected", WidgetStateStore.read(activity).connected && BudsDevice.savedAddress(activity) == d.address)
            adapter?.bondedDevices.orEmpty().sortedBy { it.name ?: it.address }.forEach { saved.put(item(it)) }
            found.values.filter { it.bondState != BluetoothDevice.BOND_BONDED }.forEach { nearby.put(item(it)) }
        }
        return org.json.JSONObject().put("perm", permitted).put("bt", enabled)
            .put("saved", saved).put("nearby", nearby)
            .put("pairState", pairState).put("pairName", pairingName).put("pairId", pairing ?: "")
            .put("scan", when { scanning -> "scanning"; failure -> "failed"; finishedScan -> "finished"; else -> "idle" })
    }

    private fun pair(device: BluetoothDevice) {
        if (!allowed()) { requestNearby(); return }
        if (scanning) { scanning = false; runCatching { adapter?.cancelDiscovery() } }
        register()
        stopBle(); timer.removeCallbacks(timeout)
        pairing = device.address; pairingName = device.name ?: "Bluetooth device"; pairState = "pairing"
        val started = runCatching { device.createBond() }.getOrDefault(false)
        if (started) Toast.makeText(activity, R.string.budlab_pairing, Toast.LENGTH_SHORT).show()
        else { pairing = null; pairState = "failed" }
        refresh()
    }
    fun refresh() { onChange?.invoke() }
    companion object { const val LOCATION_REQUEST = 729 }
}


