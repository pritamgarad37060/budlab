package com.spizganed.quickbuds.ui

import android.app.Activity
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.spizganed.quickbuds.R
import com.spizganed.quickbuds.widget.WidgetStateStore

/** Foreground, user-dismissible connection confirmation. No overlay permission is needed. */
internal class BudLabConnectionSheet(private val activity: Activity, name: String, onClose: () -> Unit) {
    private val palette = ThemeRes.palette(activity)
    private val status = BudsStatusView(activity)
    private val detail = TextView(activity).apply {
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(palette.textSecondary)
        setPadding(ThemeRes.dp(activity, 12f), 0, ThemeRes.dp(activity, 12f), ThemeRes.dp(activity, 12f))
    }
    private val sheet = BottomSheetDialog(activity).apply {
        title(name)
        message(activity.getString(R.string.budlab_control_connected))
        content(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(status, LinearLayout.LayoutParams(-1, -2))
            addView(detail)
        })
        confirm(activity.getString(R.string.welcome_done)) { close() }
        onDismiss(onClose)
    }

    fun update(state: WidgetStateStore.State) {
        if (!state.connected) { close(); return }
        status.connected = true
        status.setState(state.leftBattery, state.caseBattery, state.rightBattery, state.leftStatus, state.rightStatus)
        detail.setText(if (listOf(state.leftBattery, state.caseBattery, state.rightBattery).any { it < 0 })
            R.string.budlab_battery_missing else R.string.budlab_battery_live)
    }

    fun show(state: WidgetStateStore.State) {
        if (!state.connected) return
        update(state)
        sheet.show()
        Haptics.commit(status)
    }
    fun close() = sheet.close()

    companion object { const val KEY_ENABLED = "budlabConnectionPopup" }
}
