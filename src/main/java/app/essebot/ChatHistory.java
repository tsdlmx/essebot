package app.essebot;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.CopyOnWriteArrayList;

/** Thread-safe access to the shared talk history in SharedPreferences "talk_v1". */
final class ChatHistory {
    static final String PREFS = "talk_v1";
    static final String KEY = "history";
    static final int MAX = 80;
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private ChatHistory() {}
    static void addListener(Runnable r) { if (r != null) LISTENERS.addIfAbsent(r); }
    static void removeListener(Runnable r) { if (r != null) LISTENERS.remove(r); }
    private static void notifyChanged() {
        for (Runnable r : LISTENERS) {
            try { r.run(); } catch (Exception ignored) {}
        }
    }

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static synchronized JSONArray load(Context c) {
        try {
            return new JSONArray(prefs(c).getString(KEY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static synchronized void save(Context c, JSONArray array) {
        trim(array);
        prefs(c).edit().putString(KEY, array.toString()).apply();
    }

    static void trim(JSONArray a) {
        while (a.length() > MAX) a.remove(0);
    }

    static synchronized void add(Context c, String role, String content, boolean proactive) {
        JSONArray a = load(c);
        try {
            JSONObject m = new JSONObject().put("role", role).put("content", content).put("at", System.currentTimeMillis());
            if (proactive) m.put("proactive", true);
            a.put(m);
            save(c, a);
        } catch (Exception ignored) {}
        notifyChanged();
    }

    static synchronized void addObject(Context c, JSONObject m) {
        if (m == null) return;
        JSONArray a = load(c);
        a.put(m);
        save(c, a);
        notifyChanged();
    }

    static synchronized void clear(Context c) {
        prefs(c).edit().remove(KEY).remove("pending").apply();
        notifyChanged();
    }
}
