// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `randomUuidString()`.
//
// Byte-for-byte what the app called before (`UUID.randomUUID().toString()`), so
// ids already persisted in `ChatSession` drafts and encrypted attachment names
// keep the same format.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import java.util.UUID

actual fun randomUuidString(): String = UUID.randomUUID().toString()
