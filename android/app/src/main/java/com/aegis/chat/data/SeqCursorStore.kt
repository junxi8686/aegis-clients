package com.aegis.chat.data

import android.content.Context
import android.content.SharedPreferences

/** Preference file holding every account's catch-up watermarks. */
private const val PREFS_NAME = "chatui_seq_cursor"

/**
 * Per-conversation sync watermark: the highest `seq` this device has already
 * merged (or deliberately skipped) for one room.
 *
 * Stored in `SharedPreferences` rather than SQLite because it must be readable
 * from the 15-minute worker without opening the chat cache (and it stays valid
 * when the cache is cleared by "清理缓存").
 *
 * Keys are `server|account|room`; a logout wipes only that account's entries.
 * [key] is pure and unit-tested.
 *
 * Two flavours:
 *  - [SeqCursorStore] `(context)` — the real one, persisted across restarts;
 *  - [inMemory] — same semantics without a `Context`, for sessions that run
 *    without an offline cache (previews, unit tests). It never touches disk, so
 *    a process restart simply starts the catch-up from the caller's cursor again.
 */
class SeqCursorStore private constructor(private val storage: Storage) : SeqCursorApi {

    /** Persisted instance bound to the app's `SharedPreferences`. */
    constructor(context: Context) : this(PrefsStorage(context.applicationContext))

    /** Highest seq merged/skipped for [roomId]; 0 means "never synced". */
    override fun cursor(serverId: String, accountId: String, roomId: String): Long =
        storage.get(key(serverId, accountId, roomId, KEY_CURSOR), 0L)

    /**
     * Moves the watermark forward. Monotonic on purpose: a stale page arriving
     * late (slow Wi-Fi, retry) must never rewind the cursor and re-download
     * everything the user already saw.
     */
    override fun markSynced(serverId: String, accountId: String, roomId: String, seq: Long): Long {
        if (seq <= 0L) return cursor(serverId, accountId, roomId)
        val name = key(serverId, accountId, roomId, KEY_CURSOR)
        val current = storage.get(name, 0L)
        if (seq <= current) return current
        storage.put(name, seq)
        return seq
    }

    /**
     * Drops the watermark for one room (server restored from a backup / room
     * re-created). Unlike [markSynced] this may move the cursor *backwards*, which
     * is exactly what a counter reset needs.
     */
    override fun resetCursor(serverId: String, accountId: String, roomId: String) {
        storage.remove(key(serverId, accountId, roomId, KEY_CURSOR))
    }

    /** Seqs known to be undeliverable (deleted / hidden); informational + diagnostics. */
    override fun skipped(serverId: String, accountId: String, roomId: String): Long =
        storage.get(key(serverId, accountId, roomId, KEY_SKIPPED), 0L)

    override fun addSkipped(serverId: String, accountId: String, roomId: String, count: Int): Long {
        if (count <= 0) return skipped(serverId, accountId, roomId)
        val name = key(serverId, accountId, roomId, KEY_SKIPPED)
        val total = storage.get(name, 0L) + count
        storage.put(name, total)
        return total
    }

    /** Last time a full catch-up finished for this room (epoch millis). */
    override fun lastCatchUpAt(serverId: String, accountId: String, roomId: String): Long =
        storage.get(key(serverId, accountId, roomId, KEY_LAST_AT), 0L)

    override fun markCatchUpFinished(serverId: String, accountId: String, roomId: String, nowMillis: Long) {
        storage.put(key(serverId, accountId, roomId, KEY_LAST_AT), nowMillis)
    }

    /** Forgets one account (logout) or the whole store (`serverId = null`). */
    override fun clear(serverId: String?, accountId: String?) {
        if (serverId == null && accountId == null) {
            storage.clearAll()
            return
        }
        val prefix = scopePrefix(serverId, accountId)
        storage.keys().filter { it.startsWith(prefix) }.forEach { storage.remove(it) }
    }

    /** Backing store: `SharedPreferences` on device, a plain map without a Context. */
    private interface Storage {
        fun get(name: String, defaultValue: Long): Long
        fun put(name: String, value: Long)
        fun remove(name: String)
        fun keys(): Set<String>
        fun clearAll()
    }

    private class PrefsStorage(context: Context) : Storage {
        private val prefs: SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        override fun get(name: String, defaultValue: Long): Long = prefs.getLong(name, defaultValue)

        override fun put(name: String, value: Long) {
            prefs.edit().putLong(name, value).apply()
        }

        override fun remove(name: String) {
            prefs.edit().remove(name).apply()
        }

        override fun keys(): Set<String> = prefs.all.keys.toSet()

        override fun clearAll() {
            prefs.edit().clear().apply()
        }
    }

    private class MemoryStorage : Storage {
        private val values = HashMap<String, Long>()

        override fun get(name: String, defaultValue: Long): Long = values[name] ?: defaultValue

        override fun put(name: String, value: Long) {
            values[name] = value
        }

        override fun remove(name: String) {
            values.remove(name)
        }

        override fun keys(): Set<String> = values.keys.toSet()

        override fun clearAll() {
            values.clear()
        }
    }

    companion object {
        /** In-process cursors for sessions without an offline cache. */
        fun inMemory(): SeqCursorStore = SeqCursorStore(MemoryStorage())

        private const val KEY_CURSOR = "seq"
        private const val KEY_SKIPPED = "skipped"
        private const val KEY_LAST_AT = "at"
        private const val KEY_SEPARATOR = "|"
        private const val FIELD_SEPARATOR = "#"

        /** Stable preference key for one room. Pure — unit-tested. */
        fun key(serverId: String, accountId: String, roomId: String, field: String): String =
            listOf(serverId, accountId, roomId).joinToString(KEY_SEPARATOR) + FIELD_SEPARATOR + field

        /**
         * Prefix deleted by [clear]: `server|account|…` for one account, `server|…`
         * for a whole server (every account on it).
         */
        fun scopePrefix(serverId: String?, accountId: String?): String = when {
            serverId != null && accountId != null -> "$serverId$KEY_SEPARATOR$accountId$KEY_SEPARATOR"
            serverId != null -> "$serverId$KEY_SEPARATOR"
            accountId != null -> KEY_SEPARATOR + "$accountId$KEY_SEPARATOR"
            else -> ""
        }
    }
}
