package com.aegis.chat.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Back-navigation policy (user-reported bug): Home must go to the server list,
 * only the server list root exits the app.
 */
class NavigationPolicyTest {

    @Test
    fun serverListRootExitsTheApp() {
        assertEquals(BackAction.ExitApp, NavigationPolicy.backAction(atServers = true, backStackSize = 0))
    }

    @Test
    fun homeRootGoesBackToTheServerListInsteadOfExiting() {
        assertEquals(
            BackAction.ShowServers,
            NavigationPolicy.backAction(atServers = false, backStackSize = 0),
        )
    }

    @Test
    fun secondaryScreensPopOneLevelAtATime() {
        assertEquals(
            BackAction.PopBackStack,
            NavigationPolicy.backAction(atServers = false, backStackSize = 3),
        )
        // Even with history, the server list itself behaves as the root.
        assertEquals(
            BackAction.PopBackStack,
            NavigationPolicy.backAction(atServers = true, backStackSize = 1),
        )
    }
}
