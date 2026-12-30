package com.ez.zalopet.xposed

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Owns one [PetHost] per Zalo activity. Hooks call into this on the main thread.
 */
object PetController {
    private val main = Handler(Looper.getMainLooper())
    private val hosts = WeakHashMap<Activity, PetHost>()
    private var currentActivity: WeakReference<Activity>? = null

    /** Set when the user taps "Ẩn pet (phiên này)" inside Zalo. */
    @Volatile
    private var hiddenForSession = false

    /** Activities that should never show the pet (camera, calls, splash, ...). */
    private val EXCLUDED_ACTIVITY_WORDS = listOf(
        // NOTE: do not exclude "Launcher": Zalo's main screen is
        // com.zing.zalo.ui.ZaloLauncherActivity (single-activity container with fragments).
        "Splash", "Camera", "Scan", "Capture", "Crop", "Call", "Voip", "Permission", "Login"
    )

    fun shouldAttach(act: Activity): Boolean {
        if (hiddenForSession) return false
        if (act.isFinishing || act.isDestroyed) return false
        val name = act.javaClass.name
        if (!name.startsWith("com.zing.zalo.")) return false
        if (EXCLUDED_ACTIVITY_WORDS.any { name.contains(it, ignoreCase = true) }) return false
        return act.window != null
    }

    fun onActivityResumed(act: Activity) {
        if (!shouldAttach(act)) return
        currentActivity = WeakReference(act)
        // Fast path: reuse the last snapshot so the pet appears immediately.
        val known = PetClient.cached()
        if (known != null && known.enabled) attach(act, known)
        // Slow path: refresh from the module app (picks up setting changes made there).
        PetClient.refreshAsync(act) { st ->
            val cur = currentActivity?.get()
            if (cur === act && !act.isFinishing && !act.isDestroyed) {
                if (!st.enabled) detach(act) else attach(act, st)
            }
        }
    }

    private fun attach(act: Activity, state: PetState) {
        if (!shouldAttach(act)) return
        val existing = hosts[act]
        if (existing != null) {
            existing.applyState(state)
            return
        }
        try {
            val decor = act.window?.decorView as? ViewGroup ?: return
            val host = PetHost(act, state)
            val base = act.dp(state.sizeDp)
            val lp = FrameLayout.LayoutParams(base, base, Gravity.BOTTOM or Gravity.END)
            val m = act.dp(8)
            lp.bottomMargin = m
            lp.rightMargin = m
            decor.addView(host, lp)
            hosts[act] = host
            PetLog.i("pet attached to ${act.javaClass.name}")
        } catch (t: Throwable) {
            PetLog.w("attach failed", t)
        }
    }

    fun detach(act: Activity) {
        val host = hosts.remove(act) ?: return
        try {
            host.dispose()
        } catch (t: Throwable) {
            PetLog.w("detach", t)
        }
    }

    /** Hide until the Zalo process restarts (handler for the in-Zalo menu item). */
    fun hideForSession(act: Activity) {
        hiddenForSession = true
        detach(act)
    }

    fun onActivityPaused(act: Activity) {
        detach(act)
    }

    fun onActivityDestroyed(act: Activity) {
        detach(act)
        if (currentActivity?.get() === act) currentActivity = null
    }

    /** Runs a block on the main looper; exposed for PetHost. */
    internal fun postMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }
}
