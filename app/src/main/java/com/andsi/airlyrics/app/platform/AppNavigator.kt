package com.andsi.airlyrics.app.platform

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

internal object AppNavigator {
    fun openUrl(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}
