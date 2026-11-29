package com.aegis.chat.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** One local draft: the text exactly as typed plus when this device last edited it. */
data class LocalDraft(
    val text: String,
    /** Epoch millis of the last local edit; compared against the server's `updatedAt`. */
    val updatedAtMillis: Long,
)

/**
 * Minimal persistence behind [DraftStore]: a single JSON string, or null when empty.
 *
 * Kept as an interface so the draft rules can be unit-tested on the JVM (memory
 * implementation) while the app uses SharedPreferences.
 */
interface DraftStorage {
    fun read(): String?

    fun write(json: String?)
}

/** SharedPreferences-backed storage, one key per (server, account) namespace. */
class PrefsDraftStorage(context: Context, namespace: String) : DraftStorage {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val key = "drafts:$namespace"

    override fun read(): String? = prefs.getString(key, null)

    override fun write(json: String?) {
        val editor = prefs.edit()
        if (json == null) editor.remove(key) else editor.putString(key, json)
        editor.apply()
    }

    companion object {
        private const val PREFS_NAME = "aegis_drafts"
    }
}

/** In-memory storage for tests and for sessions without a Context. */
class MemoryDraftStorage(var payload: String? = null) : DraftStorage {
    override fun read(): String? = payload

    override fun write(json: String?) {
        payload = json
    }
}

/**
 * 本机草稿仓库（0.1.5 多设备草稿同步的**断网回落**）。
 *
 * 规则：
 *  - 每个房间一份，文本原样保存（不 trim、不改写）；空文本等于删除；
 *  - 只存在本机：进入会话时优先用服务端草稿，服务端不可达（断网/离线）才用这里；
 *  - 发送成功、或用户在输入框里清空后，这里同步清掉，避免“上次没发出去的文字”复活；
 *  - 会话列表**不读**它：列表预览永远只显示最后一条消息，草稿只在输入框里恢复。
 *
 * 由 `ChatSession` 在主线程独占访问（Compose 状态机），因此内部不加锁。
 */
class DraftStore(
    private val storage: DraftStorage,
) {
    private val drafts = LinkedHashMap<String, LocalDraft>()
    private var loaded = false

    init {
        load()
    }

    /** Every local draft (roomId → draft), most recently edited last. */
    fun all(): Map<String, LocalDraft> {
        ensureLoaded()
        return drafts.toMap()
    }

    /** The local draft of one room, or null when there is none. */
    fun get(roomId: String): LocalDraft? {
        ensureLoaded()
        return drafts[roomId]
    }

    /**
     * Saves [text] for [roomId] (blank clears it) and returns the stored draft.
     *
     * [updatedAtMillis] defaults to “now”; callers that just pulled a newer server
     * draft pass the server timestamp so the two copies stay comparable.
     */
    fun put(
        roomId: String,
        text: String,
        updatedAtMillis: Long = System.currentTimeMillis(),
    ): LocalDraft? {
        ensureLoaded()
        if (roomId.isBlank() || text.isEmpty()) {
            drafts.remove(roomId)
            persist()
            return null
        }
        val draft = LocalDraft(text.take(MAX_TEXT_CHARS), updatedAtMillis)
        drafts.remove(roomId)
        drafts[roomId] = draft
        prune()
        persist()
        return draft
    }

    /** Removes the local draft of [roomId]. */
    fun clear(roomId: String) {
        ensureLoaded()
        if (drafts.remove(roomId) != null) persist()
    }

    /** Drops every local draft (logout / account switch). */
    fun clearAll() {
        loaded = true
        drafts.clear()
        storage.write(null)
    }

    private fun prune() {
        if (drafts.size <= MAX_ROOMS) return
        val drop = drafts.keys.take(drafts.size - MAX_ROOMS)
        drop.forEach { roomId -> drafts.remove(roomId) }
    }

    private fun ensureLoaded() {
        if (!loaded) load()
    }

    private fun load() {
        loaded = true
        val raw = storage.read() ?: return
        try {
            val json = JSONObject(raw)
            for (roomId in json.keys()) {
                val entry = json.optJSONObject(roomId) ?: continue
                val text = entry.optString("text", "")
                if (text.isEmpty()) continue
                drafts[roomId] = LocalDraft(
                    text = text,
                    updatedAtMillis = entry.optLong("updatedAt", 0L),
                )
            }
        } catch (_: Exception) {
            // Corrupted payload (older build / interrupted write): start empty.
            drafts.clear()
            storage.write(null)
        }
    }

    private fun persist() {
        if (drafts.isEmpty()) {
            storage.write(null)
            return
        }
        val json = JSONObject()
        for ((roomId, draft) in drafts) {
            json.put(
                roomId,
                JSONObject()
                    .put("text", draft.text)
                    .put("updatedAt", draft.updatedAtMillis),
            )
        }
        storage.write(json.toString())
    }

    companion object {
        /** Server limit for one draft (`MAX_DRAFT_LENGTH` in server.mjs). */
        const val MAX_TEXT_CHARS = 4000

        /** Hard cap on remembered rooms so the prefs file cannot grow forever. */
        const val MAX_ROOMS = 200
    }
}
