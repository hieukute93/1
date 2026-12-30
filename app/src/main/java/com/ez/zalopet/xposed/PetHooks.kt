package com.ez.zalopet.xposed

import android.app.Activity
import android.widget.EditText
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.util.WeakHashMap

/**
 * Hooks only stable framework classes (Activity / TextView), never obfuscated Zalo
 * symbols. That keeps the module independent of the Zalo version: it relies on the
 * same ART method interception approach as LSPosed modules, not on DexKit lookups.
 */
object PetHooks {
    @Volatile
    private var installed = false

    fun install(classLoader: ClassLoader) {
        if (installed) return
        installed = true
        hookActivities()
        hookTyping()
        PetLog.i("hooks installed (classLoader=${classLoader.javaClass.name})")
        try {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    android.widget.Toast.makeText(
                        android.app.AndroidAppHelper.currentApplication(),
                        "ZaloPet: module đã nạp",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun hookActivities() {
        try {
            XposedBridge.hookAllMethods(Activity::class.java, "onResume", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    try {
                        PetController.onActivityResumed(act)
                    } catch (t: Throwable) {
                        PetLog.w("onResume hook", t)
                    }
                }
            })
            XposedBridge.hookAllMethods(Activity::class.java, "onPause", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    try {
                        PetController.onActivityPaused(act)
                    } catch (t: Throwable) {
                        PetLog.w("onPause hook", t)
                    }
                }
            })
            XposedBridge.hookAllMethods(Activity::class.java, "onDestroy", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    try {
                        PetController.onActivityDestroyed(act)
                    } catch (t: Throwable) {
                        PetLog.w("onDestroy hook", t)
                    }
                }
            })
        } catch (t: Throwable) {
            PetLog.w("activity hooks failed", t)
        }
    }

    /** Last time each EditText held text, used to distinguish "sent" from "just cleared". */
    private val lastNonEmptyAt = WeakHashMap<EditText, Long>()

    private fun hookTyping() {
        try {
            XposedBridge.hookAllMethods(TextView::class.java, "onTextChanged", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val view = param.thisObject as? EditText ?: return
                    if (!view.hasFocus()) return
                    val text = param.args.getOrNull(0)?.toString() ?: ""
                    val now = System.currentTimeMillis()
                    if (text.isNotEmpty()) {
                        lastNonEmptyAt[view] = now
                        PetEventBus.typing()
                    } else {
                        val prev = lastNonEmptyAt.remove(view) ?: return
                        // Non-empty -> empty within 4s is treated as "message sent".
                        if (now - prev <= 4000L) PetEventBus.done()
                    }
                }
            })
        } catch (t: Throwable) {
            PetLog.w("typing hook failed", t)
        }
    }
}
