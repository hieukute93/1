package com.ez.zalopet

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import com.ez.zalopet.shared.PetProtocol

/**
 * Authoritative pet state, owned by the module app process.
 * The Zalo process reaches this through [PetConfigProvider].
 */
object PetStore {
    fun prefs(context: Context): SharedPreferences {
        val prefs = context.applicationContext
            .getSharedPreferences(PetProtocol.PREFS, Context.MODE_PRIVATE)

        // The first build used 96dp as its default. Move that untouched default to
        // the new compact default while preserving any other size chosen by the user.
        if (prefs.getInt(PetProtocol.KEY_SIZE_PROFILE_VERSION, 0) < PetProtocol.SIZE_PROFILE_VERSION) {
            val edit = prefs.edit()
                .putInt(PetProtocol.KEY_SIZE_PROFILE_VERSION, PetProtocol.SIZE_PROFILE_VERSION)
            if (prefs.getInt(PetProtocol.KEY_SIZE_DP, -1) == 96) {
                edit.putInt(PetProtocol.KEY_SIZE_DP, PetProtocol.DEFAULT_SIZE_DP)
            }
            edit.apply()
        }
        return prefs
    }

    fun snapshot(context: Context): Bundle =
        snapshot(prefs(context), System.currentTimeMillis(), context.applicationInfo?.sourceDir)

    fun snapshot(
        p: SharedPreferences,
        now: Long = System.currentTimeMillis(),
        moduleApk: String? = null
    ): Bundle {
        val affection = p.getInt(PetProtocol.KEY_AFFECTION, 0).coerceAtLeast(0)
        val lastFed = p.getLong(PetProtocol.KEY_LAST_FED, 0L)
        val size = p.getInt(PetProtocol.KEY_SIZE_DP, PetProtocol.DEFAULT_SIZE_DP)
            .coerceIn(PetProtocol.MIN_SIZE_DP, PetProtocol.MAX_SIZE_DP)
        return Bundle().apply {
            putBoolean(PetProtocol.KEY_ENABLED, p.getBoolean(PetProtocol.KEY_ENABLED, true))
            putString(PetProtocol.KEY_MASCOT, p.getString(PetProtocol.KEY_MASCOT, PetProtocol.DEFAULT_MASCOT))
            putInt(PetProtocol.KEY_SIZE_DP, size)
            putInt(PetProtocol.KEY_AFFECTION, affection)
            putLong(PetProtocol.KEY_LAST_FED, lastFed)
            putLong(PetProtocol.KEY_LAST_PET, p.getLong(PetProtocol.KEY_LAST_PET, 0L))
            putInt(PetProtocol.KEY_LEVEL, PetProtocol.levelOf(affection))
            putInt(PetProtocol.KEY_HUNGER, PetProtocol.hungerOf(lastFed, now))
            putLong(PetProtocol.KEY_NEXT_FEED_IN, PetProtocol.feedRemainingMs(lastFed, now))
            putFloat(PetProtocol.KEY_POS_X, p.getFloat(PetProtocol.KEY_POS_X, 0f).coerceIn(0f, 1f))
            putFloat(PetProtocol.KEY_POS_Y, p.getFloat(PetProtocol.KEY_POS_Y, 0f).coerceIn(0f, 1f))
            if (moduleApk != null) putString(PetProtocol.KEY_APK_PATH, moduleApk)
        }
    }

    fun apply(p: SharedPreferences, extras: Bundle) {
        val e = p.edit()
        if (extras.containsKey(PetProtocol.KEY_ENABLED)) {
            e.putBoolean(PetProtocol.KEY_ENABLED, extras.getBoolean(PetProtocol.KEY_ENABLED))
        }
        if (extras.containsKey(PetProtocol.KEY_MASCOT)) {
            extras.getString(PetProtocol.KEY_MASCOT)?.let { e.putString(PetProtocol.KEY_MASCOT, it) }
        }
        if (extras.containsKey(PetProtocol.KEY_SIZE_DP)) {
            e.putInt(
                PetProtocol.KEY_SIZE_DP,
                extras.getInt(PetProtocol.KEY_SIZE_DP)
                    .coerceIn(PetProtocol.MIN_SIZE_DP, PetProtocol.MAX_SIZE_DP)
            )
        }
        if (extras.containsKey(PetProtocol.KEY_AFFECTION)) {
            e.putInt(PetProtocol.KEY_AFFECTION, extras.getInt(PetProtocol.KEY_AFFECTION).coerceAtLeast(0))
        }
        if (extras.containsKey(PetProtocol.KEY_LAST_FED)) {
            e.putLong(PetProtocol.KEY_LAST_FED, extras.getLong(PetProtocol.KEY_LAST_FED))
        }
        if (extras.containsKey(PetProtocol.KEY_POS_X)) {
            e.putFloat(PetProtocol.KEY_POS_X, extras.getFloat(PetProtocol.KEY_POS_X, 0f).coerceIn(0f, 1f))
        }
        if (extras.containsKey(PetProtocol.KEY_POS_Y)) {
            e.putFloat(PetProtocol.KEY_POS_Y, extras.getFloat(PetProtocol.KEY_POS_Y, 0f).coerceIn(0f, 1f))
        }
        e.apply()
    }

    fun pet(p: SharedPreferences) {
        val now = System.currentTimeMillis()
        p.edit()
            .putInt(PetProtocol.KEY_AFFECTION, p.getInt(PetProtocol.KEY_AFFECTION, 0) + PetProtocol.PET_AFFECTION)
            .putLong(PetProtocol.KEY_LAST_PET, now)
            .apply()
    }

    /** Returns true when the pet was fed; respects the 20 minute cooldown. */
    fun feed(p: SharedPreferences, now: Long = System.currentTimeMillis()): Boolean {
        val lastFed = p.getLong(PetProtocol.KEY_LAST_FED, 0L)
        if (PetProtocol.feedRemainingMs(lastFed, now) > 0L) return false
        p.edit()
            .putInt(PetProtocol.KEY_AFFECTION, p.getInt(PetProtocol.KEY_AFFECTION, 0) + PetProtocol.FEED_AFFECTION)
            .putLong(PetProtocol.KEY_LAST_FED, now)
            .apply()
        return true
    }

    fun reset(p: SharedPreferences) {
        p.edit().clear().apply()
    }
}
