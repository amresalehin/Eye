# Consumer ProGuard / R8 rules for the bundled Gander viewer module.
# Preserves custom views inflated from XML, AIDL IPC binder stubs, isolated services,
# content providers, and WebView / SubsamplingScaleImageView reflective entry points
# under R8 full mode.

-keep class com.arjun.gander.TwoLineName {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

-keep class com.arjun.gander.ScrollProbeWebView {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

-keep class com.arjun.gander.IPdfRenderer { *; }
-keep class com.arjun.gander.IPdfRenderer$** { *; }

-keep class com.arjun.gander.PdfRenderService { public <init>(); }
-keep class com.arjun.gander.PdfRenderService1 { public <init>(); }
-keep class com.arjun.gander.PdfRenderService2 { public <init>(); }
-keep class com.arjun.gander.PdfRenderService3 { public <init>(); }
-keep class com.arjun.gander.PdfThumbService { public <init>(); }
-keep class com.arjun.gander.ArchiveProvider { public <init>(); }
-keep class com.arjun.gander.ViewerActivity { public <init>(); }
-keep class com.arjun.gander.InternalViewer { public <init>(); }
-keep class com.arjun.gander.MainActivity { public <init>(); }

-keep class com.davemorrissey.labs.subscaleview.** { *; }
-dontwarn com.davemorrissey.labs.subscaleview.**
-dontwarn androidx.webkit.**
