package com.rc.novelreader.browser;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import com.rc.novelreader.App;
import com.rc.novelreader.R;

/** Page turns use the visible WebView height. The floating buttons share one drag position. */
public final class WebPaging {
    private final BrowserActivity activity;
    private final FrameLayout frame;
    final LinearLayout controls;
    private float horizontal = 1f, vertical = .5f, downX, downY, originX, originY;
    private boolean dragging;

    WebPaging(BrowserActivity activity, FrameLayout frame) {
        this.activity = activity;
        this.frame = frame;
        controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setBackgroundResource(R.drawable.fab_bg);
        controls.setElevation(App.dp(5));
        controls.setVisibility(View.GONE);
        for (int direction : new int[]{-1, 1}) {
            ImageButton button = new ImageButton(activity);
            button.setImageResource(R.drawable.ic_forward);
            button.setRotation(direction * 90f);
            button.setColorFilter(Color.WHITE);
            button.setBackgroundColor(Color.TRANSPARENT);
            button.setContentDescription(activity.getString(direction < 0 ? R.string.web_up : R.string.web_down));
            button.setOnClickListener(v -> turn(activity.current(), direction));
            button.setOnTouchListener(this::drag);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(App.dp(44), App.dp(44));
            if (direction < 0) lp.bottomMargin = App.dp(16);
            controls.addView(button, lp);
        }
        frame.addView(controls, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT));
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> position());
        controls.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> position());
    }

    /** Convert the old switch before the framework ListPreference reads its string. */
    public static void migrate(SharedPreferences prefs) {
        if (!prefs.contains("web_blank_turn")) return;
        Object value = prefs.getAll().get("web_blank_turn");
        if (value instanceof Boolean)
            prefs.edit().putString("web_blank_turn", (Boolean) value ? "4" : "0").apply();
    }

    static int tapDivisor() {
        switch (App.prefs().getString("web_blank_turn", "0")) {
            case "2": return 2;
            case "3": return 3;
            case "4": return 4;
            default: return 0;
        }
    }

    static int percent() {
        try {
            return Math.max(1, Math.min(100, Integer.parseInt(App.prefs().getString("web_turn_percent", "90"))));
        } catch (NumberFormatException e) { return 90; }
    }

    static void turn(Tab tab, int direction) {
        if (tab != null && tab.web != null)
            tab.web.scrollBy(0, direction * Math.max(1, Math.round(tab.web.getHeight() * percent() / 100f)));
    }

    void show(boolean visible) {
        controls.getChildAt(0).setVisibility(App.prefs().getBoolean("web_float_down_only", false)
                ? View.GONE : View.VISIBLE);
        controls.setVisibility(visible && App.prefs().getBoolean("web_float_turn", false) ? View.VISIBLE : View.GONE);
        if (visible && !dragging && App.prefs().getBoolean("web_float_snap", true) && horizontal > 0 && horizontal < 1) position();
    }

    private void position() {
        if (App.prefs().getBoolean("web_float_snap", true)) horizontal = horizontal < .5f ? 0 : 1;
        controls.setX(horizontal * Math.max(0, frame.getWidth() - controls.getWidth()));
        controls.setY(vertical * Math.max(0, frame.getHeight() - controls.getHeight()));
    }

    private boolean drag(View button, MotionEvent e) {
        float x = e.getRawX(), y = e.getRawY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                originX = controls.getX();
                originY = controls.getY();
                dragging = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.hypot(x - downX, y - downY) <= ViewConfiguration.get(activity).getScaledTouchSlop()) break;
                dragging = true;
                controls.setX(Math.max(0, Math.min(frame.getWidth() - controls.getWidth(), originX + x - downX)));
                controls.setY(Math.max(0, Math.min(frame.getHeight() - controls.getHeight(), originY + y - downY)));
                break;
            case MotionEvent.ACTION_UP:
                if (!dragging) button.performClick();
                // fall through to settle the position after a drag
            case MotionEvent.ACTION_CANCEL:
                horizontal = controls.getX() / Math.max(1, frame.getWidth() - controls.getWidth());
                vertical = controls.getY() / Math.max(1, frame.getHeight() - controls.getHeight());
                dragging = false;
                position();
                break;
        }
        return true;
    }

    // Observe ordinary single clicks after page handlers. Caret rectangles distinguish text from
    // the blank padding in the same paragraph, even when a text line wraps.
    static void configureTaps(WebView web, int divisor) {
        // The caller keeps the installed state until scripting is available again.
        String remove = "if(window.__novelBlankTap)window.removeEventListener('click',window.__novelBlankTap);";
        String script = divisor > 0 ? "window.__novelBlankTap=function(e){var el=e.target;"
                + "if(!e.isTrusted||e.defaultPrevented||e.detail!==1||!el.closest||el.isContentEditable"
                + "||el.closest('a,button,input,textarea,select,label,summary,img,video,audio,canvas,svg,"
                + "[role=button],[role=link],[role=checkbox],[role=switch],[role=tab],[onclick],[tabindex]')"
                + "||getComputedStyle(el).cursor==='pointer'||!getSelection().isCollapsed)return;"
                + "var v=window.visualViewport,h=v?v.height:innerHeight,y=e.clientY-(v?v.offsetTop:0);"
                + "var zone=h/" + divisor + ",dir=y<zone?-1:y>=h-zone?1:0;if(!dir)return;"
                + "var caret=document.caretRangeFromPoint(e.clientX,e.clientY);"
                + "if(caret&&caret.startContainer.nodeType===3){var n=caret.startContainer,i=caret.startOffset;"
                + "caret.setStart(n,Math.max(0,i-1));caret.setEnd(n,Math.min(n.length,i+1));"
                + "for(var r of caret.getClientRects())if(e.clientX>=r.left&&e.clientX<=r.right"
                + "&&e.clientY>=r.top&&e.clientY<=r.bottom)return;}"
                + "window.scrollBy(0,dir*Math.round(h*" + percent() + "/100));};"
                + "window.addEventListener('click',window.__novelBlankTap);" : "delete window.__novelBlankTap;";
        web.evaluateJavascript("(function(){" + remove + script + "})()", null);
    }
}
