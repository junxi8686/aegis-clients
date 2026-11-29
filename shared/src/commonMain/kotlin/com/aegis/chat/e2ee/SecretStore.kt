// ── SHARED (S4 / 第二刀) ─────────────────────────────────────────────────
// Split out of android/app/src/main/java/com/aegis/chat/e2ee/SecretStore.kt
// (41 lines, sha1 763d6f36…). The interface + the in-memory implementation move
// here; `KeystoreSecretStore` stays in `android/` because it needs
// `android.security.keystore.*` (see §2 of /tmp/NOTES-shared-s4-crypto.md).
//
// Same package (`com.aegis.chat.e2ee`), same symbol names, so the 12 files and
// 39 construction sites that use `SecretStore` / `MemorySecretStore` need no
// import change at all.
//
// `@Synchronized` does not exist in commonMain (`kotlin.synchronized` is a
// JVM-only extension over `java.lang.Object`). The replacement is a lock-free
// copy-on-write map swapped with a compare-and-set from the stdlib's
// `kotlin.concurrent.atomics` — see the class KDoc for why this and not
// `Mutex`/`atomicfu`.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.e2ee

// `kotlin.concurrent.atomics` is a **common** stdlib API since Kotlin 2.1
// (`@ExperimentalAtomicApi expect class AtomicReference<T>(value: T)` with
// `load` / `store` / `compareAndSet` / `exchange`), so it is a first-class
// commonMain citizen — verified against this build's own toolchain: stdlib
// 2.3.21 ships `kotlin/concurrent/atomics/{atomics.kotlin_builtins,AtomicsKt…}`
// and publishes the `-all` metadata jar as its `metadataApiElements` variant.
// On both targets of this module it lowers to
// `java.util.concurrent.atomic.AtomicReference` (API 1 on Android), which is a
// real CAS, not a coarser lock.
//
// Wildcard import on purpose: `load`/`store`/`compareAndSet` are declared
// members of the expect class but resolved as extensions on the JVM mapping, so
// importing the package keeps this file correct under either shape.
import kotlin.concurrent.atomics.*

/**
 * Tiny string key/value persistor for E2EE secret material (identity keysets and
 * room keys). Kept abstract so the E2EE layer stays Android-free and can be
 * unit-tested on the JVM with [MemorySecretStore].
 *
 * Production uses `KeystoreSecretStore` (android source set), which encrypts
 * every value with an AES-GCM key held in the Android Keystore.
 *
 * The methods are intentionally **blocking** (not `suspend`): callers are
 * ordinary synchronous code paths in the crypto layer, and making the contract
 * suspending to buy a lock inside a test double would force `suspend` onto
 * `E2eeAccount.load/save/clearStoredIdentity`, `AegisBackup` and ~39 test call
 * sites — a signature change with no behavioural benefit. Thread-safety is a
 * property of the *implementation*, not of this interface.
 */
interface SecretStore {

    fun read(key: String): String?

    fun write(key: String, value: String)

    fun delete(key: String)
}

/**
 * In-memory [SecretStore] for unit tests and for "fresh device" simulations.
 *
 * **Thread-safe, lock-free.** The original Android copy annotated the three
 * methods with `@Synchronized` over a `LinkedHashMap`. commonMain has no
 * `synchronized`, and the two usual substitutes both cost more than this class
 * is worth:
 *
 *  - `kotlinx.coroutines.sync.Mutex` can only be locked from a `suspend`
 *    function, so it forces the *interface* to become suspending (whose ripple
 *    is described above);
 *  - `kotlinx.atomicfu` needs the compiler plugin plus a new artifact in
 *    `shared/build.gradle.kts`, and this build deliberately pins every plugin to
 *    the versions already in the workspace cache.
 *
 * So the map is treated as **immutable**: every mutation copies it and installs
 * the copy with `compareAndSet`, retrying on a lost race. That gives exactly the
 * guarantee the `@Synchronized` gave (no torn reads, no lost updates, iteration
 * order preserved) with no dependency and no signature change. Reads are a
 * single volatile read and never block.
 */
@OptIn(ExperimentalAtomicApi::class)
class MemorySecretStore(initial: Map<String, String> = emptyMap()) : SecretStore {

    /** Immutable snapshot; never mutated in place once published. */
    private val state: AtomicReference<Map<String, String>> =
        AtomicReference<Map<String, String>>(LinkedHashMap<String, String>(initial))

    override fun read(key: String): String? = state.load()[key]

    override fun write(key: String, value: String) {
        mutate { it[key] = value }
    }

    override fun delete(key: String) {
        mutate { it.remove(key) }
    }

    /** Copy of everything stored, e.g. to rebuild a store in a restart test. */
    fun snapshot(): Map<String, String> = LinkedHashMap(state.load())

    private fun mutate(block: (MutableMap<String, String>) -> Unit) {
        while (true) {
            val current = state.load()
            val next = LinkedHashMap(current)
            block(next)
            // Only the winner of the race publishes its copy; a loser re-reads
            // the winner's map and re-applies its own single-key change.
            if (state.compareAndSet(current, next)) return
        }
    }
}
