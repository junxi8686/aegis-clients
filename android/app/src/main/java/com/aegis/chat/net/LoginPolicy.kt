package com.aegis.chat.net

/**
 * Login semantics for a saved account (unit-tested, Android-free).
 *
 * The user-visible rules:
 *  - a token that is still present (never logged out, or another account in the
 *    list) restores the session without asking for the password;
 *  - the explicit "退出登录" action clears that account's token, so the next tap
 *    must go through the password screen — being saved in the list is not
 *    enough to log in again;
 *  - a missing/blank token (e.g. an expired session was cleared) always asks
 *    for the password.
 */
object LoginPolicy {

    enum class Mode {
        /** Local token exists: enter Home straight away (validated in background). */
        DirectToken,

        /** No usable token: show the password screen. */
        PasswordRequired,
    }

    fun modeFor(account: StoredAccount?): Mode =
        if (account?.isLoggedIn == true) Mode.DirectToken else Mode.PasswordRequired

    fun modeForToken(token: String?): Mode =
        if (!token.isNullOrBlank()) Mode.DirectToken else Mode.PasswordRequired

    /** Label for the account chooser row. */
    fun accountSubtitle(account: StoredAccount, lastUsed: String): String =
        accountSubtitle(loggedIn = account.isLoggedIn, lastUsed = lastUsed)

    /** Label for the chooser row when only the persisted flag is available. */
    fun accountSubtitle(loggedIn: Boolean, lastUsed: String): String =
        if (loggedIn) {
            "直接登录 · 免密恢复 · 上次登录：$lastUsed"
        } else {
            "需重新登录 · 上次登录：$lastUsed"
        }

    /**
     * Picks the account to restore on a cold start: the last active account when
     * it still has a token, otherwise any still-logged-in account of that
     * server, otherwise null (the server list / password screen stays visible).
     */
    fun restoreAccount(server: StoredServer?, lastActiveAccountId: String?): StoredAccount? {
        if (server == null) return null
        val preferred = server.accounts.firstOrNull { it.id == lastActiveAccountId }
            ?.takeIf { it.isLoggedIn }
        return preferred ?: server.accounts.firstOrNull { it.isLoggedIn }
    }
}
