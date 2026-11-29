package com.aegis.desktop.tools

import com.aegis.chat.crypto.Aead as SharedAead
import com.aegis.chat.crypto.AeadFormat as SharedAeadFormat
import com.aegis.chat.crypto.Base64Codec as SharedBase64
import com.aegis.chat.crypto.CryptoCodec as SharedCodec
import com.aegis.chat.crypto.CryptoWire as SharedWire
import com.aegis.chat.crypto.EncryptedPayload as SharedPayload
import com.aegis.chat.crypto.Epochs as SharedEpochs
import com.aegis.desktop.crypto.Base64Codec as DesktopBase64
import com.aegis.desktop.crypto.CryptoCodec as DesktopCodec
import com.aegis.desktop.crypto.CryptoEngine as DesktopEngine
import com.aegis.desktop.crypto.EpochManager as DesktopEpochs
import com.aegis.desktop.crypto.IdentityKeys as DesktopIdentity
import com.aegis.desktop.crypto.KeyExchange as DesktopExchange
import com.aegis.desktop.crypto.RoomKey as DesktopRoomKey
import kotlin.random.Random

/**
 * E2EE interoperability evidence: **shared ↔ desktop**.
 *
 * ## What the two sides are now
 *
 * | side | code | compiled by |
 * | --- | --- | --- |
 * | reference | `shared/src/commonMain/kotlin/com/aegis/chat/crypto/` (`com.aegis.chat.crypto`) | **both** clients — Android's `crypto/` only keeps the Tink engine |
 * | under test | `desktop/src/main/kotlin/com/aegis/desktop/crypto/` (`com.aegis.desktop.crypto`) | desktop |
 *
 * Until 2026-11-28 the reference side was a *copy of the Android sources* checked
 * into `desktop/src/android-compat/kotlin` (`com.aegis.chat.crypto`, same package).
 * That tree was deleted: `shared/` now declares those same FQNs
 * (`Base64Codec`, `CryptoCodec` + `EncryptedPayload`, the `CryptoException`
 * family), so having a second copy on the same classpath was a `Redeclaration`
 * — and a stale one at that (Android had already deleted its `Base64Codec` /
 * `CryptoCodec` / `CryptoException`, and `EpochManager` / `RoomKey` had drifted
 * by 5 lines each).
 *
 * So the proof changed shape: it is no longer "Android ciphertext → desktop
 * decrypt" (there is no second Tink implementation to seal with), it is
 * **"the code Android actually runs, byte for byte, agrees with the desktop
 * port"**:
 *
 *  1. wire payload `{v,alg,epoch,ct}` — both encoders must emit identical bytes,
 *     and each must parse what the other wrote (field values identical);
 *  2. standard base64 — identical output for every length class, cross-decodable;
 *  3. AEAD associated data `chatui-e2ee-v1|v=…|alg=…|epoch=…` — identical bytes.
 *     This is the hinge of E2EE interop: the tag is computed over it, so one
 *     differing character means "the other client cannot read this message";
 *  4. desktop's real Tink sealing, parsed and re-encoded by *shared's* codec
 *     (i.e. by the Android client's own encoder), still decrypts; the epoch
 *     relabelled by shared's encoder is rejected (AAD binding);
 *  5. epoch arithmetic (`Epochs` vs `EpochManager`) and the wire constants;
 *  6. shared's `Aead` (the new `expect/actual` seam, desktop actual = JCE) —
 *     round trip + AAD binding, single-side smoke test;
 *  7. HPKE room-key wrapping — single-side regression only (see below).
 *
 * ## What this proof can NOT show (needs the compiler / a second Tink host)
 *
 *  - **Tink ciphertext cross-decryption.** `shared` has no Tink seam: the engine
 *    (`CryptoEngine` / `RoomKey` / `IdentityKeys` / `KeyExchange` / `EpochManager`)
 *    is still per-platform, so there is no shared-side implementation to seal
 *    with. The Android app still seals with its own copy of those; both copies
 *    are AES-256-GCM through Tink `PredefinedAeadParameters.AES256_GCM` and both
 *    feed it the same AAD (proved in 3), which is why "phone reads desktop"
 *    holds — but that half is an argument, not a measurement.
 *  - **The `jvm("desktop")` variant really resolves.** This file *is* the
 *    check: it imports `com.aegis.chat.crypto`, so `gradle e2eeInteropProof`
 *    fails at compile time if `com.aegis.chat:shared` substitutes to the wrong
 *    variant. Not run yet (batch rule: no Gradle).
 *
 * Run: `gradle e2eeInteropProof` from `desktop/` (or `java -cp … com.aegis.desktop.tools.InteropProof`).
 */
object InteropProof {

    @JvmStatic
    fun main(args: Array<String>) {
        val epoch = 3
        println("=== Aegis E2EE interop: shared (com.aegis.chat.crypto) <-> desktop (com.aegis.desktop.crypto) ===")
        println("epoch under test: $epoch")
        println("reference = shared/src/commonMain/kotlin/com/aegis/chat/crypto  (the code BOTH clients compile)")
        println("port      = desktop/src/main/kotlin/com/aegis/desktop/crypto  (under test)")
        println()

        // -- 0. wire constants --------------------------------------------------
        println("[0] wire constants")
        checkSame("CryptoWire.VERSION", SharedWire.VERSION, DesktopEngine.VERSION)
        checkSame("alg AES-256-GCM", SharedWire.ALG_AES256_GCM, DesktopEngine.ALG_AES256_GCM)
        checkSame("alg HPKE", SharedWire.ALG_HYBRID, DesktopEngine.ALG_HYBRID)
        println("    OK: same version and algorithm tags on the wire")
        println()

        // -- 1. payload codec ---------------------------------------------------
        println("[1] {v,alg,epoch,ct} payload")
        // 40 bytes = a 3-byte-aligned + 1 tail case, so the padding path is exercised too.
        val ciphertextBase64 = SharedBase64.encode(SharedAead.randomBytes(40))
        val sharedWire = SharedCodec.encode(SharedWire.VERSION, SharedWire.ALG_AES256_GCM, epoch, ciphertextBase64)
        val desktopWire = DesktopCodec.encode(DesktopEngine.VERSION, DesktopEngine.ALG_AES256_GCM, epoch, ciphertextBase64)
        println("    shared  -> $sharedWire")
        println("    desktop -> $desktopWire")
        checkSame("encoded payload", sharedWire, desktopWire)

        val parsedByDesktop = DesktopCodec.decode(sharedWire)
        val parsedByShared = SharedCodec.decode(desktopWire)
        checkSame("version", parsedByShared.version, parsedByDesktop.version)
        checkSame("alg", parsedByShared.alg, parsedByDesktop.alg)
        checkSame("epoch", parsedByShared.epoch, parsedByDesktop.epoch)
        checkSame("ct", parsedByShared.ciphertextBase64, parsedByDesktop.ciphertextBase64)
        check(parsedByShared.ciphertextBase64 == ciphertextBase64) { "shared lost ciphertext bytes" }
        check(parsedByDesktop.ciphertextBase64 == ciphertextBase64) { "desktop lost ciphertext bytes" }
        println("    OK: byte-identical payload; each side parses the other's bytes")
        println()

        // -- 2. base64 ----------------------------------------------------------
        println("[2] standard base64 (RFC 4648, +/ alphabet, = padding)")
        val random = Random(20261128)
        // every remainder mod 3 and the padding cases, plus a larger block
        for (size in intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 33, 64, 1024)) {
            val bytes = ByteArray(size) { random.nextInt(256).toByte() }
            val sharedText = SharedBase64.encode(bytes)
            val desktopText = DesktopBase64.encode(bytes)
            checkSame("base64($size bytes)", sharedText, desktopText)
            check(SharedBase64.encode(bytes) == sharedText) { "shared base64 is not deterministic" }
            check(DesktopBase64.decode(sharedText).contentEquals(bytes)) { "desktop cannot decode shared base64 ($size)" }
            check(SharedBase64.decode(desktopText).contentEquals(bytes)) { "shared cannot decode desktop base64 ($size)" }
        }
        // the real ciphertext path: shared's decoder must understand the desktop's slice encoder
        val slice = byteArrayOf(9, 8, 7, 6, 5, 4, 3)
        checkSame("base64 slice", SharedBase64.encode(slice, 1, 5), DesktopBase64.encode(slice, 1, 5))
        println("    OK: identical output for 0..1024 bytes, both directions")
        println()

        // -- 3. associated data -------------------------------------------------
        println("[3] AEAD associated data (the interop hinge)")
        for (candidate in intArrayOf(1, 2, 3, 99)) {
            for (alg in arrayOf(SharedWire.ALG_AES256_GCM, SharedWire.ALG_HYBRID)) {
                val sharedAad = SharedCodec.associatedData(SharedWire.VERSION, alg, candidate)
                val desktopAad = DesktopCodec.associatedData(DesktopEngine.VERSION, alg, candidate)
                val label = "aad(v=1, alg=$alg, epoch=$candidate)"
                checkSame(label, String(sharedAad, Charsets.UTF_8), String(desktopAad, Charsets.UTF_8))
            }
        }
        val sharedAadOfPayload = SharedCodec.associatedData(parsedByShared)
        val desktopAadOfPayload = DesktopCodec.associatedData(parsedByDesktop)
        checkSame("aad(payload)", String(sharedAadOfPayload, Charsets.UTF_8), String(desktopAadOfPayload, Charsets.UTF_8))
        println("    example: ${String(sharedAadOfPayload, Charsets.UTF_8)}")
        println("    OK: both clients authenticate the identical bytes")
        println()

        // -- 4. desktop Tink <-> shared codec ----------------------------------
        println("[4] desktop seals (Tink AES-256-GCM), shared's codec parses; relabel rejected")
        val roomKey = DesktopRoomKey.generate(epoch)
        val manager = DesktopEpochs.create(roomKey)
        val plaintext = "桌面端发出的消息：E2EE 互通测试 ✅ (epoch $epoch)"
        val sealedWire = manager.encryptText(plaintext)
        println("    desktop encryptText -> $sealedWire")

        // shared (= what the Android client parses with) must see the same fields
        val sealedByShared = SharedCodec.decode(sealedWire)
        check(sealedByShared.epoch == epoch) { "shared parsed the wrong epoch" }
        check(sealedByShared.alg == DesktopEngine.ALG_AES256_GCM) { "shared parsed the wrong alg" }
        checkSame(
            "re-encoded sealed payload",
            SharedCodec.encode(sealedByShared),
            sealedWire,
        )
        // ...and the AAD shared derives for it is the AAD the desktop sealed with
        checkSame(
            "aad of the sealed payload",
            String(SharedCodec.associatedData(sealedByShared), Charsets.UTF_8),
            String(DesktopCodec.associatedData(DesktopCodec.decode(sealedWire)), Charsets.UTF_8),
        )
        check(manager.decryptText(sealedWire) == plaintext) { "desktop could not read its own ciphertext" }
        println("    OK: shared parses + re-encodes to the same bytes; desktop opens it")

        // a relay that relabels the epoch to another epoch the receiver DOES know:
        // only the AAD can catch this, which is exactly what 3 proved is identical.
        manager.rotate() // now holds epoch 3 and 4, active 4
        val relabelled = SharedCodec.encode(
            SharedPayload(
                sealedByShared.version,
                sealedByShared.alg,
                sealedByShared.epoch + 1,
                sealedByShared.ciphertextBase64,
            ),
        )
        val relabelRejected = runCatching { manager.decryptText(relabelled) }
            .exceptionOrNull()
        println("    relay relabels epoch $epoch -> ${epoch + 1} (both keys known): ${relabelRejected?.javaClass?.simpleName}")
        check(relabelRejected != null) { "epoch relabelling was not detected" }
        check(manager.decryptText(sealedWire) == plaintext) { "old epoch must stay readable after rotation" }

        // tampered ciphertext (same epoch, same AAD shape) must fail too
        val tampered = runCatching {
            val payload = DesktopCodec.decode(sealedWire)
            val chars = payload.ciphertextBase64.toCharArray()
            val at = chars.size / 4 * 2
            chars[at] = if (chars[at] == 'A') 'B' else 'A'
            manager.decryptText(DesktopCodec.encode(payload.copy(ciphertextBase64 = String(chars))))
        }.exceptionOrNull()
        println("    tampered ciphertext: ${tampered?.javaClass?.simpleName}")
        check(tampered != null) { "ciphertext tampering was not detected" }
        println("    OK")
        println()

        // -- 5. epoch arithmetic ------------------------------------------------
        println("[5] epoch arithmetic: shared Epochs vs desktop EpochManager")
        checkSame("Epochs.FIRST", SharedEpochs.FIRST, 1)
        check(!SharedEpochs.isValid(0)) { "Epochs.isValid(0) must be false" }
        val desktopRejectsZero = runCatching { DesktopRoomKey.generate(0) }.isFailure
        val sharedRejectsZero = runCatching { SharedEpochs.validate(0) }.isFailure
        checkSame("rejects epoch 0", sharedRejectsZero, desktopRejectsZero)
        checkSame("Epochs.next($epoch)", SharedEpochs.next(epoch), manager.currentEpoch)
        checkSame(
            "Epochs.highest(exportKeys)",
            SharedEpochs.highest(manager.exportKeys()),
            manager.currentEpoch,
        )
        checkSame("Epochs.highest(empty)", SharedEpochs.highest(emptyMap<Int, ByteArray>()), 0)
        checkSame(
            "Epochs.next(3) == rotate() target",
            SharedEpochs.next(3),
            DesktopEpochs.fromKeys(mapOf(3 to roomKey)).let { it.rotate().epoch },
        )
        println("    OK: same numbering, same bounds, same failure on epoch 0")
        println()

        // -- 6. shared Aead (expect/actual seam, desktop actual) ----------------
        println("[6] shared Aead (JCE actual on desktop) — single-side smoke test")
        val rawKey = SharedAead.randomBytes(SharedAeadFormat.KEY_BYTES)
        val nonce = SharedAead.randomBytes(SharedAeadFormat.NONCE_BYTES)
        val aadBytes = SharedCodec.associatedData(SharedWire.VERSION, SharedWire.ALG_AES256_GCM, epoch)
        val sealedByAead = SharedAead.sealWithNonce(rawKey, nonce, plaintext.toByteArray(Charsets.UTF_8), aadBytes)
        val opened = SharedAead.openWithNonce(rawKey, nonce, sealedByAead, aadBytes)
        check(opened != null && String(opened, Charsets.UTF_8) == plaintext) { "shared Aead round trip failed" }
        val wrongAad = SharedCodec.associatedData(SharedWire.VERSION, SharedWire.ALG_AES256_GCM, epoch + 1)
        check(SharedAead.openWithNonce(rawKey, nonce, sealedByAead, wrongAad) == null) {
            "shared Aead accepted a relabelled epoch"
        }
        println("    OK: seal/open round trip; wrong AAD -> null (no exception, as documented)")
        println()

        // -- 7. HPKE wrap/unwrap (no shared counterpart yet) -------------------
        println("[7] HPKE room-key wrapping — SINGLE-SIDE regression, not interop")
        println("    (shared has no Tink seam yet, so this can only prove the desktop port still reads its own envelopes)")
        val identity = DesktopIdentity.generate()
        val wrapped = DesktopExchange.wrapRoomKeyBase64(roomKey, identity.publicKeyBase64)
        val unwrapped = DesktopExchange.unwrapRoomKeyBase64(wrapped, identity, epoch)
        check(unwrapped.epoch == epoch) { "unwrapped the wrong epoch" }
        check(unwrapped.keyId == roomKey.keyId) { "unwrapped a different key" }
        check(String(unwrapped.decryptBytes(roomKey.encryptBytes("hpke".toByteArray(Charsets.UTF_8))), Charsets.UTF_8) == "hpke") {
            "unwrapped key does not decrypt the original key's ciphertext"
        }
        println("    envelope (base64, ${wrapped.length} chars): ${head(wrapped)}")
        println("    OK: identity ${identity.keyId} unwrapped epoch=${unwrapped.epoch} keyId=${unwrapped.keyId}")
        println()

        println("=== RESULT: shared <-> desktop wire compatibility PASS ===")
        println("proved: payload bytes, base64, associated data, epoch arithmetic, shared Aead seam")
        println("NOT proved here: Tink ciphertext cross-decrypt (shared has no Tink seam) — see the KDoc header")
    }

    /** Fails the proof when the two sides disagree, printing both values. */
    private fun <T> checkSame(label: String, shared: T, desktop: T) {
        if (shared != desktop) {
            throw IllegalStateException("MISMATCH $label:\n  shared  = $shared\n  desktop = $desktop")
        }
    }

    private fun head(text: String, keep: Int = 48): String =
        if (text.length <= keep) text else text.take(keep) + "…"
}
