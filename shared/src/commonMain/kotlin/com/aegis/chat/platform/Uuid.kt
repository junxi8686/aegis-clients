// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// `UUID.randomUUID()` for `ChatSession`'s client message ids, encrypted
// attachment names and backup file names (3 call sites in the Android UI).
//
// A top-level `expect fun` (not an object) because that is how it reads at the
// call site (`randomUuidString()`), and because there is nothing to configure.
// Both actuals are `java.util.UUID` — the version/variant bits are identical to
// what the app produced before phase 3, so ids already stored on disk and in
// flight stay valid.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

/** A random (v4) UUID in canonical lower-case `8-4-4-4-12` form. */
expect fun randomUuidString(): String
