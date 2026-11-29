# desktopMain/crypto — `Aead` 的 JVM actual（S4 / 第二刀）

| file | 状态 |
| --- | --- |
| `Aead.desktop.kt` | ✅ 本目录（`actual object Aead`，JDK JCE，与 androidMain 那份逐字节相同） |
| Tink 那一半 | ❌ 不在本模块的这对 source set 里，见下 |

## 和 androidMain 的关系

desktop 目标就是 JVM，`javax.crypto` / `java.security` 与 Android 是同一套 API，
所以两份 `actual` 的**函数体完全一致**，只有文件头注释不同。合并成一份需要
`shared/build.gradle.kts` 里手写一个 `jvmCommonMain` source set（KMP 的默认
hierarchy template 只认识 `jvmMain`，不认识「android + jvm 的公共 JVM 父集」），
为一个 150 行的文件改构建不划算——记在 `/tmp/NOTES-shared-s4-crypto.md` §4.4。

## 为什么这里仍然没有 Tink 代码

desktop 宿主工程**还没有**依赖 `com.aegis.chat:shared`（阶段 3 才切），它现在编译的是
自己那份：

- `desktop/src/main/kotlin/com/aegis/desktop/crypto/`（包名 `com.aegis.desktop.crypto`）；
- `desktop/src/android-compat/kotlin/com/aegis/chat/crypto/`（E2EE 互通证明的**参照实现**，
  包名 `com.aegis.chat.crypto`，与 shared 同包）。

第二份和本模块同包：一旦 desktop 的 `build.gradle.kts` 加上 `implementation("com.aegis.chat:shared")`，
`com.aegis.chat.crypto.{Base64Codec,CryptoCodec,CryptoException,RoomKey,…}` 就会在两个
jar 里各声明一次。所以 desktop 切依赖的那一次提交必须同时删掉
`desktop/src/android-compat/kotlin/com/aegis/chat/crypto/`，并把
`tasks.e2eeInteropProof` 改成拿 shared 的代码当参照——顺序见 `/tmp/NOTES-shared-s4-crypto.md` §5。
