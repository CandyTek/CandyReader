package com.rc.novelreader.browser;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.widget.EditText;

/** Let Back dismiss address editing and the keyboard in the same gesture. */
public final class AddressField extends EditText {
    Runnable dismiss;

    public AddressField(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public boolean onKeyPreIme(int code, KeyEvent event) {
        if (dismiss != null && hasFocus() && code == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                dismiss.run();
            }
            return true;
        }
        return super.onKeyPreIme(code, event);
    }
}
