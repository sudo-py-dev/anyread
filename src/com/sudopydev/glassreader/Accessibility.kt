package com.sudopydev.glassreader

import android.view.View
import android.view.accessibility.AccessibilityNodeInfo

/** What a custom-drawn control IS, so TalkBack announces it like the
 *  platform widget it stands in for. */
enum class A11yRole(val widget: String, val checkable: Boolean) {
    BUTTON("android.widget.Button", false),
    CHECKBOX("android.widget.CheckBox", true),
    RADIO("android.widget.RadioButton", true),
    SWITCH("android.widget.Switch", true)
}

/** Role plus live checked state (read whenever the node is queried). */
fun View.a11yRole(role: A11yRole, checked: () -> Boolean = { false }) {
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(
            host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = role.widget
            if (role.checkable) {
                info.isCheckable = true
                @Suppress("DEPRECATION")
                info.isChecked = checked()
            }
        }
    }
}

/** Titles and section labels: lets screen readers jump by heading. */
fun View.a11yHeading() {
    if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
}
