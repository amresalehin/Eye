# ProGuard / R8 rules for Emre Release Builds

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
-keep class com.amresalehin.emre.browser.web.BrowserMediaExtractor$EmreMediaBridge {
    public <init>(...);
    @android.webkit.JavascriptInterface public *;
}

# Chaquopy Python SDK & Kotlin <-> Python JNI reflective bridges
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**
-keep class com.amresalehin.emre.browser.downloader.PythonProgressBridge {
    public <init>(...);
    public void onProgress(long, long, long);
    *;
}
-keep class com.amresalehin.emre.browser.downloader.AndroidMediaMuxer {
    public static ** INSTANCE;
    public static boolean hasAudioTrack(java.io.File);
    public static boolean hasVideoTrack(java.io.File);
    public static boolean muxVideoAndAudioPaths(java.lang.String, java.lang.String, java.lang.String);
    public static boolean muxVideoAndAudio(java.io.File, java.io.File, java.io.File);
    *;
}
-keep class com.amresalehin.emre.browser.downloader.GalleryDlEngine { *; }

# VLM OCR Tier-2 llama.cpp JNI bridge
-keep class com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge {
    native <methods>;
    *;
}

# WorkManager CoroutineWorker reflective instantiation
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.amresalehin.emre.browser.downloader.MediaDownloadWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.amresalehin.emre.bookmarks.WebClipWorker {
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
# EmreApplication warms up LibVLC 600ms after launch, so obfuscating org.videolan.libvlc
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
-keep class com.amresalehin.emre.ai.ocr.OcrBackgroundWorker {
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
-keep class com.amresalehin.emre.files.explorer.FileTransferService {
    public <init>();
}

# Real Phil Harvey ExifTool Perl JNI bridge
-keep class com.amresalehin.emre.metadata.RealExifToolBridge {
    private static native int nativeRunExifTool(java.lang.String, java.lang.String, java.lang.String, java.lang.String);
}

# Bundled Rclone librclone JNI bridge
-keep class com.amresalehin.emre.files.rclone.RcloneNativeBridge {
    native <methods>;
    *;
}
-keep class com.amresalehin.emre.files.rclone.RcloneTransferService {
    public <init>();
}

# Bundled Brave adblock-rust JNI bridge
-keep class com.amresalehin.emre.browser.adblock.AdBlockNative {
    native <methods>;
    *;
}

# Bundled T8RIN/ImageToolbox full suite
-keep class com.t8rin.imagetoolbox.app.presentation.AppActivity { *; }
-keep class com.t8rin.imagetoolbox.app.presentation.components.ImageToolboxEmbeddedHost { *; }
-keep interface com.t8rin.imagetoolbox.app.presentation.components.ImageToolboxEmbeddedEntryPoint { *; }
-dontwarn com.t8rin.imagetoolbox.**


# Keep JNI streaming callback interface for llama_ocr_jni.cpp
-keep interface com.amresalehin.emre.ai.ocr.aireader.LlamaTokenCallback {
    public boolean onToken(java.lang.String);
}
-keep class * implements com.amresalehin.emre.ai.ocr.aireader.LlamaTokenCallback {
    public boolean onToken(java.lang.String);
}

# Integrated offline document viewer rules
-keep class com.amresalehin.emre.docviewer.ScrollProbeWebView {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

-keep class com.amresalehin.emre.docviewer.IPdfRenderer { *; }
-keep class com.amresalehin.emre.docviewer.IPdfRenderer$** { *; }

-keep class com.amresalehin.emre.docviewer.PdfRenderService { public <init>(); }
-keep class com.amresalehin.emre.docviewer.PdfRenderService1 { public <init>(); }
-keep class com.amresalehin.emre.docviewer.PdfRenderService2 { public <init>(); }
-keep class com.amresalehin.emre.docviewer.PdfRenderService3 { public <init>(); }
-keep class com.amresalehin.emre.docviewer.DocumentViewerActivity { public <init>(); }

-dontwarn androidx.webkit.**

# Home Screen Widgets
-keep class * extends android.appwidget.AppWidgetProvider {
    public <init>();
}
-keep class com.amresalehin.emre.widgets.EmrePhotoWidgetConfigActivity {
    public <init>();
}

# TDLib (Telegram Drive)
-keep class org.drinkless.tdlib.** { *; }
-keep class org.drinkless.td.** { *; }
-dontwarn org.drinkless.tdlib.**
