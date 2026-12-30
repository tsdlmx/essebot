package app.essebot;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Local read state, source preferences and the transparent ranking used by the briefing page. */
final class Reading {
    private static final int MAX_READ = 400;
    private static final String PREFS = "reading_v1";

    private Reading() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static Set<String> read(Context c) {
        Set<String> result = new LinkedHashSet<>();
        try {
            JSONArray rows = new JSONArray(prefs(c).getString("read", "[]"));
            for (int i = 0; i < rows.length() && i < MAX_READ; i++) {
                String url = rows.optString(i);
                if (!url.isEmpty()) result.add(url);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    static void markRead(Context c, String url) {
        if (url == null || url.isEmpty()) return;
        Set<String> result = read(c);
        result.remove(url);
        result.add(url);
        trim(result);
        saveRead(c, result);
    }

    static void markAllRead(Context c, List<Feeds.Item> items) {
        Set<String> result = read(c);
        for (Feeds.Item item : items) {
            if (item == null || item.url == null || item.url.isEmpty()) continue;
            result.remove(item.url);
            result.add(item.url);
        }
        trim(result);
        saveRead(c, result);
    }

    static void clearRead(Context c) {
        prefs(c).edit().remove("read").apply();
    }

    private static void trim(Set<String> values) {
        while (values.size() > MAX_READ) {
            Iterator<String> it = values.iterator();
            it.next();
            it.remove();
        }
    }

    private static void saveRead(Context c, Set<String> values) {
        JSONArray rows = new JSONArray();
        for (String url : values) rows.put(url);
        prefs(c).edit().putString("read", rows.toString()).apply();
    }

    static Map<String, Integer> weights(Context c) {
        Map<String, Integer> result = new LinkedHashMap<>();
        try {
            JSONObject obj = new JSONObject(prefs(c).getString("weights", "{}"));
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                int value = obj.optInt(key, 0);
                if (value != 0) result.put(key, Math.max(-5, Math.min(5, value)));
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    static int weight(Context c, String source) {
        Integer value = weights(c).get(source);
        return value == null ? 0 : value;
    }

    private static void adjust(Context c, String source, int delta) {
        if (source == null || source.isEmpty() || delta == 0) return;
        Map<String, Integer> all = weights(c);
        int next = Math.max(-5, Math.min(5, (all.containsKey(source) ? all.get(source) : 0) + delta));
        if (next == 0) all.remove(source);
        else all.put(source, next);
        JSONObject obj = new JSONObject();
        try {
            for (Map.Entry<String, Integer> e : all.entrySet()) obj.put(e.getKey(), e.getValue());
        } catch (Exception ignored) {
        }
        prefs(c).edit().putString("weights", obj.toString()).apply();
    }

    static int feedback(Context c, String url) {
        try {
            return new JSONObject(prefs(c).getString("feedback", "{}")).optInt(url, 0);
        } catch (Exception e) {
            return 0;
        }
    }

    /** vote: 1 useful, -1 less like this, 0 clear. Source weights are adjusted only by the difference. */
    static void setVote(Context c, Feeds.Item item, int vote) {
        if (item == null || item.url == null || item.url.isEmpty()) return;
        int safeVote = vote > 0 ? 1 : vote < 0 ? -1 : 0;
        int old = feedback(c, item.url);
        if (old == safeVote) return;
        if (old != 0) adjust(c, item.source, -old);
        if (safeVote != 0) adjust(c, item.source, safeVote);
        JSONObject obj = new JSONObject();
        try {
            obj = new JSONObject(prefs(c).getString("feedback", "{}"));
            if (safeVote == 0) obj.remove(item.url);
            else obj.put(item.url, safeVote);
        } catch (Exception ignored) {
        }
        prefs(c).edit().putString("feedback", obj.toString()).apply();
    }

    static List<Feeds.Item> rank(List<Feeds.Item> items, String keywords, Set<String> read, Map<String, Integer> weights) {
        List<Feeds.Item> sorted = new ArrayList<>(items);
        final String csv = keywords == null ? "" : keywords;
        sorted.sort((a, b) -> Integer.compare(score(b, csv, read, weights), score(a, csv, read, weights)));
        return sorted;
    }

    static int score(Feeds.Item item, String csv, Set<String> read, Map<String, Integer> weights) {
        int score = read.contains(item.url) ? 0 : 20;
        Integer weight = weights.get(item.source);
        if (weight != null) score += weight * 6;
        String text = (item.title + " " + item.summary).toLowerCase(Locale.ROOT);
        for (String term : csv.toLowerCase(Locale.ROOT).split("[,，;；、\\r\\n]+")) {
            term = term.trim();
            if (!term.isEmpty() && text.contains(term)) score += 8;
        }
        return score;
    }
}
