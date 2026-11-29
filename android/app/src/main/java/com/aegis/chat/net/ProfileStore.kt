package com.aegis.chat.net

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Per-account profile extras: the locally picked avatar file path, the server
 * avatar (`avatarId` / `avatarUrl` from `PATCH /users/me`) and the bio.
 *
 * The avatar bytes live in app-private storage (`files/avatars/…jpg`) and only
 * the path is kept in SharedPreferences, so the picture survives restarts
 * without any storage permission or persistent-URI bookkeeping. The local file
 * is the offline fallback: when the server has an avatar, `avatarId` /
 * `avatarUrl` are what every other account renders.
 */
class ProfileStore(context: Context) {

    data class Profile(
        val avatarPath: String?,
        val bio: String,
        /** Server upload id of the avatar (`PATCH /users/me {avatarId}`). */
        val avatarId: String? = null,
        /** Server-built `/api/v1/uploads/:id` URL for the same avatar. */
        val avatarUrl: String? = null,
    )

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun get(serverId: String, accountId: String): Profile {
        val all = read()
        val item = all.optJSONObject(key(serverId, accountId))
        return Profile(
            avatarPath = item?.optString("avatar")?.takeIf { it.isNotBlank() },
            // 本机存的简介：JSON null 曾被写成字面量 "null"（资料页会显示出来）。
            bio = item?.optString("bio")?.takeUnless { it == "null" }.orEmpty(),
            avatarId = item?.optString("avatarId")?.takeIf { it.isNotBlank() },
            avatarUrl = item?.optString("avatarUrl")?.takeIf { it.isNotBlank() },
        )
    }

    /** Keeps the server avatar fields untouched (the local file is only a fallback). */
    fun setAvatar(serverId: String, accountId: String, path: String?): Profile {
        val profile = get(serverId, accountId)
        write(serverId, accountId, profile.copy(avatarPath = path))
        return profile.copy(avatarPath = path)
    }

    /** Records the server-side avatar after a successful `PATCH /users/me`. */
    fun setServerAvatar(
        serverId: String,
        accountId: String,
        avatarId: String?,
        avatarUrl: String?,
    ): Profile {
        val profile = get(serverId, accountId)
        val next = profile.copy(avatarId = avatarId, avatarUrl = avatarUrl)
        write(serverId, accountId, next)
        return next
    }

    fun setBio(serverId: String, accountId: String, bio: String): Profile {
        val profile = get(serverId, accountId).copy(bio = bio)
        write(serverId, accountId, profile)
        return profile
    }

    /** Destination file for a new avatar; always inside app-private storage. */
    fun avatarFile(serverId: String, accountId: String): File {
        val dir = File(appContext.filesDir, "avatars").apply { mkdirs() }
        val safe = "${serverId}_${accountId}".replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(dir, "avatar_$safe.jpg")
    }

    private fun write(serverId: String, accountId: String, profile: Profile) {
        val all = read()
        val item = JSONObject()
        item.put("avatar", profile.avatarPath ?: "")
        item.put("bio", profile.bio)
        item.put("avatarId", profile.avatarId ?: "")
        item.put("avatarUrl", profile.avatarUrl ?: "")
        all.put(key(serverId, accountId), item)
        prefs.edit().putString(KEY_PROFILES, all.toString()).apply()
    }

    private fun read(): JSONObject {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: JSONException) {
            JSONObject()
        }
    }

    private fun key(serverId: String, accountId: String): String = "$serverId/$accountId"

    private companion object {
        const val PREFS_NAME = "chatui_profiles"
        const val KEY_PROFILES = "profiles"
    }
}
