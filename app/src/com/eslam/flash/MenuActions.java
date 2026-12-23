package com.eslam.flash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/** The four menu actions, shared by the popup on the home screen. */
public final class MenuActions {

    public static final String PREFS = "flash";
    public static final String KEY_NAME = "name";
    public static final String RELEASE_URL =
            "https://github.com/eslam-abdelqader/flash/releases/latest";

    private MenuActions() {
    }

    public static void shareToPc(Activity activity) {
        Intent i = new Intent(activity, MainActivity.class);
        i.putExtra("mode", "pc");
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        activity.startActivity(i);
    }

    public static void showInfo(final Activity activity) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        final EditText name = new EditText(activity);
        name.setInputType(InputType.TYPE_CLASS_TEXT);
        name.setText(deviceName(activity));
        name.setHint("اسم الجهاز");
        box.addView(name);

        TextView model = new TextView(activity);
        model.setText(Build.MANUFACTURER + " " + Build.MODEL);
        model.setTextSize(15);
        model.setPadding(0, pad / 2, 0, 0);
        box.addView(model);

        TextView folder = new TextView(activity);
        folder.setText(folder(activity).getAbsolutePath());
        folder.setTextSize(13);
        folder.setPadding(0, pad / 4, 0, 0);
        box.addView(folder);

        new AlertDialog.Builder(activity)
                .setTitle("معلوماتي")
                .setView(box)
                .setPositiveButton("حفظ", (d, w) -> {
                    String value = name.getText().toString().trim();
                    prefs(activity).edit().putString(KEY_NAME,
                            value.isEmpty() ? Build.MODEL : value).apply();
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    public static void invite(Activity activity) {
        String text = RELEASE_URL;
        try {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Flash", text));
        } catch (Exception ignored) {
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        try {
            activity.startActivity(Intent.createChooser(send, "دعوة"));
        } catch (Exception e) {
            Toast.makeText(activity, "اللينك اتنسخ", Toast.LENGTH_SHORT).show();
        }
    }

    public static void showAbout(Activity activity) {
        String version = "1.0";
        try {
            version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        new AlertDialog.Builder(activity)
                .setTitle("Flash")
                .setMessage(version + "\nMade by Eslam abdelqader")
                .setPositiveButton("تمام", null)
                .show();
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String deviceName(Context context) {
        String saved = prefs(context).getString(KEY_NAME, null);
        if (saved != null && !saved.trim().isEmpty()) return saved.trim();
        String model = Build.MODEL == null ? "Android" : Build.MODEL.trim();
        return model.isEmpty() ? "Android" : model;
    }

    static File folder(Activity activity) {
        File d = new File(android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS), "Flash");
        if (!d.exists()) d = new File(activity.getExternalFilesDir(null), "Flash");
        return d;
    }
}
