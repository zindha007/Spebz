package com.spendwise.expensetracker;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;
import android.view.View;
import android.content.res.Configuration;
import android.graphics.Color;
import android.view.Window;
import android.view.WindowManager;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import android.graphics.BitmapFactory;
import android.graphics.Bitmap;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.annotation.NonNull;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import java.util.concurrent.Executor;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends AppCompatActivity {
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private Uri cameraImageUri;
    private boolean pendingChooserAfterPermission = false;
    private String pendingSharePayload = null;
    private String pendingQuickAction = null;
    private boolean pageLoaded = false;
    private int lastInsetTop = 0;
    private int lastInsetRight = 0;
    private int lastInsetBottom = 0;
    private int lastInsetLeft = 0;
    private boolean lastKbOpen = false;
    private String lastInsetSig = "";

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (result.getResultCode() == RESULT_OK) {
                Intent data = result.getData();
                if (data != null && data.getData() != null) {
                    results = new Uri[]{ data.getData() };
                } else if (cameraImageUri != null) {
                    results = new Uri[]{ cameraImageUri };
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
            cameraImageUri = null;
        });

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (pendingChooserAfterPermission) {
                pendingChooserAfterPermission = false;
                launchFileAndCameraChooser(Boolean.TRUE.equals(granted));
            }
        });

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setupEdgeToEdge();
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.origin_open_enter, R.anim.origin_open_exit);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.origin_close_enter, R.anim.origin_close_exit);
        }

        webView = new WebView(this);
        setContentView(webView);
        attachSafeInsetsListener();

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setTextZoom(100);
        webView.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        webView.setBackgroundColor(Color.parseColor("#09090B"));
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        }
        requestMaxRefreshRate();
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setDatabaseEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pageLoaded = true;
                pushSafeInsetsToWeb(true);
                deliverPendingShare();
                deliverPendingQuickAction();
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                WebView webView,
                ValueCallback<Uri[]> callback,
                FileChooserParams fileChooserParams
            ) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;

                boolean hasCamera = ContextCompat.checkSelfPermission(
                    MainActivity.this, Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED;

                if (!hasCamera) {
                    pendingChooserAfterPermission = true;
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
                } else {
                    launchFileAndCameraChooser(true);
                }
                return true;
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                final OnBackPressedCallback self = this;
                if (webView != null && pageLoaded) {
                    webView.evaluateJavascript(
                        "(function(){return Boolean(window.handleAndroidBack && window.handleAndroidBack());})()",
                        val -> {
                            if ("true".equals(val)) return;
                            if (isFinishing() || isDestroyed()) return;
                            if (webView != null && webView.canGoBack()) {
                                webView.goBack();
                            } else {
                                self.setEnabled(false);
                                getOnBackPressedDispatcher().onBackPressed();
                            }
                        }
                    );
                } else if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
        handleIncomingIntent(getIntent());
    }

    private void setupEdgeToEdge() {
        try {
            Window window = getWindow();
            if (window == null) return;
            WindowCompat.setDecorFitsSystemWindows(window, false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                window.setAttributes(lp);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                window.setAttributes(lp);
            }
            applySystemBarAppearance(false);
        } catch (Exception ignored) {}
    }

    private void applySystemBarAppearance(boolean lightBackground) {
        try {
            Window window = getWindow();
            if (window == null) return;
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
            if (controller != null) {
                controller.setAppearanceLightStatusBars(lightBackground);
                controller.setAppearanceLightNavigationBars(lightBackground);
            }
        } catch (Exception ignored) {}
    }

    private void attachSafeInsetsListener() {
        if (webView == null) return;
        ViewCompat.setOnApplyWindowInsetsListener(webView, (v, windowInsets) -> {
            try {
                Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
                boolean kbOpen = windowInsets.isVisible(WindowInsetsCompat.Type.ime()) || ime.bottom > 0;
                int padBottom = kbOpen ? ime.bottom : 0;
                if (v.getPaddingBottom() != padBottom) {
                    v.setPadding(0, 0, 0, padBottom);
                }
                float density = getResources().getDisplayMetrics().density;
                if (density <= 0f) density = 1f;
                lastInsetTop = Math.max(0, Math.round(bars.top / density));
                lastInsetRight = Math.max(0, Math.round(bars.right / density));
                lastInsetBottom = kbOpen ? 0 : Math.max(0, Math.round(bars.bottom / density));
                lastInsetLeft = Math.max(0, Math.round(bars.left / density));
                lastKbOpen = kbOpen;
                pushSafeInsetsToWeb(false);
            } catch (Exception ignored) {}
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(webView);
    }

    private void pushSafeInsetsToWeb(boolean force) {
        if (!pageLoaded || webView == null) return;
        String sig = lastInsetTop + ":" + lastInsetRight + ":" + lastInsetBottom + ":" + lastInsetLeft + ":" + lastKbOpen;
        if (!force && sig.equals(lastInsetSig)) return;
        lastInsetSig = sig;
        final String js = "window.setNativeSafeInsets && window.setNativeSafeInsets("
            + lastInsetTop + "," + lastInsetRight + "," + lastInsetBottom + ","
            + lastInsetLeft + "," + (lastKbOpen ? "true" : "false") + ");";
        runOnUiThread(() -> {
            if (webView != null && !isFinishing() && !isDestroyed()) {
                webView.evaluateJavascript(js, null);
            }
        });
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (webView != null) {
            ViewCompat.requestApplyInsets(webView);
            pushSafeInsetsToWeb(true);
        }
    }

    private void requestMaxRefreshRate() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Display display = getWindowManager().getDefaultDisplay();
                if (display != null) {
                    Display.Mode[] modes = display.getSupportedModes();
                    float maxHz = display.getRefreshRate();
                    for (Display.Mode m : modes) {
                        if (m.getRefreshRate() > maxHz) maxHz = m.getRefreshRate();
                    }
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.preferredRefreshRate = maxHz;
                    getWindow().setAttributes(lp);
                }
            }
        } catch (Exception ignored) {}
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String quickAction = intent.getStringExtra("quick_tile_action");
        if (quickAction != null && !quickAction.isEmpty()) {
            pendingQuickAction = quickAction;
            deliverPendingQuickAction();
            return;
        }
        String action = intent.getAction();
        String type = intent.getType();
        if (Intent.ACTION_SEND.equals(action) && type != null) {
            try {
                JSONObject obj = new JSONObject();
                String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
                String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
                String combined = "";
                if (subject != null && !subject.trim().isEmpty()) combined += subject.trim() + " ";
                if (sharedText != null && !sharedText.trim().isEmpty()) combined += sharedText.trim();
                obj.put("text", combined.trim());

                if (type.startsWith("image/")) {
                    Uri imgUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                    if (imgUri != null) {
                        String dataUrl = readImageUriAsBase64(imgUri);
                        if (dataUrl != null) obj.put("image", dataUrl);
                    }
                }
                pendingSharePayload = obj.toString();
                if (pageLoaded) {
                    deliverPendingShare();
                }
            } catch (Exception ignored) {}
        }
    }

    private void deliverPendingShare() {
        if (pendingSharePayload == null || webView == null) return;
        final String payload = pendingSharePayload;
        pendingSharePayload = null;
        runOnUiThread(() -> {
            String js = "window.onNativeShareReceived && window.onNativeShareReceived(" + JSONObject.quote(payload) + ");";
            webView.evaluateJavascript(js, null);
        });
    }

    private String readImageUriAsBase64(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            Bitmap orig = BitmapFactory.decodeStream(is);
            if (orig == null) return null;
            int maxDim = 900;
            int w = orig.getWidth();
            int h = orig.getHeight();
            Bitmap scaled = orig;
            if (w > maxDim || h > maxDim) {
                float ratio = Math.min((float) maxDim / w, (float) maxDim / h);
                scaled = Bitmap.createScaledBitmap(orig, Math.max(1, (int) (w * ratio)), Math.max(1, (int) (h * ratio)), true);
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos);
            String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
            return "data:image/jpeg;base64," + b64;
        } catch (Exception e) {
            return null;
        }
    }

    private void launchFileAndCameraChooser(boolean includeCamera) {
        Intent captureIntent = null;
        cameraImageUri = null;
        if (includeCamera) {
            Intent tempCapture = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            if (tempCapture.resolveActivity(getPackageManager()) != null) {
                try {
                    File photoFile = File.createTempFile("bill_", ".jpg", getCacheDir());
                    cameraImageUri = FileProvider.getUriForFile(
                        MainActivity.this,
                        getPackageName() + ".fileprovider",
                        photoFile
                    );
                    tempCapture.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
                    tempCapture.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    captureIntent = tempCapture;
                } catch (IOException ignored) {
                    cameraImageUri = null;
                }
            }
        }

        Intent contentIntent = new Intent(Intent.ACTION_GET_CONTENT);
        contentIntent.addCategory(Intent.CATEGORY_OPENABLE);
        contentIntent.setType("*/*");
        String[] mimeTypes = {"image/*", "text/csv", "text/comma-separated-values", "application/json", "text/plain"};
        contentIntent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);

        Intent chooser = Intent.createChooser(contentIntent, "Select Bill Photo or CSV");
        if (captureIntent != null) {
            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{ captureIntent });
        }
        fileChooserLauncher.launch(chooser);
    }

    private void writeBytesToDownloads(String filename, String mimeType, byte[] data) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, filename);
                values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri != null) {
                    try (OutputStream out = resolver.openOutputStream(uri)) {
                        if (out != null) out.write(data);
                    }
                }
            } else {
                File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir != null) {
                    File file = new File(dir, filename);
                    try (FileOutputStream fos = new FileOutputStream(file)) {
                        fos.write(data);
                    }
                }
            }
            runOnUiThread(() -> Toast.makeText(MainActivity.this, "Saved to Downloads/" + filename, Toast.LENGTH_SHORT).show());
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, "Save failed: " + e.getMessage(), Toast.LENGTH_SHORT).show());
        }
    }

    private class AndroidBridge {


        @JavascriptInterface
        public void setSystemBarsLight(boolean light) {
            runOnUiThread(() -> applySystemBarAppearance(light));
        }

        @JavascriptInterface
        public boolean isBiometricAvailable() {
            BiometricManager bm = BiometricManager.from(MainActivity.this);
            int res = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG | BiometricManager.Authenticators.BIOMETRIC_WEAK);
            return res == BiometricManager.BIOMETRIC_SUCCESS;
        }

        @JavascriptInterface
        public void authenticateBiometric() {
            runOnUiThread(() -> {
                BiometricManager bm = BiometricManager.from(MainActivity.this);
                int canAuth = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG | BiometricManager.Authenticators.BIOMETRIC_WEAK);
                if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
                    webView.evaluateJavascript("window.onNativeBiometricResult && window.onNativeBiometricResult(false, 'Fingerprint not enrolled on device')", null);
                    return;
                }
                Executor executor = ContextCompat.getMainExecutor(MainActivity.this);
                final int[] failedCount = {0};
                final BiometricPrompt[] promptRef = new BiometricPrompt[1];
                BiometricPrompt biometricPrompt = new BiometricPrompt(MainActivity.this, executor, new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                        super.onAuthenticationSucceeded(result);
                        webView.evaluateJavascript("window.onNativeBiometricResult && window.onNativeBiometricResult(true, '', false)", null);
                    }

                    @Override
                    public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                        super.onAuthenticationError(errorCode, errString);
                        String safeMsg = (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON)
                            ? "Enter your 4-digit PIN"
                            : "Fingerprint failed - enter PIN";
                        webView.evaluateJavascript("window.onNativeBiometricResult && window.onNativeBiometricResult(false, '" + safeMsg + "', true)", null);
                    }

                    @Override
                    public void onAuthenticationFailed() {
                        super.onAuthenticationFailed();
                        failedCount[0]++;
                        if (failedCount[0] >= 2 && promptRef[0] != null) {
                            promptRef[0].cancelAuthentication();
                            webView.evaluateJavascript("window.onNativeBiometricResult && window.onNativeBiometricResult(false, 'Fingerprint not recognized - enter PIN', true)", null);
                        }
                    }
                });
                promptRef[0] = biometricPrompt;

                BiometricPrompt.PromptInfo promptInfo = new BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Unlock SpendZwise")
                    .setSubtitle("Use your fingerprint to unlock")
                    .setNegativeButtonText("Use PIN")
                    .build();

                biometricPrompt.authenticate(promptInfo);
            });
        }

        @JavascriptInterface
        public void saveJsonFile(String filename, String content) {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            writeBytesToDownloads(filename, "application/json", bytes);
        }

        @JavascriptInterface
        public void saveTextFile(String filename, String content) {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            writeBytesToDownloads(filename, "text/csv", bytes);
        }

        @JavascriptInterface
        public void saveBase64Image(String filename, String dataUrl) {
            if (dataUrl == null) return;
            String base64Part = dataUrl.contains(",") ? dataUrl.substring(dataUrl.indexOf(",") + 1) : dataUrl;
            byte[] bytes = Base64.decode(base64Part, Base64.DEFAULT);
            writeBytesToDownloads(filename, "image/jpeg", bytes);
        }
    }

    @Override
    public void finish() {
        super.finish();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overridePendingTransition(R.anim.origin_close_enter, R.anim.origin_close_exit);
        }
    }

    private void deliverPendingQuickAction() {
        if (!pageLoaded || pendingQuickAction == null || webView == null) return;
        final String action = pendingQuickAction;
        pendingQuickAction = null;
        runOnUiThread(() -> webView.evaluateJavascript(
            "window.handleQuickTileAction && window.handleQuickTileAction(" + JSONObject.quote(action) + ");",
            null
        ));
    }
}
