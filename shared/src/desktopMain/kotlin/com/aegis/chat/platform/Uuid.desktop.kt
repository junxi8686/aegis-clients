// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `randomUuidString()`.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import java.util.UUID

actual fun randomUuidString(): String = UUID.randomUUID().toString()
