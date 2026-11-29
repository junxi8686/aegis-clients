# Aegis desktop client (Linux, Compose Multiplatform)

Independent Gradle project — **not** part of `android/`'s build. It speaks the
same wire protocol and the same E2EE format as the Android client, so messages
interoperate in both directions.

It consumes `com.aegis.chat:shared` (`shared/`, substituted by
`includeBuild("../shared")` in `settings.gradle.kts`): i18n, the platform seams,
the UI palette/typography (`com.aegis.chat.ui`), `ApiException` and the pure
crypto wire codec (`com.aegis.chat.crypto`). Those are declarations both clients
compile, so a fix there lands in both. The REST/WS DTOs and `ApiModels.kt` are
still desktop-local copies — shared's DTOs are not `@Serializable`, so they
cannot be handed to this client's kotlinx decoders yet (see
`/tmp/NOTES-desktop-cutover.md` §4).

```
desktop/
├── settings.gradle.kts        own rootProject ("aegis-desktop"), no include() of android/
├── build.gradle.kts           Kotlin JVM + Compose Desktop + Material3 + com.aegis.chat:shared
├── gradle.properties          memory-capped (Xmx1536m, 2 workers) for this machine
└── src/main/kotlin/com/aegis/desktop/
    ├── net/                   REST + WebSocket transport (OkHttp); DTOs still local copies
    ├── crypto/                E2EE core (Tink engine; the wire codec also lives in shared)
    ├── e2ee/                  room-key orchestration + on-disk key store
    ├── store/                 ~/.config/aegis/config.json
    ├── ui/                    Material3 screens, adaptive scaffold; theme consumes shared's accent palette
    └── tools/InteropProof.kt  shared <-> desktop E2EE evidence
```

## Run

```bash
source /home/junxi/文档/deepseek-harness/default-workspace/toolchain/env.sh
cd /home/junxi/桌面/aegis-clients/desktop
gradle run --no-daemon -Dorg.gradle.workers.max=2          # DISPLAY=:1 / Wayland
```

## E2EE interoperability proof

```bash
gradle e2eeInteropProof --no-daemon -Dorg.gradle.workers.max=2
```

The proof compares the two implementations that exist: **`shared`**
(`com.aegis.chat.crypto`, the code *both* clients compile) and the **desktop
port** (`com.aegis.desktop.crypto`). It asserts, byte for byte: the `{v,alg,epoch,ct}`
payload encoding, standard base64, and the AEAD associated data
`chatui-e2ee-v1|v=…|alg=…|epoch=…` (the AAD is what makes one client able to read
the other's ciphertext); then that shared's codec parses and re-encodes what the
desktop's Tink actually sealed, that an epoch relabelled by *shared's* encoder is
rejected, that the epoch arithmetic agrees, and that shared's `Aead` seam (JCE
actual) round-trips and rejects a wrong AAD. HPKE wrap/unwrap is still
single-side only: `shared` has no Tink seam yet.

`src/android-compat/` used to be a checked-in copy of the Android crypto sources
for this proof; it was deleted on 2026-11-28 because `shared` now declares those
same FQNs (a `Redeclaration`) — backup in `/tmp/desktop-compat-bak/`.

## Adaptive layout (docs/design-guidelines.md §1)

| Width | Navigation | Content |
| --- | --- | --- |
| < 600dp | bottom `NavigationBar` | single pane |
| 600–839dp | `NavigationRail` | single pane |
| ≥ 840dp | `NavigationRail` | list (320dp) + conversation |

The window opens at 1280×820; the hard minimum is **480×560** so the Compact
(<600dp) band is reachable and testable. 900×600 from the guideline is the
comfortable working size, not a floor.

## Known direction (not implemented yet)

Normal chats/groups/channels are planned to use server-held room keys with
plaintext over TLS; only Secret Chat stays E2EE and device-bound. The server
adds `room.encryption: "server" | "e2ee"` (task-27). Until that lands the
desktop client keeps sealing every room it holds a key for.

## Versions

`version = "0.1.0"` (1.0 only at release). Kotlin 2.3.21, Compose Multiplatform
1.12.2, Material3 1.9.0, OkHttp 4.12.0, Tink 1.24.0, JDK 21.

## Trust boundary (M1)

Room keys and the device identity live in `~/.config/aegis/e2ee/<server>_<user>/`
with mode 0600. The Android client keeps the same material behind the Keystore;
the desktop file is the equivalent for M1 (no OS keyring integration yet).
