# Aegis release keeps —— R8 裁剪时这些不能用反射推断，必须显式保留

# ---- kotlinx.serialization（网络 DTO 全在 shared 里，靠生成的 serializer）----
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.aegis.chat.**$$serializer { *; }
-keepclassmembers class com.aegis.chat.** {
    *** Companion;
}
-keepclasseswithmembers class com.aegis.chat.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---- Tink（客户端加密）----
-keep class com.google.crypto.tink.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# ---- WebRTC 原生桥 ----
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# ---- OkHttp / Okio ----
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ---- ZXing（二维码反射构造）----
-keep class com.google.zxing.** { *; }

# ---- Compose / Kotlin 常规 ----
-dontwarn kotlinx.coroutines.**
-keepclassmembers class **$WhenMappings { <fields>; }
# Please add these rules to your existing keep rules in order to suppress warnings.
# This is generated automatically by the Android Gradle plugin.
-dontwarn android.crypto.hpke.Hpke
-dontwarn android.crypto.hpke.Message
# Tink 的 Conscrypt HPKE 分支：Android 上没有这些类，忽略即可
-dontwarn android.crypto.hpke.**
