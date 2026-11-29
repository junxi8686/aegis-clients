# androidMain/crypto — `Aead` only (S4 / 第二刀)

| file | 状态 |
| --- | --- |
| `Aead.android.kt` | ✅ 本目录（`actual object Aead`，纯 JCE） |
| `CryptoEngine.kt` | ❌ 留在 `android/app/src/main/java/com/aegis/chat/crypto/` |
| `IdentityKeys.kt` | ❌ 同上 |
| `KeyExchange.kt` | ❌ 同上 |
| `RoomKey.kt` | ❌ 同上 |
| `EpochManager.kt` | ❌ 同上（epoch 算术已抽到 commonMain 的 `crypto/Epochs.kt` 并委托） |

## 为什么 Tink 的那五个文件不能进来

它们是 `KeysetHandle` 的薄封装：`generate()` 造 keyset、`getPrimitive(Aead/HybridDecrypt)`
取原语、`TinkProtoKeysetFormat` 序列化。这三件事没有任何纯数据部分可以剥出来——
`RoomKey.epoch` 这种字段离开 `KeysetHandle` 就没有意义（密钥本体才是对象，epoch 只是标签）。
搬进来只有两种做法，都要动构建或动调用点，不属于「搬迁」这一刀：

1. `expect object CryptoEngine` + `actual` 里做 `AeadConfig.register()` / `HybridConfig.register()`，
   再把五个类整体抬到 `commonMain` 并**声明 Tink 类型**——而 `com.google.crypto.tink:tink`
   没有 multiplatform 产物，`commonMain` 里 `KeysetHandle` 根本不解析（见
   `shared/build.gradle.kts` 顶部注释）。要走这条路只能把整个 Tink 调用面也缝成
   `expect`（`wrapForRecipient` / `seal` / `keysetBase64` 三个原语），等于重写 E2EE 层；
2. 让 `commonMain` 只持有接口、两个 `actual` 各自调本平台的 Tink——可以，但那是
   阶段 3 的 S5/S6，且必须和 `desktop/src/android-compat/` 的副本一起删，否则
   `com.aegis.chat.crypto.RoomKey` 在同一 classpath 上声明两次（`Redeclaration`）。

细节与逐文件判定见 `/tmp/NOTES-shared-s4-crypto.md` §3。
