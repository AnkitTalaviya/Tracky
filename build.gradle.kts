// Kotlin itself is built into the Android Gradle plugin since AGP 9, so there is no kotlin-android
// plugin here. The Compose and serialization compiler plugins set the Kotlin version for the build.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}
