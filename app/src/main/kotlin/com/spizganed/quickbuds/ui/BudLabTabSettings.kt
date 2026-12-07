package com.spizganed.quickbuds.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.spizganed.quickbuds.R
import com.spizganed.quickbuds.bluetooth.BudsService

/** Shared compact, capability-independent app preferences. All switches are real existing preferences. */
internal object BudLabTabSettings {
    fun note(a: Activity, label: Int) = TextView(a).apply {
        setText(label)
        textSize = 15f
        setTextColor(ThemeRes.palette(a).textSecondary)
        setPadding(ThemeRes.dp(a, 16f), ThemeRes.dp(a, 16f), ThemeRes.dp(a, 16f), ThemeRes.dp(a, 16f))
    }
    fun action(a: Activity, label: Int, run: () -> Unit) = TextView(a).apply {
        setText(label)
        textSize = 16f
        gravity = Gravity.CENTER
        typeface = ThemeRes.medium(a)
        minimumHeight = ThemeRes.dp(a, 52f)
        setTextColor(ThemeRes.palette(a).accent)
        background = ThemeRes.ripple(a, ThemeRes.card(a, 26f))
        isClickable = true; isFocusable = true
        setOnClickListener { Haptics.commit(this); run() }
    }
    fun build(a: Activity): LinearLayout {
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun section(label: Int, vararg rows: android.view.View) {
            root.addView(SettingRowFactory.sectionLabel(a, label))
            val card = SettingRowFactory.card(a)
            rows.forEach { SettingRowFactory.addRow(card, it) }
            root.addView(card)
        }
        fun link(icon: Int, title: Int, sub: Int, activity: Class<*>) =
            SettingRowFactory.build(a, icon, title, sub, SettingRowFactory.buildChevron(a)) { a.startActivity(Intent(a, activity)) }
        section(R.string.settings_appearance,
            link(R.drawable.ic_palette, R.string.theme_title, 0, ThemeActivity::class.java),
            link(R.drawable.ic_language, R.string.settings_language_title, 0, LanguageActivity::class.java),
            SettingRowFactory.prefSwitch(a, R.drawable.ic_haptics, R.string.settings_haptics_title, R.string.settings_haptics_sub, SettingsActivity.KEY_HAPTICS, true))
        section(R.string.settings_behavior,
            SettingRowFactory.prefSwitch(a, R.drawable.ic_earbud, R.string.budlab_popup_title, R.string.budlab_popup_sub, BudLabConnectionSheet.KEY_ENABLED, true),
            SettingRowFactory.prefSwitch(a, R.drawable.ic_anc, R.string.settings_anc_pick_title, R.string.settings_anc_pick_sub, SettingsActivity.KEY_ANC_PICK_FIRST, false),
            SettingRowFactory.prefSwitch(a, R.drawable.ic_battery, R.string.settings_clear_battery_title, R.string.settings_clear_battery_sub, BudsService.PREF_CLEAR_BATTERY, false))
        section(R.string.settings_notif_widgets,
            link(R.drawable.ic_notifications, R.string.setup_perm_notif, R.string.settings_notif_sub, NotificationSettingsActivity::class.java),
            link(R.drawable.ic_widgets, R.string.setup_widgets_title, R.string.settings_widgets_sub, WidgetPageActivity::class.java))
        section(R.string.settings_help,
            SettingRowFactory.build(a, R.drawable.ic_info, R.string.budlab_permissions, R.string.budlab_permissions_sub, SettingRowFactory.buildChevron(a)) {
                a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.packageName)))
            },
            SettingRowFactory.build(a, R.drawable.ic_check, R.string.budlab_setup_help, R.string.settings_setup_sub, SettingRowFactory.buildChevron(a)) {
                a.startActivity(Intent(a, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_AGAIN, true))
            },
            link(R.drawable.ic_warning, R.string.settings_issues_title, R.string.settings_issues_sub, KnownIssuesActivity::class.java),
            link(R.drawable.ic_info, R.string.settings_about_title, R.string.settings_about_sub, AboutActivity::class.java))
        return root
    }
}
