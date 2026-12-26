package com.sudopydev.anyread

/** Save serialization: one write in flight, extras queue (latest text
 *  re-saved after), never parallel truncating writes to one URI.
 *
 *  finish() RELEASES the slot and reports whether a save was
 *  queued; the caller immediately starts that queued save, whose
 *  request() now returns START. The old finish() kept the slot held
 *  for the queued run, so the queued saveTo() re-queued itself and
 *  the gate stayed locked forever: every later save blocked.
 *  A hung provider write is abandoned after [TIMEOUT_MS]: the
 *  generation bumps, so the stale completion is ignored (it must not
 *  mark saved or release a newer save's slot) and later saves run. */
class SaveGate {
    enum class Decision { START, QUEUED }
    private var inFlight = false
    private var queued = false
    private var generation = 0
    private var startedAtMs = 0L

    @Synchronized fun request(
        nowMs: Long = System.currentTimeMillis()): Decision {
        abandonStaleLocked(nowMs)
        return if (!inFlight) {
            inFlight = true; startedAtMs = nowMs; generation++
            Decision.START
        } else { queued = true; Decision.QUEUED }
    }
    /** Token of the save that just STARTed; completion must present
     *  it via [isCurrent] before touching gate/UI/dirty state. */
    @Synchronized fun token(): Int = generation
    @Synchronized fun isCurrent(token: Int): Boolean =
        inFlight && token == generation
    /** Release the slot. Returns true when a queued save exists and
     *  must be started by the caller right away (its request() will
     *  START). Also used on failure/cancel: gate and queue clear, so
     *  Retry / Save-a-copy / any later save proceeds. */
    @Synchronized fun finish(): Boolean {
        val hadQueued = queued
        queued = false; inFlight = false
        return hadQueued
    }
    /** Abandon a save running past the timeout. True when abandoned:
     *  slot+queue cleared, stale completion no longer current. */
    @Synchronized fun abandonStale(
        nowMs: Long = System.currentTimeMillis()): Boolean =
        abandonStaleLocked(nowMs)
    private fun abandonStaleLocked(nowMs: Long): Boolean {
        if (!inFlight || nowMs - startedAtMs <= TIMEOUT_MS) return false
        generation++; inFlight = false; queued = false
        return true
    }
    @Synchronized fun reset() {
        generation++; inFlight = false; queued = false
    }
    val busy: Boolean @Synchronized get() = inFlight
    val hasQueued: Boolean @Synchronized get() = queued

    companion object { const val TIMEOUT_MS = 120_000L }
}

/** Actual-write serialization per URI. The SaveGate
 *  watchdog abandons a hung save so the gate/UI unblock, but the
 *  abandoned write may still be running in the provider and finish
 *  LATER. Without this, that stale write landing after a newer save
 *  overwrites the newer content with old text. Here the per-URI
 *  lock is held until the IO truly ends (open/write/verify/close),
 *  whatever the gate did: a newer write to the same URI queues
 *  behind actual completion and therefore always lands last.
 *  Generation is checked at write START (after the lock is held):
 *  a write that was abandoned/superseded before it began is skipped
 *  entirely (returns null) instead of writing stale text. Global
 *  (not per-editor) so leave+reopen of the same URI still serializes.
 *  Different URIs never block each other (Save-a-copy escapes a
 *  hung provider). */
object WriteSerializer {
    private class Slot { var users = 0 }
    private val slots = HashMap<String, Slot>()

    /** Run [block] holding [key]'s writer lock. Returns null without
     *  running [block] when [stillCurrent] is false at write start. */
    fun <T> run(key: String, stillCurrent: () -> Boolean,
                block: () -> T): T? {
        val slot = synchronized(slots) {
            slots.getOrPut(key) { Slot() }.also { it.users++ }
        }
        try {
            synchronized(slot) {
                if (!stillCurrent()) return null
                return block()
            }
        } finally {
            synchronized(slots) {
                if (--slot.users == 0) slots.remove(key)
            }
        }
    }
}

/** Internal text transport: drafts/restored buffers and
 *  shared text are ALWAYS UTF-8 inside the app, whatever encoding
 *  the file will be saved in. The file encoding applies only at
 *  write time (StrictEncode). Decoding UTF-8 transport bytes as
 *  windows-1255/UTF-16 garbled restored drafts and shared text. */
object DraftTransport {
    const val TEXT_ENCODING = "UTF-8"
    fun encode(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)
    fun decode(bytes: ByteArray): String =
        String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
}
