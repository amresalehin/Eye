#!/usr/bin/env python3
"""
Converts an upstream bearcraft-studios/capcraft-android checkout into an embeddable
Android library composite build (`io.github.artcraftandroid.capcraft:app`) consumable
by Emre Gallery via Gradle `includeBuild(...)`.

Idempotent: safe to re-run on an already-patched checkout.
"""

from pathlib import Path
import re
import shutil
import sys


CAPCRAFT_RUNTIME_KT = """\
package io.github.artcraftandroid.capcraft

import android.app.Application
import android.content.ComponentCallbacks2
import android.system.Os
import io.github.artcraftandroid.capcraft.core.init
import io.github.artcraftandroid.capcraft.core.trimMemory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Embedded singleton runtime for CapCraft inside Emre Gallery's single Application process.
 */
object CapCraftRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var engineDeferred: Deferred<Result<Unit>>? = null

    @Volatile
    private var engineLoaded: Boolean = false

    fun engine(application: Application): Deferred<Result<Unit>> {
        engineDeferred?.let { return it }
        return synchronized(this) {
            engineDeferred ?: scope.async {
                runCatching {
                    val appContext = application.applicationContext
                    val capCraftFiles = File(appContext.filesDir, "capcraft").apply { mkdirs() }
                    val capCraftCache = File(appContext.cacheDir, "capcraft").apply { mkdirs() }
                    File(capCraftCache, "exports").mkdirs()
                    File(appContext.cacheDir, "exports").mkdirs()
                    File(appContext.cacheDir, "captures").mkdirs()
                    Os.setenv("TMPDIR", capCraftCache.absolutePath, true)
                    Os.setenv("HOME", capCraftFiles.absolutePath, true)
                    init(capCraftFiles.absolutePath, capCraftCache.absolutePath)
                    NativeContext.start(appContext)
                    engineLoaded = true
                }
            }.also { engineDeferred = it }
        }
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && engineLoaded) {
            scope.launch { runCatching { trimMemory() } }
        }
    }
}

/** Dedicated FileProvider subclass so it merges cleanly alongside the host app's FileProvider. */
class CapCraftFileProvider : androidx.core.content.FileProvider()
"""


LIBRARY_MANIFEST_XML = """\
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <!-- Voice-overs and local audio tracks inside the embedded video editor -->
    <uses-permission android:name="android.permission.RECORD_AUDIO" />
    <uses-permission android:name="android.permission.READ_MEDIA_AUDIO" />

    <application>
        <activity
            android:name=".MainActivity"
            android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|uiMode|density"
            android:exported="false"
            android:launchMode="singleTask"
            android:screenOrientation="portrait"
            android:theme="@style/Theme.CapCraft"
            android:windowSoftInputMode="adjustResize" />

        <provider
            android:name=".CapCraftFileProvider"
            android:authorities="${applicationId}.capcraft.files"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data
                android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/capcraft_file_paths" />
        </provider>

        <service
            android:name=".engine.ExportService"
            android:exported="false"
            android:foregroundServiceType="dataSync" />
    </application>
</manifest>
"""


STRINGS_XML = """\
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="capcraft_app_name">Video Editor</string>
    <string name="capcraft_share_label">Edit in Video Editor</string>
</resources>
"""


PROGUARD_RULES = """\
# UniFFI's Kotlin bindings reach the Rust library through JNA, which finds the bindings' native
# functions and structures by reflection: keep both.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class io.github.artcraftandroid.capcraft.core.** { *; }
# The JNI entry point the native library names: Java_io_github_artcraftandroid_capcraft_NativeContext_init
-keep class io.github.artcraftandroid.capcraft.NativeContext { native <methods>; }
-keep class io.github.artcraftandroid.capcraft.MainActivity { *; }
-keep class io.github.artcraftandroid.capcraft.CapCraftRuntime { *; }
-keep class io.github.artcraftandroid.capcraft.CapCraftFileProvider { public <init>(); }
-keep class io.github.artcraftandroid.capcraft.engine.ExportService { public <init>(); }
-dontwarn java.awt.**
"""


LIBRARY_APP_BUILD_GRADLE_KTS = r'''import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

group = "io.github.artcraftandroid.capcraft"

val crateDir: File = rootDir.parentFile
val cargoWorkspaceDir: File = crateDir.parentFile.parentFile
val rustAbis: List<String> =
    providers.gradleProperty("capcraft.abis").getOrElse("arm64-v8a")
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
val minApi = 26

val cargoExecutable: String = run {
    val exe = if (System.getProperty("os.name").lowercase().startsWith("windows")) "cargo.exe" else "cargo"
    val rustup = File(System.getProperty("user.home"), ".cargo/bin/$exe")
    providers.environmentVariable("CARGO").orNull ?: if (rustup.isFile) rustup.absolutePath else exe
}

abstract class CargoNdkBuild : DefaultTask() {
    @get:Inject abstract val execOperations: ExecOperations
    @get:Input abstract val cargo: Property<String>
    @get:Input abstract val workspaceDir: Property<String>
    @get:Input abstract val ndkDir: Property<String>
    @get:Input abstract val sdkDir: Property<String>
    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val apiLevel: Property<Int>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val ws = File(workspaceDir.get())
        val ndk = File(ndkDir.get())
        val sdk = File(sdkDir.get())
        val out = outputDir.get().asFile
        out.mkdirs()

        val hostTag = File(ndk, "toolchains/llvm/prebuilt")
            .listFiles { f -> f.isDirectory }
            ?.sortedBy { it.name }
            ?.firstOrNull()
            ?.name
            ?: error("NDK prebuilt toolchain directory not found under ${ndk.absolutePath}")
        val toolchainBin = File(ndk, "toolchains/llvm/prebuilt/$hostTag/bin")
        val sysroot = File(ndk, "toolchains/llvm/prebuilt/$hostTag/sysroot")
        val llvmStrip = File(toolchainBin, if (System.getProperty("os.name").lowercase().startsWith("windows")) "llvm-strip.exe" else "llvm-strip")
        val androidJar = File(sdk, "platforms")
            .listFiles { f -> f.isDirectory && File(f, "android.jar").isFile }
            ?.sortedBy { it.name }
            ?.lastOrNull()
            ?.let { File(it, "android.jar").absolutePath }

        val cargoHome = System.getenv("CARGO_HOME")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), ".cargo").absolutePath

        for (abi in abis.get()) {
            val targetTriple = when (abi) {
                "arm64-v8a" -> "aarch64-linux-android"
                "x86_64" -> "x86_64-linux-android"
                else -> error("Unsupported CapCraft ABI: $abi")
            }
            val ffmpegDir = System.getenv("FFMPEG_DIR")?.takeIf { it.isNotBlank() }
                ?: File(ws, "vendor/ffmpeg/$targetTriple").absolutePath
            val sherpaDir = System.getenv("SHERPA_ONNX_LIB_DIR")?.takeIf { it.isNotBlank() }
                ?: File(ws, "vendor/sherpa-onnx/jniLibs/$abi").absolutePath

            val rustFlags = mutableListOf(
                "--remap-path-prefix=${ws.absolutePath}=/capcraft",
                "--remap-path-prefix=$cargoHome=/cargo",
                "-C", "link-arg=-Wl,-z,max-page-size=16384",
                "-C", "link-arg=-Wl,-z,common-page-size=16384",
            )
            if (System.getProperty("os.name").lowercase().contains("mac")) {
                val shim = File(ws, "vendor/shim/$targetTriple").apply { mkdirs() }
                File(shim, "libggml-blas.a").writeText("!<arch>\n")
                rustFlags += listOf("-L", "native=${shim.absolutePath}")
            }

            execOperations.exec {
                workingDir(ws)
                environment("ANDROID_HOME", sdk.absolutePath)
                environment("ANDROID_SDK_ROOT", sdk.absolutePath)
                environment("ANDROID_NDK_HOME", ndk.absolutePath)
                environment("ANDROID_NDK_ROOT", ndk.absolutePath)
                environment("ANDROID_NDK", ndk.absolutePath)
                environment("FFMPEG_DIR", ffmpegDir)
                environment("SHERPA_ONNX_LIB_DIR", sherpaDir)
                environment("GGML_NATIVE", System.getenv("GGML_NATIVE") ?: "OFF")
                environment(
                    "BINDGEN_EXTRA_CLANG_ARGS_${targetTriple.replace('-', '_')}",
                    "--sysroot=${sysroot.absolutePath}",
                )
                if (androidJar != null) {
                    environment("ANDROID_JAR", androidJar)
                }
                if (abi == "x86_64") {
                    environment("ORT_LIB_LOCATION", sherpaDir)
                    environment("ORT_PREFER_DYNAMIC_LINK", "1")
                }
                environment("CARGO_ENCODED_RUSTFLAGS", rustFlags.joinToString("\u001f"))
                commandLine(
                    cargo.get(), "ndk",
                    "-t", abi,
                    "--platform", apiLevel.get().toString(),
                    "-o", out.absolutePath,
                    "build", "--release", "-p", "capcraft-android", "--lib",
                )
            }

            val abiOut = File(out, abi).apply { mkdirs() }
            val keep = setOf("libcapcraft_android.so")
            abiOut.listFiles()?.filter { it.isFile && it.name !in keep }?.forEach { it.delete() }

            val runtime = File(sherpaDir)
            if (runtime.isDirectory) {
                runtime.listFiles { f -> f.extension == "so" }.orEmpty().forEach { lib ->
                    lib.copyTo(File(abiOut, lib.name), overwrite = true)
                }
            }

            if (llvmStrip.isFile) {
                abiOut.listFiles { f -> f.extension == "so" }.orEmpty().forEach { soFile ->
                    execOperations.exec {
                        commandLine(llvmStrip.absolutePath, "--strip-debug", soFile.absolutePath)
                    }
                }
            }
        }
    }
}

abstract class UniffiBindgen : DefaultTask() {
    @get:Inject abstract val execOperations: ExecOperations
    @get:Input abstract val cargo: Property<String>
    @get:Input abstract val workspaceDir: Property<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val library: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        execOperations.exec {
            workingDir(workspaceDir.get())
            commandLine(
                cargo.get(), "run", "--quiet", "-p", "capcraft-android-bindgen", "--",
                "generate", library.get().asFile.absolutePath,
                "--language", "kotlin",
                "--out-dir", out.absolutePath,
                "--no-format",
            )
        }
    }
}

abstract class MaterialIconsTask : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val iconsDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val pkg = File(out, "io/github/artcraftandroid/capcraft/ui").apply { mkdirs() }
        val path = Regex("""<path\b[^>]*\bd="([^"]*)"""")
        val sb = StringBuilder()
        sb.appendLine("// Generated by app/build.gradle.kts (MaterialIconsTask) from assets/icons-material: do not edit.")
        sb.appendLine("package io.github.artcraftandroid.capcraft.ui\n")
        sb.appendLine("import androidx.compose.ui.graphics.vector.ImageVector\n")
        sb.appendLine("object MaterialIcons {")
        val files = iconsDir.get().asFile.listFiles { f -> f.extension == "svg" }.orEmpty().sortedBy { it.name }
        for (f in files) {
            val paths = path.findAll(f.readText()).map { it.groupValues[1] }.toList()
            if (paths.isEmpty()) continue
            val id = f.nameWithoutExtension.split('_', '-').joinToString("") { p -> p.replaceFirstChar { it.uppercase() } }
            val list = paths.joinToString(", ") { "\"" + it + "\"" }
            sb.appendLine("    val $id: ImageVector by lazy { material(\"${f.nameWithoutExtension}\", $list) }")
        }
        sb.appendLine("}")
        File(pkg, "MaterialIcons.kt").writeText(sb.toString())
    }
}

abstract class CopyFiles : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val files: ConfigurableFileCollection
    @get:Input abstract val targets: MapProperty<String, String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        for (file in files) {
            val target = targets.get()[file.name] ?: continue
            file.copyTo(File(out, target), overwrite = true)
        }
    }
}

abstract class LucideIconsTask : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val iconsDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val pkg = File(out, "io/github/artcraftandroid/capcraft/ui").apply { mkdirs() }
        val attr = Regex("""([\w-]+)="([^"]*)"""")
        val element = Regex("""<(path|circle|ellipse|rect|line|polyline|polygon)\b([^>]*)/?>""")
        fun n(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else v.toString()
        val sb = StringBuilder()
        sb.appendLine("// Generated by app/build.gradle.kts (LucideIconsTask) from assets/icons: do not edit.")
        sb.appendLine("package io.github.artcraftandroid.capcraft.ui\n")
        sb.appendLine("import androidx.compose.ui.graphics.vector.ImageVector\n")
        sb.appendLine("object LucideIcons {")
        val files = iconsDir.get().asFile.listFiles { f -> f.extension == "svg" }.orEmpty().sortedBy { it.name }
        for (f in files) {
            val paths = mutableListOf<String>()
            for (m in element.findAll(f.readText())) {
                val a = attr.findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] }
                fun d(k: String) = a[k]?.toDoubleOrNull() ?: 0.0
                when (m.groupValues[1]) {
                    "path" -> a["d"]?.let(paths::add)
                    "circle", "ellipse" -> {
                        val rx = if (m.groupValues[1] == "circle") d("r") else d("rx")
                        val ry = if (m.groupValues[1] == "circle") d("r") else d("ry")
                        val cx = d("cx"); val cy = d("cy")
                        paths += "M${n(cx - rx)} ${n(cy)}a${n(rx)} ${n(ry)} 0 1 0 ${n(2 * rx)} 0a${n(rx)} ${n(ry)} 0 1 0 ${n(-2 * rx)} 0"
                    }
                    "rect" -> {
                        val x = d("x"); val y = d("y"); val w = d("width"); val h = d("height")
                        val rx = minOf(a["rx"]?.toDoubleOrNull() ?: a["ry"]?.toDoubleOrNull() ?: 0.0, w / 2)
                        val ry = minOf(a["ry"]?.toDoubleOrNull() ?: rx, h / 2)
                        paths += if (rx <= 0.0) "M${n(x)} ${n(y)}h${n(w)}v${n(h)}h${n(-w)}Z" else
                            "M${n(x + rx)} ${n(y)}H${n(x + w - rx)}A${n(rx)} ${n(ry)} 0 0 1 ${n(x + w)} ${n(y + ry)}V${n(y + h - ry)}" +
                                "A${n(rx)} ${n(ry)} 0 0 1 ${n(x + w - rx)} ${n(y + h)}H${n(x + rx)}A${n(rx)} ${n(ry)} 0 0 1 ${n(x)} ${n(y + h - ry)}" +
                                "V${n(y + ry)}A${n(rx)} ${n(ry)} 0 0 1 ${n(x + rx)} ${n(y)}Z"
                    }
                    "line" -> paths += "M${n(d("x1"))} ${n(d("y1"))}L${n(d("x2"))} ${n(d("y2"))}"
                    "polyline", "polygon" -> {
                        val pts = (a["points"] ?: "").trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
                        if (pts.size >= 4) {
                            val s = StringBuilder("M${pts[0]} ${pts[1]}")
                            for (i in 2 until pts.size - 1 step 2) s.append("L${pts[i]} ${pts[i + 1]}")
                            if (m.groupValues[1] == "polygon") s.append("Z")
                            paths += s.toString()
                        }
                    }
                }
            }
            if (paths.isEmpty()) continue
            val id = f.nameWithoutExtension.split('-').joinToString("") { p -> p.replaceFirstChar { it.uppercase() } }
            val list = paths.joinToString(", ") { "\"" + it.replace("\"", "") + "\"" }
            sb.appendLine("    val $id: ImageVector by lazy { lucide(\"${f.nameWithoutExtension}\", $list) }")
        }
        sb.appendLine("}")
        File(pkg, "LucideIcons.kt").writeText(sb.toString())
    }
}

android {
    namespace = "io.github.artcraftandroid.capcraft"
    compileSdk = 37
    ndkVersion = providers.gradleProperty("capcraft.ndkVersion").getOrElse("27.2.12479018")

    defaultConfig {
        minSdk = minApi
        consumerProguardFiles("proguard-rules.pro")
        ndk { abiFilters.addAll(rustAbis) }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        create("optimized") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val cargoBuild = tasks.register<CargoNdkBuild>("cargoBuild$name") {
            group = "rust"
            description = "Builds libcapcraft_android.so for $rustAbis"
            cargo.set(cargoExecutable)
            workspaceDir.set(cargoWorkspaceDir.absolutePath)
            ndkDir.set(androidComponents.sdkComponents.ndkDirectory.map { it.asFile.absolutePath })
            sdkDir.set(androidComponents.sdkComponents.sdkDirectory.map { it.asFile.absolutePath })
            abis.set(rustAbis)
            apiLevel.set(minApi)
            outputs.upToDateWhen { false }
        }
        val bindgen = tasks.register<UniffiBindgen>("uniffiBindgen$name") {
            group = "rust"
            description = "Generates the Kotlin bindings of libcapcraft_android.so"
            cargo.set(cargoExecutable)
            workspaceDir.set(cargoWorkspaceDir.absolutePath)
            library.set(cargoBuild.flatMap { it.outputDir.file("${rustAbis.first()}/libcapcraft_android.so") })
        }
        val icons = tasks.register<LucideIconsTask>("lucideIcons$name") {
            iconsDir.set(File(crateDir, "assets/icons"))
        }
        val materialIcons = tasks.register<MaterialIconsTask>("materialIcons$name") {
            iconsDir.set(File(crateDir, "assets/icons-material"))
        }
        val repoDir = cargoWorkspaceDir.parentFile
        val licences = tasks.register<CopyFiles>("capcraftLicences$name") {
            files.from(
                File(repoDir, "LICENSE"),
                File(repoDir, "THIRD_PARTY_NOTICES.md"),
                File(crateDir, "NOTICE.md"),
                File(crateDir, "assets/icons/LICENSE-lucide.txt"),
                File(crateDir, "assets/icons-material/LICENSE-material-symbols.txt"),
            )
            targets.set(
                mapOf(
                    "LICENSE" to "licences/LICENSE.txt",
                    "THIRD_PARTY_NOTICES.md" to "licences/THIRD_PARTY_NOTICES.md",
                    "NOTICE.md" to "licences/NOTICE.md",
                    "LICENSE-lucide.txt" to "licences/LICENSE-lucide.txt",
                    "LICENSE-material-symbols.txt" to "licences/LICENSE-material-symbols.txt",
                ),
            )
        }
        variant.sources.assets?.addGeneratedSourceDirectory(licences, CopyFiles::outputDir)
        variant.sources.java?.addGeneratedSourceDirectory(icons, LucideIconsTask::outputDir)
        variant.sources.java?.addGeneratedSourceDirectory(materialIcons, MaterialIconsTask::outputDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoBuild, CargoNdkBuild::outputDir)
        variant.sources.java?.addGeneratedSourceDirectory(bindgen, UniffiBindgen::outputDir)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.jna) { artifact { type = "aar" } }
    testImplementation(libs.junit)
}
'''


def patch_versions_toml(android_dir: Path) -> None:
    toml = android_dir / "gradle" / "libs.versions.toml"
    text = toml.read_text(encoding="utf-8")
    text = re.sub(r'^agp\s*=\s*"[^"]*"', 'agp = "9.5.3"', text, flags=re.MULTILINE)
    text = re.sub(r'^kotlin\s*=\s*"[^"]*"', 'kotlin = "2.5.0"', text, flags=re.MULTILINE)
    if "android-library" not in text:
        text = text.replace(
            'android-application = { id = "com.android.application", version.ref = "agp" }',
            'android-application = { id = "com.android.application", version.ref = "agp" }\n'
            'android-library = { id = "com.android.library", version.ref = "agp" }',
        )
    toml.write_text(text, encoding="utf-8")


def patch_root_build_gradle(android_dir: Path) -> None:
    root_gradle = android_dir / "build.gradle.kts"
    root_gradle.write_text(
        "plugins {\n"
        "    alias(libs.plugins.android.library) apply false\n"
        "    alias(libs.plugins.kotlin.compose) apply false\n"
        "}\n",
        encoding="utf-8",
    )


def patch_app_build_gradle(android_dir: Path) -> None:
    app_gradle = android_dir / "app" / "build.gradle.kts"
    app_gradle.write_text(LIBRARY_APP_BUILD_GRADLE_KTS, encoding="utf-8")


def patch_manifest_and_resources(android_dir: Path) -> None:
    app_main = android_dir / "app" / "src" / "main"
    (app_main / "AndroidManifest.xml").write_text(LIBRARY_MANIFEST_XML, encoding="utf-8")
    (android_dir / "app" / "proguard-rules.pro").write_text(PROGUARD_RULES, encoding="utf-8")

    res_dir = app_main / "res"
    old_paths = res_dir / "xml" / "file_paths.xml"
    new_paths = res_dir / "xml" / "capcraft_file_paths.xml"
    if old_paths.is_file():
        shutil.copyfile(old_paths, new_paths)
        old_paths.unlink()

    (res_dir / "values" / "strings.xml").write_text(STRINGS_XML, encoding="utf-8")

    for obsolete in (
        res_dir / "mipmap-anydpi" / "ic_launcher.xml",
        res_dir / "drawable" / "ic_launcher_background.xml",
        res_dir / "drawable" / "ic_launcher_foreground.xml",
    ):
        if obsolete.is_file():
            obsolete.unlink()


def patch_kotlin_sources(android_dir: Path) -> None:
    pkg_dir = android_dir / "app" / "src" / "main" / "java" / "io" / "github" / "artcraftandroid" / "capcraft"

    # 1. Replace CapCraftApplication with singleton CapCraftRuntime
    old_app_kt = pkg_dir / "CapCraftApplication.kt"
    if old_app_kt.is_file():
        old_app_kt.unlink()
    (pkg_dir / "CapCraftRuntime.kt").write_text(CAPCRAFT_RUNTIME_KT, encoding="utf-8")

    # 2. Patch MainActivity.kt to use CapCraftRuntime and also support ACTION_EDIT
    main_act = pkg_dir / "MainActivity.kt"
    text = main_act.read_text(encoding="utf-8")
    text = text.replace(
        "val app = application as CapCraftApplication",
        "val engineDeferred = CapCraftRuntime.engine(application)",
    )
    text = text.replace(
        "LaunchedEffect(Unit) { ready = app.engine.await() }",
        "LaunchedEffect(Unit) { ready = engineDeferred.await() }",
    )
    if "Intent.ACTION_EDIT ->" not in text:
        text = text.replace(
            "            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))",
            "            Intent.ACTION_EDIT -> listOfNotNull(intent.data)\n"
            "            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: intent.data)",
        )
    main_act.write_text(text, encoding="utf-8")

    # 3. Patch HomeScreen.kt FileProvider authority to .capcraft.files
    home_kt = pkg_dir / "ui" / "home" / "HomeScreen.kt"
    home_text = home_kt.read_text(encoding="utf-8")
    home_text = home_text.replace(
        'homeContext.packageName + ".files"',
        'homeContext.packageName + ".capcraft.files"',
    )
    home_kt.write_text(home_text, encoding="utf-8")

    # 4. Patch ExportService.kt notification PendingIntent to return to CapCraft's MainActivity
    export_svc = pkg_dir / "engine" / "ExportService.kt"
    svc_text = export_svc.read_text(encoding="utf-8")
    old_opening = (
        "        private fun opening(context: Context): PendingIntent? {\n"
        "            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null\n"
        "            launch.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED\n"
        "            return PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)\n"
        "        }"
    )
    new_opening = (
        "        private fun opening(context: Context): PendingIntent? {\n"
        "            val launch = Intent(context, io.github.artcraftandroid.capcraft.MainActivity::class.java).apply {\n"
        "                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP\n"
        "            }\n"
        "            return PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)\n"
        "        }"
    )
    if old_opening in svc_text:
        svc_text = svc_text.replace(old_opening, new_opening)
    export_svc.write_text(svc_text, encoding="utf-8")

    # 5. Patch ExportScreen.kt: export under EmreGallery + API 26-28 compatibility fallback
    export_screen = pkg_dir / "ui" / "export" / "ExportScreen.kt"
    exp_text = export_screen.read_text(encoding="utf-8")
    exp_text = exp_text.replace('Environment.DIRECTORY_PICTURES + "/CapCraft"', 'Environment.DIRECTORY_PICTURES + "/EmreGallery"')
    exp_text = exp_text.replace('Environment.DIRECTORY_MOVIES + "/CapCraft"', 'Environment.DIRECTORY_MOVIES + "/EmreGallery"')
    exp_text = exp_text.replace('"CapCraft_"', '"EmreVideo_"')
    if "Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q" not in exp_text:
        if "import android.os.Build" not in exp_text:
            exp_text = exp_text.replace(
                "import android.os.Environment",
                "import android.os.Build\nimport android.os.Environment",
            )
        exp_text = exp_text.replace(
            "        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + \"/EmreGallery\")\n"
            "        put(MediaStore.Images.Media.IS_PENDING, 1)",
            "        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {\n"
            "            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + \"/EmreGallery\")\n"
            "            put(MediaStore.Images.Media.IS_PENDING, 1)\n"
            "        }",
        )
        exp_text = exp_text.replace(
            "        put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + \"/EmreGallery\")\n"
            "        put(MediaStore.Video.Media.IS_PENDING, 1)",
            "        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {\n"
            "            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + \"/EmreGallery\")\n"
            "            put(MediaStore.Video.Media.IS_PENDING, 1)\n"
            "        }",
        )
        exp_text = exp_text.replace(
            "MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)",
            "if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Images.Media.EXTERNAL_CONTENT_URI",
        )
        exp_text = exp_text.replace(
            "MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)",
            "if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Video.Media.EXTERNAL_CONTENT_URI",
        )
        exp_text = exp_text.replace(
            "    values.clear()\n    values.put(MediaStore.Images.Media.IS_PENDING, 0)\n    resolver.update(uri, values, null, null)",
            "    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {\n        values.clear()\n        values.put(MediaStore.Images.Media.IS_PENDING, 0)\n        resolver.update(uri, values, null, null)\n    }",
        )
        exp_text = exp_text.replace(
            "    values.clear()\n    values.put(MediaStore.Video.Media.IS_PENDING, 0)\n    resolver.update(uri, values, null, null)",
            "    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {\n        values.clear()\n        values.put(MediaStore.Video.Media.IS_PENDING, 0)\n        resolver.update(uri, values, null, null)\n    }",
        )
    export_screen.write_text(exp_text, encoding="utf-8")


def main() -> int:
    if len(sys.argv) != 2:
        print(f"Usage: {sys.argv[0]} <path-to-capcraft-android-checkout>", file=sys.stderr)
        return 2
    repo_dir = Path(sys.argv[1]).resolve()
    android_dir = repo_dir / "src" / "crates" / "capcraft-android" / "android"
    if not (android_dir / "settings.gradle.kts").is_file():
        print(f"ERROR: CapCraft android project not found at {android_dir}", file=sys.stderr)
        return 1

    patch_versions_toml(android_dir)
    patch_root_build_gradle(android_dir)
    patch_app_build_gradle(android_dir)
    patch_manifest_and_resources(android_dir)
    patch_kotlin_sources(android_dir)
    print(f"Patched CapCraft Android library successfully at {android_dir}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
