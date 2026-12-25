# Keep WebView JS bridge methods intact
-keepclassmembers class com.princecomputer.janmmrityupro.MainActivity$AndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
