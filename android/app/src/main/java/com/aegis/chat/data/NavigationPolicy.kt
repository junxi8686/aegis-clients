package com.aegis.chat.data

/** What the system back gesture/button should do on the current screen. */
enum class BackAction {
    /** The server list is the root: leave the app. */
    ExitApp,

    /** Show the server list (Home is not the root). */
    ShowServers,

    /** One level up inside the app. */
    PopBackStack,
}

/**
 * Pure navigation-back policy, extracted from MainActivity so the exact user
 * complaint ("Home back exits the app") is unit-testable:
 *
 *  - server list root            -> exit the app;
 *  - Home root                   -> server list (NOT exit);
 *  - any screen with history     -> pop one level;
 *  - any other root              -> server list.
 */
object NavigationPolicy {

    fun backAction(atServers: Boolean, backStackSize: Int): BackAction = when {
        backStackSize > 0 -> BackAction.PopBackStack
        atServers -> BackAction.ExitApp
        else -> BackAction.ShowServers
    }
}
