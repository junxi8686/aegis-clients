package com.aegis.chat.net

/**
 * Shared setup for the opt-in live tests.
 *
 * Since backend 1.3.0 `POST /rooms/dm` is friend-gated (`403 NOT_FRIENDS`), so
 * every live suite that opens a DM between two fresh accounts must first send a
 * friend-verification request and accept it — exactly what two real users do.
 */
object LiveTestSupport {

    /** Sends a verification request A -> B and accepts it from B's side. */
    suspend fun becomeFriends(
        apiA: ApiClient,
        apiB: ApiClient,
        nicknameA: String,
        nicknameB: String,
        message: String = "自动联调：请通过",
    ) {
        val request = apiA.sendFriendRequest(nicknameB, message)
        val incoming = apiB.friendRequests("in")
        val pending = incoming.firstOrNull { it.id == request.id }
            ?: error("friend request ${request.id} not visible to $nicknameB")
        apiB.acceptFriendRequest(pending.id)
        check(apiA.friends().any { it.nickname.equals(nicknameB, ignoreCase = true) }) {
            "friendship $nicknameA <-> $nicknameB was not established"
        }
        check(apiB.friends().any { it.nickname.equals(nicknameA, ignoreCase = true) }) {
            "friendship $nicknameB <-> $nicknameA was not visible to B"
        }
        println("LIVE friends -> $nicknameA <-> $nicknameB accepted")
    }
}
