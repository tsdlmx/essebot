package app.essebot;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Local long-term memory: facts, rolling summary and compiled profile. */
final class MemoryStore {
    private static final String PREFS = "memory_v2";
    private static final String KEY = "data";
    static final int MAX_FACTS = 200;
    static final int MAX_FACT_CHARS = 300;
    static final int MAX_SUMMARY_CHARS = 300;
    static final int MAX_PROFILE_CHARS = 600;
    static final double DEDUP_THRESHOLD = 0.72;

    private MemoryStore() {}

    static final class Fact {
        String id = "";
        String text = "";
        int importance = 1;
        String kind = "其他";
        String source = "对话";
        long createdAt = 0;
        long updatedAt = 0;

        JSONObject json() throws Exception {
            return new JSONObject().put("id", id).put("text", text).put("importance", importance)
                    .put("kind", kind).put("source", source).put("createdAt", createdAt).put("updatedAt", updatedAt);
        }

        static Fact from(JSONObject o) {
            Fact f = new Fact();
            f.id = o.optString("id", "");
            f.text = o.optString("text", "");
            f.importance = clamp(o.optInt("importance", 1), 0, 2);
            f.kind = limit(o.optString("kind", "其他"), 12);
            f.source = limit(o.optString("source", "对话"), 12);
            f.createdAt = o.optLong("createdAt", 0);
            f.updatedAt = o.optLong("updatedAt", 0);
            return f;
        }
    }

    static final class Extraction {
        List<Fact> facts = new ArrayList<>();
        String summary = "";
        boolean parsed = false;
    }

    static final class StoreData {
        List<Fact> facts = new ArrayList<>();
        String summary = "";
        String profile = "";
        long profileAt = 0;
        long lastExtractAt = 0;
        boolean lastOk = true;
        String error = "";
        int sinceCompile = 0;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    static String limit(String s, int max) {
        if (s == null) return "";
        s = s.trim();
        return s.length() <= max ? s : s.substring(0, max);
    }

    static StoreData parseData(String raw) {
        StoreData d = new StoreData();
        if (raw == null || raw.trim().isEmpty()) return d;
        try {
            JSONObject o = new JSONObject(raw);
            d.summary = limit(o.optString("summary", ""), MAX_SUMMARY_CHARS);
            d.profile = limit(o.optString("profile", ""), MAX_PROFILE_CHARS);
            d.profileAt = o.optLong("profileAt", 0);
            d.lastExtractAt = o.optLong("lastExtractAt", 0);
            d.lastOk = o.optBoolean("lastOk", true);
            d.error = limit(o.optString("error", ""), 160);
            d.sinceCompile = Math.max(0, o.optInt("sinceCompile", 0));
            JSONArray a = o.optJSONArray("facts");
            if (a != null) {
                for (int i = 0; i < a.length() && d.facts.size() < MAX_FACTS; i++) {
                    JSONObject f = a.optJSONObject(i);
                    if (f == null) continue;
                    Fact fact = Fact.from(f);
                    if (fact.id.isEmpty()) fact.id = newId();
                    if (!fact.text.isEmpty()) d.facts.add(fact);
                }
            }
        } catch (Exception ignored) {}
        return d;
    }

    static String dataJson(StoreData d) {
        JSONObject o = new JSONObject();
        try {
            JSONArray a = new JSONArray();
            for (Fact f : d.facts) a.put(f.json());
            o.put("facts", a).put("summary", d.summary).put("profile", d.profile)
                    .put("profileAt", d.profileAt).put("lastExtractAt", d.lastExtractAt)
                    .put("lastOk", d.lastOk).put("error", d.error).put("sinceCompile", d.sinceCompile);
        } catch (Exception ignored) {}
        return o.toString();
    }

    private static synchronized StoreData load(Context c) {
        return parseData(prefs(c).getString(KEY, ""));
    }

    private static void save(Context c, StoreData d) {
        prefs(c).edit().putString(KEY, dataJson(d)).apply();
    }

    private static String newId() {
        return "f_" + UUID.randomUUID().toString().replace("-", "");
    }

    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static Set<String> bigrams(String s) {
        Set<String> set = new HashSet<>();
        if (s.length() == 1) set.add(s);
        for (int i = 0; i + 1 < s.length(); i++) set.add(s.substring(i, i + 2));
        return set;
    }

    static double similarity(String a, String b) {
        String x = norm(a), y = norm(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 1.0;
        int shorter = Math.min(x.length(), y.length()), longer = Math.max(x.length(), y.length());
        if (shorter >= 2 && longer > 0 && (x.contains(y) || y.contains(x)) && shorter * 1.0 / longer >= 0.5) return 0.85;
        Set<String> ax = bigrams(x), by = bigrams(y);
        if (ax.isEmpty() || by.isEmpty()) return 0;
        int inter = 0;
        for (String g : ax) if (by.contains(g)) inter++;
        int union = ax.size() + by.size() - inter;
        return union == 0 ? 0 : inter * 1.0 / union;
    }

    private static int findDuplicate(List<Fact> facts, String text) {
        int best = -1;
        double bestScore = DEDUP_THRESHOLD;
        for (int i = 0; i < facts.size(); i++) {
            double s = similarity(facts.get(i).text, text);
            if (s >= bestScore) {
                best = i;
                bestScore = s;
            }
        }
        return best;
    }

    static void sortFacts(List<Fact> list) {
        Collections.sort(list, new Comparator<Fact>() {
            @Override public int compare(Fact a, Fact b) {
                int c = Integer.compare(b.importance, a.importance);
                if (c != 0) return c;
                return Long.compare(b.updatedAt, a.updatedAt);
            }
        });
    }

    static synchronized List<Fact> facts(Context c) {
        StoreData d = load(c);
        List<Fact> out = new ArrayList<>(d.facts);
        sortFacts(out);
        return out;
    }

    static synchronized int count(Context c) {
        return load(c).facts.size();
    }

    static synchronized String summary(Context c) {
        return load(c).summary;
    }

    static synchronized void saveSummary(Context c, String summary) {
        StoreData d = load(c);
        d.summary = limit(summary, MAX_SUMMARY_CHARS);
        save(c, d);
    }

    static synchronized String profile(Context c) {
        return load(c).profile;
    }

    static synchronized long profileAt(Context c) {
        return load(c).profileAt;
    }

    static synchronized long lastExtractAt(Context c) {
        return load(c).lastExtractAt;
    }

    static synchronized boolean lastOk(Context c) {
        return load(c).lastOk;
    }

    static synchronized String error(Context c) {
        return load(c).error;
    }

    static synchronized void markStatus(Context c, boolean ok, String error) {
        StoreData d = load(c);
        d.lastExtractAt = System.currentTimeMillis();
        d.lastOk = ok;
        d.error = ok ? "" : limit(error, 160);
        save(c, d);
    }

    /** Returns 0 added, 1 reinforced existing, -1 invalid, -2 full. */
    static synchronized int addFact(Context c, String text, int importance, String kind, String source) {
        text = limit(text, MAX_FACT_CHARS);
        if (text.isEmpty()) return -1;
        StoreData d = load(c);
        int idx = findDuplicate(d.facts, text);
        if (idx >= 0) {
            Fact old = d.facts.get(idx);
            old.importance = Math.max(old.importance, clamp(importance, 0, 2));
            old.updatedAt = System.currentTimeMillis();
            save(c, d);
            return 1;
        }
        if (d.facts.size() >= MAX_FACTS) return -2;
        Fact f = new Fact();
        f.id = newId();
        f.text = text;
        f.importance = clamp(importance, 0, 2);
        f.kind = limit(kind, 12);
        if (f.kind.isEmpty()) f.kind = "其他";
        f.source = limit(source, 12);
        if (f.source.isEmpty()) f.source = "手动";
        f.createdAt = f.updatedAt = System.currentTimeMillis();
        d.facts.add(f);
        save(c, d);
        return 0;
    }

    static synchronized boolean updateFact(Context c, String id, String text, int importance, String kind) {
        text = limit(text, MAX_FACT_CHARS);
        if (id == null || text.isEmpty()) return false;
        StoreData d = load(c);
        for (Fact f : d.facts) {
            if (f.id.equals(id)) {
                f.text = text;
                f.importance = clamp(importance, 0, 2);
                f.kind = limit(kind, 12);
                if (f.kind.isEmpty()) f.kind = "其他";
                f.updatedAt = System.currentTimeMillis();
                save(c, d);
                return true;
            }
        }
        return false;
    }

    static synchronized boolean setImportance(Context c, String id, int importance) {
        StoreData d = load(c);
        for (Fact f : d.facts) {
            if (f.id.equals(id)) {
                f.importance = clamp(importance, 0, 2);
                f.updatedAt = System.currentTimeMillis();
                save(c, d);
                return true;
            }
        }
        return false;
    }

    static synchronized boolean deleteFact(Context c, String id) {
        StoreData d = load(c);
        for (int i = 0; i < d.facts.size(); i++) {
            if (d.facts.get(i).id.equals(id)) {
                d.facts.remove(i);
                save(c, d);
                return true;
            }
        }
        return false;
    }

    static Extraction parseExtraction(String raw) {
        Extraction ex = new Extraction();
        if (raw == null) return ex;
        String text = raw.trim();
        int start = text.indexOf('{'), end = text.lastIndexOf('}');
        if (start < 0 || end <= start) return ex;
        try {
            JSONObject o = new JSONObject(text.substring(start, end + 1));
            ex.parsed = true;
            ex.summary = limit(o.optString("summary", ""), MAX_SUMMARY_CHARS);
            JSONArray arr = o.optJSONArray("facts");
            if (arr != null) {
                for (int i = 0; i < arr.length() && ex.facts.size() < 6; i++) {
                    Object item = arr.opt(i);
                    String factText = "";
                    int importance = 1;
                    String kind = "其他";
                    if (item instanceof JSONObject) {
                        JSONObject fo = (JSONObject) item;
                        factText = limit(fo.optString("text", ""), 180);
                        importance = clamp(fo.optInt("importance", 1), 0, 2);
                        String k = fo.optString("kind", "其他");
                        if (!k.trim().isEmpty()) kind = limit(k, 12);
                    } else if (item instanceof String) {
                        factText = limit((String) item, 180);
                    }
                    if (factText.isEmpty()) continue;
                    Fact f = new Fact();
                    f.id = newId();
                    f.text = factText;
                    f.importance = importance;
                    f.kind = kind;
                    f.source = "对话";
                    ex.facts.add(f);
                }
            }
        } catch (Exception ignored) {
            return new Extraction();
        }
        return ex;
    }

    /** Merges extraction results and returns how many new facts were added. */
    static synchronized int merge(Context c, Extraction ex) {
        if (ex == null) return 0;
        StoreData d = load(c);
        int added = 0;
        long now = System.currentTimeMillis();
        for (Fact f : ex.facts) {
            String text = limit(f.text, 180);
            if (text.isEmpty()) continue;
            int idx = findDuplicate(d.facts, text);
            if (idx >= 0) {
                Fact old = d.facts.get(idx);
                old.importance = Math.max(old.importance, clamp(f.importance, 0, 2));
                old.updatedAt = now;
            } else if (d.facts.size() < MAX_FACTS) {
                Fact nf = new Fact();
                nf.id = newId();
                nf.text = text;
                nf.importance = clamp(f.importance, 0, 2);
                nf.kind = limit(f.kind, 12);
                if (nf.kind.isEmpty()) nf.kind = "其他";
                nf.source = "对话";
                nf.createdAt = nf.updatedAt = now;
                d.facts.add(nf);
                added++;
            }
        }
        if (ex.summary != null && !ex.summary.trim().isEmpty()) d.summary = limit(ex.summary, MAX_SUMMARY_CHARS);
        d.sinceCompile += added;
        save(c, d);
        return added;
    }

    static synchronized void saveProfile(Context c, String profile) {
        StoreData d = load(c);
        d.profile = limit(profile, MAX_PROFILE_CHARS);
        d.profileAt = System.currentTimeMillis();
        d.sinceCompile = 0;
        save(c, d);
    }

    static synchronized boolean needsCompile(Context c) {
        StoreData d = load(c);
        return d.facts.size() >= 6 && (d.profile.isEmpty() || d.sinceCompile >= 4);
    }

    static String buildContext(List<Fact> facts, String summary, String profile, int maxChars) {
        StringBuilder out = new StringBuilder();
        if (profile != null && !profile.trim().isEmpty()) {
            appendSection(out, "【用户画像】\n", profile.trim(), maxChars);
        }
        if (summary != null && !summary.trim().isEmpty()) {
            appendSection(out, "【近期摘要】\n", summary.trim(), maxChars);
        }
        if (facts != null && !facts.isEmpty()) {
            List<Fact> sorted = new ArrayList<>(facts);
            sortFacts(sorted);
            if (out.length() < maxChars) {
                String header = "【长期记忆】\n";
                if (out.length() + header.length() <= maxChars) out.append(header);
                for (int i = 0; i < sorted.size() && i < 16; i++) {
                    Fact f = sorted.get(i);
                    String tag = f.importance >= 2 ? "[核心] " : f.importance == 1 ? "[重要] " : "";
                    String line = "- " + tag + f.text + (f.kind == null || f.kind.isEmpty() ? "" : "（" + f.kind + "）") + "\n";
                    if (out.length() + line.length() > maxChars) {
                        appendLimited(out, line, maxChars);
                        break;
                    }
                    out.append(line);
                }
            }
        }
        return out.toString().trim();
    }

    private static void appendSection(StringBuilder out, String header, String value, int maxChars) {
        if (out.length() >= maxChars) return;
        if (out.length() + header.length() + value.length() + 1 <= maxChars) {
            out.append(header).append(value).append("\n");
        } else {
            out.append(header);
            appendLimited(out, value + "\n", maxChars);
        }
    }

    private static void appendLimited(StringBuilder out, String piece, int maxChars) {
        int room = maxChars - out.length();
        if (room <= 0) return;
        if (piece.length() <= room) {
            out.append(piece);
        } else if (room > 1) {
            out.append(piece, 0, room - 1).append("…");
        }
    }

    static String context(Context c) {
        StoreData d = load(c);
        return buildContext(d.facts, d.summary, d.profile, 1600);
    }
}
