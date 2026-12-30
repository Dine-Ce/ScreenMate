package com.screenmate.app.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.screenmate.app.mcp.ScreenMateService

class TaskActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val svcIntent = Intent(context, ScreenMateService::class.java).apply {
            action = intent.action
        }
        context.startService(svcIntent)
    }
}
