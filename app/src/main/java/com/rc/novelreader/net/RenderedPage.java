package com.rc.novelreader.net;

import com.rc.novelreader.App;
import com.rc.novelreader.data.RuleStore;
import java.io.IOException;

/** Shared snapshot for visible tabs, verification windows and background chapter loads. */
public final class RenderedPage {
    private RenderedPage() {}
    private static final String SCRIPT = script();
    public static final String VISIBLE_PAGE = SCRIPT + "(false)";
    static final String REQUESTED_HTML = SCRIPT + "(true)";

    private static String script() {
        if (App.I != null) {
            try { return RuleStore.readAsset(App.I, "rendered-page.js").trim(); }
            catch (IOException ignored) {}
        }
        return "(function(requested){return (requested?'':location.href+'\\n')+document.documentElement.outerHTML})";
    }
}
