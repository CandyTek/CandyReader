package com.rc.novelreader.browser;

import org.junit.Test;
import static org.junit.Assert.*;

public class AdElementPickerTest {
    @Test public void acceptsSingleGeneratedPathsOnly() {
        assertTrue(AdElementPicker.safeSelector("#promo"));
        assertTrue(AdElementPicker.safeSelector("body > div.box.banner > iframe:nth-of-type(2)"));
        for (String value : new String[]{"", "body", "html", "div,body", "div\n##a",
                "#a:style(display:none)", "div > ", "a[href]", "##id"})
            assertFalse(value, AdElementPicker.safeSelector(value));
    }
}
