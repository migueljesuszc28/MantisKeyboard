package com.example.mantiskeyboard.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.app.ActivityOptionsCompat
import com.example.mantiskeyboard.R

fun Activity.registerSettingsChildTransitions() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_OPEN,
            R.anim.slide_in_right_fade,
            R.anim.slide_out_left_fade
        )
        overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_CLOSE,
            R.anim.slide_in_left_fade,
            R.anim.slide_out_right_fade
        )
    }
}

fun Activity.applyPendingCloseSlideTransition() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.slide_in_left_fade, R.anim.slide_out_right_fade)
    }
}

fun Context.settingsSlideEnterOptions(): ActivityOptionsCompat =
    ActivityOptionsCompat.makeCustomAnimation(
        this,
        R.anim.slide_in_right_fade,
        R.anim.slide_out_left_fade
    )

fun Context.settingsSlideEnterBundle(): Bundle? = settingsSlideEnterOptions().toBundle()

fun Context.startActivityWithSlide(intent: Intent) {
    startActivity(intent, settingsSlideEnterBundle())
}
