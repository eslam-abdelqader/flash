package com.eslam.flash;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.eslam.flash.core.Proto;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Sectioned picker: صور، فيديوهات، PDF، تطبيقات، وكل الملفات. */
public class PickActivity extends Activity {

    private static final int REQ_MEDIA = 21;
    private static final int REQ_ALL = 22;

    private LinearLayout tabs;
    private LinearLayout list;
    private TextView total;
    private Button send;

    private final String[] labels = {"صور", "فيديوهات", "PDF", "تطبيقات", "كل الملفات"};
    private int current = 0;

    /** key -> encoded "uri|name|size" */
    private final Map<String, String> chosen = new LinkedHashMap<>();
    private long chosenBytes;
    private int pendingTab;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pick);

        tabs = findViewById(R.id.tabs);
        list = findViewById(R.id.pickList);
        total = findViewById(R.id.pickTotal);
        send = findViewById(R.id.pickSend);

        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView tab = new TextView(this);
            tab.setText(labels[i]);
            tab.setTextSize(15);
            tab.setGravity(Gravity.CENTER);
            int padH = dp(16), padV = dp(10);
            tab.setPadding(padH, padV, padH, padV);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(8));
            tab.setLayoutParams(lp);
            tab.setOnClickListener(v -> select(index));
            tabs.addView(tab);
        }

        send.setOnClickListener(v -> finishWithResult());
        findViewById(R.id.pickBack).setOnClickListener(v -> finish());

        select(0);
    }

    private void select(int index) {
        current = index;
        for (int i = 0; i < tabs.getChildCount(); i++) {
            TextView t = (TextView) tabs.getChildAt(i);
            t.setBackgroundResource(i == index ? R.drawable.bg_blue : R.drawable.bg_item);
            t.setTextColor(i == index ? 0xFFFFFFFF : 0xFF12203B);
        }
        if (index == 4) {
            openAllFiles();
            return;
        }
        if ((index == 0 || index == 1) && !ensureMediaPerms()) {
            pendingTab = index;
            return;
        }
        load(index);
    }

    private boolean ensureMediaPerms() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.READ_MEDIA_IMAGES);
            }
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.READ_MEDIA_VIDEO);
            }
        } else if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        if (need.isEmpty()) return true;
        requestPermissions(need.toArray(new String[0]), REQ_MEDIA);
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_MEDIA) {
            load(pendingTab);
        }
    }

    private void load(int index) {
        list.removeAllViews();
        if (index == 0) loadMedia(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/");
        else if (index == 1) loadMedia(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/");
        else if (index == 2) loadPdf();
        else if (index == 3) loadApps();
        updateTotal();
    }

    private void loadMedia(Uri collection, String prefix) {
        String[] projection = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE};
        try (Cursor c = getContentResolver().query(collection, projection, null, null,
                MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
            if (c == null) return;
            while (c.moveToNext()) {
                long id = c.getLong(0);
                String name = c.getString(1);
                long size = c.isNull(2) ? 0 : c.getLong(2);
                Uri uri = Uri.withAppendedPath(collection, String.valueOf(id));
                addRow(uri.toString(), name, size);
            }
        } catch (Exception ignored) {
        }
    }

    private void loadPdf() {
        Uri collection = MediaStore.Files.getContentUri("external");
        String[] projection = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE};
        try (Cursor c = getContentResolver().query(collection, projection,
                MediaStore.MediaColumns.MIME_TYPE + "=?", new String[]{"application/pdf"}, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                long id = c.getLong(0);
                String name = c.getString(1);
                long size = c.isNull(2) ? 0 : c.getLong(2);
                Uri uri = Uri.withAppendedPath(collection, String.valueOf(id));
                addRow(uri.toString(), name, size);
            }
        } catch (Exception ignored) {
        }
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        List<String> seen = new ArrayList<>();
        for (ResolveInfo ri : apps) {
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            if (ai == null || ai.sourceDir == null) continue;
            if (seen.contains(ai.packageName)) continue;
            seen.add(ai.packageName);
            File apk = new File(ai.sourceDir);
            if (!apk.exists()) continue;
            String label = String.valueOf(pm.getApplicationLabel(ai));
            addRow("file://" + apk.getAbsolutePath(), label + ".apk", apk.length());
        }
    }

    private void openAllFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, REQ_ALL);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_ALL) return;
        if (resultCode != RESULT_OK || data == null) {
            select(0);
            return;
        }
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int k = 0; k < data.getClipData().getItemCount(); k++) {
                uris.add(data.getClipData().getItemAt(k).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        for (Uri u : uris) {
            String name = "file";
            long size = 0;
            try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int si = c.getColumnIndex(OpenableColumns.SIZE);
                    if (ni >= 0) name = c.getString(ni);
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                }
            } catch (Exception ignored) {
            }
            put(u.toString(), name, size);
        }
        select(0);
    }

    private void addRow(String uriOrPath, String name, long size) {
        CheckBox row = new CheckBox(this);
        row.setText(name + "  ·  " + Proto.human(size));
        row.setTextSize(15);
        row.setTextColor(0xFF12203B);
        row.setBackgroundResource(R.drawable.bg_item);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);
        String key = uriOrPath;
        row.setChecked(chosen.containsKey(key));
        row.setOnCheckedChangeListener((b, checked) -> {
            if (checked) put(uriOrPath, name, size);
            else remove(key);
        });
        list.addView(row);
    }

    private void put(String uriOrPath, String name, long size) {
        if (chosen.containsKey(uriOrPath)) return;
        chosen.put(uriOrPath, uriOrPath + "|" + name + "|" + size);
        chosenBytes += size;
        updateTotal();
    }

    private void remove(String key) {
        String value = chosen.remove(key);
        if (value != null) {
            String[] parts = value.split("\\|");
            if (parts.length >= 3) {
                try {
                    chosenBytes -= Long.parseLong(parts[2]);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (chosenBytes < 0) chosenBytes = 0;
        updateTotal();
    }

    private void updateTotal() {
        total.setText(String.format(Locale.US, "%d · %s", chosen.size(), Proto.human(chosenBytes)));
        send.setEnabled(!chosen.isEmpty());
    }

    private void finishWithResult() {
        if (chosen.isEmpty()) {
            finish();
            return;
        }
        Intent out = new Intent();
        out.putStringArrayListExtra("items", new ArrayList<>(chosen.values()));
        setResult(RESULT_OK, out);
        finish();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
