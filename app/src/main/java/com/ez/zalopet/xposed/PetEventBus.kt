package com.ez.zalopet.xposed

import java.util.concurrent.CopyOnWriteArrayList

/** Callbacks fired by the Zalo hooks; delivered on the main thread by the host. */
interface PetListener {
    fun onTyping()
    fun onDone()
    fun onPet()
}

object PetEventBus {
    private val listeners = CopyOnWriteArrayList<PetListener>()

    fun register(l: PetListener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun unregister(l: PetListener) {
        listeners.remove(l)
    }

    fun typing() = fire { it.onTyping() }

    fun done() = fire { it.onDone() }

    fun pet() = fire { it.onPet() }

    private inline fun fire(call: (PetListener) -> Unit) {
        for (l in listeners) {
            try {
                call(l)
            } catch (t: Throwable) {
                PetLog.w("event dispatch", t)
            }
        }
    }
}
