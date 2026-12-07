package com.spizganed.quickbuds.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import com.spizganed.quickbuds.R
import com.spizganed.quickbuds.bluetooth.BudsService

/**
 * Settings, a full screen reached from the header cog. Same layout pattern as Earbud settings: title, then sectioned
 * cards. The sections go from the most used to the least: appearance, behavior, notifications and widgets, help, the
 * app itself. Toggles save on change.
 */
class SettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeRes.select(this)
        super.onCreate(savedInstanceState)

        val root = SettingRowFactory.screen(this)
        root.addView(SettingRowFactory.title(this, R.string.settings_behavior))

        fun section(labelRes: Int, vararg rows: android.view.View) {
            root.addView(SettingRowFactory.sectionLabel(this, labelRes))
            val card = SettingRowFactory.card(this)
            rows.forEach { SettingRowFactory.addRow(card, it) }
            root.addView(card)
        }

        fun link(icon: Int, title: Int, sub: Int, onClick: () -> Unit) =
            SettingRowFactory.build(this, icon, title, sub, SettingRowFactory.buildChevron(this), onClick = onClick)

        fun toggle(icon: Int, title: Int, sub: Int, key: String, default: Boolean) =
            SettingRowFactory.prefSwitch(this, icon, title, sub, key, default)

        section(R.string.settings_behavior,
            toggle(R.drawable.ic_earbud, R.string.budlab_popup_title, R.string.budlab_popup_sub, BudLabConnectionSheet.KEY_ENABLED, true),
            toggle(R.drawable.ic_anc, R.string.settings_anc_pick_title, R.string.settings_anc_pick_sub, KEY_ANC_PICK_FIRST, false),
            toggle(R.drawable.ic_battery, R.string.settings_clear_battery_title, R.string.settings_clear_battery_sub,
                BudsService.PREF_CLEAR_BATTERY, false))

        setContentView(ScrollView(this).apply {
            setBackgroundColor(ThemeRes.color(this@SettingsActivity, R.attr.appColorBg))
            addView(root)
        })
    }

    companion object {
        const val KEY_DEV_TOOLS_BUTTON = "devToolsButton" // legacy preference, no longer exposed
        const val KEY_HAPTICS = "haptics"
        /** On: the ANC segment waits for a strength pick. Off (default): it applies the last strength. */
        const val KEY_ANC_PICK_FIRST = "ancPickFirst"
    }
}

