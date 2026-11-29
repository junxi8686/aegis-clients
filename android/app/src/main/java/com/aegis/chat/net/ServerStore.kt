package com.aegis.chat.net

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/** One account logged into a server. The token is the only secret kept locally. */
data class StoredAccount(
    val id: String,
    val nickname: String,
    val token: String,
    val lastUsed: String,
) {
    val isLoggedIn: Boolean get() = token.isNotBlank()
}

/**
 * One self-hosted server remembered on this device:
 * `{id, baseUrl, name, fingerprint?, accounts:[{id,nickname,token,lastUsed}], activeAccount}`.
 */
data class StoredServer(
    val id: String,
    val baseUrl: String,
    val name: String,
    val fingerprint: String? = null,
    val accounts: List<StoredAccount> = emptyList(),
    val activeAccountId: String? = null,
) {
    /** Active account, falling back to the first one if the id went stale. */
    val activeAccount: StoredAccount?
        get() = accounts.firstOrNull { it.id == activeAccountId } ?: accounts.firstOrNull()

    fun account(accountId: String?): StoredAccount? =
        accounts.firstOrNull { it.id == accountId } ?: activeAccount

    val isLoggedIn: Boolean get() = accounts.any { it.isLoggedIn }
}

/**
 * Local persistence for the server list, backed by SharedPreferences holding
 * one JSON array. It is deliberately the *only* local state: on a fresh install
 * [list] is empty, so the app opens on the "add a server" empty state instead of
 * demo content.
 *
 * Every mutator writes immediately and returns the new list, so the Compose
 * state and disk stay in sync without a second read.
 */
class ServerStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** All remembered servers, oldest first. Empty on first launch. */
    fun list(): List<StoredServer> {
        val raw = prefs.getString(KEY_SERVERS, null) ?: return emptyList()
        return decode(raw)
    }

    fun saveAll(servers: List<StoredServer>): List<StoredServer> {
        prefs.edit().putString(KEY_SERVERS, encode(servers).toString()).apply()
        return servers
    }

    fun find(serverId: String?): StoredServer? =
        list().firstOrNull { it.id == serverId }

    fun findByBaseUrl(baseUrl: String): StoredServer? =
        list().firstOrNull { it.baseUrl == baseUrl }

    /** Adds or replaces the server with the same id. */
    fun upsert(server: StoredServer): List<StoredServer> {
        val current = list()
        val existing = current.indexOfFirst { it.id == server.id }
        val next = if (existing >= 0) {
            current.toMutableList().also { it[existing] = server }
        } else {
            current + server
        }
        return saveAll(next)
    }

    /** Logs in [account], creating the server if it is new. */
    fun saveSession(
        server: StoredServer?,
        baseUrl: String,
        serverName: String,
        account: StoredAccount,
    ): List<StoredServer> {
        val current = list()
        val existing = server ?: current.firstOrNull { it.baseUrl == baseUrl }
        val resolvedId = existing?.id ?: newServerId()
        val accounts = (existing?.accounts.orEmpty().filterNot { it.id == account.id }) + account
        val updated = StoredServer(
            id = resolvedId,
            baseUrl = baseUrl,
            name = serverName.ifBlank { existing?.name ?: baseUrl },
            fingerprint = existing?.fingerprint,
            accounts = accounts,
            activeAccountId = account.id,
        )
        return upsert(updated)
    }

    fun setActiveAccount(serverId: String, accountId: String): List<StoredServer> {
        val current = list()
        return saveAll(
            current.map {
                if (it.id == serverId) it.copy(activeAccountId = accountId) else it
            },
        )
    }

    /**
     * Last server/account pair that was active, used to restore straight into
     * Home on a cold start. Stored separately so it survives server removal or
     * reordering; the account token itself still decides whether Home or the
     * password screen is shown.
     */
    fun lastActiveServerId(): String? =
        prefs.getString(KEY_LAST_SERVER, null)?.takeIf { it.isNotBlank() }

    fun setLastActiveServerId(serverId: String?) {
        prefs.edit().apply {
            if (serverId.isNullOrBlank()) remove(KEY_LAST_SERVER) else putString(KEY_LAST_SERVER, serverId)
        }.apply()
    }

    /** Removes the server and every account/token stored for it. */
    fun remove(serverId: String): List<StoredServer> =
        saveAll(list().filterNot { it.id == serverId })

    fun rename(serverId: String, name: String): List<StoredServer> {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return list()
        return saveAll(list().map { if (it.id == serverId) it.copy(name = trimmed) else it })
    }

    /**
     * Removes one account after account deletion: its token/profile/cache are
     * gone. The server entry is dropped entirely when it was the last account.
     */
    fun removeAccount(serverId: String, accountId: String): List<StoredServer> {
        val current = list()
        val server = current.firstOrNull { it.id == serverId } ?: return current
        val remaining = server.accounts.filterNot { it.id == accountId }
        if (remaining.isEmpty()) {
            return saveAll(current.filterNot { it.id == serverId })
        }
        return saveAll(
            current.map {
                if (it.id != serverId) {
                    it
                } else {
                    it.copy(
                        accounts = remaining,
                        activeAccountId = remaining.firstOrNull()?.id,
                    )
                }
            },
        )
    }

    /** "Log out": invalidate the local token but keep the account entry to re-login. */
    fun clearToken(serverId: String, accountId: String): List<StoredServer> {
        val current = list()
        return saveAll(
            current.map { server ->
                if (server.id != serverId) {
                    server
                } else {
                    server.copy(
                        accounts = server.accounts.map {
                            if (it.id == accountId) it.copy(token = "") else it
                        },
                    )
                }
            },
        )
    }

    /**
     * After a successful `PATCH /users/me`: keeps the login token but stores the
     * new nickname, so the account list and profile header show it after restart.
     */
    fun renameAccount(serverId: String, accountId: String, nickname: String): List<StoredServer> {
        val trimmed = nickname.trim()
        if (trimmed.isEmpty()) return list()
        return saveAll(
            list().map { server ->
                if (server.id != serverId) {
                    server
                } else {
                    server.copy(
                        accounts = server.accounts.map {
                            if (it.id == accountId) it.copy(nickname = trimmed) else it
                        },
                    )
                }
            },
        )
    }

    fun newServerId(): String = "s_" + UUID.randomUUID().toString().take(8)

    /**
     * Stable per-install device id, sent to `POST /auth/register|login` so the
     * server's `GET /devices` list can group this phone's sessions instead of
     * creating a fresh "未命名设备" on every login. Generated once, then reused.
     */
    fun deviceId(): String {
        prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val generated = "d_" + UUID.randomUUID().toString().replace("-", "").take(12)
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    // -- JSON -----------------------------------------------------------------

    private fun encode(servers: List<StoredServer>): JSONArray = JSONArray().apply {
        servers.forEach { server ->
            put(
                JSONObject().apply {
                    put("id", server.id)
                    put("baseUrl", server.baseUrl)
                    put("name", server.name)
                    server.fingerprint?.let { put("fingerprint", it) }
                    put("activeAccount", server.activeAccountId ?: JSONObject.NULL)
                    put(
                        "accounts",
                        JSONArray().apply {
                            server.accounts.forEach { account ->
                                put(
                                    JSONObject().apply {
                                        put("id", account.id)
                                        put("nickname", account.nickname)
                                        put("token", account.token)
                                        put("lastUsed", account.lastUsed)
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }
    }

    private fun decode(raw: String): List<StoredServer> {
        val parsed = try {
            JSONArray(raw)
        } catch (_: JSONException) {
            // A corrupt store must not brick the app; start clean instead.
            return emptyList()
        }
        val result = ArrayList<StoredServer>(parsed.length())
        for (index in 0 until parsed.length()) {
            val item = parsed.optJSONObject(index) ?: continue
            val baseUrl = item.optString("baseUrl", "")
            if (baseUrl.isBlank()) continue
            val accounts = ArrayList<StoredAccount>()
            val accountsArray = item.optJSONArray("accounts")
            if (accountsArray != null) {
                for (i in 0 until accountsArray.length()) {
                    val account = accountsArray.optJSONObject(i) ?: continue
                    accounts.add(
                        StoredAccount(
                            id = account.optString("id", account.optString("nickname", "")),
                            nickname = account.optString("nickname", ""),
                            token = account.optString("token", ""),
                            lastUsed = account.optString("lastUsed", ""),
                        ),
                    )
                }
            }
            val active = if (item.isNull("activeAccount")) {
                null
            } else {
                item.optString("activeAccount", "")
            }
            result.add(
                StoredServer(
                    id = item.optString("id", "s_$index"),
                    baseUrl = baseUrl,
                    // `optString` 对 JSON null 会给字面量 "null"：服务器名不能显示成 null。
                    name = item.optString("name")
                        .takeUnless { it == "null" || it.isBlank() }
                        ?: baseUrl,
                    fingerprint = if (item.isNull("fingerprint")) null else item.optText("fingerprint"),
                    accounts = accounts,
                    activeAccountId = active,
                ),
            )
        }
        return result
    }

    private companion object {
        const val PREFS_NAME = "chatui_servers"
        const val KEY_SERVERS = "servers"
        const val KEY_DEVICE_ID = "deviceId"
        const val KEY_LAST_SERVER = "lastActiveServer"
    }
}
