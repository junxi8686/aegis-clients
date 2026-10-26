# com.chatui.demo.crypto —— 客户端 E2EE 加密核心

纯 JVM 的端到端加密核心库（**不依赖 Android `Context`**，普通 JUnit 即可测试），
供聊天客户端实现"服务器只存密文、读不到内容"的 E2EE。

- 依赖：`com.google.crypto.tink:tink-android:1.24.0`（已加在 `ChatUI/app/build.gradle.kts`）。
  Tink 提供 HPKE(X25519) 与 AES-256-GCM 原语；不引入 `org.json`/`java.util.Base64`
  （后者 API 26+ 才有），所以 `minSdk 24` 上同样可用。
- 测试：`ChatUI/app/src/test/java/com/chatui/demo/crypto/CryptoCoreTest.kt`（26 个纯 JVM 单测）。

## 文件与职责

| 文件 | 作用 |
| --- | --- |
| `CryptoEngine.kt` | Tink 一次性注册 + 算法/版本常量（`VERSION=1`、`ALG_AES256_GCM`、`ALG_HYBRID`） |
| `IdentityKeys.kt` | 每设备 X25519 HPKE 身份密钥对；生成 / 私钥 keyset 序列化 / 公钥导出 |
| `RoomKey.kt` | 房间密钥（AES-256-GCM keyset）；`encryptText` / `decryptText` / 二进制重载 |
| `KeyExchange.kt` | 用成员公钥 HPKE 包裹房间密钥；接收方解包；单发/群发、bytes/base64 |
| `EpochManager.kt` | 每房间的 epoch 密钥历史；`rotate()` 轮换；旧 epoch 仍可解；导出/恢复 |
| `CryptoCodec.kt` | 消息 payload `{v,alg,epoch,ct}` 的严格编码/解码 + AEAD 关联数据 |
| `Base64Codec.kt` | 无依赖的标准 base64（RFC 4648），严格校验 |
| `CryptoException.kt` | `CryptoException` 及子类：`MalformedPayloadException` / `UnknownEpochException` / `DecryptionFailedException` / `InvalidKeyException` |

## 设计要点

1. **身份密钥**：HPKE `DHKEM_X25519_HKDF_SHA256` + `HKDF_SHA256` + `AES_256_GCM`，
   TINK variant。公钥以 Tink public keyset 导出（120 字节 / base64），私钥以 Tink
   keyset 序列化（159 字节 / base64）。公钥发服务器，私钥只留在本机。
2. **房间密钥**：每房间一把 AES-256-GCM 密钥（Tink AEAD keyset，随机 nonce、128-bit tag）。
   创建者生成，按成员公钥逐个 HPKE 包裹，服务器只存 `userId -> wrapped blob`。
3. **消息**：`CryptoCodec` 输出 `{"v":1,"alg":"AES256_GCM","epoch":N,"ct":"<base64>"}`。
   其中 `v/alg/epoch` **同时作为 AEAD 关联数据（AAD）被认证**，服务器改 epoch/alg
   会导致解密失败；调用方还可追加自己的上下文（如 roomId）做额外绑定。
4. **轮换**：成员变更调用 `EpochManager.rotate()` 生成 N+1 的新密钥并重新分发；
   旧密钥保留，历史消息按自己的 epoch 解密。payload 里的 epoch 决定用哪把钥匙。
5. **失败语义**：`UnknownEpochException` = 还没拿到该 epoch 的包裹密钥（拉取后
   `addKey` 重试）；`DecryptionFailedException` = 密钥/AAD/密文不匹配（UI 显示
   "无法解密"，不要崩溃）；`MalformedPayloadException` = 格式非法。

## API 速查

```kotlin
val identity = IdentityKeys.generate()                    // 首次启动
val privB64  = identity.serializedKeysetBase64            // 存 EncryptedSharedPreferences
val pubB64   = identity.publicKeyBase64                   // 注册时上传服务器
val identity2 = IdentityKeys.fromSerializedKeysetBase64(privB64) // 重启后恢复

val roomKey = RoomKey.generate(epoch = 1)                 // 建房：AES-256-GCM
val envelope = KeyExchange.wrapRoomKeyBase64(roomKey, memberPubB64) // 每成员一份
val opened   = KeyExchange.unwrapRoomKeyBase64(envelope, identity, epoch = 1)

val manager = EpochManager.create(opened)                 // 每房间一个
val wire    = manager.encryptText("你好")                  // -> {v,alg,epoch,ct}
val plain   = manager.decryptText(wire)

manager.rotate()                                          // 成员变更：新 epoch
manager.addKey(RoomKey.generate(3))                       // 补入某 epoch 的钥匙
val saved   = manager.exportKeysBase64()                  // 持久化
val restored = EpochManager.fromSerializedKeysBase64(saved)
```

## 接线方式（task-7 参考，不要接进 UI 之前先看失败语义）

```kotlin
// 4) 发送：text 字段放 payload；enc 元数据可从 CryptoCodec.decode(wire) 取
val payload = manager.encryptText(text)
val enc = CryptoCodec.decode(payload)   // enc.v / enc.alg / enc.epoch
api.sendMessage(roomId, text = payload, enc = mapOf("v" to enc.version, "alg" to enc.alg, "epoch" to enc.epoch))

// 5) 接收：缺 epoch 密钥时先向服务器拉自己的包裹密钥，再重试
fun decrypt(bundle: MessageBundle): String? = try {
    if (bundle.enc == null) bundle.text          // 旧消息明文过渡（由接线层决定）
    else manager.decryptText(bundle.text)
} catch (e: UnknownEpochException) {
    val wrapped = api.getRoomKeys(roomId).wrappedFor(myUserId, e.epoch)
    manager.addKey(KeyExchange.unwrapRoomKeyBase64(wrapped, identity, e.epoch))
    manager.decryptText(bundle.text)
} catch (e: DecryptionFailedException) {
    null                                         // UI 显示“无法解密”
} catch (e: MalformedPayloadException) {
    null
}

// 6) 成员变更：轮换 + 重新分发（只发给变更后仍在房间的成员）
val newKey = manager.onMembershipChanged()
val envelopes = KeyExchange.wrapForRecipientsBase64(newKey, memberPublicKeys)
api.putRoomKeys(roomId, epoch = newKey.epoch, wrapped = envelopes)
```

附件/图片（后续）：`RoomKey.encryptBytes` / `decryptBytes` 已就绪，密文再做 base64 上传即可。

## 安全属性

- 服务器只能看到：房间/发送者/时间/epoch/`{v,alg,epoch,ct}` 与密文长度。
- AES-256-GCM 认证加密，篡改密文或 `v/alg/epoch` 元数据都会失败。
- 包裹密钥以 HPKE 密封，只有对应设备私钥能解；包裹 blob 绑定 epoch，不能跨 epoch 重放。
- 旧 epoch 密钥保留 → 历史消息可解；新 epoch 密钥与旧密文不通用。

## 已知限制（MVP 务实取舍）

- **不是 MLS**：长期静态 X25519 身份密钥，无前向保密（PCS）；房间密钥轮换只限制
  未来消息，不保护已被攻破设备的过去。
- **无公钥指纹校验（TOFU）**：未实现安全码/设备指纹比对，服务器理论上可替换成员公钥
  做 MITM。后续建议加"安全码"页面。
- **私钥持久化由调用方负责**：本包不落盘；请用 `EncryptedSharedPreferences`/Android
  Keystore 包装 `serializedKeysetBase64`，不要写普通 SharedPreferences 或日志。
- **无密钥恢复/多设备同步**：设备私钥丢失则该设备历史不可解；需要重新分发房间密钥。
- **epoch 密钥在内存中**：`EpochManager` 生命周期内可读；可用 `clear()` 主动清理。
- **编辑/删除的密码学绑定**：编辑后需重新加密；删除只保证服务器标删（服务器无法验证）。
- **明文过渡**：`enc` 缺失的旧消息是否按明文处理由接线层决定（本包不处理明文）。
