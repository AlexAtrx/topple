package com.toppleroom.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.util.Log

/**
 * Lets a developer drive the app from a terminal, so builds and runs can be scripted and checked
 * without a headset:
 *
 *     adb shell am broadcast -a com.toppleroom.app.DEBUG --es cmd go
 *
 * The receiver is only registered in debuggable builds.
 */
object DebugCommands {
    const val ACTION = "com.toppleroom.app.DEBUG"
    private const val TAG = "Topple.Debug"

    /**
     * Registers [onCommand] for debug broadcasts and returns a function that unregisters it.
     * In release builds this does nothing.
     */
    fun register(context: Context, onCommand: (command: String, argument: String?) -> Unit): () -> Unit {
        val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return {}
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val command = intent.getStringExtra("cmd") ?: return
                    val argument = intent.getStringExtra("arg")
                    Log.i(TAG, "command=$command argument=$argument")
                    onCommand(command, argument)
                }
            }
        val appContext = context.applicationContext
        // Exported so that the adb shell user can reach it; acceptable because it is debug-only.
        appContext.registerReceiver(receiver, IntentFilter(ACTION), Context.RECEIVER_EXPORTED)
        return { runCatching { appContext.unregisterReceiver(receiver) } }
    }
}
