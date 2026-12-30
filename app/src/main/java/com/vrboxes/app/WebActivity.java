package com.vrboxes.app;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.util.Arrays;
import java.util.List;

/** The computer version of a site, for apps that only work upright on a phone. */
public class WebActivity extends Activity {

    // Only these sites, so that nothing else can use this screen to show a page
    private static final List<String> SITES = Arrays.asList(
            "www.tiktok.com", "www.instagram.com", "www.facebook.com", "web.snapchat.com");

    private WebView web;
    private FrameLayout frame;
    private View fullScreen;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String url = getIntent().getStringExtra("url");
        Uri address = url == null ? null : Uri.parse(url);
        if (address == null || !"https".equals(address.getScheme())
                || !SITES.contains(address.getHost())) {
            finish();
            return;
        }
        frame = new FrameLayout(this);
        web = new WebView(this);
        frame.addView(web);
        setContentView(frame);

        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUserAgentString("Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36");
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view,
                                                              WebResourceRequest request) {
                // links that would jump into a phone app are ignored
                return !"https".equals(request.getUrl().getScheme());
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View view, CustomViewCallback callback) {
                fullScreen = view;
                frame.addView(view, new ViewGroup.LayoutParams(-1, -1));
            }

            @Override public void onHideCustomView() {
                if (fullScreen != null) frame.removeView(fullScreen);
                fullScreen = null;
            }
        });
        web.loadUrl(url);
    }

    /** Runs a command on the video that takes the most room on the page. */
    private void video(String command) {
        web.evaluateJavascript("(function(){var best=null,most=0;"
                + "document.querySelectorAll('video').forEach(function(v){"
                + "var r=v.getBoundingClientRect();"
                + "var w=Math.max(0,Math.min(r.right,innerWidth)-Math.max(r.left,0));"
                + "var h=Math.max(0,Math.min(r.bottom,innerHeight)-Math.max(r.top,0));"
                + "if(w*h>most){most=w*h;best=v;}});"
                + "var v=best;if(v){" + command + "}})()", null);
    }

    /** The buttons of the small bar under the window arrive as media keys. */
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        String command;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_FORWARD:
                if (event.getAction() == KeyEvent.ACTION_DOWN && web != null && web.canGoForward()) {
                    web.goForward();
                }
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: command = "v.paused?v.play():v.pause()"; break;
            case KeyEvent.KEYCODE_MEDIA_REWIND: command = "v.currentTime-=10"; break;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: command = "v.currentTime+=10"; break;
            case KeyEvent.KEYCODE_MEDIA_STEP_FORWARD:
                command = "v.playbackRate=v.playbackRate>=2?0.5:v.playbackRate+0.5"; break;
            case KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD: command = "v.muted=!v.muted"; break;
            default: return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && web != null) video(command);
        return true;
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else finish();
    }

    @Override protected void onDestroy() {
        if (web != null) {
            frame.removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }
}
