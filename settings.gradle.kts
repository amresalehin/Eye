@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven(url = "https://jitpack.io")
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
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

rootProject.name = "EmreGallery"
include(":app", ":gander")

val enableImageToolbox = providers.gradleProperty("enableImageToolbox")
    .map { it.trim().toBooleanStrictOrNull() }
    .orNull
    ?: true
val imageToolboxDir = file("third_party/ImageToolbox")
if (enableImageToolbox && imageToolboxDir.resolve("settings.gradle.kts").isFile) {
    includeBuild(imageToolboxDir) {
        dependencySubstitution {
            substitute(module("com.t8rin.imagetoolbox:app")).using(project(":app"))
        }
    }
}

