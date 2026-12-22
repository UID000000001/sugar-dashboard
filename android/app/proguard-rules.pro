# Keep @JavascriptInterface methods for Android WebView bridge
-keepattributes JavascriptInterface
-keepattributes *Annotation*

-keepclassmembers class io.github.uid000000001.sugardashboard.** {
    @android.webkit.JavascriptInterface <methods>;
}

-keep class io.github.uid000000001.sugardashboard.SugarJsBridge {
    <methods>;
}

# Keep WorkManager worker constructor
-keep class io.github.uid000000001.sugardashboard.BatterySyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
