package dev.bakizero.alerttester;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** One JSON object per line in the app's private storage. */
final class LogStore {
    private LogStore() {}

    private static File file(Context c) { return new File(c.getFilesDir(), "alerts.jsonl"); }

    static synchronized void add(Context c, JSONObject row) {
        try (FileOutputStream out = new FileOutputStream(file(c), true)) {
            out.write((row.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Could not save the alert", e);
        }
    }

    static void event(Context c, String name) {
        try {
            add(c, new JSONObject().put("type", "event").put("name", name).put("at", System.currentTimeMillis()));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static synchronized List<JSONObject> all(Context c) {
        List<JSONObject> rows = new ArrayList<>();
        File f = file(c);
        if (!f.exists()) return rows;
        try {
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                if (!line.isEmpty()) rows.add(new JSONObject(line));
            }
        } catch (IOException | JSONException e) {
            throw new IllegalStateException("Could not read saved alerts", e);
        }
        return rows;
    }

    static boolean seen(Context c, String id) {
        for (JSONObject row : all(c)) if (id.equals(row.optString("id"))) return true;
        return false;
    }

    static synchronized void clear(Context c) { file(c).delete(); }
}
