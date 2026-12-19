package com.cedarrockmedia.brainonbrainoff;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.WindowManager;
import android.graphics.Bitmap;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.RequestConfiguration;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;

import java.util.concurrent.atomic.AtomicBoolean;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.SystemBarStyle;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.webkit.WebViewAssetLoader;

/**
 * Brain On Brain Off — the app's screens are the web page bundled in assets/www,
 * served from a private https address so storage and fonts work offline.
 */
public class MainActivity extends ComponentActivity {

    private static final String HOST = "appassets.androidplatform.net";
    private static final String START = "https://" + HOST + "/assets/www/index.html";
    private static final int DARK = 0xFF140D08;

    private WebView web;
    private boolean DEBUG;

    // Ads: one bottom banner, hidden while the brain is on.
    private FrameLayout adBox;
    private AdView adView;
    private ConsentInformation consent;
    private final AtomicBoolean adsStarted = new AtomicBoolean(false);
    private boolean adWanted = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this, SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT));
        super.onCreate(savedInstanceState);

        // Test builds only: extra logging for the automated emulator test.
        DEBUG = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (DEBUG) WebView.setWebContentsDebuggingEnabled(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(DARK);
        web = new WebView(this);
        web.setBackgroundColor(DARK);
        root.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        adBox = new FrameLayout(this);
        adBox.setBackgroundColor(DARK);
        adBox.setVisibility(View.GONE);
        root.addView(adBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        setContentView(root);

        // Keep the app clear of the status bar, navigation bar and camera cut-out.
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setTextZoom(100);

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .setDomain(HOST)
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (DEBUG) Log.i("BOBO", "page started " + url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (DEBUG) Log.i("BOBO", "page finished " + url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (DEBUG) Log.w("BOBO", "load error " + request.getUrl() + " " + error.getErrorCode() + " " + error.getDescription());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (HOST.equals(uri.getHost())) return false;
                openExternal(uri);
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (DEBUG) Log.i("BOBO", "console " + m.messageLevel() + ": " + m.message() + " @" + m.lineNumber());
                return true;
            }
        });

        web.addJavascriptInterface(new Bridge(), "Android");

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                web.evaluateJavascript("(window.boboBack&&window.boboBack())===true", value -> {
                    if (!"true".equals(value)) {
                        setEnabled(false);
                        getOnBackPressedDispatcher().onBackPressed();
                        setEnabled(true);
                    }
                });
            }
        });

        if (DEBUG) startTestReporter();

        startConsentThenAds();

        // Always load fresh: the page keeps its own saved state (oath, clock, sounds),
        // and restoring an old WebView session can leave a blank screen.
        if (DEBUG) Log.i("BOBO", "onCreate, restarted=" + (savedInstanceState != null));
        web.loadUrl(START);
    }

    /** Test builds only: log where the main buttons are on screen, for the automated emulator test. */
    private void startTestReporter() {
        final Handler h = new Handler(Looper.getMainLooper());
        final String js = "(function(){var o={},d=window.devicePixelRatio||1,m={hold:'#hold',lever:'#lever',"
                + "sounds:'.tabs button[data-p=sounds]',share:'.tabs button[data-p=share]'};"
                + "for(var k in m){var e=document.querySelector(m[k]);if(!e)continue;var r=e.getBoundingClientRect();"
                + "if(r.width)o[k]=[(r.left+r.width/2)*d,(r.top+r.height/2)*d]}return JSON.stringify(o)})()";
        h.post(new Runnable() {
            @Override
            public void run() {
                if (web == null || isDestroyed()) return;
                final int[] at = new int[2];
                web.getLocationOnScreen(at);
                web.evaluateJavascript(js, v -> {
                    if (v == null) return;
                    String json = v.replace("\\\"", "\"");
                    if (json.length() > 1 && json.charAt(0) == '"') json = json.substring(1, json.length() - 1);
                    Log.i("BOBOTEST", at[0] + "," + at[1] + " " + json);
                });
                h.postDelayed(this, 1000);
            }
        });
    }

    /** Ask for ad consent where the law requires it (EEA, UK, Switzerland), then start ads. */
    private boolean consentBusy;
    private final Handler retry = new Handler(Looper.getMainLooper());

    private void startConsentThenAds() {
        if (isDestroyed() || consentBusy || adsStarted.get()) return;
        consentBusy = true;
        consent = UserMessagingPlatform.getConsentInformation(this);
        if (DEBUG) Log.i("BOBO", "consent status " + consent.getConsentStatus() + " canRequestAds=" + consent.canRequestAds());
        ConsentRequestParameters params = new ConsentRequestParameters.Builder().build();
        consent.requestConsentInfoUpdate(this, params,
                () -> UserMessagingPlatform.loadAndShowConsentFormIfRequired(this, formError -> {
                    consentBusy = false;
                    if (isDestroyed()) return;
                    if (consent.canRequestAds()) startAds();
                    updatePrivacyButton();
                }),
                requestError -> {
                    if (DEBUG) Log.w("BOBO", "consent update failed: " + requestError.getMessage());
                    consentBusy = false;
                    if (isDestroyed()) return;
                    if (consent.canRequestAds()) startAds();
                    else retry.postDelayed(this::startConsentThenAds, 30000);
                });
        // Consent given in an earlier session: ads can start right away.
        if (consent.canRequestAds()) startAds();
    }

    private void startAds() {
        if (isDestroyed() || adsStarted.getAndSet(true)) return;
        // Brain On Brain Off is for ages 13 and up: keep ads at a Teen rating or below.
        MobileAds.setRequestConfiguration(new RequestConfiguration.Builder()
                .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_T)
                .build());
        new Thread(() -> {
            MobileAds.initialize(this, status -> {});
            runOnUiThread(this::loadBanner);
        }).start();
    }

    private void loadBanner() {
        if (isFinishing() || isDestroyed()) return;
        adView = new AdView(this);
        adView.setAdUnitId(getString(R.string.banner_ad_unit));
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int widthDp = (int) (dm.widthPixels / dm.density);
        adView.setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(this, widthDp));
        adBox.addView(adView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER_HORIZONTAL));
        adView.setAdListener(new AdListener() {
            @Override
            public void onAdLoaded() {
                if (DEBUG) Log.i("BOBO", "ad loaded");
            }

            @Override
            public void onAdFailedToLoad(LoadAdError e) {
                if (DEBUG) Log.w("BOBO", "ad failed: " + e.getCode() + " " + e.getMessage());
            }
        });
        adView.loadAd(new AdRequest.Builder().build());
        applyAdVisibility();
    }

    private void applyAdVisibility() {
        boolean show = adWanted && adView != null;
        adBox.setVisibility(show ? View.VISIBLE : View.GONE);
        if (adView != null) {
            if (show) adView.resume(); else adView.pause();
        }
    }

    private void updatePrivacyButton() {
        if (web == null || isDestroyed()) return;
        boolean required = consent != null && consent.getPrivacyOptionsRequirementStatus()
                == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED;
        web.evaluateJavascript("window.boboPrivacy&&window.boboPrivacy(" + required + ")", null);
    }

    private void openExternal(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        if (adView != null && adWanted) adView.resume();
        if (consent != null) startConsentThenAds();
    }

    @Override
    protected void onPause() {
        if (adView != null) adView.pause();
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        retry.removeCallbacksAndMessages(null);
        if (adView != null) adView.destroy();
        if (web != null) web.destroy();
        web = null;
        super.onDestroy();
    }

    /** Called from the page as window.Android. */
    private class Bridge {
        @JavascriptInterface
        public void share(String text) {
            runOnUiThread(() -> {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(send, getString(R.string.share_title)));
            });
        }

        /** The page shows the banner only while the brain is off. */
        @JavascriptInterface
        public void setAdVisible(boolean show) {
            runOnUiThread(() -> {
                if (DEBUG) Log.i("BOBO", "ad wanted " + show + " banner=" + (adView != null));
                adWanted = show;
                applyAdVisibility();
            });
        }

        /** Re-opens the ad consent choices (required where the law gives users that right). */
        @JavascriptInterface
        public void showPrivacyOptions() {
            runOnUiThread(() -> UserMessagingPlatform.showPrivacyOptionsForm(MainActivity.this,
                    formError -> updatePrivacyButton()));
        }

        @JavascriptInterface
        public void pageReady() {
            runOnUiThread(() -> updatePrivacyButton());
        }

        @JavascriptInterface
        public void keepAwake(boolean on) {
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }
    }
}
