package com.rc.novelreader.browser;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.widget.EditText;

import com.rc.novelreader.R;

/** Let Back dismiss address editing and the keyboard in the same gesture. */
public final class AddressField extends EditText {
    Runnable dismiss;

    public AddressField(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        int space = w - getCompoundPaddingLeft() - getCompoundPaddingRight();
        String hint = getResources().getString(R.string.url_hint);
        if (getPaint().measureText(hint) > space) hint = getResources().getString(R.string.url_hint_short);
        if (!android.text.TextUtils.equals(hint, getHint())) setHint(hint);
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
