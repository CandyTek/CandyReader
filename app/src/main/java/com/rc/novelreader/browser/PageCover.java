package com.rc.novelreader.browser;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.util.Base64;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import com.rc.novelreader.net.WebFetcher;
import com.rc.novelreader.shelf.Covers;
import org.json.JSONObject;

/** Copy an already decoded image. Cross-origin images can still be copied from the visible page. */
final class PageCover {
    private PageCover() {}

    // Chromium includes loaded cross-origin resources in its MHTML snapshot, even below the fold.
    private static void copyArchivedImage(WebView web, String url, long book) {
        java.io.File archive;
        try { archive = java.io.File.createTempFile("page-cover-", ".mht", web.getContext().getCacheDir()); }
        catch (java.io.IOException e) { return; }
        web.saveWebArchive(archive.getPath(), false, saved -> com.rc.novelreader.App.IO.execute(() -> {
            try {
                if (saved == null || archive.length() > 32L * 1024 * 1024) return;
                byte[] bytes = archivedBytes(archive, url);
                if (bytes == null) return;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                if (options.outWidth <= 0 || options.outHeight <= 0) return;
                options.inJustDecodeBounds = false;
                options.inSampleSize = 1;
                while (options.outWidth / options.inSampleSize > 600 || options.outHeight / options.inSampleSize > 800)
                    options.inSampleSize *= 2;
                Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                if (bitmap != null) com.rc.novelreader.App.MAIN.post(() -> Covers.store(url, bitmap, book));
            } catch (java.io.IOException | IllegalArgumentException ignored) {
            } finally { archive.delete(); }
        }));
    }

    private static byte[] archivedBytes(java.io.File archive, String url) throws java.io.IOException {
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                new java.io.FileInputStream(archive), java.nio.charset.StandardCharsets.ISO_8859_1))) {
            boolean headers = false, matches = false, base64 = false;
            StringBuilder body = null;
            for (String line; (line = reader.readLine()) != null; ) {
                if (line.startsWith("--")) {
                    if (body != null) break;
                    headers = true;
                    matches = base64 = false;
                } else if (headers && line.isEmpty()) {
                    headers = false;
                    if (matches && base64) body = new StringBuilder();
                } else if (headers) {
                    int colon = line.indexOf(':');
                    if (colon <= 0) continue;
                    String name = line.substring(0, colon), value = line.substring(colon + 1).trim();
                    if ("Content-Location".equalsIgnoreCase(name)) matches = url.equals(value);
                    if ("Content-Transfer-Encoding".equalsIgnoreCase(name)) base64 = "base64".equalsIgnoreCase(value);
                } else if (body != null) {
                    if (body.length() + line.length() > 8 * 1024 * 1024) return null;
                    body.append(line);
                }
            }
            return body == null ? null : Base64.decode(body.toString(), Base64.DEFAULT);
        }
    }

    static void capture(Tab tab, String url, long book) {
        WebView web = tab.web;
        if (web == null || tab.incognito || url == null || url.isEmpty() || Covers.inMemory(url)) return;
        read(tab, url, bitmap -> Covers.store(url, bitmap, book), () -> copyArchivedImage(web, url, book));
    }

    /** Review only the current page's loaded pixels. Do not save a cover or an archive. */
    static void preview(Tab tab, String url, ValueCallback<Bitmap> show) {
        read(tab, url, show, null);
    }

    private static void read(Tab tab, String url, ValueCallback<Bitmap> show, Runnable archive) {
        WebView web = tab.web;
        if (web == null) return;
        int document = tab.pageSeq;
        String script = "(function(u){var i,images=document.images;for(var j=0;j<images.length;j++){"
                + "var e=images[j];if(e.complete&&e.naturalWidth&&(e.currentSrc===u||e.src===u)){i=e;break;}}"
                + "if(i){try{var c=document.createElement('canvas'),s=Math.min(1,450/i.naturalWidth,600/i.naturalHeight);"
                + "c.width=Math.max(1,i.naturalWidth*s);c.height=Math.max(1,i.naturalHeight*s);"
                + "c.getContext('2d').drawImage(i,0,0,c.width,c.height);return c.toDataURL('image/png')}catch(e){}}"
                + "if(!i){var els=document.querySelectorAll('[style]');for(var n=0;n<els.length;n++){"
                + "if(getComputedStyle(els[n]).backgroundImage.indexOf(u)!==-1){i=els[n];break}}}if(!i)return '';"
                + "var r=i.getBoundingClientRect(),v=window.visualViewport,w=v?v.width:innerWidth,h=v?v.height:innerHeight,"
                + "x=r.left-(v?v.offsetLeft:0),y=r.top-(v?v.offsetTop:0);"
                + "if(x<0||y<0||x+r.width>w+1||y+r.height>h+1)return 'archive';"
                + "return [x/w,y/h,r.width/w,r.height/h].join(',')})(" + JSONObject.quote(url) + ")";
        web.evaluateJavascript(script, raw -> {
            if (tab.web != web || tab.pageSeq != document || tab.a.isDestroyed()) return;
            String result = WebFetcher.decodeJs(raw);
            if ("archive".equals(result)) {
                if (archive != null) archive.run();
                return;
            }
            try {
                Bitmap bitmap;
                if (result.startsWith("data:image/png;base64,")) {
                    if (result.length() > 2000000) return;
                    byte[] bytes = Base64.decode(result.substring(result.indexOf(',') + 1), Base64.DEFAULT);
                    BitmapFactory.Options size = new BitmapFactory.Options();
                    size.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.length, size);
                    if (size.outWidth > 450 || size.outHeight > 600) return;
                    bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                } else {
                    String[] rect = result.split(",");
                    if (rect.length != 4 || tab.a.current() != tab) return;
                    float x = Float.parseFloat(rect[0]) * web.getWidth(), y = Float.parseFloat(rect[1]) * web.getHeight();
                    float w = Float.parseFloat(rect[2]) * web.getWidth(), h = Float.parseFloat(rect[3]) * web.getHeight();
                    if (!(w > 1 && h > 1)) return;
                    float scale = Math.min(1f, Math.min(450f / w, 600f / h));
                    bitmap = Bitmap.createBitmap(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(bitmap);
                    canvas.scale(scale, scale);
                    canvas.translate(-x - web.getScrollX(), -y - web.getScrollY());
                    web.draw(canvas);
                }
                if (bitmap != null) show.onReceiveValue(bitmap);
            } catch (RuntimeException ignored) {}
        });
    }
}
