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
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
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
    private static final int READ_MAX = 4_000_000;
    /**
     * A document stops at 1 MiB, so a file is stored as 900,000-character base64 chunks. The
     * ceiling is the dashboard: Vercel caps a function response at 4.5 MB, and base64 costs 4
     * bytes for 3, so 3 MB of file is the largest that can be read back.
     */
    // A whole number of Base64 triplets, so only the last part can have padding.
    private static final int CHUNK_BYTES = 900_000 / 4 * 3;
    private static final int DATA_MAX = 3_000_000;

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
    private TextView previewText;
    private TextView previewFiles;
    private TextView previewContact;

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
        message.addTextChangedListener(new Watcher(text -> updatePreview(text,
                contact == null ? "" : contact.getText().toString().trim())));
        root.addView(message, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(118)));

        contact = field(1);
        contact.setHint("Email or Discord to reply to (optional)");
        contact.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        contact.addTextChangedListener(new Watcher(text -> updatePreview(
                message == null ? "" : message.getText().toString().trim(), text.trim())));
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

        buildPreview(root);

        final ScrollView scroll = new ScrollView(act);
        scroll.addView(root);
        dialog = new AlertDialog.Builder(act).setView(scroll).create();
        // The dialog wraps its content; only a form taller than the screen scrolls.
        final int cap = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.78f);
        final boolean[] clamped = {false};
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (clamped[0] || root.getHeight() <= cap) return;
            clamped[0] = true;
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            lp.height = cap;
            v.setLayoutParams(lp);
        });
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> { open = null; });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Style.round(act, Style.SURFACE, 18));
        }
        dialog.show();
    }

    /** Shows the report as the dashboard receives it, under the form. */
    private void buildPreview(LinearLayout root) {
        TextView how = Style.label(act, "How it arrives", 12, Style.TEXT, true);
        how.setPadding(0, dp(18), 0, dp(2));
        root.addView(how);
        TextView hint = Style.label(act,
                "This is how the report appears on the dashboard. Version, time and file count "
                        + "are added for you.",
                11, Style.DIM, false);
        hint.setPadding(0, 0, 0, dp(8));
        root.addView(hint);

        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Style.round(act, Style.SURFACE, 12, Style.STROKE));
        card.setPadding(dp(10), dp(10), dp(10), dp(10));

        previewText = Style.label(act, "(your message)", 12.5f, Style.DIM, false);
        previewText.setMaxLines(4);
        previewText.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(previewText);

        LinearLayout chips = new LinearLayout(act);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipsLp.topMargin = dp(8);
        chips.addView(chip("v" + version()));
        chips.addView(chip(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date())));
        previewFiles = chip("no files");
        chips.addView(previewFiles);
        previewContact = chip("");
        previewContact.setVisibility(View.GONE);
        chips.addView(previewContact);
        card.addView(chips, chipsLp);
        root.addView(card);
    }

    private TextView chip(String text) {
        TextView v = Style.label(act, text, 10.5f, Style.STATUS, false);
        v.setBackground(Style.round(act, Style.SURFACE_HI, 8, Style.STROKE));
        v.setPadding(dp(7), dp(3), dp(7), dp(3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        v.setLayoutParams(lp);
        return v;
    }

    private void updatePreview(String text, String replyTo) {
        if (previewText != null) {
            boolean empty = text.isEmpty();
            previewText.setText(empty ? "(your message)" : text);
            previewText.setTextColor(empty ? Style.DIM : Style.TEXT);
        }
        if (previewContact != null) {
            previewContact.setVisibility(replyTo.isEmpty() ? View.GONE : View.VISIBLE);
            previewContact.setText(replyTo);
        }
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
            if (previewFiles != null) previewFiles.setText("no files");
            return;
        }
        String first = names.isEmpty() ? "file" : names.get(0);
        attached.setText(files.size() == 1 ? first : first + " +" + (files.size() - 1));
        if (previewFiles != null) previewFiles.setText(files.size() == 1 ? "1 file"
                : files.size() + " files");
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
        new Thread(() -> {
            try {
                // Check every file before creating a report that promises attachments.
                List<Attachment> ready = new ArrayList<>();
                for (int i = 0; i < uris.size(); i++) {
                    ready.add(prepare(uris.get(i), labels.get(i)));
                }
                Firebase.create(act, "feedback", id, head);
                for (int i = 0; i < uris.size(); i++) {
                    final int n = i;
                    act.runOnUiThread(() -> note("sending file " + (n + 1) + " of "
                            + uris.size() + "…", false));
                    Attachment file = ready.get(i);
                    int parts = file.parts();
                    for (int part = 0; part < parts; part++) {
                        final int index = part;
                        if (parts > 1) {
                            act.runOnUiThread(() -> note("file " + (n + 1) + " of "
                                    + uris.size() + " — part " + (index + 1) + "/" + parts + "…",
                                    false));
                        }
                        Firebase.create(act, "feedback_files", id + "-" + i + "-" + part,
                                file.fields(id, i, part));
                    }
                }
                act.runOnUiThread(() -> {
                    dismiss();
                    Toast.makeText(act, "feedback sent — thanks", Toast.LENGTH_LONG).show();
                });
            } catch (Throwable t) {
                act.runOnUiThread(() -> {
                    busy(false);
                    note(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage(),
                            true);
                });
            }
        }, "feedback").start();
    }

    static final class Attachment {
        final String name;
        final String mime;
        final byte[] bytes;

        Attachment(String name, String mime, byte[] bytes) {
            if (bytes.length == 0) throw new IllegalStateException(name + " is empty");
            if (bytes.length > DATA_MAX) {
                throw new IllegalStateException(name + " is "
                        + String.format(Locale.ROOT, "%,d", bytes.length)
                        + " bytes. The limit is " + (DATA_MAX / 1_000_000) + " MB per file");
            }
            this.name = name.length() > 80 ? name.substring(0, 80) : name;
            this.mime = mime == null || mime.isEmpty() || mime.length() > 60
                    ? "application/octet-stream" : mime;
            this.bytes = bytes;
        }

        int parts() {
            return (bytes.length + CHUNK_BYTES - 1) / CHUNK_BYTES;
        }

        // The fields here are the wire format checked by presets/firestore.rules.
        JSONObject fields(String id, int slot, int part) throws JSONException {
            if (part < 0 || part >= parts()) throw new IllegalArgumentException("invalid part");
            return new JSONObject()
                    .put("of", new JSONObject().put("stringValue", id))
                    .put("file", new JSONObject().put("stringValue", id + "-" + slot))
                    .put("name", new JSONObject().put("stringValue", name))
                    .put("mime", new JSONObject().put("stringValue", mime))
                    .put("size", new JSONObject().put("integerValue", String.valueOf(bytes.length)))
                    .put("part", new JSONObject().put("integerValue", String.valueOf(part)))
                    .put("parts", new JSONObject().put("integerValue", String.valueOf(parts())))
                    .put("data", new JSONObject().put("stringValue", encodePart(part)));
        }

        private String encodePart(int part) {
            int start = part * CHUNK_BYTES;
            int length = Math.min(CHUNK_BYTES, bytes.length - start);
            return Base64.encodeToString(bytes, start, length, Base64.NO_WRAP);
        }
    }

    private Attachment prepare(Uri uri, String name) throws Exception {
        byte[] raw = read(uri);
        String mime = act.getContentResolver().getType(uri);
        if (name.matches("(?i).*\\.(png|jpg|jpeg|webp)$")) {
            byte[] jpeg = shrink(raw, 1600, 82);
            if (jpeg != null && jpeg.length > 0 && jpeg.length < raw.length) {
                raw = jpeg;
                mime = "image/jpeg";
            }
        }
        return new Attachment(name, mime, raw);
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
                    throw new IllegalStateException("file exceeds the "
                            + (READ_MAX / 1_000_000) + " MB input limit before compression");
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
        if (attached != null) attached.setEnabled(!working);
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

/** TextWatcher that forwards every change to one callback; d8 rejects anonymous subclasses. */
final class Watcher implements TextWatcher {
    interface Sink {
        void text(String value);
    }

    private final Sink sink;

    Watcher(Sink sink) {
        this.sink = sink;
    }

    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
        sink.text(s.toString());
    }

    @Override public void afterTextChanged(Editable s) { }
}
