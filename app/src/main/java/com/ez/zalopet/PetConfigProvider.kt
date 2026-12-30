package com.ez.zalopet

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.ez.zalopet.shared.PetProtocol

/**
 * Exported IPC surface for the code injected into Zalo (a different process and
 * UID signer). Only exposes the toy pet state, nothing sensitive.
 *
 * Methods (via ContentResolver.call):
 *   state                                -> snapshot Bundle
 *   set     (extras: enabled/mascot/size_dp/...) -> updated snapshot
 *   pet                                  -> affection +1
 *   feed                                 -> affection +5 (20 min cooldown), adds KEY_FED
 *   reset                                -> defaults
 *   log     (arg = one diagnostic line)  -> collects a line from Zalo's process
 *   logs                                 -> KEY_LOG_LINES (ArrayList<String>)
 *   clear_logs                           -> drops collected lines
 */
class PetConfigProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val prefs = PetStore.prefs(ctx)
        val apk = ctx.applicationInfo?.sourceDir
        return when (method) {
            "state" -> PetStore.snapshot(prefs, moduleApk = apk)
            "set" -> {
                if (extras != null) PetStore.apply(prefs, extras)
                PetStore.snapshot(prefs, moduleApk = apk)
            }
            "pet" -> {
                PetStore.pet(prefs)
                PetStore.snapshot(prefs, moduleApk = apk)
            }
            "feed" -> {
                val fed = PetStore.feed(prefs)
                PetStore.snapshot(prefs, moduleApk = apk).apply { putBoolean(PetProtocol.KEY_FED, fed) }
            }
            "reset" -> {
                PetStore.reset(prefs)
                PetStore.snapshot(prefs, moduleApk = apk)
            }
            "log" -> {
                if (arg != null) PetDiagLog.add(arg)
                null
            }
            "logs" -> Bundle().apply {
                putStringArrayList(PetProtocol.KEY_LOG_LINES, PetDiagLog.snapshot())
            }
            "clear_logs" -> {
                PetDiagLog.clear()
                null
            }
            else -> null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
