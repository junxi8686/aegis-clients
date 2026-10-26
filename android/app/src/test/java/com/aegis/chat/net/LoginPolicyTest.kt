package com.aegis.chat.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Login semantics: a saved token logins without a password; an explicit logout
 * clears it so the next attempt must ask for the password; switching accounts
 * keeps the other tokens.
 */
class LoginPolicyTest {

    private fun account(token: String, id: String = "u_1") =
        StoredAccount(id = id, nickname = "阿澈", token = token, lastUsed = "刚刚")

    @Test
    fun savedTokenMeansDirectLogin() {
        assertEquals(LoginPolicy.Mode.DirectToken, LoginPolicy.modeFor(account("tok_1")))
        assertEquals(LoginPolicy.Mode.DirectToken, LoginPolicy.modeForToken("tok_1"))
    }

    @Test
    fun blankOrMissingTokenRequiresPassword() {
        assertEquals(LoginPolicy.Mode.PasswordRequired, LoginPolicy.modeFor(account("")))
        assertEquals(LoginPolicy.Mode.PasswordRequired, LoginPolicy.modeFor(null))
        assertEquals(LoginPolicy.Mode.PasswordRequired, LoginPolicy.modeForToken(""))
        assertEquals(LoginPolicy.Mode.PasswordRequired, LoginPolicy.modeForToken(null))
    }

    @Test
    fun chooserLabelsExplainWhichAccountsArePasswordFree() {
        val direct = LoginPolicy.accountSubtitle(account("tok_1"), lastUsed = "昨天")
        val loggedOut = LoginPolicy.accountSubtitle(account(""), lastUsed = "昨天")
        assertEquals(true, direct.contains("直接登录"))
        assertEquals(true, direct.contains("免密"))
        assertEquals(true, loggedOut.contains("需重新登录"))
    }

    @Test
    fun logoutClearsOnlyThatAccountsTokenSoItMustAskAgain() {
        val server = StoredServer(
            id = "s_1",
            baseUrl = "http://127.0.0.1:18080",
            name = "home",
            accounts = listOf(
                account("tok_main", id = "u_1"),
                account("tok_alt", id = "u_2"),
            ),
            activeAccountId = "u_1",
        )
        val afterLogout = server.copy(
            accounts = server.accounts.map {
                if (it.id == "u_1") it.copy(token = "") else it
            },
        )
        assertEquals(LoginPolicy.Mode.PasswordRequired, LoginPolicy.modeFor(afterLogout.accounts[0]))
        assertEquals(LoginPolicy.Mode.DirectToken, LoginPolicy.modeFor(afterLogout.accounts[1]))
        // Cold start skips the logged-out account and restores the still-valid one.
        val restored = LoginPolicy.restoreAccount(afterLogout, lastActiveAccountId = "u_1")
        assertEquals("u_2", restored?.id)
    }

    @Test
    fun coldStartWithoutTokensStaysOnTheServerList() {
        val server = StoredServer(
            id = "s_1",
            baseUrl = "http://127.0.0.1:18080",
            name = "home",
            accounts = listOf(account("")),
        )
        assertNull(LoginPolicy.restoreAccount(server, lastActiveAccountId = null))
        assertNull(LoginPolicy.restoreAccount(null, lastActiveAccountId = "u_1"))
    }

    @Test
    fun restorePrefersTheLastActiveAccount() {
        val server = StoredServer(
            id = "s_1",
            baseUrl = "http://127.0.0.1:18080",
            name = "home",
            accounts = listOf(
                account("tok_main", id = "u_1"),
                account("tok_alt", id = "u_2"),
            ),
            activeAccountId = "u_1",
        )
        assertEquals("u_2", LoginPolicy.restoreAccount(server, "u_2")?.id)
        // Stale id falls back to the first logged-in account.
        assertEquals("u_1", LoginPolicy.restoreAccount(server, "u_gone")?.id)
    }
}
