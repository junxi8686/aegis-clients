package com.aegis.chat.data

import android.content.Context
import com.aegis.chat.e2ee.E2eeAccount
import com.aegis.chat.e2ee.KeystoreSecretStore
import com.aegis.chat.e2ee.SecretStore
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// ---------------------------------------------------------------------------
// Cross-conversation full-text search over the decrypted message cache.
//
// The cache (`chat_cache.db`) is plaintext SQLite, so a *second* plaintext copy
// of every message on disk would be a new leak surface. This index therefore
// never stores readable text:
//
//   * the tokenising/ranking structure lives in RAM only,
//   * every index row is AES-256-GCM sealed on its own before it touches disk,
//   * the AES key is derived (HKDF-SHA256) from a random 256-bit master secret
//     that lives in the existing [SecretStore] (Android Keystore-sealed in
//     production), so an image copied off the phone cannot be decrypted,
//   * each sealed row is bound to (server, account, file position, op) through
//     GCM additional-authenticated-data, so rows cannot be moved between
//     accounts or replayed as another operation.
//
// Tokenisation follows what actually works for mixed CJK/Latin chat text:
// Han runs are indexed by single character *and* by bigram, Latin/digit runs by
// whole word. A query is run as an AND over its bigrams/words, then verified by
// substring so prefix queries ("serv" -> "server") still hit.
// ---------------------------------------------------------------------------

/**
 * Coarse message bucket used by the "类型" filter; mirrors `messages.kind`.
 *
 * No copy here on purpose: the chip labels are resolved in the Compose layer
 * (`Strings.searchTypeLabel`), so the data layer never holds translatable text.
 */
enum class SearchMessageType {
    Text,
    Image,
    File,
    Voice,
    ;

    companion object {
        fun fromKind(kind: String?): SearchMessageType = when (kind?.lowercase()) {
            "image", "photo", "sticker" -> Image
            "file", "document" -> File
            "voice", "audio" -> Voice
            else -> Text
        }
    }
}

/**
 * Time window of the "时间" filter. The chip copy lives in the Compose layer
 * (`Strings.searchRangeLabel`); only the numeric window belongs here.
 */
enum class SearchTimeRange(val windowMillis: Long?) {
    Week(7L * 24 * 60 * 60 * 1000),
    Month(30L * 24 * 60 * 60 * 1000),
    Year(365L * 24 * 60 * 60 * 1000),
    All(null),
}

/** Everything the search screen can narrow results by. Empty set = no filter. */
data class SearchFilters(
    val roomIds: Set<String> = emptySet(),
    val range: SearchTimeRange = SearchTimeRange.All,
    val types: Set<SearchMessageType> = emptySet(),
    val nowMillis: Long = System.currentTimeMillis(),
)

/**
 * Index vocabulary for rows that carry no text of their own.
 *
 * These strings are **stored** in the sealed index and are what a query matches,
 * so they are fixed terms rather than UI copy: translating them here would leave
 * every already-indexed row matching words nobody sees any more. The visible chip
 * labels come from `Strings` instead (`searchTypeLabel`).
 */
private object IndexTerms {
    const val IMAGE = "图片"
    const val FILE = "文件"
    const val VOICE = "语音"

    fun voiceDuration(seconds: Long): String = "${seconds}秒"
}

/** One hit: the indexed row plus the snippet actually rendered in the list. */
data class SearchHit(
    val entry: SearchIndexEntry,
    /** Text window around the first match, with "…" markers. */
    val snippet: String,
    /** Ranges inside [snippet] to paint with the highlight style. */
    val highlights: List<IntRange>,
    val score: Int,
)

/** Result of one query; [tookMillis] is the wall time of the whole call. */
data class SearchOutcome(
    val hits: List<SearchHit> = emptyList(),
    val tookMillis: Long = 0,
    val scanned: Int = 0,
) {
    val grouped: Map<String, List<SearchHit>> get() = hits.groupBy { it.entry.roomId }
}

/** Progress of one index sync pass (drives the indeterminate progress bar). */
data class SearchSyncProgress(val done: Int, val total: Int, val changed: Int) {
    val fraction: Float get() = if (total <= 0) 1f else (done.toFloat() / total).coerceIn(0f, 1f)
}

/** What one sync pass changed. */
data class SearchSyncReport(
    val added: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
    val entries: Int = 0,
    val rooms: Int = 0,
    val tookMillis: Long = 0,
) {
    val changed: Int get() = added + updated + removed
}

/** On-disk footprint, for the "索引" row in settings / diagnostics. */
data class SearchIndexStats(
    val entries: Int,
    val rooms: Int,
    val records: Int,
    val bytes: Long,
    val keystoreBacked: Boolean,
)

/**
 * One searchable message. [text] is decrypted plaintext and only ever lives in
 * memory; on disk it is part of the sealed payload.
 */
class SearchIndexEntry internal constructor(
    val roomId: String,
    val messageId: String,
    val seq: Long,
    val senderId: String,
    val senderName: String,
    val createdAtMillis: Long,
    val type: SearchMessageType,
    val text: String,
    internal val digest: String,
    internal val alive: Boolean = true,
)

// ---------------------------------------------------------------------------
// Tokenizer
// ---------------------------------------------------------------------------

/**
 * CJK-aware tokenizer: Han/Kana runs contribute single characters *and*
 * adjacent bigrams, Latin/digit runs contribute the whole lower-cased word.
 */
internal object SearchTokenizer {

    /** Long messages are truncated before tokenising: chat text rarely needs more. */
    const val MAX_TEXT = 1_000

    private const val IDEOGRAPH = 1
    private const val WORD = 2
    private const val OTHER = 0

    private fun classOf(codePoint: Int): Int {
        val script = Character.UnicodeScript.of(codePoint)
        return when {
            script == Character.UnicodeScript.HAN ||
                script == Character.UnicodeScript.HIRAGANA ||
                script == Character.UnicodeScript.KATAKANA -> IDEOGRAPH
            Character.isLetterOrDigit(codePoint) -> WORD
            else -> OTHER
        }
    }

    private fun charOf(codePoint: Int): String = String(Character.toChars(codePoint))

    /** Tokens written into the index for one message/query string. */
    fun tokenize(raw: String): List<String> {
        val text = if (raw.length > MAX_TEXT) raw.substring(0, MAX_TEXT) else raw
        if (text.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val size = Character.charCount(codePoint)
            when (classOf(codePoint)) {
                IDEOGRAPH -> {
                    // Single character, plus the bigram with the next character.
                    out.add(charOf(codePoint))
                    val next = index + size
                    if (next < text.length) {
                        val nextCode = text.codePointAt(next)
                        if (classOf(nextCode) == IDEOGRAPH) out.add(charOf(codePoint) + charOf(nextCode))
                    }
                }
                WORD -> {
                    var end = index + size
                    while (end < text.length) {
                        val code = text.codePointAt(end)
                        if (classOf(code) != WORD) break
                        end += Character.charCount(code)
                    }
                    out.add(text.substring(index, end).lowercase())
                    index = end
                    continue
                }
                else -> Unit
            }
            index += size
        }
        return out.toList()
    }

    /**
     * Query plan: [tokens] pick the candidate posting list, [required] are the
     * substrings every hit must contain, [phrase] earns a ranking bonus when the
     * whole query appears contiguously.
     */
    data class Plan(
        val tokens: List<String>,
        val required: List<String>,
        val phrase: String,
    )

    fun plan(raw: String): Plan {
        val text = raw.trim().let { if (it.length > MAX_TEXT) it.substring(0, MAX_TEXT) else it }
        if (text.isEmpty()) return Plan(emptyList(), emptyList(), "")
        val tokens = LinkedHashSet<String>()
        val required = LinkedHashSet<String>()
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val size = Character.charCount(codePoint)
            when (classOf(codePoint)) {
                IDEOGRAPH -> {
                    var end = index + size
                    while (end < text.length && classOf(text.codePointAt(end)) == IDEOGRAPH) {
                        end += Character.charCount(text.codePointAt(end))
                    }
                    val run = text.substring(index, end)
                    val chars = ArrayList<String>(run.length)
                    var cursor = 0
                    while (cursor < run.length) {
                        val code = run.codePointAt(cursor)
                        chars.add(charOf(code))
                        cursor += Character.charCount(code)
                    }
                    if (chars.size == 1) {
                        tokens.add(chars[0])
                        required.add(chars[0])
                    } else {
                        for (position in 0 until chars.size - 1) {
                            val bigram = chars[position] + chars[position + 1]
                            tokens.add(bigram)
                            required.add(bigram)
                        }
                    }
                    index = end
                    continue
                }
                WORD -> {
                    var end = index + size
                    while (end < text.length && classOf(text.codePointAt(end)) == WORD) {
                        end += Character.charCount(text.codePointAt(end))
                    }
                    val word = text.substring(index, end).lowercase()
                    tokens.add(word)
                    required.add(word)
                    index = end
                    continue
                }
                else -> Unit
            }
            index += size
        }
        return Plan(tokens.toList(), required.toList(), text.lowercase())
    }

    /** `…`-trimmed window around the first match plus highlight ranges inside it. */
    fun snippet(text: String, required: List<String>): Pair<String, List<IntRange>>? {
        if (required.isEmpty()) return null
        var first = -1
        var firstEnd = -1
        required.forEach { term ->
            if (term.isEmpty()) return@forEach
            val at = text.indexOf(term, ignoreCase = true)
            if (at >= 0 && (first < 0 || at < first)) {
                first = at
                firstEnd = at + term.length
            }
        }
        if (first < 0) return null
        var start = (first - SNIPPET_LEAD).coerceAtLeast(0)
        if (start > 0 && Character.isLowSurrogate(text[start])) start -= 1
        var end = (firstEnd + SNIPPET_TAIL).coerceAtMost(text.length)
        while (end < text.length && Character.isLowSurrogate(text[end])) end += 1
        if (end - start < SNIPPET_MIN) end = (start + SNIPPET_MIN).coerceAtMost(text.length)
        val body = text.substring(start, end)
        val ranges = ArrayList<IntRange>()
        required.forEach { term ->
            if (term.isEmpty()) return@forEach
            var from = 0
            while (from <= body.length - term.length) {
                val at = body.indexOf(term, from, ignoreCase = true)
                if (at < 0) break
                ranges.add(at..(at + term.length - 1))
                from = at + term.length
            }
        }
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < text.length) "…" else ""
        val snippet = prefix + body + suffix
        val shift = prefix.length
        val shifted = merge(ranges.map { (it.first + shift)..(it.last + shift) })
        return snippet to shifted
    }

    private fun merge(ranges: List<IntRange>): List<IntRange> {
        if (ranges.size <= 1) return ranges
        val sorted = ranges.sortedBy { it.first }
        val out = ArrayList<IntRange>(sorted.size)
        var current = sorted.first()
        for (range in sorted.drop(1)) {
            current = if (range.first <= current.last + 1) {
                current.first..maxOf(current.last, range.last)
            } else {
                out.add(current)
                range
            }
        }
        out.add(current)
        return out
    }

    private const val SNIPPET_LEAD = 24
    private const val SNIPPET_TAIL = 56
    private const val SNIPPET_MIN = 72
}

// ---------------------------------------------------------------------------
// Index
// ---------------------------------------------------------------------------

/**
 * Encrypted, incrementally maintained full-text index for one (server, account)
 * pair.
 *
 * Call [syncAll] once (with a progress callback) and then keep it fresh with
 * [attach] + [flushPending]: [ChatCache] reports every message write, so a new
 * message / edit / delete / recall only re-reads the touched room.
 */
class SearchIndex(
    context: Context,
    val serverId: String,
    val accountId: String,
    secretStore: SecretStore? = null,
    directory: File? = null,
) : Closeable {

    /** Where the sealed journal lives; overridable so tests stay off the device. */
    private val dir: File = directory ?: File(context.applicationContext.filesDir, DIR_NAME)
    private val store: SecretStore = secretStore ?: KeystoreSecretStore(context.applicationContext)
    private val keystoreBacked: Boolean = (store as? KeystoreSecretStore)?.keystoreBacked ?: false
    private val file: File = File(dir, searchIndexFileName(serverId, accountId))

    private val lock = Any()
    private val random = SecureRandom()

    // RAM-only search structure -------------------------------------------------
    private val entries = ArrayList<SearchIndexEntry>()
    private val byMessage = HashMap<String, Int>()
    private val roomOrdinals = HashMap<String, MutableSet<Int>>()
    /** token -> entry ordinals; rebuilt lazily after any structural change. */
    private var postings: HashMap<String, IntArray> = HashMap()
    private var postingsDirty = true
    private var tombstones = 0

    private var loaded = false
    private var recordCount = 0
    private var fileEnd = 0L

    // Incremental maintenance ---------------------------------------------------
    private val dirtyLock = Any()
    private val dirtyRooms = LinkedHashSet<String>()
    private var dirtyAll = false
    private var attached: ChatCache? = null

    /**
     * Installed on [ChatCache]: every cached write only marks its room dirty, so
     * folding in the delta never rescans the whole cache.
     */
    private val writeListener = MessageWriteListener { roomId ->
        synchronized(dirtyLock) {
            if (roomId.isNullOrBlank()) dirtyAll = true else dirtyRooms.add(roomId)
        }
    }

    // Key material --------------------------------------------------------------
    private var cipher: Cipher? = null
    private var derivedKey: SecretKeySpec? = null
    private var keyCheckBytes: ByteArray? = null

    // -- Lifecycle -------------------------------------------------------------

    /**
     * Registers this index as a listener of [cache] so that every cached write
     * (new message, edit, delete, recall) marks only its room as dirty.
     */
    fun attach(cache: ChatCache): SearchIndex {
        synchronized(lock) {
            if (attached === cache) return this
            attached?.removeMessageWriteListener(writeListener)
            cache.addMessageWriteListener(writeListener)
            attached = cache
        }
        return this
    }

    /** True when a write happened that the index has not folded in yet. */
    fun hasPendingChanges(): Boolean = synchronized(dirtyLock) { dirtyAll || dirtyRooms.isNotEmpty() }

    /**
     * Folds every pending delta into the index. Cheap: only the rooms that were
     * actually written are re-read. Falls back to [syncAll] when a whole-scope
     * change (room list refresh / clear) was signalled.
     */
    fun flushPending(
        cache: ChatCache? = attached,
        onProgress: (SearchSyncProgress) -> Unit = {},
    ): SearchSyncReport {
        val rooms: List<String>
        val full: Boolean
        synchronized(dirtyLock) {
            full = dirtyAll
            rooms = dirtyRooms.toList()
            dirtyAll = false
            dirtyRooms.clear()
        }
        if (full || cache == null) return syncAll(cache = cache, onProgress = onProgress)
        if (rooms.isEmpty()) return report()
        val started = System.currentTimeMillis()
        var added = 0
        var updated = 0
        var removed = 0
        synchronized(lock) {
            ensureLoaded()
            rooms.forEachIndexed { position, roomId ->
                // 私密聊天（Secret Chat）不进索引：重放一次空列表把已有条目清掉。
                val messages = if (SecretRoomRegistry.isSecret(roomId)) {
                    emptyList()
                } else {
                    cache.loadMessages(roomId)
                }
                val delta = reconcileRoomLocked(roomId, messages)
                added += delta.first
                updated += delta.second
                removed += delta.third
                onProgress(
                    SearchSyncProgress(
                        done = position + 1,
                        total = rooms.size,
                        changed = added + updated + removed,
                    ),
                )
            }
            finishBatchLocked()
        }
        return report(started).copy(
            added = added,
            updated = updated,
            removed = removed,
        )
    }

    /**
     * Reconciles the whole scope: every cached room is compared against the
     * index row by row. Unchanged rows are only hashed, never re-encrypted, so a
     * warm index costs one pass over the cache and no disk writes.
     */
    fun syncAll(
        cache: ChatCache? = attached,
        onProgress: (SearchSyncProgress) -> Unit = {},
    ): SearchSyncReport {
        val started = System.currentTimeMillis()
        if (cache == null) return report(started)
        // 私密聊天（Secret Chat）不参与全局搜索：整房间跳过（已有条目在下面被清掉）。
        val rooms = runCatching { cache.loadRooms() }
            .getOrDefault(emptyList())
            .filterNot { SecretRoomRegistry.isSecret(it.id) }
        var added = 0
        var updated = 0
        var removed = 0
        synchronized(lock) {
            ensureLoaded()
            rooms.forEachIndexed { position, room ->
                val delta = reconcileRoomLocked(room.id, cache.loadMessages(room.id))
                added += delta.first
                updated += delta.second
                removed += delta.third
                onProgress(
                    SearchSyncProgress(
                        done = position + 1,
                        total = rooms.size,
                        changed = added + updated + removed,
                    ),
                )
            }
            // Rooms removed on the server must not linger as text.
            val live = rooms.mapTo(HashSet()) { it.id }
            roomOrdinals.keys.toList().filterNot { it in live }.forEach { stale ->
                roomOrdinals[stale]?.toList()?.forEach { ordinal -> dropLocked(ordinal, appendRecord = true) }
            }
            finishBatchLocked()
        }
        return report(started).copy(
            added = added,
            updated = updated,
            removed = removed,
        )
    }

    /** Drops the whole index (account removal / opt-out). */
    fun clear() {
        synchronized(lock) {
            entries.clear()
            byMessage.clear()
            roomOrdinals.clear()
            postings = HashMap()
            postingsDirty = false
            tombstones = 0
            recordCount = 0
            fileEnd = 0
            loaded = true
            if (file.exists()) file.delete()
        }
    }

    override fun close() {
        synchronized(lock) {
            attached?.removeMessageWriteListener(writeListener)
            attached = null
        }
    }

    // -- Search ----------------------------------------------------------------

    /**
     * Runs one query. Everything happens under the index lock, so concurrent
     * searches from the UI and delta writes from the sync path cannot tear the
     * posting lists; callers still run this on an IO dispatcher.
     */
    fun search(
        query: String,
        filters: SearchFilters = SearchFilters(),
        limit: Int = 200,
    ): SearchOutcome {
        val startedAt = System.nanoTime()
        val plan = SearchTokenizer.plan(query)
        if (plan.required.isEmpty()) return SearchOutcome(tookMillis = 0, scanned = 0)
        val cutoff = filters.range.windowMillis?.let { filters.nowMillis - it } ?: Long.MIN_VALUE
        synchronized(lock) {
            ensureLoaded()
            ensurePostings()
            val candidates = narrowCandidatesLocked(plan.tokens)
            val hits = ArrayList<SearchHit>(minOf(limit, 64))
            var scanned = 0
            val consider: (Int) -> Unit = { ordinal ->
                val entry = entries[ordinal]
                if (entry.alive) {
                    scanned++
                    val keepRoom = filters.roomIds.isEmpty() || entry.roomId in filters.roomIds
                    val keepType = filters.types.isEmpty() || entry.type in filters.types
                    val keepTime = cutoff == Long.MIN_VALUE ||
                        entry.createdAtMillis <= 0L ||
                        entry.createdAtMillis >= cutoff
                    if (keepRoom && keepType && keepTime) {
                        val snippet = SearchTokenizer.snippet(entry.text, plan.required)
                        if (snippet != null) {
                            val contiguous = plan.phrase.isNotEmpty() &&
                                entry.text.contains(plan.phrase, ignoreCase = true)
                            hits.add(
                                SearchHit(
                                    entry = entry,
                                    snippet = snippet.first,
                                    highlights = snippet.second,
                                    score = plan.required.size * 10 + if (contiguous) 20 else 0,
                                ),
                            )
                        }
                    }
                }
            }
            if (candidates != null) {
                candidates.forEach(consider)
            } else {
                // Latin prefix / partial-word query: no posting exists, so fall
                // back to a linear verify (still a few ms for 10k messages).
                for (ordinal in entries.indices) consider(ordinal)
            }
            val sorted = if (hits.size <= 1) {
                hits
            } else {
                hits.sortedWith(
                    compareByDescending<SearchHit> { it.score }
                        .thenByDescending { it.entry.createdAtMillis },
                )
            }
            val limited = if (sorted.size > limit) ArrayList(sorted.subList(0, limit)) else sorted
            return SearchOutcome(
                hits = limited,
                tookMillis = (System.nanoTime() - startedAt) / 1_000_000,
                scanned = scanned,
            )
        }
    }

    fun stats(): SearchIndexStats = synchronized(lock) {
        ensureLoaded()
        SearchIndexStats(
            entries = byMessage.size,
            rooms = roomOrdinals.count { it.value.isNotEmpty() },
            records = recordCount,
            bytes = if (file.exists()) file.length() else 0L,
            keystoreBacked = keystoreBacked,
        )
    }

    private fun report(started: Long = System.currentTimeMillis()): SearchSyncReport =
        synchronized(lock) {
            SearchSyncReport(
                entries = byMessage.size,
                rooms = roomOrdinals.size,
                tookMillis = System.currentTimeMillis() - started,
            )
        }

    /** Picks the shortest posting list of the query tokens (null = no posting). */
    private fun narrowCandidatesLocked(tokens: List<String>): IntArray? {
        var best: IntArray? = null
        tokens.forEach { token ->
            val list = postings[token] ?: return@forEach
            if (list.isEmpty()) return@forEach
            if (best == null || list.size < best!!.size) best = list
        }
        return best
    }

    private fun ensurePostings() {
        if (!postingsDirty) return
        val buckets = HashMap<String, MutableList<Int>>()
        entries.forEachIndexed { ordinal, entry ->
            if (!entry.alive) return@forEachIndexed
            SearchTokenizer.tokenize(entry.text).forEach { token ->
                buckets.getOrPut(token) { ArrayList(4) }.add(ordinal)
            }
        }
        val flat = HashMap<String, IntArray>(buckets.size * 2)
        buckets.forEach { (token, ordinals) -> flat[token] = ordinals.toIntArray() }
        postings = flat
        postingsDirty = false
    }

    // -- Reconciliation --------------------------------------------------------

    /** @return (added, updated, removed) */
    private fun reconcileRoomLocked(
        roomId: String,
        messages: List<CachedMessage>,
    ): Triple<Int, Int, Int> {
        var added = 0
        var updated = 0
        var removed = 0
        val seen = HashSet<String>(messages.size * 2)
        messages.forEach { message ->
            // Pending rows (seq 0) are not on the server yet; undecryptable rows
            // carry a placeholder, not content, so neither is indexable.
            if (message.seq <= 0 || message.decryptFailed) return@forEach
            val text = searchableText(message)
            val type = SearchMessageType.fromKind(message.kind)
            val existing = byMessage[message.id]
            if (text.isBlank()) {
                if (existing != null) {
                    dropLocked(existing, appendRecord = true)
                    removed++
                }
                return@forEach
            }
            val digest = digestOf(text, type, message.seq, message.senderName)
            seen.add(message.id)
            if (existing != null && entries[existing].alive && entries[existing].roomId == roomId) {
                val current = entries[existing]
                if (current.digest == digest) return@forEach
                val replacement = SearchIndexEntry(
                    roomId = roomId,
                    messageId = message.id,
                    seq = message.seq,
                    senderId = message.senderId,
                    senderName = message.senderName,
                    createdAtMillis = message.createdAtMillis,
                    type = type,
                    text = text,
                    digest = digest,
                )
                entries[existing] = replacement
                postingsDirty = true
                appendLocked(CHR_PUT, payloadOf(replacement))
                updated++
            } else {
                if (existing != null) dropLocked(existing, appendRecord = false)
                val entry = SearchIndexEntry(
                    roomId = roomId,
                    messageId = message.id,
                    seq = message.seq,
                    senderId = message.senderId,
                    senderName = message.senderName,
                    createdAtMillis = message.createdAtMillis,
                    type = type,
                    text = text,
                    digest = digest,
                )
                entries.add(entry)
                val ordinal = entries.lastIndex
                byMessage[message.id] = ordinal
                roomOrdinals.getOrPut(roomId) { LinkedHashSet() }.add(ordinal)
                postingsDirty = true
                appendLocked(CHR_PUT, payloadOf(entry))
                added++
            }
        }
        // Anything remembered for this room but no longer cached was deleted or
        // recalled (the cache deletes the row) — remove it from the index too.
        roomOrdinals[roomId]?.toList()?.forEach { ordinal ->
            val entry = entries[ordinal]
            if (entry.alive && entry.messageId !in seen) {
                dropLocked(ordinal, appendRecord = true)
                removed++
            }
        }
        return Triple(added, updated, removed)
    }

    /** Searchable text for one cached row; blank = nothing worth indexing. */
    private fun searchableText(message: CachedMessage): String {
        val parts = ArrayList<String>(3)
        val body = message.text.trim()
        if (body.isNotEmpty() && body != E2eeAccount.FAILED_TEXT) {
            parts.add(body.take(SearchTokenizer.MAX_TEXT))
        }
        val type = SearchMessageType.fromKind(message.kind)
        val fileName = message.fileName?.trim().orEmpty()
        when (type) {
            SearchMessageType.Image -> {
                if (fileName.isNotEmpty()) parts.add(fileName) else if (parts.isNotEmpty()) parts.add(IndexTerms.IMAGE)
            }
            SearchMessageType.File -> {
                if (fileName.isNotEmpty()) parts.add(fileName) else if (parts.isNotEmpty()) parts.add(IndexTerms.FILE)
            }
            SearchMessageType.Voice -> {
                if (parts.isNotEmpty() || message.durationMs > 0L) {
                    parts.add(IndexTerms.VOICE)
                    if (message.durationMs > 0L) {
                        parts.add(IndexTerms.voiceDuration(message.durationMs / 1000))
                    }
                }
            }
            SearchMessageType.Text -> Unit
        }
        return parts.joinToString(" ").take(SearchTokenizer.MAX_TEXT)
    }

    private fun digestOf(
        text: String,
        type: SearchMessageType,
        seq: Long,
        senderName: String,
    ): String {
        val sha = MessageDigest.getInstance("SHA-256")
        sha.update("$type|$seq|$senderName|$text".toByteArray(Charsets.UTF_8))
        return sha.digest().toHex().take(16)
    }

    private fun dropLocked(ordinal: Int, appendRecord: Boolean) {
        val entry = entries[ordinal]
        if (!entry.alive) return
        byMessage.remove(entry.messageId)
        roomOrdinals[entry.roomId]?.remove(ordinal)
        if (roomOrdinals[entry.roomId].isNullOrEmpty()) roomOrdinals.remove(entry.roomId)
        entries[ordinal] = SearchIndexEntry(
            roomId = entry.roomId,
            messageId = entry.messageId,
            seq = entry.seq,
            senderId = entry.senderId,
            senderName = entry.senderName,
            createdAtMillis = entry.createdAtMillis,
            type = entry.type,
            text = "",
            digest = "",
            alive = false,
        )
        tombstones++
        postingsDirty = true
        if (appendRecord) {
            appendLocked(
                CHR_DEL,
                JSONObject()
                    .put("v", PAYLOAD_VERSION)
                    .put("op", "del")
                    .put("r", entry.roomId)
                    .put("id", entry.messageId)
                    .toString()
                    .toByteArray(Charsets.UTF_8),
            )
        }
    }

    /** Post-batch bookkeeping: drop tombstones, flush the file, compact it. */
    private fun finishBatchLocked() {
        flushStream()
        if (tombstones > 0 && tombstones >= byMessage.size) compactEntriesLocked()
        if (recordCount > byMessage.size * 2 + 256) compactFileLocked()
    }

    private fun compactEntriesLocked() {
        val live = entries.filter { it.alive }
        entries.clear()
        entries.addAll(live)
        byMessage.clear()
        roomOrdinals.clear()
        entries.forEachIndexed { ordinal, entry ->
            byMessage[entry.messageId] = ordinal
            roomOrdinals.getOrPut(entry.roomId) { LinkedHashSet() }.add(ordinal)
        }
        tombstones = 0
        postingsDirty = true
    }

    // -- Encrypted journal -----------------------------------------------------

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return
        if (bytes.size < HEADER_SIZE) {
            file.delete()
            return
        }
        val magicOk = bytes[0] == 'A'.code.toByte() && bytes[1] == 'G'.code.toByte() &&
            bytes[2] == 'S'.code.toByte() && bytes[3] == 'X'.code.toByte()
        val versionOk = bytes[4].toInt() == VERSION
        val check = keyCheck()
        val checkOk = MessageDigest.isEqual(bytes.copyOfRange(6, HEADER_SIZE), check)
        if (!magicOk || !versionOk || !checkOk) {
            // A rotated Keystore key (or a foreign file) makes the rows
            // unreadable: start over instead of serving garbage.
            file.delete()
            return
        }
        var offset = HEADER_SIZE
        var index = 0
        while (offset + FRAME_HEADER_SIZE <= bytes.size) {
            val op = bytes[offset].toInt()
            if (op != CHR_PUT && op != CHR_DEL) break
            val length = readInt(bytes, offset + 1)
            if (length <= 0 || length > MAX_RECORD_BYTES) break
            val nonceStart = offset + 5
            val ctStart = nonceStart + NONCE_SIZE
            val ctEnd = ctStart + length
            if (ctEnd > bytes.size) break
            val payload = decrypt(
                op = op,
                nonce = bytes.copyOfRange(nonceStart, ctStart),
                ciphertext = bytes.copyOfRange(ctStart, ctEnd),
                index = index,
            )
            if (payload != null) applyPayloadLocked(op, payload)
            offset = ctEnd
            index++
        }
        recordCount = index
        fileEnd = offset.toLong()
        if (offset != bytes.size) {
            // Crash-truncated tail: cut it so the next append stays parseable.
            runCatching { RandomAccessFile(file, "rw").use { it.setLength(offset.toLong()) } }
        }
    }

    private fun applyPayloadLocked(op: Int, payload: ByteArray) {
        val json = runCatching { JSONObject(String(payload, Charsets.UTF_8)) }.getOrNull() ?: return
        val roomId = json.optString("r")
        val messageId = json.optString("id")
        if (roomId.isEmpty() || messageId.isEmpty()) return
        if (op == CHR_DEL || json.optString("op") == "del") {
            byMessage[messageId]?.let { ordinal ->
                if (entries[ordinal].alive) dropLocked(ordinal, appendRecord = false)
            }
            return
        }
        val entry = SearchIndexEntry(
            roomId = roomId,
            messageId = messageId,
            seq = json.optLong("q"),
            // 索引里存过名字：JSON null 会被 optString 读成 "null"，统一按"没有"处理，
            // 免得搜索结果里显示 `null：消息内容`。
            senderId = json.optString("s").takeUnless { it == "null" }.orEmpty(),
            senderName = json.optString("n").takeUnless { it == "null" }.orEmpty(),
            createdAtMillis = json.optLong("t"),
            type = runCatching { SearchMessageType.valueOf(json.optString("k", "Text")) }
                .getOrDefault(SearchMessageType.Text),
            text = json.optString("x"),
            digest = json.optString("d"),
        )
        val existing = byMessage[messageId]
        if (existing != null && entries[existing].alive) {
            val previousRoom = entries[existing].roomId
            entries[existing] = entry
            if (previousRoom != roomId) {
                roomOrdinals[previousRoom]?.remove(existing)
                if (roomOrdinals[previousRoom].isNullOrEmpty()) roomOrdinals.remove(previousRoom)
                roomOrdinals.getOrPut(roomId) { LinkedHashSet() }.add(existing)
            }
            postingsDirty = true
            return
        }
        entries.add(entry)
        val ordinal = entries.lastIndex
        byMessage[messageId] = ordinal
        roomOrdinals.getOrPut(roomId) { LinkedHashSet() }.add(ordinal)
        postingsDirty = true
    }

    private fun payloadOf(entry: SearchIndexEntry): ByteArray = JSONObject()
        .put("v", PAYLOAD_VERSION)
        .put("op", "put")
        .put("r", entry.roomId)
        .put("id", entry.messageId)
        .put("q", entry.seq)
        .put("s", entry.senderId)
        .put("n", entry.senderName)
        .put("t", entry.createdAtMillis)
        .put("k", entry.type.name)
        .put("x", entry.text)
        .put("d", entry.digest)
        .toString()
        .toByteArray(Charsets.UTF_8)

    private var stream: DataOutputStream? = null

    private fun appendLocked(op: Int, payload: ByteArray) {
        // AAD binds the record to its position in this file, so the existing
        // frames must be counted before the first append.
        if (!loaded) ensureLoaded()
        val key = key()
        val activeCipher = cipherFor()
        activeCipher.init(Cipher.ENCRYPT_MODE, key)
        val nonce = activeCipher.iv
        activeCipher.updateAAD(aad(op, recordCount))
        val sealed = activeCipher.doFinal(payload)
        val output = stream ?: openStream()
        output.writeByte(op)
        output.writeInt(sealed.size)
        output.write(nonce)
        output.write(sealed)
        recordCount++
        fileEnd += FRAME_HEADER_SIZE + sealed.size
    }

    private fun openStream(): DataOutputStream {
        dir.mkdirs()
        if (!file.exists() || file.length() == 0L) {
            val created = FileOutputStream(file, true)
            created.write(headerBytes())
            created.flush()
            created.close()
            fileEnd = HEADER_SIZE.toLong()
        }
        val opened = DataOutputStream(BufferedOutputStream(FileOutputStream(file, true), 16 * 1024))
        stream = opened
        return opened
    }

    private fun flushStream() {
        runCatching {
            stream?.flush()
            stream?.close()
        }
        stream = null
    }

    private fun compactFileLocked() {
        flushStream()
        val live = entries.filter { it.alive }
        val tmp = File(dir, "${file.name}.tmp")
        dir.mkdirs()
        val previousCount = recordCount
        recordCount = 0
        runCatching {
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp, false), 16 * 1024)).use { output ->
                output.write(headerBytes())
                live.forEach { entry ->
                    val payload = payloadOf(entry)
                    val key = key()
                    val activeCipher = cipherFor()
                    activeCipher.init(Cipher.ENCRYPT_MODE, key)
                    val nonce = activeCipher.iv
                    activeCipher.updateAAD(aad(CHR_PUT, recordCount))
                    val sealed = activeCipher.doFinal(payload)
                    output.writeByte(CHR_PUT)
                    output.writeInt(sealed.size)
                    output.write(nonce)
                    output.write(sealed)
                    recordCount++
                }
            }
            if (file.exists() && !file.delete()) error("cannot replace index")
            if (!tmp.renameTo(file)) error("cannot rename index")
            fileEnd = file.length()
        }.onFailure {
            tmp.delete()
            recordCount = previousCount
        }
    }

    private fun decrypt(op: Int, nonce: ByteArray, ciphertext: ByteArray, index: Int): ByteArray? {
        if (nonce.size != NONCE_SIZE) return null
        return runCatching {
            val activeCipher = cipherFor()
            activeCipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, nonce))
            activeCipher.updateAAD(aad(op, index))
            activeCipher.doFinal(ciphertext)
        }.getOrNull()
    }

    private fun aad(op: Int, index: Int): ByteArray =
        "agss1|$serverId|$accountId|$index|$op".toByteArray(Charsets.UTF_8)

    private fun headerBytes(): ByteArray {
        val header = ByteArray(HEADER_SIZE)
        header[0] = 'A'.code.toByte()
        header[1] = 'G'.code.toByte()
        header[2] = 'S'.code.toByte()
        header[3] = 'X'.code.toByte()
        header[4] = VERSION.toByte()
        header[5] = CHECK_SIZE.toByte()
        keyCheck().copyInto(header, 6)
        return header
    }

    /** First 16 bytes of SHA-256(derivedKey || tag): detects a rotated master key. */
    private fun keyCheck(): ByteArray {
        keyCheckBytes?.let { return it }
        val sha = MessageDigest.getInstance("SHA-256")
        sha.update(key().encoded)
        sha.update("aegis-search-index/check/v1".toByteArray(Charsets.UTF_8))
        val check = sha.digest().copyOf(CHECK_SIZE)
        keyCheckBytes = check
        return check
    }

    private fun cipherFor(): Cipher {
        cipher?.let { return it }
        val created = Cipher.getInstance(TRANSFORMATION)
        cipher = created
        return created
    }

    /**
     * AES-256 key for the rows: HKDF-SHA256 of the master secret kept in
     * [SecretStore]. The master is generated once per install (per account
     * scope) and never leaves the Keystore-sealed store.
     */
    private fun key(): SecretKeySpec {
        derivedKey?.let { return it }
        val masterKeyName = "search_index_master_v1"
        val stored = store.read(masterKeyName)
        val master = if (!stored.isNullOrBlank()) {
            runCatching { stored.hexToBytes() }.getOrNull()?.takeIf { it.size >= 16 }
        } else {
            null
        } ?: run {
            val fresh = ByteArray(32).also { random.nextBytes(it) }
            store.write(masterKeyName, fresh.toHex())
            fresh
        }
        val derived = hkdf(
            ikm = master,
            salt = "aegis-search-index/salt/v1".toByteArray(Charsets.UTF_8),
            info = "aegis-search-index/rows/v1|$serverId|$accountId".toByteArray(Charsets.UTF_8),
        )
        val key = SecretKeySpec(derived, "AES")
        derivedKey = key
        return key
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(info)
        mac.update(0x01.toByte())
        return mac.doFinal().copyOf(32)
    }

    private companion object {
        const val DIR_NAME = "search_index"
        const val VERSION = 1
        const val PAYLOAD_VERSION = 1
        const val CHECK_SIZE = 16
        const val HEADER_SIZE = 6 + CHECK_SIZE
        const val NONCE_SIZE = 12
        const val TAG_BITS = 128
        const val FRAME_HEADER_SIZE = 1 + 4 + NONCE_SIZE
        const val MAX_RECORD_BYTES = 1 shl 20
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val CHR_PUT = 1
        const val CHR_DEL = 2

    }
}

// ---------------------------------------------------------------------------
// Byte / file helpers (file-private: no visibility crosses the module surface).
// ---------------------------------------------------------------------------

/** `search_<server>_<account>.idx`, sanitised to a safe file name. */
private fun searchIndexFileName(serverId: String, accountId: String): String {
    val safe = "${serverId}_${accountId}".replace(Regex("[^A-Za-z0-9._-]"), "_")
    return "search_$safe.idx"
}

private fun readInt(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

private fun String.hexToBytes(): ByteArray {
    val out = ByteArray(length / 2)
    for (position in out.indices) {
        out[position] = ((this[position * 2].digitToInt(16) shl 4) or
            this[position * 2 + 1].digitToInt(16)).toByte()
    }
    return out
}
