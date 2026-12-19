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
import android.net.Uri
import android.system.Os
import androidx.compose.foundation.layout.fillMaxSize
import io.github.artcraftandroid.capcraft.core.ProjectSummary
import io.github.artcraftandroid.capcraft.core.createProject as coreCreateProject
import io.github.artcraftandroid.capcraft.core.deleteProject as coreDeleteProject
import io.github.artcraftandroid.capcraft.core.duplicateProject as coreDuplicateProject
import io.github.artcraftandroid.capcraft.core.init
import io.github.artcraftandroid.capcraft.core.listProjects as coreListProjects
import io.github.artcraftandroid.capcraft.core.renameProject as coreRenameProject
import io.github.artcraftandroid.capcraft.core.trashProject as coreTrashProject
import io.github.artcraftandroid.capcraft.core.trimMemory
import io.github.artcraftandroid.capcraft.engine.Threads
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Plain JVM projection of a native video editor project for the host app UI. */
data class CapCraftProjectInfo(
    val path: String,
    val name: String,
    val width: Int,
    val height: Int,
    val durationUs: Long,
    val modifiedMs: Long,
    val sizeBytes: Long,
    val coverPath: String?,
)

private fun ProjectSummary.toInfo(): CapCraftProjectInfo = CapCraftProjectInfo(
    path = path,
    name = name,
    width = width.toInt(),
    height = height.toInt(),
    durationUs = durationUs,
    modifiedMs = modifiedMs,
    sizeBytes = sizeBytes,
    coverPath = cover,
)

/**
 * Embedded singleton runtime for the video editing engine inside Emre Gallery's process.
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

    suspend fun ensureReady(application: Application): Result<Unit> = engine(application).await()

    suspend fun listProjects(): List<CapCraftProjectInfo> = withContext(Threads.commands) {
        coreListProjects().map { it.toInfo() }
    }

    suspend fun createProject(
        name: String,
        width: Int = 1080,
        height: Int = 1920,
        fps: Int = 30,
    ): CapCraftProjectInfo = withContext(Threads.commands) {
        coreCreateProject(name, width.toUInt(), height.toUInt(), fps.toUInt()).toInfo()
    }

    suspend fun renameProject(path: String, name: String): CapCraftProjectInfo =
        withContext(Threads.commands) {
            coreRenameProject(path, name).toInfo()
        }

    suspend fun duplicateProject(path: String, name: String): CapCraftProjectInfo =
        withContext(Threads.commands) {
            coreDuplicateProject(path, name).toInfo()
        }

    suspend fun trashProject(path: String) = withContext(Threads.commands) {
        coreTrashProject(path)
    }

    suspend fun deleteProject(path: String) = withContext(Threads.commands) {
        coreDeleteProject(path)
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && engineLoaded) {
            scope.launch { runCatching { trimMemory() } }
        }
    }
}

/** Dedicated FileProvider subclass so it merges cleanly alongside the host app's FileProvider. */
class CapCraftFileProvider : androidx.core.content.FileProvider()

/**
 * Monochrome-themed timeline editor embedded directly inside Emre Gallery's Compose hierarchy.
 * The host app provides its own native monochrome hub; this composable renders only the
 * timeline editor and its media picker overlay.
 */
@androidx.compose.runtime.Composable
fun CapCraftTimelineEditorScreen(
    projectPath: String,
    incomingUris: List<Uri> = emptyList(),
    initialTool: String? = null,
    darkTheme: Boolean = true,
    onClose: () -> Unit,
) {
    io.github.artcraftandroid.capcraft.ui.CapCraftTheme(darkTheme = darkTheme) {
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.fillMaxSize()
        ) {
            io.github.artcraftandroid.capcraft.ui.editor.EditorScreen(
                path = projectPath,
                incoming = incomingUris,
                then = initialTool,
                close = onClose,
            )
            io.github.artcraftandroid.capcraft.ui.common.MediaPickerHost()
        }
    }
}
"""


CAPCRAFT_THEME_KT = """\
package io.github.artcraftandroid.capcraft.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Syncs the embedded video editor with Emre Gallery's Light / Dark / System theme setting. */
val LocalCapCraftDarkTheme = staticCompositionLocalOf { true }

/**
 * Strictly monochrome palette matching Emre Gallery's neutral design system
 * (whites, grays, and near-blacks; zero cyan/blue decoration).
 */
object Palette {
    val Black = Color(0xFF101010)
    val Chrome = Color(0xFF141414)
    val Panel = Color(0xFF171717)
    val Card = Color(0xFF1E1E1E)
    val CardPressed = Color(0xFF262626)
    val Divider = Color(0xFF2F2F2F)
    val Accent = Color(0xFFEEEEEE)
    val OnAccent = Color(0xFF161616)
    val EditorTop = Color(0xFF101010)
    val Timeline = Color(0xFF171717)
    val DockSelected = Color(0xFF262626)
    val DockBack = Color(0xFF343434)
    val DockText = Color(0xFFD4D4D4)
    val Chip = Color(0xFF262626)
    val HintRow = Color(0xFF1E1E1E)
    val HintIcon = Color(0xFF808080)
    val Text = Color(0xFFEDEDED)
    val TextSecondary = Color(0xFFA8A8A8)
    val TextTertiary = Color(0xFF707070)
    val Disabled = Color(0xFF4D4D4D)
    /** Timeline clip rows rendered in distinct monochrome luminance steps. */
    val TextClip = Color(0xFF3D3D3D)
    val CaptionClip = Color(0xFF4A4A4A)
    val EffectClip = Color(0xFF353535)
    val FilterClip = Color(0xFF444444)
    val StickerClip = Color(0xFF525252)
    val AudioClip = Color(0xFF2B2B2B)
    val Beat = Color(0xFFEDEDED)
    val AudioWave = Color(0xFFBDBDBD)
    val OverlayClip = Color(0xFF303030)
    val Danger = Color(0xFFD94A4A)
}

object Type {
    val Title = TextStyle(color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    val Body = TextStyle(color = Palette.Text, fontSize = 14.sp)
    val BodyStrong = TextStyle(color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    val Small = TextStyle(color = Palette.TextSecondary, fontSize = 12.sp)
    val Tiny = TextStyle(color = Palette.TextSecondary, fontSize = 10.sp)
    val DockLabel = TextStyle(color = Palette.Text, fontSize = 10.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CapCraftTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = Palette.Accent,
            onPrimary = Palette.OnAccent,
            background = Palette.Black,
            surface = Palette.Panel,
            onSurface = Palette.Text,
            onBackground = Palette.Text,
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF202020),
            onPrimary = Color(0xFFFFFFFF),
            background = Color(0xFFFFFFFF),
            surface = Color(0xFFF6F6F6),
            onSurface = Color(0xFF141414),
            onBackground = Color(0xFF141414),
        )
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalRippleConfiguration provides null,
            LocalCapCraftDarkTheme provides darkTheme,
            content = content,
        )
    }
}
"""


LIBRARY_MANIFEST_XML = """\
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <!-- Voice-overs and local audio tracks inside the embedded video editor -->
    <uses-permission android:name="android.permission.RECORD_AUDIO" />
    <uses-permission android:name="android.permission.READ_MEDIA_AUDIO" />

    <application>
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
-keep class io.github.artcraftandroid.capcraft.CapCraftRuntimeKt { *; }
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

    # 4. Neutralize HomeScreen.kt enableEdgeToEdge overrides so host app's transparent system bars stay intact
    home_text = home_kt.read_text(encoding="utf-8")
    home_text = re.sub(
        r"    DisposableEffect\(activity, overPicture, dark\) \{[\s\S]*?\n    \}\n",
        "    // System bars are managed by the host Emre Gallery MainActivity.\n",
        home_text,
        count=1,
    )
    home_kt.write_text(home_text, encoding="utf-8")

    # 4b. Replace ui/Theme.kt with Emre Gallery's strictly monochrome palette & zero-ripple theme
    (pkg_dir / "ui" / "Theme.kt").write_text(CAPCRAFT_THEME_KT, encoding="utf-8")

    # 4c. Neutralize user-facing third-party branding strings in MediaPicker.kt
    picker_kt = pkg_dir / "ui" / "common" / "MediaPicker.kt"
    if picker_kt.is_file():
        picker_text = picker_kt.read_text(encoding="utf-8")
        picker_text = picker_text.replace(
            "CapCraft can see only the photos and videos you chose",
            "Video Editor can see only the photos and videos you chose",
        )
        picker_kt.write_text(picker_text, encoding="utf-8")

    # 5. Patch ExportScreen.kt: export under EmreGallery + API 26-28 compatibility fallback
    export_screen = pkg_dir / "ui" / "export" / "ExportScreen.kt"
    exp_text = export_screen.read_text(encoding="utf-8")
    exp_text = exp_text.replace('Environment.DIRECTORY_PICTURES + "/CapCraft"', 'Environment.DIRECTORY_PICTURES + "/EmreGallery"')
    exp_text = exp_text.replace('Environment.DIRECTORY_MOVIES + "/CapCraft"', 'Environment.DIRECTORY_MOVIES + "/EmreGallery"')
    exp_text = exp_text.replace('"CapCraft_"', '"EmreVideo_"')
    exp_text = exp_text.replace("You can leave CapCraft while the video saves", "You can leave Emre Gallery while the video saves")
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
