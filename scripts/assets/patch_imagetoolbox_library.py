#!/usr/bin/env python3
"""
Converts an upstream T8RIN/ImageToolbox checkout into an embeddable FOSS Android
library build (`com.t8rin.imagetoolbox:app`) consumable by Emre Gallery via
Gradle composite build (`includeBuild("third_party/ImageToolbox")`).

Idempotent: safe to re-run on an already-patched checkout.
"""

from pathlib import Path
import re
import sys


EMBEDDED_HOST_KT = """\
package com.t8rin.imagetoolbox.app.presentation.components

import android.app.Application
import com.t8rin.imagetoolbox.app.presentation.components.functions.attachLogWriter
import com.t8rin.imagetoolbox.app.presentation.components.functions.initCollages
import com.t8rin.imagetoolbox.app.presentation.components.functions.initColorNames
import com.t8rin.imagetoolbox.app.presentation.components.functions.initNeuralTool
import com.t8rin.imagetoolbox.app.presentation.components.functions.initOpenCV
import com.t8rin.imagetoolbox.app.presentation.components.functions.initPdfBox
import com.t8rin.imagetoolbox.app.presentation.components.functions.initQrScanner
import com.t8rin.imagetoolbox.app.presentation.components.functions.injectBaseComponent
import com.t8rin.imagetoolbox.app.presentation.components.functions.registerSecurityProviders
import com.t8rin.imagetoolbox.app.presentation.components.functions.setupFlags
import com.t8rin.imagetoolbox.app.presentation.components.utils.isMain
import com.t8rin.imagetoolbox.core.domain.coroutines.AppScope
import com.t8rin.imagetoolbox.core.domain.remote.AnalyticsManager
import com.t8rin.imagetoolbox.core.domain.remote.DownloadManager
import com.t8rin.imagetoolbox.core.domain.saving.KeepAliveService
import com.t8rin.imagetoolbox.core.resources.emoji.Emoji.initEmoji
import com.t8rin.imagetoolbox.core.utils.initAppContext
import com.t8rin.imagetoolbox.feature.media_picker.domain.GalleryIndexScheduler
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ImageToolboxEmbeddedEntryPoint {
    fun keepAliveService(): KeepAliveService
    fun appScope(): AppScope
    fun downloadManager(): DownloadManager
    fun analyticsManager(): AnalyticsManager
    fun galleryIndexScheduler(): GalleryIndexScheduler
}

/**
 * Embedded runtime initializer invoked from Emre Gallery's single @HiltAndroidApp
 * Application class. Runs the full upstream ImageToolbox setup once in the main process.
 */
object ImageToolboxEmbeddedHost {
    @Volatile
    private var isSetupCompleted: Boolean = false

    fun runSetup(application: Application) {
        if (isSetupCompleted) return
        synchronized(this) {
            if (isSetupCompleted) return
            if (application.isMain()) {
                val entryPoint = EntryPointAccessors.fromApplication(
                    application,
                    ImageToolboxEmbeddedEntryPoint::class.java
                )
                // Force-initialize Hilt singletons expected by upstream ImageToolboxApplication
                entryPoint.keepAliveService()
                entryPoint.appScope()
                entryPoint.downloadManager()
                entryPoint.analyticsManager()

                application.setupFlags()
                application.initAppContext()
                application.initEmoji()
                application.initOpenCV()
                application.initNeuralTool()
                application.initColorNames()
                application.initQrScanner()
                application.attachLogWriter()
                application.registerSecurityProviders()
                application.initPdfBox()
                application.injectBaseComponent()
                application.initCollages()
                entryPoint.galleryIndexScheduler().start()

                isSetupCompleted = true
            }
        }
    }
}
"""


LIBRARY_APP_GRADLE = """\
@file:Suppress("UnstableApiUsage")

plugins {
    alias(libs.plugins.image.toolbox.application)
    alias(libs.plugins.image.toolbox.hilt)
}

group = "com.t8rin.imagetoolbox"

android {
    namespace = "com.t8rin.imagetoolbox"

    defaultConfig {
        vectorDrawables.useSupportLibrary = true
        consumerProguardFiles("proguard-rules.pro")
        resValue("string", "app_launcher_name", "Image Toolbox")
        resValue("string", "file_provider", "com.amresalehin.emregallery.imagetoolbox.fileprovider")
    }

    flavorDimensions += "app"

    productFlavors {
        create("foss") {
            dimension = "app"
            extra.set("gmsEnabled", false)
        }
    }

    buildTypes {
        debug {}
        release {
            isMinifyEnabled = false
        }
        create("optimized") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
        }
    }

    lint {
        disable += "Instantiatable"
        abortOnError = false
    }

    buildFeatures {
        resValues = true
    }
}

aboutLibraries {
    export.excludeFields.addAll("generated")
}

dependencies {
    api(projects.feature.root)
    api(projects.feature.mediaPicker)
    api(projects.feature.quickTiles)

    api(projects.lib.opencvTools)
    api(projects.lib.neuralTools)
    api(projects.lib.collages)

    api(libs.bouncycastle.pkix)
    api(libs.bouncycastle.provider)
    api(libs.pdfbox)

    "fossImplementation"(libs.quickie.foss)
}
"""


def patch_application_plugin(root: Path) -> None:
    plugin_path = root / "build-logic/convention/src/main/kotlin/ImageToolboxApplicationPlugin.kt"
    text = plugin_path.read_text(encoding="utf-8")
    if 'apply(plugin = "com.android.library")' in text:
        return
    text = text.replace(
        "import com.android.build.api.dsl.ApplicationExtension",
        "import com.android.build.api.dsl.LibraryExtension",
    )
    text = text.replace(
        'apply(plugin = "com.android.application")',
        'apply(plugin = "com.android.library")',
    )
    for drop_line in [
        'apply(plugin = "com.google.gms.google-services")',
        'apply(plugin = "com.google.firebase.crashlytics")',
        'apply(plugin = "io.gitlab.arturbosch.detekt")',
        'configureDetekt(extensions.getByType<DetektExtension>())',
        'defaultConfig.targetSdk = libs.versions.androidTargetSdk.get().toIntOrNull()',
    ]:
        text = text.replace(drop_line, f"// [EmreGallery embedded] {drop_line}")
    text = text.replace("extensions.configure<ApplicationExtension>", "extensions.configure<LibraryExtension>")
    text = text.replace("extensions.getByType<ApplicationExtension>()", "extensions.getByType<LibraryExtension>()")
    plugin_path.write_text(text, encoding="utf-8")


def patch_settings(root: Path) -> None:
    settings_path = root / "settings.gradle.kts"
    text = settings_path.read_text(encoding="utf-8")
    for mod in ['include(":benchmark")', 'include(":instrumentation-tests")']:
        text = text.replace(mod, f"// [EmreGallery embedded] {mod}")
    settings_path.write_text(text, encoding="utf-8")


def patch_app_gradle(root: Path) -> None:
    app_gradle = root / "app/build.gradle.kts"
    app_gradle.write_text(LIBRARY_APP_GRADLE, encoding="utf-8")


def patch_manifest(root: Path) -> None:
    manifest_path = root / "app/src/main/AndroidManifest.xml"
    text = manifest_path.read_text(encoding="utf-8")

    # Strip host-only attributes from <application ...> so Emre Gallery owns <application>
    app_tag_pattern = re.compile(r"<application\b[^>]*>", re.DOTALL)
    text = app_tag_pattern.sub("<application>", text, count=1)

    # Remove LAUNCHER intent-filter from AppActivity so only Emre Gallery appears in launcher
    launcher_pattern = re.compile(
        r"\s*<intent-filter>\s*<action android:name=\"android\.intent\.action\.MAIN\"\s*/>\s*"
        r"<category android:name=\"android\.intent\.category\.LAUNCHER\"\s*/>\s*</intent-filter>",
        re.DOTALL,
    )
    text = launcher_pattern.sub("", text)

    # Apply ImageToolbox theme directly on AppActivity since host app uses Theme.EmreGallery
    if 'android:theme="@style/Theme.ImageToolbox.Launcher"' not in text:
        text = text.replace(
            'android:name=".app.presentation.AppActivity"',
            'android:name=".app.presentation.AppActivity"\n            android:theme="@style/Theme.ImageToolbox.Launcher"',
        )

    manifest_path.write_text(text, encoding="utf-8")


def patch_application_class(root: Path) -> None:
    app_cls = root / "app/src/main/java/com/t8rin/imagetoolbox/app/presentation/components/ImageToolboxApplication.kt"
    if app_cls.is_file():
        text = app_cls.read_text(encoding="utf-8")
        # Remove @HiltAndroidApp so Hilt only generates one Application component (Emre Gallery's)
        text = text.replace("@HiltAndroidApp", "// @HiltAndroidApp removed for embedded library mode")
        app_cls.write_text(text, encoding="utf-8")

    host_cls = root / "app/src/main/java/com/t8rin/imagetoolbox/app/presentation/components/ImageToolboxEmbeddedHost.kt"
    host_cls.write_text(EMBEDDED_HOST_KT, encoding="utf-8")


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit(f"Usage: {sys.argv[0]} <path-to-third_party/ImageToolbox>")
    root = Path(sys.argv[1]).resolve()
    if not (root / "settings.gradle.kts").is_file():
        raise SystemExit(f"Not an ImageToolbox checkout: {root}")

    patch_application_plugin(root)
    patch_settings(root)
    patch_app_gradle(root)
    patch_manifest(root)
    patch_application_class(root)
    print(f"Successfully patched ImageToolbox at {root} for embedded FOSS library bundling.")


if __name__ == "__main__":
    main()
