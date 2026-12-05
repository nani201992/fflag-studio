package com.kizu.fflagstudio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * Feedback dialog: a message, an optional reply address and up to three files, written to the
 * create-only /feedback and /feedback_files collections. Nothing in either collection is readable
 * from a client, and no other code runs on the server.
 */
final class Feedback {
    static final int REQ_FILES = 43;

    private static final int TEXT_MAX = 4000;
    private static final int CONTACT_MAX = 120;
    private static final int FILES_MAX = 3;
    private static final int READ_MAX = 8_000_000;
    /** Firestore stops at 1 MiB per document; base64 costs 4 bytes for 3. */
    private static final int DATA_MAX = 900_000;

    private static Feedback open;

    private final Activity act;
    private final List<Uri> files = new ArrayList<>();
    private final List<String> names = new ArrayList<>();

    private AlertDialog dialog;
    private EditText message;
    private EditText contact;
    private TextView attached;
    private TextView status;
    private TextView send;
    private TextView attach;

    private Feedback(Activity act) {
        this.act = act;
    }

    static void show(Activity act) {
        if (open != null) return;
        open = new Feedback(act);
        open.build();
    }

    /** Result of the document picker; called from the activity. */
    static void onFiles(Intent data) {
        Feedback ui = open;
        if (ui == null || data == null) return;
        List<Uri> picked = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                picked.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            picked.add(data.getData());
        }
        for (Uri uri : picked) {
            if (ui.files.size() >= FILES_MAX) {
                Toast.makeText(ui.act, "up to " + FILES_MAX + " files", Toast.LENGTH_SHORT).show();
                break;
            }
            ui.files.add(uri);
            ui.names.add(ui.displayName(uri));
        }
        ui.showFiles();
    }

    private void build() {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(10));

        root.addView(Style.label(act, "Send feedback", 17, Style.TEXT, true));
        TextView intro = Style.label(act,
                "What broke, what you expected, what you were doing. Screenshots and logs help.",
                12, Style.DIM, false);
        intro.setPadding(0, dp(4), 0, dp(12));
        root.addView(intro);

        message = field(5);
        message.setHint("Your message");
        root.addView(message, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(118)));

        contact = field(1);
        contact.setHint("Email or Discord to reply to (optional)");
        contact.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        LinearLayout.LayoutParams contactLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        contactLp.topMargin = dp(8);
        root.addView(contact, contactLp);

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(10);
        attach = Style.pill(act, "Attach image or file", false);
        attach.setOnClickListener(v -> pick());
        row.addView(attach, new LinearLayout.LayoutParams(0, dp(38), 1.6f));
        attached = Style.label(act, "", 11.5f, Style.DIM, false);
        attached.setPadding(dp(10), 0, 0, 0);
        row.addView(attached, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(row, rowLp);
        showFiles();

        status = Style.label(act, "Only the app version is sent with this.", 11, Style.DIM, false);
        status.setPadding(0, dp(10), 0, dp(2));
        root.addView(status);

        LinearLayout buttons = new LinearLayout(act);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonsLp.topMargin = dp(10);
        TextView cancel = Style.pill(act, "Cancel", false);
        cancel.setOnClickListener(v -> dismiss());
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(42), 1f));
        send = Style.pill(act, "Send", true);
        send.setOnClickListener(v -> submit());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(0, dp(42), 1.4f);
        sendLp.leftMargin = dp(8);
        buttons.addView(send, sendLp);
        root.addView(buttons, buttonsLp);

        dialog = new AlertDialog.Builder(act).setView(root).create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> { open = null; });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Style.round(act, Style.SURFACE, 18));
        }
        dialog.show();
    }

    private EditText field(int lines) {
        EditText v = new EditText(act);
        v.setTextColor(Style.TEXT);
        v.setHintTextColor(Style.DIM);
        v.setTextSize(13);
        v.setBackground(Style.round(act, Style.SURFACE_HI, 11, Style.STROKE));
        v.setPadding(dp(10), dp(8), dp(10), dp(8));
        v.setIncludeFontPadding(false);
        v.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        v.setGravity(Gravity.TOP | Gravity.START);
        v.setMinLines(lines);
        return v;
    }

    private void showFiles() {
        if (files.isEmpty()) {
            attached.setText("No files");
            attached.setTextColor(Style.DIM);
            return;
        }
        String first = names.isEmpty() ? "file" : names.get(0);
        attached.setText(files.size() == 1 ? first : first + " +" + (files.size() - 1));
        attached.setTextColor(Style.ACCENT_TEXT);
        attached.setOnClickListener(v -> {
            files.clear();
            names.clear();
            showFiles();
        });
    }

    private void pick() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            act.startActivityForResult(intent, REQ_FILES);
        } catch (Throwable t) {
            Toast.makeText(act, "no file picker: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void submit() {
        String text = message.getText().toString().trim();
        String replyTo = contact.getText().toString().trim();
        if (text.isEmpty() && files.isEmpty()) {
            note("Write something first, or attach a file.", true);
            return;
        }
        if (text.length() > TEXT_MAX) {
            note("The message is " + text.length() + " characters; the limit is " + TEXT_MAX + ".",
                    true);
            return;
        }
        if (replyTo.length() > CONTACT_MAX) {
            note("The reply address is " + replyTo.length() + " characters; the limit is "
                    + CONTACT_MAX + ".", true);
            return;
        }
        busy(true);
        final String id = newId();
        final JSONObject head = new JSONObject();
        try {
            head.put("text", new JSONObject().put("stringValue", text));
            head.put("contact", new JSONObject().put("stringValue", replyTo));
            head.put("version", new JSONObject().put("stringValue", version()));
            head.put("files", new JSONObject().put("integerValue", String.valueOf(files.size())));
            head.put("at", new JSONObject().put("integerValue",
                    String.valueOf(System.currentTimeMillis())));
        } catch (Throwable t) {
            busy(false);
            note("could not build the message: " + t.getMessage(), true);
            return;
        }
        final List<Uri> uris = new ArrayList<>(files);
        final List<String> labels = new ArrayList<>(names);
        final List<String> mimes = new ArrayList<>();
        final List<byte[]> blobs = new ArrayList<>();
        new Thread(() -> {
            try {
                Firebase.create(act, "feedback", id, head);
                for (int i = 0; i < uris.size(); i++) {
                    final int n = i;
                    act.runOnUiThread(() -> note("sending file " + (n + 1) + " of "
                            + uris.size() + "…", false));
                    byte[] data = prepare(uris.get(i), labels.get(i));
                    blobs.add(data);
                    mimes.add(mime(uris.get(i)));
                    JSONObject fields = new JSONObject()
                            .put("of", new JSONObject().put("stringValue", id))
                            .put("name", new JSONObject().put("stringValue", labels.get(i)))
                            .put("mime", new JSONObject().put("stringValue", mime(uris.get(i))))
                            .put("size", new JSONObject().put("integerValue",
                                    String.valueOf(data.length)))
                            .put("data", new JSONObject().put("stringValue",
                                    Base64.encodeToString(data, Base64.NO_WRAP)));
                    Firebase.create(act, "feedback_files", id + "-" + i, fields);
                }
                act.runOnUiThread(() -> sent(text, labels, mimes, blobs));
            } catch (Throwable t) {
                act.runOnUiThread(() -> {
                    busy(false);
                    note(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage(),
                            true);
                });
            }
        }, "feedback").start();
    }

    /** Replaces the form with what was sent, so the report is visible after it leaves the phone. */
    private void sent(String text, List<String> labels, List<String> mimes, List<byte[]> blobs) {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(12));

        root.addView(Style.label(act, "Feedback sent", 17, Style.TEXT, true));
        TextView intro = Style.label(act, "Thanks — it is in the queue, and every one is read.",
                12, Style.DIM, false);
        intro.setPadding(0, dp(4), 0, dp(12));
        root.addView(intro);

        if (!text.isEmpty()) {
            TextView body = Style.label(act, text, 13, Style.TEXT, false);
            body.setTextIsSelectable(true);
            body.setBackground(Style.round(act, Style.SURFACE_HI, 11, Style.STROKE));
            body.setPadding(dp(10), dp(8), dp(10), dp(8));
            root.addView(body);
        }

        for (int i = 0; i < blobs.size(); i++) {
            if (mimes.get(i).startsWith("image/")) {
                Bitmap thumb = preview(blobs.get(i), 900);
                if (thumb != null) {
                    ImageView view = new ImageView(act);
                    view.setImageBitmap(thumb);
                    view.setAdjustViewBounds(true);
                    view.setScaleType(ImageView.ScaleType.FIT_START);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.topMargin = dp(10);
                    root.addView(view, lp);
                    continue;
                }
            }
            TextView file = Style.label(act, labels.get(i), 11.5f, Style.ACCENT_TEXT, false);
            file.setPadding(0, dp(8), 0, 0);
            root.addView(file);
        }

        TextView close = Style.pill(act, "Close", true);
        close.setOnClickListener(v -> dismiss());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        closeLp.topMargin = dp(14);
        root.addView(close, closeLp);

        ScrollView scroll = new ScrollView(act);
        scroll.addView(root);
        dialog.setContentView(scroll);
    }

    private static Bitmap preview(byte[] raw, int maxSide) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / sample > maxSide * 2) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (bitmap == null) return null;
            float scale = Math.min(1f, maxSide / (float) Math.max(bitmap.getWidth(), bitmap.getHeight()));
            if (scale < 1f) {
                bitmap = Bitmap.createScaledBitmap(bitmap, Math.max(1, Math.round(bitmap.getWidth() * scale)),
                        Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
            }
            return bitmap;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Reads the file, and shrinks a screenshot so three of them still fit in one document each. */
    private byte[] prepare(Uri uri, String name) throws Exception {
        byte[] raw = read(uri);
        if (name.matches("(?i).*\\.(png|jpg|jpeg|webp)$")) {
            byte[] jpeg = shrink(raw, 1600, 82);
            if (jpeg != null && jpeg.length < raw.length) raw = jpeg;
        }
        if (raw.length > DATA_MAX) {
            throw new IllegalStateException(name + " is " + (raw.length / 1024)
                    + " KB; the limit is " + (DATA_MAX / 1024) + " KB per file — try a smaller one");
        }
        return raw;
    }

    private byte[] read(Uri uri) throws Exception {
        ContentResolver cr = act.getContentResolver();
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("cannot open the file");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > READ_MAX) {
                    throw new IllegalStateException("file is larger than 8 MB");
                }
            }
            return out.toByteArray();
        }
    }

    private static byte[] shrink(byte[] raw, int maxSide, int quality) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / sample > maxSide * 2) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (bitmap == null) return null;
            int w = bitmap.getWidth();
            int h = bitmap.getHeight();
            float scale = Math.min(1f, maxSide / (float) Math.max(w, h));
            if (scale < 1f) {
                bitmap = Bitmap.createScaledBitmap(bitmap,
                        Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), true);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out);
            bitmap.recycle();
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private String mime(Uri uri) {
        String type = act.getContentResolver().getType(uri);
        return type == null ? "application/octet-stream" : type;
    }

    private String displayName(Uri uri) {
        try (Cursor c = act.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                if (name != null && !name.isEmpty()) {
                    return name.length() > 80 ? name.substring(0, 80) : name;
                }
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? "file" : last;
    }

    private String version() {
        try {
            return act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private static String newId() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format(java.util.Locale.ROOT, "%02x", b));
        return out.toString();
    }

    private void note(String text, boolean bad) {
        if (status == null) return;
        status.setText(text);
        status.setTextColor(bad ? Style.DANGER : Style.DIM);
    }

    private void busy(boolean working) {
        if (send != null) send.setEnabled(!working);
        if (attach != null) attach.setEnabled(!working);
        if (message != null) message.setEnabled(!working);
        if (contact != null) contact.setEnabled(!working);
        if (working) note("sending…", false);
    }

    private void dismiss() {
        if (dialog != null) dialog.dismiss();
        open = null;
    }

    private int dp(int value) {
        return Style.dp(act, value);
    }
}
