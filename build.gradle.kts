buildscript {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven(url = "https://jitpack.io")
    }
    dependencies {
        classpath("com.android.tools.build:gradle:9.5.3")
        classpath("org.jetbrains.kotlin.plugin.compose:org.jetbrains.kotlin.plugin.compose.gradle.plugin:2.5.0")
        classpath("com.chaquo.python:gradle:17.2.0")
    }
}

subprojects {
    // Fallback repositories for environments (such as AI Studio) where settings.gradle.kts
    // omits dependencyResolutionManagement. Ignored automatically when PREFER_SETTINGS is active.
    runCatching {
        repositories {
            google()
            maven("https://androidx.dev/storage/compose-compiler/repository") {
                name = "Compose Compiler Snapshots"
                content { includeGroup("androidx.compose.compiler") }
            }
            mavenCentral()
            maven(url = "https://jitpack.io")
            maven("https://oss.sonatype.org/content/repositories/snapshots/") {
                name = "Sonatype Snapshots"
                mavenContent {
                    snapshotsOnly()
                }
            }
        }
    }
}
