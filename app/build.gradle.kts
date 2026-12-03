plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
}

val buildLlamaNative = (project.findProperty("buildLlamaNative")?.toString()?.toBoolean() == true)
val llamaCppDir = project.findProperty("llamaCppDir")?.toString()?.trim().orEmpty()
val prebuiltLlamaDir = project.findProperty("prebuiltLlamaDir")?.toString()?.trim().orEmpty()
val requestedAbis = project.findProperty("abiFilters")
    ?.toString()
    ?.split(",")
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.takeIf { it.isNotEmpty() }
    ?: listOf("arm64-v8a", "x86_64")

android {
    namespace = "com.amresalehin.emregallery"
    // LibVLC 3.7.8 requires Android SDK 36 at compile time.
    compileSdk = 36
    // Keep native stripping available on both CMake and cached-JNI build paths.
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.amresalehin.emregallery"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += requestedAbis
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
    } else if (prebuiltLlamaDir.isNotEmpty()) {
        sourceSets.getByName("main").jniLibs.srcDir(prebuiltLlamaDir)
    }

    buildTypes {
        debug {
            // Debug build configuration
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("optimized") {
            // Use the exact release shrinker configuration, but sign with the debug key
            // so the optimized APK remains directly installable from GitHub releases.
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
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
    // Media3 is the first-choice player for supported containers and streaming formats.
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    // LibVLC remains available for unsupported protocols and Media3 decoder/container fallback.
    implementation("org.videolan.android:libvlc-all:3.7.8")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // On-device InsightFace buffalo_l SCRFD detector and ArcFace inference.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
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