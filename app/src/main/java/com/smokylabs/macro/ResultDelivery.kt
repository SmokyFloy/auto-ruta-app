package com.smokylabs.macro

import android.content.Context
import android.content.Intent

internal fun Context.sendVerifiedResult(intent: Intent) {
    require(intent.`package` == "com.smokylabs.superruta")
    if (android.os.Build.VERSION.SDK_INT >= 34) {
        val options = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
        sendBroadcast(intent, null, options.toBundle())
    } else sendBroadcast(intent)
}
