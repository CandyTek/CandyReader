package com.rc.novelreader.util;

import android.app.Activity;
import android.graphics.Color;
import android.widget.ImageView;

import com.rc.novelreader.App;
import com.rc.novelreader.R;

public final class QrDialog {
    private QrDialog() {}

    public static void show(Activity a, int title, String value) {
        try {
            com.google.zxing.common.BitMatrix matrix = new com.google.zxing.qrcode.QRCodeWriter().encode(value,
                    com.google.zxing.BarcodeFormat.QR_CODE, 512, 512, java.util.Collections.singletonMap(
                            com.google.zxing.EncodeHintType.CHARACTER_SET, "UTF-8"));
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(512, 512, android.graphics.Bitmap.Config.ARGB_8888);
            int[] row = new int[512];
            for (int y = 0; y < 512; y++) {
                for (int x = 0; x < 512; x++) row[x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                bitmap.setPixels(row, 0, 512, 0, y, 512, 1);
            }
            ImageView image = new ImageView(a);
            image.setImageBitmap(bitmap);
            image.setAdjustViewBounds(true);
            image.setMaxHeight(Math.min(App.dp(300), a.getResources().getDisplayMetrics().heightPixels / 2));
            image.setContentDescription(value);
            new android.app.AlertDialog.Builder(a).setTitle(title).setView(image)
                    .setMessage(value).setPositiveButton(R.string.ok, null).show();
        } catch (com.google.zxing.WriterException | IllegalArgumentException e) {
            App.toast(a.getString(R.string.open_failed, e.getMessage()));
        }
    }
}
