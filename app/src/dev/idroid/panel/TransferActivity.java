// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The files iOS has, from Android: a directory at a time, with the two directions of a copy.
 *
 * "Send here" takes what Android's picker gives (any app's file) and puts it in the directory
 * shown; "To Android" takes the files of it into Android's Downloads/iDroid, where the phone's
 * own Files app and any other app find them. A file tapped is copied to Android on its own.
 *
 * There is no protocol between the two sides: iOS's root is this app's files/root, so both are
 * looking at one file system (IosFiles).
 */
public final class TransferActivity extends Activity {
    private static final int PICK = 0x4653;

    private File dir;
    private final List<File> shown = new ArrayList<>();
    private TextView pathView;
    private BaseAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dir = IosFiles.resolve(this, "/private/var/mobile");
        if (dir == null || !dir.isDirectory()) dir = IosFiles.root(this);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        page.setPadding(pad, pad, pad, pad);

        pathView = new TextView(this);
        pathView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        pathView.setTypeface(Typeface.MONOSPACE);
        pathView.setText(guest());

        Button up = new Button(this);
        up.setText(R.string.transfer_up);
        up.setOnClickListener(v -> {
            File parent = dir.getParentFile();
            if (parent != null && IosFiles.guestPath(TransferActivity.this, parent) != null) {
                dir = parent;
                reload();
            }
        });

        Button send = new Button(this);
        send.setText(R.string.transfer_send);
        send.setOnClickListener(v -> pick());

        Button receive = new Button(this);
        receive.setText(R.string.transfer_receive);
        receive.setOnClickListener(v -> receiveAll());

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.addView(up, weight());
        buttons.addView(send, weight());
        buttons.addView(receive, weight());

        ListView list = new ListView(this);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View reuse, ViewGroup parent) {
                TextView row = reuse instanceof TextView ? (TextView) reuse : new TextView(TransferActivity.this);
                File f = shown.get(i);
                row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                row.setPadding(0, dp(8), 0, dp(8));
                row.setText(f.isDirectory() ? f.getName() + "/" : f.getName() + "  ·  " + size(f));
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            File f = shown.get(position);
            if (f.isDirectory()) {
                dir = f;
                reload();
            } else {
                copyOne(f);
            }
        });

        page.addView(pathView);
        page.addView(buttons);
        page.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(page);
        reload();
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private String guest() {
        String p = IosFiles.guestPath(this, dir);
        return p == null ? "/" : p;
    }

    private void reload() {
        shown.clear();
        File[] files = dir.listFiles();
        if (files != null) {
            Arrays.sort(files, (a, b) -> {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            });
            for (File f : files) if (!f.getName().startsWith(".")) shown.add(f);
        }
        pathView.setText(guest());
        adapter.notifyDataSetChanged();
    }

    // ---- Android to iOS ----

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, PICK);
        } catch (RuntimeException e) {
            toast(getString(R.string.transfer_no_picker));
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int k = 0; k < data.getClipData().getItemCount(); ++k) uris.add(data.getClipData().getItemAt(k).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        final File target = dir;
        final List<Uri> list = uris;
        new Thread(() -> {
            int done = 0;
            String failed = null;
            for (Uri u : list) {
                try {
                    IosFiles.put(TransferActivity.this, u, target);
                    ++done;
                } catch (IOException | RuntimeException e) {
                    failed = String.valueOf(e.getMessage());
                }
            }
            final int n = done;
            final String why = failed;
            runOnUiThread(() -> {
                if (why != null) toast(getString(R.string.transfer_failed, why));
                else toast(getString(R.string.transfer_sent, n));
                reload();
            });
        }).start();
    }

    // ---- iOS to Android ----

    private void copyOne(File f) {
        new Thread(() -> {
            try {
                IosFiles.pull(this, f);
                runOnUiThread(() -> toast(getString(R.string.transfer_received, 1)));
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> toast(getString(R.string.transfer_failed, String.valueOf(e.getMessage()))));
            }
        }).start();
    }

    /** Every file of the directory shown that Android does not have yet. */
    private void receiveAll() {
        final File[] files = dir.listFiles();
        if (files == null) return;
        new Thread(() -> {
            int n = 0;
            String why = null;
            for (File f : files) {
                if (f.isDirectory() || f.getName().startsWith(".")) continue;
                if (!fresh(f)) continue;
                try {
                    IosFiles.pull(this, f);
                    remember(f);
                    ++n;
                } catch (IOException | RuntimeException e) {
                    why = String.valueOf(e.getMessage());
                }
            }
            final int got = n;
            final String failed = why;
            runOnUiThread(() -> {
                if (failed != null) toast(getString(R.string.transfer_failed, failed));
                else if (got == 0) toast(getString(R.string.transfer_nothing_new));
                else toast(getString(R.string.transfer_received, got));
            });
        }).start();
    }

    /** Whether the file changed since it was last brought over (its path, size and time). */
    private boolean fresh(File f) {
        String key = f.getPath();
        String was = getSharedPreferences("transfers", MODE_PRIVATE).getString(key, null);
        return !(f.length() + ":" + f.lastModified()).equals(was);
    }

    private void remember(File f) {
        getSharedPreferences("transfers", MODE_PRIVATE).edit()
                .putString(f.getPath(), f.length() + ":" + f.lastModified()).apply();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private static String size(File f) {
        long n = f.length();
        if (n < 1024) return n + " B";
        if (n < 1024 * 1024) return (n / 1024) + " KB";
        if (n < 1024L * 1024 * 1024) return (n / (1024 * 1024)) + " MB";
        return String.format(java.util.Locale.ROOT, "%.1f GB", n / (1024.0 * 1024 * 1024));
    }
}
