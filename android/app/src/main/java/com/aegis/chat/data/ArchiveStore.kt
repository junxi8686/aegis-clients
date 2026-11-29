package com.aegis.chat.data

import android.content.Context

/**
 * 会话归档状态的持久化（0.1.x 之前只放在内存里 → 关掉 App 就丢，
 * 归档的会话重新冒出来）。
 *
 * 按 (serverId, accountId) 分桶：不同账号/服务器互不影响。
 * 存的是 roomId 集合，SharedPreferences 的 StringSet。
 */
class ArchiveStore(context: Context, namespace: String) {

    private val prefs = context.applicationContext
        .getSharedPreferences("aegis_archive", Context.MODE_PRIVATE)

    private val key = "archived:$namespace"

    fun load(): Set<String> =
        prefs.getStringSet(key, emptySet())?.toSet().orEmpty()

    fun save(ids: Collection<String>) {
        prefs.edit().putStringSet(key, ids.toSet()).apply()
    }
}
