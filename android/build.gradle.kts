// Versions are the ones the workspace toolchain already has cached
// (see toolchain/gradle-home/caches), so a normal build needs no new downloads.
plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21" apply false
}
