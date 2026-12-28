package com.kizu.fflagstudio;

import java.util.Base64;
import java.util.Random;
import java.util.UUID;

import org.json.JSONObject;

/** Exercise the Android encoder on the JVM. Stdout is JSON Lines for test_feedback_rules.py. */
public final class FeedbackUploadTest {
    private static void check(boolean ok, String field) {
        if (!ok) throw new AssertionError(field);
    }

    private static void test(int length) throws Exception {
        byte[] bytes = new byte[length];
        new Random(length).nextBytes(bytes);
        String id = UUID.randomUUID().toString().replace("-", "");
        Feedback.Attachment file = new Feedback.Attachment("test.bin", null, bytes);

        // Independent reference: v0.31 encodes the entire file before slicing.
        String encoded = Base64.getEncoder().encodeToString(bytes);
        int count = (encoded.length() + 899999) / 900000;
        check(file.parts() == count, "part count for " + length);
        for (int i = 0; i < count; i++) {
            JSONObject fields = file.fields(id, 2, i);
            check(fields.getJSONObject("of").getString("stringValue").equals(id), "report");
            check(fields.getJSONObject("file").getString("stringValue").equals(id + "-2"), "file");
            check(fields.getJSONObject("mime").getString("stringValue")
                    .equals("application/octet-stream"), "missing MIME type");
            check(fields.getJSONObject("size").getInt("integerValue") == length, "size");
            check(fields.getJSONObject("part").getInt("integerValue") == i, "index");
            check(fields.getJSONObject("parts").getInt("integerValue") == count, "parts");
            int from = i * 900000;
            String expected = encoded.substring(from, Math.min(from + 900000, encoded.length()));
            check(expected.equals(fields.getJSONObject("data").getString("stringValue")), "bytes");
            if (length == 1 || length == 3_000_000) {
                System.out.println(new JSONObject().put("fields", fields));
            }
        }
    }

    public static void main(String[] args) throws Exception {
        for (int size : new int[]{1, 2, 3, 2_999_999, 3_000_000}) test(size);
        for (int boundary = 675000; boundary < 3_000_000; boundary += 675000) {
            for (int delta = -1; delta <= 1; delta++) test(boundary + delta);
        }
        for (int size : new int[]{0, 3_000_001}) {
            try {
                new Feedback.Attachment("test.bin", null, new byte[size]);
                throw new AssertionError("accepted invalid size " + size);
            } catch (IllegalStateException expected) {
                // Invalid files must fail before the report is sent.
            }
        }
        System.err.println("Android feedback encoder passed 17 sizes and 2 invalid inputs");
    }
}
