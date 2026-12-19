# ProGuard / R8 rules for Emre Gallery Release Builds

# Preserve annotations, signatures, inner classes, and line numbers for reflection & crash diagnostics
-keepattributes *Annotation*,JavascriptInterface,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

# Keep classes and members annotated with @androidx.annotation.Keep
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# WebView @JavascriptInterface bridges (BrowserMediaExtractor & DirectBrowserView)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.amresalehin.emregallery.data.BrowserMediaExtractor$EmreMediaBridge {
    public <init>(...);
    @android.webkit.JavascriptInterface public *;
}

# Chaquopy Python SDK & Kotlin <-> Python JNI reflective bridges
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**
-keep class com.amresalehin.emregallery.data.PythonProgressBridge {
    public <init>(...);
    public void onProgress(long, long, long);
    *;
}
-keep class com.amresalehin.emregallery.data.AndroidMediaMuxer {
    public static ** INSTANCE;
    public static boolean hasAudioTrack(java.io.File);
    public static boolean hasVideoTrack(java.io.File);
    public static boolean muxVideoAndAudioPaths(java.lang.String, java.lang.String, java.lang.String);
    public static boolean muxVideoAndAudio(java.io.File, java.io.File, java.io.File);
    *;
}
-keep class com.amresalehin.emregallery.data.GalleryDlEngine { *; }

# Deep Read Tier-2 llama.cpp JNI bridge
-keep class com.amresalehin.emregallery.ocr.vlm.LlamaCppBridge {
    native <methods>;
    *;
}

# WorkManager CoroutineWorker reflective instantiation
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.amresalehin.emregallery.data.MediaDownloadWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# ONNX Runtime JNI
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Tesseract 4 Android JNI
-keep class com.googlecode.tesseract.android.** { *; }
-keep class cz.adaptech.tesseract4android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }
-dontwarn cz.adaptech.tesseract4android.**

# Google ML Kit Text Recognition (Latin, Chinese, Devanagari, Japanese, Korean)
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }
-keep class com.google.android.gms.vision.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.odml.**

# OSMDroid
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# Coil & OkHttp3 / Okio / Jsoup
-dontwarn coil.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# Media3 / ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# LibVLC JNI bindings (libvlc-all AAR does not ship consumer ProGuard rules;
# GalleryApplication warms up LibVLC 600ms after launch, so obfuscating org.videolan.libvlc
# causes an immediate native JNI crash on startup).
-keep class org.videolan.libvlc.** { *; }
-dontwarn org.videolan.libvlc.**

# Jetpack ViewModel / AndroidViewModel reflective constructors (required under R8 full mode)
-keep class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}
-keep class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}

# Background OCR WorkManager worker
-keep class com.amresalehin.emregallery.ocr.OcrBackgroundWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Room, App Startup, and WorkManager under AGP 9+ strictFullModeForKeepRules
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class * implements androidx.startup.Initializer {
    <init>();
}
-keep class * extends androidx.work.InputMerger {
    <init>();
}

# Drew Noakes metadata-extractor (EXIF, MakerNotes, IPTC, XMP, ICC)
-keep class com.drew.** { *; }
-dontwarn com.drew.**
-dontwarn com.adobe.internal.xmp.**

# File Explorer background foreground service
-keep class com.amresalehin.emregallery.files.FileTransferService {
    public <init>();
}

# Real Phil Harvey ExifTool Perl JNI bridge
-keep class com.amresalehin.emregallery.metadata.RealExifToolBridge {
    private static native int nativeRunExifTool(java.lang.String, java.lang.String, java.lang.String, java.lang.String);
}

# Bundled Rclone librclone JNI bridge
-keep class com.amresalehin.emregallery.rclone.RcloneNativeBridge {
    native <methods>;
    *;
}
-keep class com.amresalehin.emregallery.rclone.RcloneTransferService {
    public <init>();
}

# Bundled Brave adblock-rust JNI bridge
-keep class com.amresalehin.emregallery.data.BraveAdBlockNative {
    native <methods>;
    *;
}

# Bundled T8RIN/ImageToolbox full suite
-keep class com.t8rin.imagetoolbox.app.presentation.AppActivity { *; }
-keep class com.t8rin.imagetoolbox.app.presentation.components.ImageToolboxEmbeddedHost { *; }
-keep interface com.t8rin.imagetoolbox.app.presentation.components.ImageToolboxEmbeddedEntryPoint { *; }
-dontwarn com.t8rin.imagetoolbox.**

# Bundled CapCraft video editor (UniFFI/JNA + Rust JNI NativeContext + ExportService)
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class io.github.artcraftandroid.capcraft.core.** { *; }
-keep class io.github.artcraftandroid.capcraft.NativeContext { native <methods>; }
-keep class io.github.artcraftandroid.capcraft.MainActivity { *; }
-keep class io.github.artcraftandroid.capcraft.CapCraftRuntime { *; }
-keep class io.github.artcraftandroid.capcraft.CapCraftRuntimeKt { *; }
-keep class io.github.artcraftandroid.capcraft.CapCraftFileProvider { public <init>(); }
-keep class io.github.artcraftandroid.capcraft.engine.ExportService { public <init>(); }
-dontwarn java.awt.**
-dontwarn io.github.artcraftandroid.capcraft.**
