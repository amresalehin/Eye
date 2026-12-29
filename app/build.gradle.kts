import java.util.Properties
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val requestedAbis = project.findProperty("abiFilters")
    ?.toString()
    ?.split(",")
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.takeIf { it.isNotEmpty() }
    ?: listOf("arm64-v8a", "x86_64")

val buildLlamaNative = project.findProperty("buildLlamaNative")
    ?.toString()
    ?.toBooleanStrictOrNull()
    ?: true

val explicitChaquopyBuildPython = providers.gradleProperty("chaquopyBuildPython")
    .map { it.trim() }
    .orNull
    ?.takeIf { it.isNotEmpty() }

val explicitChaquopyPythonVersion = providers.gradleProperty("chaquopyPythonVersion")
    .map { it.trim() }
    .orNull
    ?.takeIf { it.isNotEmpty() }

// Auto-detect any Chaquopy 17.2 supported Python (3.11, 3.12, 3.13, 3.10, 3.14, 3.15)
// installed on the build host so Gradle always matches the local interpreter.
val detectedChaquopyPython = providers.exec {
    isIgnoreExitValue = true
    commandLine(
        "sh",
        "-c",
        "for py in python3.11 python3.12 python3.13 python3.10 python3.14 python3.15 python3 python; do " +
            "command -v \"\$py\" >/dev/null 2>&1 || continue; " +
            "\"\$py\" -c \"import sys; sys.exit(0 if (3, 10) <= sys.version_info[:2] <= (3, 15) else 1)\" >/dev/null 2>&1 || continue; " +
            "\"\$py\" -m pip --version >/dev/null 2>&1 || continue; " +
            "\"\$py\" -c \"import sys; print(f'{sys.version_info[0]}.{sys.version_info[1]}|{sys.executable}')\" && exit 0; " +
            "done; exit 1"
    )
}.standardOutput.asText.get().trim()

val detectedParts = detectedChaquopyPython.split("|", limit = 2)
val detectedPythonVersion = detectedParts.getOrNull(0)?.trim().orEmpty()
val detectedPythonPath = detectedParts.getOrNull(1)?.trim().orEmpty()

val resolvedChaquopyBuildPython = explicitChaquopyBuildPython ?: detectedPythonPath
val resolvedChaquopyPythonVersion = explicitChaquopyPythonVersion
    ?: detectedPythonVersion.ifEmpty { "3.11" }
val hasSupportedPython = resolvedChaquopyBuildPython.isNotEmpty()

val enableChaquopy = providers.gradleProperty("enableChaquopy")
    .map { it.trim().toBooleanStrictOrNull() }
    .orNull
    ?: hasSupportedPython

if (enableChaquopy) {
    extra["chaquopyPythonVersionValue"] = resolvedChaquopyPythonVersion
    if (resolvedChaquopyBuildPython.isNotEmpty()) {
        extra["chaquopyBuildPythonPath"] = resolvedChaquopyBuildPython
    }
    apply(from = "chaquopy.gradle")
}

val localLlamaCppDir = rootProject.file("third_party/llama.cpp")



val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val telegramApiId: Int = (
    providers.gradleProperty("TELEGRAM_API_ID").orNull
        ?: System.getenv("TELEGRAM_API_ID")
        ?: localProps.getProperty("TELEGRAM_API_ID")
        ?: "38160651"
).trim().toIntOrNull() ?: 38160651
val telegramApiHash: String = (
    providers.gradleProperty("TELEGRAM_API_HASH").orNull
        ?: System.getenv("TELEGRAM_API_HASH")
        ?: localProps.getProperty("TELEGRAM_API_HASH")
        ?: "59723ccc242a28a2cbf63440bfc12473"
).trim()

android {
    namespace = "com.amresalehin.emre"
    // LibVLC 3.7.8 requires Android SDK 36 at compile time.
    compileSdk = 37
    // AGP uses the NDK LLVM tools to compile libemre_llama_ocr.so and package/strip native libraries.
    ndkVersion = "27.2.12479018"
    defaultConfig {
        buildConfigField("int", "TELEGRAM_API_ID", telegramApiId.toString())
        buildConfigField("String", "TELEGRAM_API_HASH", "\"$telegramApiHash\"")
        applicationId = "com.amresalehin.emre"
        minSdk = 26
        targetSdk = 35
        // Epoch seconds keep local and CI builds on a monotonically increasing update path.
        // Read -PappVersionCode when provided (e.g. from CI) so Gradle's configuration cache
        // never reuses a stale versionCode and triggers INSTALL_FAILED_VERSION_DOWNGRADE.
        versionCode = providers.gradleProperty("appVersionCode")
            .map { it.trim().toInt() }
            .orNull
            ?: (System.currentTimeMillis() / 1_000L).toInt()
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += requestedAbis
        }
        if (buildLlamaNative) {
            externalNativeBuild {
                cmake {
                    val cmakeArgs = mutableListOf(
                        "-DANDROID_STL=c++_shared",
                        "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                        "-DCMAKE_BUILD_TYPE=Release"
                    )
                    if (localLlamaCppDir.resolve("CMakeLists.txt").isFile) {
                        cmakeArgs += "-DLLAMA_CPP_DIR=${localLlamaCppDir.absolutePath}"
                    }
                    arguments(*cmakeArgs.toTypedArray())
                    // Build all configured CMake targets (emre_llama_ocr + optional perl_exiftool + optional emre_rclone)
                }
            }
        }
    }

    if (buildLlamaNative) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    signingConfigs {
        // Stable debug-only signing identity shared by local and CI builds.
        create("ciDebug") {
            storeFile = file("ci-debug.keystore")
            storeType = "JKS"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    // Real release signing: supply RELEASE_KEYSTORE_PATH / RELEASE_KEYSTORE_PASSWORD /
    // RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD (e.g. from CI secrets). Falls back to the CI debug key.
    val releaseKeystorePath: String? = System.getenv("RELEASE_KEYSTORE_PATH")
    if (!releaseKeystorePath.isNullOrBlank()) {
        signingConfigs.create("releaseReal") {
            storeFile = file(releaseKeystorePath)
            storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("ciDebug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("releaseReal") ?: signingConfigs.getByName("ciDebug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("optimized") {
            // Use the exact release shrinker configuration, but sign with the debug key
            // so the optimized APK remains directly installable from GitHub releases.
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("ciDebug")
            matchingFallbacks += listOf("release")
        }
    }

    packaging {
        jniLibs {
            // Use modern APK native-library packaging; avoid a second compressed/extracted copy.
            useLegacyPackaging = false
            pickFirsts += "**/libc++_shared.so"
        }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/INDEX.LIST",
                "/META-INF/io.netty.versions.properties",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/*.version"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
        compose = true
        aidl = true
    }

    sourceSets {
        getByName("main") {
            kotlin.directories.add(if (enableChaquopy) "src/chaquopy/kotlin" else "src/noChaquopy/kotlin")
        }
    }

    // Robolectric downloads Android framework jars at test runtime. Use the
    // Google-hosted Maven Central mirror instead of repo1.maven.org, which
    // is intermittently unreachable from hosted CI runners.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty(
                "robolectric.dependency.repo.url",
                "https://maven-central.storage-download.googleapis.com/maven2"
            )
            it.maxHeapSize = "2g"
            // Restart test workers regularly so Robolectric/Android static state and
            // background threads from one batch cannot contaminate later test classes.
            it.forkEvery = 10L
            it.maxParallelForks = providers.gradleProperty("testMaxParallelForks")
                .map { v -> v.trim().toIntOrNull() ?: 1 }
                .orNull
                ?.coerceAtLeast(1)
                ?: 1
            it.testLogging {
                events(
                    org.gradle.api.tasks.testing.logging.TestLogEvent.STARTED,
                    org.gradle.api.tasks.testing.logging.TestLogEvent.PASSED,
                    org.gradle.api.tasks.testing.logging.TestLogEvent.SKIPPED,
                    org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED
                )
                showStandardStreams = false
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // Only core Material icons are pulled from Maven; the 125 used extended icons live locally under androidx/compose/material/icons/.
    implementation("androidx.compose.material:material-icons-core")
    // Media3 is the first-choice player for supported containers and streaming formats.
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    // LibVLC remains available for unsupported protocols and Media3 decoder/container fallback.
    implementation("org.videolan.android:libvlc-all:3.7.8")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.drewnoakes:metadata-extractor:2.19.0")
    // On-device InsightFace buffalo_l SCRFD detector and ArcFace inference.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.24.2")
    // Native Tesseract engine and its JNI libraries are packaged in the APK.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    // Unbundled Google Play Services ML Kit Text Recognition (models downloaded on demand by Play Services)
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-chinese:16.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-devanagari:16.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-japanese:16.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-korean:16.0.2")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.tdlibx:td:1.8.56")
    implementation("androidx.documentfile:documentfile:1.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}