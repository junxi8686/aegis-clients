package com.aegis.chat.e2ee

/**
 * Tiny string key/value persistor for E2EE secret material (identity keysets and
 * room keys). Kept abstract so the E2EE layer stays Android-free and can be
 * unit-tested on the JVM with [MemorySecretStore].
 *
 * Production uses [KeystoreSecretStore], which encrypts every value with an
 * AES-GCM key held in the Android Keystore.
 */
interface SecretStore {

    fun read(key: String): String?

    fun write(key: String, value: String)

    fun delete(key: String)
}

/** In-memory [SecretStore] for unit tests and for "fresh device" simulations. */
class MemorySecretStore(initial: Map<String, String> = emptyMap()) : SecretStore {

    private val values = LinkedHashMap<String, String>(initial)

    @Synchronized
    override fun read(key: String): String? = values[key]

    @Synchronized
    override fun write(key: String, value: String) {
        values[key] = value
    }

    @Synchronized
    override fun delete(key: String) {
        values.remove(key)
    }

    /** Copy of everything stored, e.g. to rebuild a store in a restart test. */
    @Synchronized
    fun snapshot(): Map<String, String> = LinkedHashMap(values)
}
