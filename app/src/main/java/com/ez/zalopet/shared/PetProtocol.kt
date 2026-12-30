package com.ez.zalopet.shared

/**
 * Contract shared by the module app process and the code running inside Zalo.
 */
object PetProtocol {
    const val MODULE_PACKAGE = "com.ez.zalopet"
    const val TARGET_PACKAGE = "com.zing.zalo"
    const val AUTHORITY = "com.ez.zalopet.config"
    const val URI = "content://com.ez.zalopet.config"
    const val PREFS = "zalopet_state"

    const val KEY_ENABLED = "enabled"
    const val KEY_MASCOT = "mascot"
    const val KEY_SIZE_DP = "size_dp"
    const val KEY_AFFECTION = "affection"
    const val KEY_LAST_FED = "last_fed"
    const val KEY_LAST_PET = "last_pet"
    const val KEY_LEVEL = "level"
    const val KEY_HUNGER = "hunger"
    const val KEY_FED = "fed"
    const val KEY_NEXT_FEED_IN = "next_feed_in_ms"
    const val KEY_SIZE_PROFILE_VERSION = "size_profile_version"
    const val KEY_APK_PATH = "module_apk"
    const val KEY_LOG_LINES = "log_lines"
    // Normalized pet position: 0 = right/bottom dock edge, 1 = left/top edge.
    const val KEY_POS_X = "pos_x"
    const val KEY_POS_Y = "pos_y"

    const val DEFAULT_MASCOT = "code-cat"
    // 48dp matches the usual Android touch target used by Zalo's send/library controls.
    const val DEFAULT_SIZE_DP = 64
    const val MIN_SIZE_DP = 48
    const val MAX_SIZE_DP = 120
    const val SIZE_PROFILE_VERSION = 2

    const val FEED_COOLDOWN_MS = 20 * 60 * 1000L
    const val AFFECTION_PER_LEVEL = 25
    const val FEED_AFFECTION = 5
    const val PET_AFFECTION = 1

    /**
     * All 48 sticker states shipped in `assets/stickers/<mascot>/` (KuroLab pack).
     * Order matters: the auto loop and the random-tap picker walk this list.
     */
    val STAGES = listOf(
        // core loop: idle + reactions to Zalo events
        "idle", "typing", "thinking", "done", "pet", "action",
        // expressions
        "angry", "bored", "chill", "confused", "curious", "deadpan", "dizzy",
        "error", "excited", "focused", "giggle", "glitch", "hungry", "love",
        "sad", "scared", "shy", "sleepy", "smug", "sneeze", "surprised",
        "troll", "victory", "wink",
        // movement / gags
        "walk", "run", "jump", "fall", "skate", "surf", "fly", "hover",
        "jetpack", "rocket", "teleport", "wormhole", "portal", "cloud-ride",
        "broom", "patrol", "tiptoe", "loading"
    )

    /** Stages whose sticker is wider than tall (only `action`: 260x95 viewBox). */
    val WIDE_STAGES = setOf("action")

    fun levelOf(affection: Int): Int = 1 + affection.coerceAtLeast(0) / AFFECTION_PER_LEVEL

    /** 100 = vừa ăn no, 0 = rất đói. Đói 15 điểm mỗi giờ kể từ lần cho ăn gần nhất. */
    fun hungerOf(lastFed: Long, now: Long): Int {
        if (lastFed <= 0L) return 50
        val hours = (now - lastFed).coerceAtLeast(0L) / 3_600_000f
        return (100f - hours * 15f).toInt().coerceIn(0, 100)
    }

    fun feedRemainingMs(lastFed: Long, now: Long): Long =
        if (lastFed <= 0L) 0L else (lastFed + FEED_COOLDOWN_MS - now).coerceAtLeast(0L)
}
