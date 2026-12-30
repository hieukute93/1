package com.ez.zalopet.xposed

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.ez.zalopet.shared.PetProtocol
import java.util.concurrent.Executors

data class PetState(
    val enabled: Boolean,
    val mascot: String,
    val sizeDp: Int,
    val affection: Int,
    val level: Int,
    val hunger: Int,
    val lastFed: Long,
    val nextFeedInMs: Long,
    val fed: Boolean,
    val moduleApk: String? = null,
    val posX: Float = 0f,
    val posY: Float = 0f
)

/**
 * Client side of [com.ez.zalopet.PetConfigProvider], used from inside the Zalo process.
 * All provider calls happen on a private background thread; results are delivered on main.
 */
object PetClient {
    private val URI: Uri = Uri.parse(PetProtocol.URI)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ZaloPet-io").apply { isDaemon = true }
    }
    private val logExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ZaloPet-log").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var cached: PetState? = null

    fun cached(): PetState? = cached

    fun defaults(): PetState = PetState(
        enabled = true,
        mascot = PetProtocol.DEFAULT_MASCOT,
        sizeDp = PetProtocol.DEFAULT_SIZE_DP,
        affection = 0,
        level = 1,
        hunger = 50,
        lastFed = 0L,
        nextFeedInMs = 0L,
        fed = false,
        moduleApk = null
    )

    fun fromBundle(b: Bundle?): PetState {
        if (b == null) return defaults()
        val affection = b.getInt(PetProtocol.KEY_AFFECTION, 0)
        return PetState(
            enabled = b.getBoolean(PetProtocol.KEY_ENABLED, true),
            mascot = b.getString(PetProtocol.KEY_MASCOT) ?: PetProtocol.DEFAULT_MASCOT,
            sizeDp = b.getInt(PetProtocol.KEY_SIZE_DP, PetProtocol.DEFAULT_SIZE_DP)
                .coerceIn(PetProtocol.MIN_SIZE_DP, PetProtocol.MAX_SIZE_DP),
            affection = affection,
            level = b.getInt(PetProtocol.KEY_LEVEL, PetProtocol.levelOf(affection)),
            hunger = b.getInt(
                PetProtocol.KEY_HUNGER,
                PetProtocol.hungerOf(b.getLong(PetProtocol.KEY_LAST_FED, 0L), System.currentTimeMillis())
            ),
            lastFed = b.getLong(PetProtocol.KEY_LAST_FED, 0L),
            nextFeedInMs = b.getLong(PetProtocol.KEY_NEXT_FEED_IN, 0L),
            fed = b.getBoolean(PetProtocol.KEY_FED, false),
            moduleApk = b.getString(PetProtocol.KEY_APK_PATH),
            posX = b.getFloat(PetProtocol.KEY_POS_X, 0f).coerceIn(0f, 1f),
            posY = b.getFloat(PetProtocol.KEY_POS_Y, 0f).coerceIn(0f, 1f)
        )
    }

    /** Fire-and-forget diagnostic line; never throws and never touches PetLog itself. */
    fun logAsync(ctx: Context, line: String) {
        val app = ctx.applicationContext ?: ctx
        try {
            logExecutor.execute {
                try {
                    app.contentResolver.call(URI, "log", line.take(240), null)
                } catch (t: Throwable) {
                    try {
                        android.util.Log.w(PetLog.TAG, "provider log failed: ${t.message}")
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun callBlocking(
        ctx: Context,
        method: String,
        arg: String? = null,
        extras: Bundle? = null
    ): Bundle? = try {
        ctx.contentResolver.call(URI, method, arg, extras)
    } catch (t: Throwable) {
        try {
            // Raw Log here: PetLog would queue another provider call and could loop.
            android.util.Log.w(
                PetLog.TAG,
                "provider call '$method' failed: ${t.javaClass.simpleName}: ${t.message}"
            )
        } catch (_: Throwable) {
        }
        null
    }

    fun refreshAsync(ctx: Context, cb: ((PetState) -> Unit)? = null) {
        val app = ctx.applicationContext ?: ctx
        PetLog.bind(app)
        executor.execute {
            val state = fromBundle(callBlocking(app, "state"))
            cached = state
            if (cb != null) main.post {
                try {
                    cb(state)
                } catch (t: Throwable) {
                    PetLog.w("refresh callback", t)
                }
            }
        }
    }

    fun mutateAsync(
        ctx: Context,
        method: String,
        arg: String? = null,
        extras: Bundle? = null,
        cb: ((PetState) -> Unit)? = null
    ) {
        val app = ctx.applicationContext ?: ctx
        PetLog.bind(app)
        executor.execute {
            val b = callBlocking(app, method, arg, extras)
            val state = if (b != null) {
                fromBundle(b).also { cached = it }
            } else {
                // Provider not reachable (e.g. module app frozen): mutate the cached copy so
                // the session still behaves coherently; nothing is persisted in this case.
                fallbackMutate(method, extras)
            }
            if (cb != null) main.post {
                try {
                    cb(state)
                } catch (t: Throwable) {
                    PetLog.w("mutate callback", t)
                }
            }
        }
    }

    private fun fallbackMutate(method: String, extras: Bundle?): PetState {
        val cur = cached ?: defaults()
        val now = System.currentTimeMillis()
        return when (method) {
            "pet" -> {
                val aff = cur.affection + PetProtocol.PET_AFFECTION
                cur.copy(affection = aff, level = PetProtocol.levelOf(aff), fed = false)
            }
            "feed" -> {
                if (PetProtocol.feedRemainingMs(cur.lastFed, now) > 0L) cur.copy(fed = false)
                else {
                    val aff = cur.affection + PetProtocol.FEED_AFFECTION
                    cur.copy(
                        affection = aff,
                        level = PetProtocol.levelOf(aff),
                        lastFed = now,
                        hunger = 100,
                        nextFeedInMs = PetProtocol.FEED_COOLDOWN_MS,
                        fed = true
                    )
                }
            }
            "set" -> {
                var s = cur
                if (extras != null) {
                    if (extras.containsKey(PetProtocol.KEY_ENABLED)) {
                        s = s.copy(enabled = extras.getBoolean(PetProtocol.KEY_ENABLED))
                    }
                    if (extras.containsKey(PetProtocol.KEY_SIZE_DP)) {
                        s = s.copy(
                            sizeDp = extras.getInt(PetProtocol.KEY_SIZE_DP)
                                .coerceIn(PetProtocol.MIN_SIZE_DP, PetProtocol.MAX_SIZE_DP)
                        )
                    }
                    extras.getString(PetProtocol.KEY_MASCOT)?.let { s = s.copy(mascot = it) }
                    if (extras.containsKey(PetProtocol.KEY_POS_X)) {
                        s = s.copy(posX = extras.getFloat(PetProtocol.KEY_POS_X, 0f).coerceIn(0f, 1f))
                    }
                    if (extras.containsKey(PetProtocol.KEY_POS_Y)) {
                        s = s.copy(posY = extras.getFloat(PetProtocol.KEY_POS_Y, 0f).coerceIn(0f, 1f))
                    }
                }
                s
            }
            else -> cur
        }
    }
}
