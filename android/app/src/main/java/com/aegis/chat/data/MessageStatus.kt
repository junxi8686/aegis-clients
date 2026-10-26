package com.aegis.chat.data

/**
 * Delivery state of a message sent from this device.
 *
 * The server has no delivery receipts, so this only describes the local REST
 * call: [Pending] while the POST is in flight, [Sent] after the server returned
 * the persisted message, [Failed] when the call failed and can be retried with
 * the same `clientMsgId`.
 */
enum class MessageStatus { Sent, Pending, Failed }
