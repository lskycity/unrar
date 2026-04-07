package com.lskycity.unrar

import android.view.WindowManager
import androidx.activity.ComponentActivity

fun ComponentActivity.applyKeepScreenOnPreference() {
    if (AppSettings.isKeepScreenOnEnabled(this)) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
