package com.rc.novelreader.browser;

import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.data.FontFiles;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** One private resource for the displayed document. Never put a file path or font bytes in the DOM. */
public final class WebFont {
    /** Only these fixed CSS values may go into script. File selections use an opaque URL. */
    public enum Family {
        PAGE("", R.string.web_font_default, ""),
        SYSTEM("family/system", R.string.rd_font_system, "system-ui,sans-serif"),
        SERIF("family/serif", R.string.rd_font_serif, "serif"),
        MONO("family/mono", R.string.rd_font_mono, "monospace"),
        CURSIVE("family/cursive", R.string.web_font_cursive, "cursive");

        public final String key;
        public final int label;
        private final String css;

        Family(String key, int label, String css) {
            this.key = key;
            this.label = label;
            this.css = css;
        }

        static Family find(String key) {
            for (Family family : values()) if (family.key.equals(key)) return family;
            return null;
        }
    }

    private static File file(String key) {
        return key.startsWith(FontFiles.SYSTEM_FILE) ? FontFiles.systemSelection(key, false) : FontFiles.find(key);
    }

    public static String label(String key) {
        Family family = Family.find(key);
        if (family != null) return App.I.getString(family.label);
        File font = file(key);
        if (font == null) return App.I.getString(R.string.web_font_default);
        return key.startsWith(FontFiles.SYSTEM_FILE) ? App.I.getString(R.string.web_font_device, font.getName()) : font.getName();
    }

    private static final String PREFIX = "https://" + UUID.randomUUID() + ".invalid/";
    private static final String APPLY = "(function(url,family){var d=document,old=d.__candyFont;"
            + "if(old){if(old.url===url&&old.family===family){if((!old.face||old.face.status==='loaded')&&!old.style.parentNode)"
            + "(d.head||d.documentElement).appendChild(old.style);return}"
            + "old.style.remove();if(old.face)d.fonts.delete(old.face);delete d.__candyFont}"
            + "if(!family&&(!url||!window.FontFace||!d.fonts))return;"
            + "var s=d.createElement('style'),entry=d.__candyFont={url:url,family:family,style:s};"
            // WebView 44 discards the whole rule when a single selector uses the CSS 'i' flag.
            + "var text=':not([class*=icon i])';try{s.matches('[class*=icon i]')}catch(e){"
            + "text=':not([class*=icon]):not([class*=Icon]):not([class*=ICON])'}"
            + "s.textContent='body,main,article,section,header,footer,nav,aside,"
            + "h1,h2,h3,h4,h5,h6,p,li,dt,dd,td,th,blockquote,figcaption,strong,em,b,"
            + "div'+text+',span'+text+',a'+text+'"
            + "{font-family:'+(family||'CandyWebFont,sans-serif')+'!important}';"
            + "if(family){(d.head||d.documentElement).appendChild(s);return}"
            + "var face=entry.face=new FontFace('CandyWebFont','url('+url+')',{display:'swap'});"
            + "face.load().then(function(){if(d.__candyFont!==entry)return;d.fonts.add(face);"
            + "(d.head||d.documentElement).appendChild(s)},function(){if(d.__candyFont===entry)delete d.__candyFont})"
            + "})";

    private static final class Source {
        final String url = PREFIX + UUID.randomUUID();
        final File file;
        final AtomicBoolean served = new AtomicBoolean();

        Source(File file) { this.file = file; }
    }

    private volatile Source source;
    private boolean applied;

    void reset() {
        source = null;
        applied = false;
    }

    void apply(WebView web) {
        if (!web.getSettings().getJavaScriptEnabled()) return;
        String key = App.prefs().getString("web_font", "");
        if (key.isEmpty() && !applied) return;
        Family family = Family.find(key);
        File font = family == null ? file(key) : null;
        String css = family == null ? "" : family.css;
        Source current = source;
        if (font == null) current = null;
        else if (current == null || !font.equals(current.file)) current = new Source(font);
        source = current;
        applied = current != null || !css.isEmpty();
        web.evaluateJavascript(APPLY + "('" + (current == null ? "" : current.url) + "','" + css + "')", null);
    }

    /** Serve only the selected file, by exact token. Expired tokens also stay off the network. */
    WebResourceResponse intercept(WebResourceRequest request, String url) {
        if (!url.startsWith(PREFIX)) return null;
        Source current = source;
        if (current == null || !current.url.equals(url) || request.isForMainFrame()
                || !"GET".equals(request.getMethod())) return AdBlocker.emptyResponse();
        // Older WebViews omit the destination. In either case the URL expires at the first read.
        for (Map.Entry<String, String> h : request.getRequestHeaders().entrySet()) {
            if ("Sec-Fetch-Dest".equalsIgnoreCase(h.getKey()) && !"font".equals(h.getValue()))
                return AdBlocker.emptyResponse();
        }
        if (!current.served.compareAndSet(false, true)) return AdBlocker.emptyResponse();
        Map<String, String> headers = new HashMap<>();
        headers.put("Access-Control-Allow-Origin", "*");
        headers.put("Cache-Control", "no-store");
        try {
            return new WebResourceResponse("application/octet-stream", null, 200, "OK", headers,
                    new FileInputStream(current.file));
        } catch (IOException ignored) {
            return AdBlocker.emptyResponse();
        }
    }
}
