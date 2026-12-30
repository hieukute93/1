package com.ez.zalopet.xposed

import android.content.Context
import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Logcat logger (tag ZaloPet) plus a small in-memory queue that is forwarded to
 * the module app through PetConfigProvider("log") once an Activity context is
 * available. MainActivity shows those lines under "Nhật ký từ Zalo" so problems
 * inside the Zalo process can be diagnosed without adb.
 */
object PetLog {
    const val TAG = "ZaloPet"

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val pending = ArrayDeque<String>()

    @Volatile
    private var bound = false

    @Volatile
    private var appContext: Context? = null

    fun bind(ctx: Context) {
        if (bound) return
        val app = ctx.applicationContext ?: ctx
        val queued: List<String>
        synchronized(pending) {
            if (bound) return
            bound = true
            appContext = app
            queued = pending.toList()
            pending.clear()
        }
        for (line in queued) PetClient.logAsync(app, line)
    }

    fun i(msg: String) {
        try {
            Log.i(TAG, msg)
        } catch (_: Throwable) {
        }
        record("I", msg, null)
    }

    fun w(msg: String, t: Throwable? = null) {
        try {
            if (t != null) Log.w(TAG, msg, t) else Log.w(TAG, msg)
        } catch (_: Throwable) {
        }
        record("W", msg, t)
    }

    private fun record(level: String, msg: String, t: Throwable?) {
        val line = buildString {
            append(timeFormat.format(Date()))
            append(' ')
            append(level)
            append('/')
            append(msg)
            if (t != null) {
                append(" (")
                append(t.javaClass.simpleName)
                append(": ")
                append(t.message ?: "")
                append(')')
            }
        }
        val ctx = appContext
        if (bound && ctx != null) {
            PetClient.logAsync(ctx, line)
        } else {
            synchronized(pending) {
                pending.addLast(line)
                while (pending.size > 60) pending.removeFirst()
            }
        }
    }
}

/** dp helper usable from either process without extra dependencies. */
internal fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()
