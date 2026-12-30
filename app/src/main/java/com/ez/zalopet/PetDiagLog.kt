package com.ez.zalopet

import com.ez.zalopet.shared.PetProtocol
import java.util.ArrayDeque

/**
 * In-memory diagnostics collected from the code running inside Zalo's process.
 * The module app and its exported provider share one process, so the log written
 * by [PetConfigProvider] ("log" method) can be displayed directly by MainActivity.
 */
object PetDiagLog {
    private const val MAX_LINES = 120
    private val lines = ArrayDeque<String>()

    fun add(line: String) {
        synchronized(lines) {
            lines.addLast(line.take(240))
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
    }

    fun snapshot(): ArrayList<String> {
        synchronized(lines) { return ArrayList(lines) }
    }

    fun clear() {
        synchronized(lines) { lines.clear() }
    }
}
