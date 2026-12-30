package app.essebot;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local personal knowledge base with lightweight keyword retrieval during chat. */
final class Knowledge {
    private static final String PREFS = "knowledge_v1";
    private static final String KEY = "notes";
    private static final int LIMIT = 100;
    private static final Pattern TOKEN = Pattern.compile("[\\u4e00-\\u9fff]+|[a-zA-Z0-9]{2,}");

    private Knowledge() {}

    static final class Note {
        String id = "";
        String title = "";
        String text = "";
        long createdAt = 0;

        JSONObject json() throws Exception {
            return new JSONObject().put("id", id).put("title", title).put("text", text).put("createdAt", createdAt);
        }

        static Note from(JSONObject o) {
            Note n = new Note();
            n.id = o.optString("id", "");
            n.title = o.optString("title", "");
            n.text = o.optString("text", "");
            n.createdAt = o.optLong("createdAt", 0);
            return n;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static synchronized List<Note> all(Context c) {
        List<Note> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) {
                    Note n = Note.from(o);
                    if (!n.id.isEmpty() && (!n.title.isEmpty() || !n.text.isEmpty())) out.add(n);
                }
            }
        } catch (Exception ignored) {}
        java.util.Collections.sort(out, new java.util.Comparator<Note>() {
            @Override public int compare(Note a, Note b) { return Long.compare(b.createdAt, a.createdAt); }
        });
        return out;
    }

    private static void save(Context c, List<Note> notes) {
        JSONArray a = new JSONArray();
        try {
            for (Note n : notes) a.put(n.json());
        } catch (Exception ignored) {}
        prefs(c).edit().putString(KEY, a.toString()).apply();
    }

    /** Returns 0 added, 1 already exists, -1 invalid, -2 full. */
    static synchronized int add(Context c, String title, String text) {
        title = title == null ? "" : title.trim();
        text = text == null ? "" : text.trim();
        if (title.isEmpty() || text.isEmpty()) return -1;
        if (title.length() > 80) title = title.substring(0, 80);
        if (text.length() > 4000) text = text.substring(0, 4000);
        List<Note> notes = all(c);
        for (Note n : notes) {
            if (n.title.equals(title) && n.text.equals(text)) return 1;
        }
        if (notes.size() >= LIMIT) return -2;
        Note n = new Note();
        n.id = "k_" + UUID.randomUUID().toString().replace("-", "");
        n.title = title;
        n.text = text;
        n.createdAt = System.currentTimeMillis();
        notes.add(0, n);
        save(c, notes);
        return 0;
    }

    static synchronized boolean delete(Context c, String id) {
        List<Note> notes = all(c);
        for (int i = 0; i < notes.size(); i++) {
            if (notes.get(i).id.equals(id)) {
                notes.remove(i);
                save(c, notes);
                return true;
            }
        }
        return false;
    }

    static synchronized boolean update(Context c, String id, String title, String text) {
        title = title == null ? "" : title.trim();
        text = text == null ? "" : text.trim();
        if (id == null || title.isEmpty() || text.isEmpty()) return false;
        if (title.length() > 80) title = title.substring(0, 80);
        if (text.length() > 4000) text = text.substring(0, 4000);
        List<Note> notes = all(c);
        for (Note n : notes) {
            if (n.id.equals(id)) {
                n.title = title;
                n.text = text;
                save(c, notes);
                return true;
            }
        }
        return false;
    }

    static int count(Context c) {
        return all(c).size();
    }

    static Set<String> tokens(String query) {
        Set<String> out = new LinkedHashSet<>();
        if (query == null) return out;
        Matcher m = TOKEN.matcher(query.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String run = m.group();
            if (run.length() <= 2) {
                out.add(run);
            } else {
                boolean han = run.codePoints().allMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN);
                if (han) {
                    for (int i = 0; i + 1 < run.length(); i++) out.add(run.substring(i, i + 2));
                } else {
                    out.add(run);
                }
            }
            if (out.size() >= 24) break;
        }
        return out;
    }

    private static int occurrences(String hay, String needle) {
        if (needle.isEmpty()) return 0;
        int count = 0, from = 0;
        while (count < 5) {
            int at = hay.indexOf(needle, from);
            if (at < 0) break;
            count++;
            from = at + needle.length();
        }
        return count;
    }

    static int score(Note n, Set<String> tokens, String queryLower) {
        if (n == null || tokens.isEmpty()) return 0;
        String title = n.title == null ? "" : n.title.toLowerCase(Locale.ROOT);
        String body = n.text == null ? "" : n.text.toLowerCase(Locale.ROOT);
        int score = 0;
        for (String token : tokens) {
            int inTitle = occurrences(title, token);
            int inBody = occurrences(body, token);
            score += inTitle * 5 + Math.min(5, inBody) * 2;
        }
        if (queryLower != null && queryLower.length() >= 2 && (title.contains(queryLower) || body.contains(queryLower))) {
            score += 6;
        }
        return score;
    }

    /** Pure ranking helper for unit tests. */
    static List<Note> rank(List<Note> notes, String query, int limit) {
        List<Note> out = new ArrayList<>();
        if (notes == null || query == null || query.trim().isEmpty()) return out;
        String q = query.trim().toLowerCase(Locale.ROOT);
        Set<String> tokens = tokens(q);
        List<Integer> scores = new ArrayList<>();
        for (Note n : notes) scores.add(score(n, tokens, q));
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < notes.size(); i++) order.add(i);
        java.util.Collections.sort(order, new java.util.Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                int c = Integer.compare(scores.get(b), scores.get(a));
                if (c != 0) return c;
                return Long.compare(notes.get(b).createdAt, notes.get(a).createdAt);
            }
        });
        for (int i : order) {
            if (scores.get(i) <= 0) break;
            out.add(notes.get(i));
            if (out.size() >= limit) break;
        }
        return out;
    }

    static List<Note> search(Context c, String query, int limit) {
        return rank(all(c), query, limit);
    }

    static String contextFromNotes(List<Note> notes, int maxChars) {
        if (notes == null || notes.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        int included = 0;
        for (Note n : notes) {
            if (included >= 2) break;
            String piece = "《" + n.title + "》" + n.text.replaceAll("\\s+", " ").trim();
            if (piece.length() > 500) piece = piece.substring(0, 500) + "…";
            if (out.length() > 0) out.append("\n");
            if (out.length() + piece.length() > maxChars) {
                int room = maxChars - out.length();
                if (room > 20) out.append(piece, 0, room);
                break;
            }
            out.append(piece);
            included++;
        }
        return out.toString();
    }

    static String contextFor(Context c, String query) {
        List<Note> hits = search(c, query, 4);
        return contextFromNotes(hits, 900);
    }
}
