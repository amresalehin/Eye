plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
}

// Bundle the on-device llama.cpp JNI runtime in every normal APK build.
// Developers may explicitly opt out with -PbuildLlamaNative=false for a lightweight APK.
val buildLlamaNative = project.findProperty("buildLlamaNative")
    ?.toString()
    ?.toBooleanStrictOrNull()
    ?: true
val llamaCppDir = project.findProperty("llamaCppDir")?.toString()?.trim().orEmpty()
val appVersionCode = (project.findProperty("appVersionCode")?.toString()
    ?: System.getenv("APP_VERSION_CODE"))?.trim()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
val appVersionName = (project.findProperty("appVersionName")?.toString()
    ?: System.getenv("APP_VERSION_NAME"))?.trim()?.takeIf { it.isNotEmpty() } ?: "0.1.0"
val requireReleaseSigning = (project.findProperty("requireReleaseSigning")?.toString()?.toBoolean() == true)
val releaseStoreFilePath = System.getenv("RELEASE_STORE_FILE")?.trim().orEmpty()
val releaseStorePassword = System.getenv("RELEASE_STORE_PASSWORD").orEmpty()
val releaseKeyAlias = System.getenv("RELEASE_KEY_ALIAS")?.trim().orEmpty()
val releaseKeyPassword = System.getenv("RELEASE_KEY_PASSWORD").orEmpty()
val hasReleaseSigning = releaseStoreFilePath.isNotEmpty() &&
    file(releaseStoreFilePath).isFile &&
    releaseStorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty()

android {
    namespace = "com.amresalehin.emregallery"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.amresalehin.emregallery"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        if (buildLlamaNative) {
            externalNativeBuild {
                cmake {
                    cppFlags += listOf("-std=c++17", "-O3")
                    arguments += buildList {
                        add("-DANDROID_STL=c++_shared")
                        add("-DGGML_OPENMP=OFF")
                        add("-DGGML_NATIVE=OFF")
                        if (llamaCppDir.isNotEmpty()) {
                            add("-DLLAMA_CPP_DIR=$llamaCppDir")
                        }
                    }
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
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFilePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // Sign debug builds with the persistent release keystore when configured so
            // Shizuku / adb install -r -d can upgrade and downgrade cleanly across CI runs.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            if (requireReleaseSigning && !hasReleaseSigning) {
                throw org.gradle.api.GradleException(
                    "Release signing is required (-PrequireReleaseSigning=true) but RELEASE_STORE_FILE / credentials are missing."
                )
            }
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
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
    buildFeatures { compose = true }

    // Robolectric downloads Android framework jars at test runtime. Use the
    // Google-hosted Maven Central mirror instead of repo1.maven.org, which
    // is intermittently unreachable from hosted CI runners.
    testOptions {
        unitTests.all {
            it.systemProperty(
                "robolectric.dependency.repo.url",
                "https://maven-central.storage-download.googleapis.com/maven2"
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // On-device InsightFace buffalo_l SCRFD detector and ArcFace inference.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    // Native Tesseract engine and its JNI libraries are packaged in the APK.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    // On-device Google ML Kit Text Recognition with multiple language script support
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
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

chaquopy {
    defaultConfig {
        version = "3.10"
        pip {
            install("gallery-dl")
            install("yt-dlp")
        }
    }
}
