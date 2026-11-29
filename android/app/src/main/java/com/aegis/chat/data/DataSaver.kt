package com.aegis.chat.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 低带宽模式的客户端策略（task-47 客户端部分 6–10）。
 *
 * **低带宽模式是服务器端的开关**（服主在服务器设置里切换，`PUT /admin/settings
 * {lowBandwidth}`），客户端只跟随、不自己发明：服务器在 `/server/info` 回
 * `lowBandwidth`，客户端据此把会话列表切到 `?compact=1`、分页降到 [PAGE_SAVER]、
 * WS 连接带 `?coalesce=1`。普通成员只能看到状态，不能改。
 *
 * 客户端自己的两个策略跟服务器无关，留在这里：
 *  - [wifiOnlyMedia]：设置 → 通用 → 仅 Wi-Fi 下载媒体（默认开）。蜂窝网络下媒体
 *    不自动下载，点了才下（[shouldLoadMedia]）；
 *  - [pageSize]：没开低带宽模式时按最近一次请求 RTT 自适应（>1.5s → 30、
 *    <300ms → 100）。开了低带宽模式就固定 30。
 *
 * 配套的纯工具也在本文件：
 *  - [RequestCoalescer]：200ms 内的同类请求合并（滚动分页连点只会发一次）；
 *  - [RefreshBackoff]：`/rooms` 刷新失败指数退避，不再每 5 秒重试；
 *  - [validators]：`ETag` 缓存，配合 `ApiClient.roomsIfChanged()` 走 304；
 *  - [decodeSampled]：列表/气泡先按 [THUMB_MAX_SIDE_PX] 解码小图（inSampleSize）。
 *
 * 低带宽状态是 Compose 可观察的（`mutableStateOf`），服务器一改，界面立刻跟随。
 */
object DataSaver {

    private const val PREFS_NAME = "aegis_data_saver"
    private const val KEY_WIFI_ONLY_MEDIA = "wifiOnlyMedia"

    /** 首次进房间拉多少条历史：低带宽模式 30，正常 50。 */
    const val PAGE_SAVER = 30
    const val PAGE_DEFAULT = 50
    const val PAGE_FAST = 100

    /** RTT 阈值：慢网 30 条一页，快网 100 条一页。 */
    const val SLOW_RTT_MS = 1_500L
    const val FAST_RTT_MS = 300L

    /** 列表/气泡里的小图解码上限（长边像素）。原图上传前另按 1600 压缩。 */
    const val THUMB_MAX_SIDE_PX = 720

    /** 同类请求的合并窗口（task-47 第 7 条）。 */
    const val COALESCE_WINDOW_MS = 200L

    private var appContext: Context? = null
    private var prefs: android.content.SharedPreferences? = null

    private val lowBandwidthState = mutableStateOf(false)
    private val wifiOnlyState = mutableStateOf(true)

    /**
     * 服务器是否开了低带宽模式（只读：服主在服务器设置里切，客户端跟随）。
     *
     * 来源是 `/server/info.lowBandwidth`（登录/刷新时写入），本机不持久化：
     * 服务器一关就立刻回到普通模式，不会因为上次的值把列表一直卡在 compact。
     */
    val lowBandwidth: Boolean
        get() = lowBandwidthState.value

    /**
     * 由 `/server/info` 的 `lowBandwidth` 写入（登录/刷新各一次）。
     *
     * 属性本身只读：若保留 `private set`，它的 setter 会和这里的方法名撞成同一个
     * JVM 签名（`setLowBandwidth(Z)V`）。
     */
    fun setLowBandwidth(value: Boolean) {
        lowBandwidthState.value = value
    }

    /** 仅 Wi-Fi 下载媒体（默认开）。蜂窝网络下媒体不自动下，点了才下。 */
    var wifiOnlyMedia: Boolean
        get() = wifiOnlyState.value
        private set(value) {
            wifiOnlyState.value = value
        }

    /** 本次进程内「用户主动点了要下载」的附件（蜂窝网络下点一下才下）。 */
    private val requestedMedia = mutableSetOf<String>()

    /** ETag / If-None-Match 的本机缓存（进程内，最多 [HttpValidatorCache.MAX_ENTRIES] 条）。 */
    val validators: HttpValidatorCache = HttpValidatorCache()

    /** 设置页/主界面共用：幂等，可反复调用。 */
    fun attach(context: Context) {
        val app = context.applicationContext
        if (appContext === app) return
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        wifiOnlyMedia = prefs?.getBoolean(KEY_WIFI_ONLY_MEDIA, true) ?: true
    }

    fun setWifiOnlyMedia(context: Context, value: Boolean) {
        attach(context)
        wifiOnlyMedia = value
        prefs?.edit()?.putBoolean(KEY_WIFI_ONLY_MEDIA, value)?.apply()
    }

    // -- 分页 -----------------------------------------------------------------

    /**
     * 一页拉多少条：服务器开了低带宽模式就固定 [PAGE_SAVER]；否则按最近一次 RTT 自适应。
     *
     * [lastRttMillis] 为 null（还没发过请求 / 老调用方）→ [PAGE_DEFAULT]。
     */
    fun pageSize(lastRttMillis: Long? = null, lowBandwidthMode: Boolean = lowBandwidth): Int {
        if (lowBandwidthMode) return PAGE_SAVER
        val rtt = lastRttMillis ?: return PAGE_DEFAULT
        return when {
            rtt > SLOW_RTT_MS -> PAGE_SAVER
            rtt < FAST_RTT_MS -> PAGE_FAST
            else -> PAGE_DEFAULT
        }
    }

    /** 首次进入会话先拉多少条（低带宽模式 30，正常 50）。 */
    fun initialHistoryLimit(lowBandwidthMode: Boolean = lowBandwidth): Int =
        if (lowBandwidthMode) PAGE_SAVER else PAGE_DEFAULT

    /** 会话列表要不要走 `GET /rooms?compact=1`（不带 members）。 */
    fun compactRoomList(lowBandwidthMode: Boolean = lowBandwidth): Boolean = lowBandwidthMode

    // -- 媒体 -----------------------------------------------------------------

    /**
     * 当前网络是不是不计流量的那条（Wi-Fi / 以太网）。
     *
     * VPN 也算「不计流量的那条以外」——真正翻墙时多数人走的是 Wi-Fi，按 VPN
     * 直接禁止下载反而误伤，所以 VPN 按允许处理。读不到网络信息时同样放行：
     * 省流量的默认值不能把功能弄坏。
     */
    fun onWifi(context: Context): Boolean {
        val manager = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        return runCatching {
            val active = manager.activeNetwork ?: return@runCatching true
            val caps = manager.getNetworkCapabilities(active) ?: return@runCatching true
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }.getOrDefault(true)
    }

    /**
     * 现在能不能自动下载媒体（不看单条附件是否被点过）。
     *
     * 只看本机网络：开了「仅 Wi-Fi 下载媒体」时，蜂窝网络不自动下。低带宽模式是
     * 服务器为了省**上行/带宽**的开关，它不禁止用户看自己收的图，所以不在这里拦。
     */
    fun mediaAutoDownloadAllowed(context: Context): Boolean {
        if (!wifiOnlyMedia) return true
        return onWifi(context)
    }

    /** 用户点了某个附件 → 这一次允许下载，即便当前是蜂窝网络。 */
    fun requestMedia(attachmentId: String) {
        if (attachmentId.isNotBlank()) requestedMedia.add(attachmentId)
    }

    fun isMediaRequested(attachmentId: String): Boolean = attachmentId.isNotBlank() && attachmentId in requestedMedia

    /** 离开会话/退出登录时清掉点开记录，避免内存里越攒越多。 */
    fun clearMediaRequests() {
        requestedMedia.clear()
    }

    /**
     * 这一张图现在要不要下载：自动策略放行，或者用户点过它。
     *
     * 界面层拿到 false 就画占位（点击 → [requestMedia] 后重新加载），
     * 语音/文件同理（它们不走缩略图，只看这个判断）。
     */
    fun shouldLoadMedia(context: Context, attachmentId: String): Boolean =
        isMediaRequested(attachmentId) || mediaAutoDownloadAllowed(context)

    // -- 图片解码 -------------------------------------------------------------

    /**
     * 按 [maxSidePx] 解码一张小图（`BitmapFactory.inSampleSize`）。
     *
     * 服务端没有缩略图能力，所以列表/气泡里的图先按长边 [THUMB_MAX_SIDE_PX] 解码，
     * 需要看大图时再单独下原图。内存占用随 inSampleSize 成平方下降，弱网机器上
     * 这一步比省流量更重要。
     */
    fun decodeSampled(bytes: ByteArray, maxSidePx: Int = THUMB_MAX_SIDE_PX): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxSidePx > 0 && longest / (sample * 2) >= maxSidePx) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }.getOrNull()
    }
}

/**
 * 200ms 内的同类请求合并（task-47 第 7 条：滚动分页）。
 *
 * 两件事分开做，都是纯逻辑、可单测：
 *  - **在飞合并**：同一个 key 已经有请求在跑，后来的直接等它的结果，不发第二次；
 *  - **结果复用**：同一个 key 刚在 [windowMillis] 内成功过，直接用那次的结果。
 *
 * key 里要带上「房间 + 方向 + 游标」：不同游标是不同页，本来就不该合并。
 */
class RequestCoalescer(
    private val windowMillis: Long = DataSaver.COALESCE_WINDOW_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {

    private val mutex = Mutex()
    private val inFlight = mutableMapOf<String, Deferred<Any?>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var lastKey: String = ""
    private var lastAt: Long = 0L
    private var lastValue: Any? = null

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> run(key: String, block: suspend () -> T): T {
        // 不在 withLock 的 lambda 里做非局部 return（少一层语法风险），
        // 命中「刚成功过的同一个 key」时先把值搬出来，锁外再返回。
        var reused: Any? = null
        var reuseHit = false
        val existing = mutex.withLock {
            val now = clock()
            if (key.isNotEmpty() && key == lastKey && lastValue != null && now - lastAt <= windowMillis) {
                reused = lastValue
                reuseHit = true
                null
            } else {
                inFlight[key]
            }
        }
        if (reuseHit) return reused as T
        if (existing != null) return existing.await() as T
        val deferred = scope.async {
            val value = block()
            mutex.withLock {
                lastKey = key
                lastAt = clock()
                lastValue = value
            }
            value
        }
        mutex.withLock { inFlight[key] = deferred }
        return try {
            deferred.await() as T
        } finally {
            mutex.withLock { if (inFlight[key] === deferred) inFlight.remove(key) }
        }
    }

    /** 强制下一次请求重新发（刷新、错误重试）。 */
    suspend fun invalidate() {
        mutex.withLock {
            lastKey = ""
            lastValue = null
            lastAt = 0L
        }
    }
}

/**
 * `/rooms` 刷新失败后的退避（task-47 第 7 条）。
 *
 * 旧实现固定每 5 秒重试一次：服务器挂了/网断了，一晚上能白烧几十兆。现在是
 * 5s → 10s → 20s → 40s → 80s → 160s → 300s 封顶，成功一次立刻归零。
 */
object RefreshBackoff {

    const val BASE_MS = 5_000L
    const val MAX_MS = 300_000L

    /** 第 [attempt] 次连续失败后等多久（attempt 从 1 开始）。 */
    fun delayMillis(attempt: Int): Long {
        if (attempt <= 1) return BASE_MS
        var delay = BASE_MS
        var remaining = attempt - 1
        while (remaining > 0 && delay < MAX_MS) {
            delay *= 2
            remaining -= 1
        }
        return minOf(delay, MAX_MS)
    }
}

/**
 * `ETag` / `If-None-Match` 的本机缓存（task-47 第 10 条）。
 *
 * 只存「请求 key → ETag」，正文不在这里：304 时调用方继续用自己那份内存数据，
 * 重启后缓存即失效（可接受：一次 304 省的是整份列表的重传）。
 * 上限 [MAX_ENTRIES] 条，按最近最少使用淘汰，内存占用是常数级。
 */
class HttpValidatorCache(private val maxEntries: Int = MAX_ENTRIES) {

    /** accessOrder=true：淘汰最久没被用到的那个 key。 */
    private val entries = LinkedHashMap<String, String>(16, 0.75f, true)

    private val lock = Any()

    fun etagOf(key: String): String? = synchronized(lock) { entries[key] }

    fun store(key: String, etag: String?) {
        if (key.isBlank()) return
        synchronized(lock) {
            if (etag.isNullOrBlank()) {
                entries.remove(key)
            } else {
                entries[key] = etag
                while (entries.size > maxEntries && entries.isNotEmpty()) {
                    entries.remove(entries.keys.first())
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    companion object {
        const val MAX_ENTRIES = 128
    }
}
