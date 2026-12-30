package com.ez.zalopet.xposed

import com.ez.zalopet.BuildConfig
import com.ez.zalopet.shared.PetProtocol
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Legacy Xposed API 82 entry point (assets/xposed_init).
 * Works with LSPosed/Vector (root) and LSPatch/NPatch (patched Zalo, no root).
 */
class XposedInit : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            PetProtocol.TARGET_PACKAGE -> {
                try {
                    PetHooks.install(lpparam.classLoader)
                } catch (t: Throwable) {
                    PetLog.w("install failed", t)
                }
            }
            BuildConfig.APPLICATION_ID -> {
                // Makes MainActivity.isModuleActive() report true while the module is loaded.
                try {
                    XposedHelpers.findAndHookMethod(
                        "com.ez.zalopet.MainActivity",
                        lpparam.classLoader,
                        "isModuleActive",
                        XC_MethodReplacement.returnConstant(true)
                    )
                } catch (t: Throwable) {
                    PetLog.w("self-hook failed", t)
                }
            }
        }
    }
}
