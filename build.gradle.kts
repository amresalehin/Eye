buildscript {
    val gradleParts = gradle.gradleVersion.split(".")
    val gradleMajor = gradleParts.getOrNull(0)?.toIntOrNull() ?: 9
    val gradleMinor = gradleParts.getOrNull(1)?.toIntOrNull() ?: 6
    // GitHub Actions runs Gradle 9.8.2 (uses AGP 9.5.3); AI Studio overrides the wrapper
    // with Gradle 9.3.1, where AGP 9.1.1 is the matching release supporting API 37.
    val agpVersion = if (gradleMajor > 9 || (gradleMajor == 9 && gradleMinor >= 6)) {
        "9.5.3"
    } else {
        "9.1.1"
    }

    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven(url = "https://jitpack.io")
    }
    dependencies {
        classpath("com.android.tools.build:gradle:$agpVersion")
        classpath("org.jetbrains.kotlin.plugin.compose:org.jetbrains.kotlin.plugin.compose.gradle.plugin:2.5.0")
        classpath("com.chaquo.python:gradle:17.2.0")
    }
}
