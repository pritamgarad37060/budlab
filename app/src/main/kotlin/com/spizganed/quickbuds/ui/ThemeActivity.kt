package com.spizganed.quickbuds.ui

import android.app.Activity
import android.os.Bundle
import android.widget.*
import com.spizganed.quickbuds.R

/** One appearance setting, shared with the main interface. */
class ThemeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeRes.select(this)
        super.onCreate(savedInstanceState)
        val root = SettingRowFactory.screen(this)
        root.addView(SettingRowFactory.title(this, R.string.theme_title))
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        listOf("System", "Light", "Dark").forEach { mode ->
            group.addView(RadioButton(this).apply {
                id = android.view.View.generateViewId()
                text = mode
                setTextColor(ThemeRes.palette(this@ThemeActivity).text)
                minHeight = ThemeRes.dp(this@ThemeActivity, 54f)
                isChecked = ThemeRes.appearance(this@ThemeActivity) == mode
                setOnClickListener {
                    ThemeRes.setAppearance(this@ThemeActivity, mode)
                    recreate()
                }
            })
        }
        root.addView(group)
        setContentView(ScrollView(this).apply { addView(root) })
    }
}
