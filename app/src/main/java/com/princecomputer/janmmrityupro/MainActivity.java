package com.princecomputer.janmmrityupro;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.webkit.WebViewAssetLoader;

import org.json.JSONArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_CAMERA_CAPTURE = 1002;
    private static final int REQ_CAMERA_PERM = 2001;

    private WebView webView;
    private File sharedDir;
    private boolean pageLoaded = false;

    private ValueCallback<Uri[]> filePathCallback;
    private Uri pendingCameraUri;
    private WebChromeClient.FileChooserParams pendingChooserParams;

    private final List<String> pendingSharedUrls = new ArrayList<>();
    private long lastBackPressTime = 0;

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        sharedDir = new File(getCacheDir(), "shared_docs");
        if (!sharedDir.exists()) sharedDir.mkdirs();

        webView = new WebView(this);
        setContentView(webView);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .addPathHandler("/shared/", path -> {
                    try {
                        File f = new File(sharedDir, new File(path).getName());
                        if (!f.exists() || !f.isFile()) return null;
                        String lower = f.getName().toLowerCase();
                        String mime = lower.endsWith(".pdf") ? "application/pdf"
                                : (lower.endsWith(".png") ? "image/png" : "image/jpeg");
                        return new WebResourceResponse(mime, null, new FileInputStream(f));
                    } catch (Exception e) {
                        return null;
                    }
                })
                .build();

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pageLoaded = true;
                if (!pendingSharedUrls.isEmpty()) {
                    List<String> toSend = new ArrayList<>(pendingSharedUrls);
                    pendingSharedUrls.clear();
                    deliverSharedUrlsToWebView(toSend);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri != null && ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                        && !"appassets.androidplatform.net".equals(uri.getHost())) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, uri));
                        return true;
                    } catch (Exception ignored) {}
                }
                return false;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                    WebView webView,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params
            ) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                pendingChooserParams = params;
                boolean directCapture = params != null && params.isCaptureEnabled();
                boolean isMulti = params != null && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;

                if (directCapture) {
                    launchDirectCameraWithPermission();
                } else {
                    launchFileOrGalleryChooser(params, isMulti);
                }
                return true;
            }
        });

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        handleIncomingShareIntent(getIntent());
        webView.loadUrl("https://appassets.androidplatform.net/assets/prince_computer_janm_mrityu_pro_v3.2.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingShareIntent(intent);
    }

    private void handleIncomingShareIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        String type = intent.getType();
        if (type == null) return;

        List<Uri> sharedUris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) sharedUris.add(uri);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (uris != null) sharedUris.addAll(uris);
        }
        if (sharedUris.isEmpty()) return;

        List<String> served = new ArrayList<>();
        boolean isPdfMime = type.toLowerCase().contains("pdf");
        for (int i = 0; i < sharedUris.size(); i++) {
            Uri u = sharedUris.get(i);
            String ext = isPdfMime ? ".pdf" : ".jpg";
            String url = copyUriToSharedUrl(u, "shared_" + System.currentTimeMillis() + "_" + (i + 1) + ext);
            if (url != null) served.add(url);
        }
        if (served.isEmpty()) return;

        if (pageLoaded) {
            deliverSharedUrlsToWebView(served);
        } else {
            pendingSharedUrls.addAll(served);
        }
    }

    private void deliverSharedUrlsToWebView(List<String> urls) {
        if (urls == null || urls.isEmpty()) return;
        JSONArray arr = new JSONArray();
        for (String u : urls) arr.put(u);
        final String js = "if(window.onNativeSharedFiles){window.onNativeSharedFiles(" + arr.toString() + ");}";
        runOnUiThread(() -> webView.evaluateJavascript(js, null));
    }

    private String copyUriToSharedUrl(Uri srcUri, String fileName) {
        try {
            if (!sharedDir.exists()) sharedDir.mkdirs();
            File outFile = new File(sharedDir, fileName);
            try (InputStream in = getContentResolver().openInputStream(srcUri);
                 FileOutputStream out = new FileOutputStream(outFile)) {
                if (in == null) return null;
                byte[] buf = new byte[16384];
                int len;
                while ((len = in.read(buf)) > 0) {
                    out.write(buf, 0, len);
                }
            }
            return "https://appassets.androidplatform.net/shared/" + outFile.getName();
        } catch (Exception ignored) {
            return null;
        }
    }

    private void launchDirectCameraWithPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.CAMERA},
                    REQ_CAMERA_PERM
            );
            return;
        }
        openCameraIntent();
    }

    private void openCameraIntent() {
        try {
            File photoFile = File.createTempFile("affidavit_cam_", ".jpg", getCacheDir());
            pendingCameraUri = FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".fileprovider",
                    photoFile
            );
            Intent camIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            camIntent.putExtra(MediaStore.EXTRA_OUTPUT, pendingCameraUri);
            camIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(camIntent, REQ_CAMERA_CAPTURE);
        } catch (Exception e) {
            Toast.makeText(this, "Camera open nahi ho saka: " + e.getMessage(), Toast.LENGTH_LONG).show();
            clearFileCallback();
        }
    }

    private void launchFileOrGalleryChooser(WebChromeClient.FileChooserParams params, boolean allowMultiple) {
        try {
            Intent contentIntent = new Intent(Intent.ACTION_GET_CONTENT);
            contentIntent.addCategory(Intent.CATEGORY_OPENABLE);
            if (allowMultiple) {
                contentIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }
            String[] acceptTypes = (params != null) ? params.getAcceptTypes() : null;
            String joined = "";
            if (acceptTypes != null) {
                StringBuilder sb = new StringBuilder();
                for (String t : acceptTypes) {
                    if (t != null) sb.append(t.toLowerCase()).append(",");
                }
                joined = sb.toString();
            }
            if (joined.contains("json")) {
                contentIntent.setType("*/*");
            } else if (joined.contains("image") && joined.contains("pdf")) {
                contentIntent.setType("*/*");
                contentIntent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf"});
            } else if (joined.contains("image")) {
                contentIntent.setType("image/*");
            } else {
                contentIntent.setType("*/*");
            }
            Intent chooser = Intent.createChooser(contentIntent, "Photo, PDF ya File chunein");
            startActivityForResult(chooser, REQ_FILE_CHOOSER);
        } catch (Exception e) {
            Toast.makeText(this, "File picker open nahi hua", Toast.LENGTH_SHORT).show();
            clearFileCallback();
        }
    }

    private void clearFileCallback() {
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        pendingCameraUri = null;
        pendingChooserParams = null;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQ_CAMERA_PERM) {
            if (granted) {
                openCameraIntent();
            } else {
                Toast.makeText(this, "Camera permission allow karein", Toast.LENGTH_SHORT).show();
                if (pendingChooserParams != null) {
                    boolean isMulti = pendingChooserParams.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE;
                    launchFileOrGalleryChooser(pendingChooserParams, isMulti);
                } else {
                    clearFileCallback();
                }
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (filePathCallback == null) return;

        Uri[] results = null;
        if (resultCode == Activity.RESULT_OK) {
            if (requestCode == REQ_CAMERA_CAPTURE && pendingCameraUri != null) {
                results = new Uri[]{pendingCameraUri};
            } else if (requestCode == REQ_FILE_CHOOSER && data != null) {
                ClipData clipData = data.getClipData();
                if (clipData != null && clipData.getItemCount() > 0) {
                    int cnt = clipData.getItemCount();
                    results = new Uri[cnt];
                    for (int i = 0; i < cnt; i++) {
                        results[i] = clipData.getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
        }
        filePathCallback.onReceiveValue(results);
        filePathCallback = null;
        pendingCameraUri = null;
        pendingChooserParams = null;
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript("window.handleAndroidBack ? window.handleAndroidBack() : false", value -> {
                if ("true".equals(value)) return;
                long now = System.currentTimeMillis();
                if (now - lastBackPressTime < 2000) {
                    MainActivity.super.onBackPressed();
                } else {
                    lastBackPressTime = now;
                    Toast.makeText(MainActivity.this, "App band karne ke liye Back dobara dabayein", Toast.LENGTH_SHORT).show();
                }
            });
        } else {
            super.onBackPressed();
        }
    }

    public class AndroidBridge {

        @JavascriptInterface
        public void printPage(String title) {
            runOnUiThread(() -> {
                try {
                    PrintManager printManager = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                    if (printManager == null) {
                        Toast.makeText(MainActivity.this, "Print service uplabdh nahi hai", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String safeJob = (title == null || title.trim().isEmpty())
                            ? "Prince_Janm_Mrityu_Affidavit"
                            : title.replaceAll("[/\\\\:*?\"<>|]", "_");
                    PrintDocumentAdapter adapter = webView.createPrintDocumentAdapter(safeJob);
                    PrintAttributes attrs = new PrintAttributes.Builder()
                            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                            .build();
                    printManager.print(safeJob, adapter, attrs);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Print error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface
        public void saveAndShareFile(String filename, String mimeType, String base64Data) {
            runOnUiThread(() -> {
                try {
                    byte[] bytes = Base64.decode(base64Data, Base64.DEFAULT);
                    String safeName = (filename == null || filename.trim().isEmpty())
                            ? "affidavit_backup.json" : filename.replaceAll("[/\\\\:*?\"<>|]", "_");

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                        cv.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                        cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PrinceJanmMrityuPro");
                        Uri savedUri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                        if (savedUri != null) {
                            try (OutputStream os = getContentResolver().openOutputStream(savedUri)) {
                                if (os != null) os.write(bytes);
                            }
                        }
                    } else {
                        File dlDir = new File(
                                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                                "PrinceJanmMrityuPro"
                        );
                        if (!dlDir.exists()) dlDir.mkdirs();
                        File outFile = new File(dlDir, safeName);
                        try (FileOutputStream fos = new FileOutputStream(outFile)) {
                            fos.write(bytes);
                        }
                    }

                    File shareFile = new File(getCacheDir(), safeName);
                    try (FileOutputStream fos = new FileOutputStream(shareFile)) {
                        fos.write(bytes);
                    }
                    Uri shareUri = FileProvider.getUriForFile(
                            MainActivity.this,
                            getPackageName() + ".fileprovider",
                            shareFile
                    );
                    Intent shareIntent = new Intent(Intent.ACTION_SEND);
                    shareIntent.setType(mimeType);
                    shareIntent.putExtra(Intent.EXTRA_STREAM, shareUri);
                    shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

                    Toast.makeText(MainActivity.this, "Saved: Downloads/PrinceJanmMrityuPro/" + safeName, Toast.LENGTH_LONG).show();
                    startActivity(Intent.createChooser(shareIntent, "Share ya Save karein: " + safeName));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "File save error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        }
    }
}
