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
    static final int MAX_LOGS = 120;
    static final int STALE_GENERAL_DAYS = 14;
    static final int STALE_IMPORTANT_DAYS = 30;
    static final int MAX_FOLD_PER_RUN = 5;
    private static final int MAX_FOLDED_CHARS = 120;
    private static final long DAY_MS = 24L * 60L * 60L * 1000L;

    private MemoryStore() {}

    static final class Fact {
        String id = "";
        String text = "";
        int importance = 1;
        String kind = "其他";
        String source = "对话";
        long createdAt = 0;
        long updatedAt = 0;
        long lastUsedAt = 0;

        JSONObject json() throws Exception {
            return new JSONObject().put("id", id).put("text", text).put("importance", importance)
                    .put("kind", kind).put("source", source).put("createdAt", createdAt).put("updatedAt", updatedAt)
                    .put("lastUsedAt", lastUsedAt);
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
            f.lastUsedAt = o.optLong("lastUsedAt", 0);
            return f;
        }
    }

    static final class LogEntry {
        long at = 0;
        String action = "";
        String text = "";
        String detail = "";

        JSONObject json() throws Exception {
            return new JSONObject().put("at", at).put("action", action).put("text", text).put("detail", detail);
        }

        static LogEntry from(JSONObject o) {
            LogEntry e = new LogEntry();
            e.at = o.optLong("at", 0);
            e.action = limit(o.optString("action", ""), 8);
            e.text = limit(o.optString("text", ""), 120);
            e.detail = limit(o.optString("detail", ""), 160);
            return e;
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
        List<LogEntry> logs = new ArrayList<>();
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
            JSONArray logs = o.optJSONArray("logs");
            if (logs != null) {
                for (int i = 0; i < logs.length(); i++) {
                    JSONObject lo = logs.optJSONObject(i);
                    if (lo != null) d.logs.add(LogEntry.from(lo));
                }
                while (d.logs.size() > MAX_LOGS) d.logs.remove(0);
            }
        } catch (Exception ignored) {}
        return d;
    }

    static String dataJson(StoreData d) {
        JSONObject o = new JSONObject();
        try {
            JSONArray a = new JSONArray();
            for (Fact f : d.facts) a.put(f.json());
            JSONArray logs = new JSONArray();
            for (LogEntry le : d.logs) logs.put(le.json());
            o.put("facts", a).put("summary", d.summary).put("profile", d.profile)
                    .put("profileAt", d.profileAt).put("lastExtractAt", d.lastExtractAt)
                    .put("lastOk", d.lastOk).put("error", d.error).put("sinceCompile", d.sinceCompile)
                    .put("logs", logs);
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
        String x = s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
        if (x.startsWith("用户的")) x = x.substring(3);
        else if (x.startsWith("用户")) x = x.substring(2);
        return x.replace("喜爱", "喜欢").replace("偏好", "喜欢").replace("爱好", "喜欢")
                .replace("爱喝", "喜欢喝").replace("爱吃", "喜欢吃");
    }

    private static boolean hasNegation(String x) {
        String marks = "不没无未别非禁忌";
        for (int i = 0; i < marks.length(); i++) {
            if (x.indexOf(marks.charAt(i)) >= 0) return true;
        }
        return false;
    }

    private static String numberSig(String x) {
        StringBuilder sb = new StringBuilder();
        String cn = "零一二三四五六七八九十百千万两";
        for (int i = 0; i < x.length(); i++) {
            char ch = x.charAt(i);
            if (Character.isDigit(ch) || cn.indexOf(ch) >= 0) sb.append(ch);
        }
        return sb.toString();
    }

    /** Rejects near matches whose meaning is changed by negation or numbers. */
    static boolean safeToMerge(String a, String b) {
        String x = norm(a), y = norm(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        if (hasNegation(x) != hasNegation(y)) return false;
        return numberSig(x).equals(numberSig(y));
    }

    /** Picks the more complete wording when two similar facts are merged. */
    static String mergeText(String oldText, String newText) {
        String oldNorm = norm(oldText), newNorm = norm(newText);
        if (newNorm.equals(oldNorm)) return oldText;
        if (newNorm.contains(oldNorm)) return newText;
        if (oldNorm.contains(newNorm)) return oldText;
        return newText.length() >= oldText.length() ? newText : oldText;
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

    static int findDuplicate(List<Fact> facts, String text) {
        int best = -1;
        double bestScore = DEDUP_THRESHOLD;
        for (int i = 0; i < facts.size(); i++) {
            if (!safeToMerge(facts.get(i).text, text)) continue;
            double s = similarity(facts.get(i).text, text);
            if (s >= bestScore) {
                best = i;
                bestScore = s;
            }
        }
        return best;
    }

    private static String pct(double score) {
        return Math.round(score * 100) + "%";
    }

    static void log(StoreData d, String action, String text, String detail) {
        if (d == null) return;
        LogEntry e = new LogEntry();
        e.at = System.currentTimeMillis();
        e.action = limit(action, 8);
        e.text = limit(text, 120);
        e.detail = limit(detail, 160);
        d.logs.add(e);
        while (d.logs.size() > MAX_LOGS) d.logs.remove(0);
    }

    static synchronized List<LogEntry> logs(Context c) {
        List<LogEntry> all = load(c).logs;
        List<LogEntry> out = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0; i--) out.add(all.get(i));
        return out;
    }

    static synchronized void clearLogs(Context c) {
        StoreData d = load(c);
        d.logs.clear();
        save(c, d);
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
        String next = limit(summary, MAX_SUMMARY_CHARS);
        String old = d.summary;
        d.summary = next;
        if (!old.equals(next)) {
            log(d, "摘要", next, "手动编辑滚动摘要");
        }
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
        long now = System.currentTimeMillis();
        int idx = findDuplicate(d.facts, text);
        if (idx >= 0) {
            Fact old = d.facts.get(idx);
            double score = similarity(old.text, text);
            String before = old.text;
            old.text = mergeText(old.text, text);
            old.importance = Math.max(old.importance, clamp(importance, 0, 2));
            old.updatedAt = now;
            old.lastUsedAt = now;
            log(d, "更新", old.text, "与已有记忆相似（" + pct(score) + "），"
                    + (old.text.equals(before) ? "已强化" : "已合并表述") + "，重要度 " + old.importance);
            save(c, d);
            return 1;
        }
        if (d.facts.size() >= MAX_FACTS) {
            log(d, "忽略", text, "记忆库已满（" + MAX_FACTS + "/" + MAX_FACTS + "），未新增");
            save(c, d);
            return -2;
        }
        Fact f = new Fact();
        f.id = newId();
        f.text = text;
        f.importance = clamp(importance, 0, 2);
        f.kind = limit(kind, 12);
        if (f.kind.isEmpty()) f.kind = "其他";
        f.source = limit(source, 12);
        if (f.source.isEmpty()) f.source = "手动";
        f.createdAt = f.updatedAt = f.lastUsedAt = now;
        d.facts.add(f);
        log(d, "新增", text, "手动添加 · 重要度 " + f.importance + " · 分类 " + f.kind);
        save(c, d);
        return 0;
    }

    static synchronized boolean updateFact(Context c, String id, String text, int importance, String kind) {
        text = limit(text, MAX_FACT_CHARS);
        if (id == null || text.isEmpty()) return false;
        StoreData d = load(c);
        for (Fact f : d.facts) {
            if (f.id.equals(id)) {
                long now = System.currentTimeMillis();
                f.text = text;
                f.importance = clamp(importance, 0, 2);
                f.kind = limit(kind, 12);
                if (f.kind.isEmpty()) f.kind = "其他";
                f.updatedAt = now;
                f.lastUsedAt = now;
                log(d, "编辑", f.text, "手动编辑内容/分类/重要度");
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
                int before = f.importance;
                f.importance = clamp(importance, 0, 2);
                f.updatedAt = System.currentTimeMillis();
                f.lastUsedAt = f.updatedAt;
                log(d, "重要度", f.text, "手动调整重要度 " + before + " → " + f.importance);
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
                Fact f = d.facts.remove(i);
                log(d, "删除", f.text, "手动删除");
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
        StoreData d = load(c);
        int added = mergeData(d, ex, System.currentTimeMillis());
        save(c, d);
        return added;
    }

    /** Pure merge step (no Android Context) so the rules can be tested on the JVM. */
    static int mergeData(StoreData d, Extraction ex, long now) {
        if (d == null || ex == null) return 0;
        int added = 0;
        for (Fact f : ex.facts) {
            String text = limit(f.text, 180);
            if (text.isEmpty()) continue;
            int idx = findDuplicate(d.facts, text);
            if (idx >= 0) {
                Fact old = d.facts.get(idx);
                double score = similarity(old.text, text);
                String before = old.text;
                old.text = mergeText(old.text, text);
                old.importance = Math.max(old.importance, clamp(f.importance, 0, 2));
                old.updatedAt = now;
                old.lastUsedAt = now;
                log(d, "更新", old.text, "与已有记忆相似（" + pct(score) + "），"
                        + (old.text.equals(before) ? "已强化" : "已合并表述") + "，重要度 " + old.importance);
            } else if (d.facts.size() < MAX_FACTS) {
                Fact nf = new Fact();
                nf.id = newId();
                nf.text = text;
                nf.importance = clamp(f.importance, 0, 2);
                nf.kind = limit(f.kind, 12);
                if (nf.kind.isEmpty()) nf.kind = "其他";
                nf.source = "对话";
                nf.createdAt = nf.updatedAt = nf.lastUsedAt = now;
                d.facts.add(nf);
                log(d, "新增", text, "从对话提取 · 重要度 " + nf.importance + " · 分类 " + nf.kind);
                added++;
            } else {
                log(d, "忽略", text, "记忆库已满（" + MAX_FACTS + "/" + MAX_FACTS + "），未新增；可手动删除或等待折叠");
            }
        }
        if (ex.summary != null && !ex.summary.trim().isEmpty()) {
            String next = limit(ex.summary, MAX_SUMMARY_CHARS);
            if (!next.equals(d.summary)) {
                d.summary = next;
                log(d, "摘要", next, "滚动摘要已更新");
            }
        }
        d.sinceCompile += added;
        return added;
    }

    static synchronized void saveProfile(Context c, String profile) {
        StoreData d = load(c);
        String next = limit(profile, MAX_PROFILE_CHARS);
        if (!d.profile.equals(next)) log(d, "画像", next, "用户画像已更新");
        d.profile = next;
        d.profileAt = System.currentTimeMillis();
        d.sinceCompile = 0;
        save(c, d);
    }

    static synchronized boolean needsCompile(Context c) {
        StoreData d = load(c);
        return d.facts.size() >= 6 && (d.profile.isEmpty() || d.sinceCompile >= 4);
    }

    static long lastActive(Fact f) {
        if (f == null) return 0;
        long last = Math.max(f.lastUsedAt, f.updatedAt);
        if (last <= 0) last = f.createdAt;
        return last;
    }

    private static long earlier(long a, long b) {
        if (a <= 0) return b;
        if (b <= 0) return a;
        return Math.min(a, b);
    }

    /** Merges old facts that are near-duplicates of each other. */
    static boolean mergeSimilarFacts(StoreData d) {
        if (d == null) return false;
        boolean changed = false;
        for (int i = 0; i < d.facts.size(); i++) {
            for (int j = i + 1; j < d.facts.size(); ) {
                Fact a = d.facts.get(i), b = d.facts.get(j);
                if (safeToMerge(a.text, b.text)) {
                    double score = similarity(a.text, b.text);
                    if (score >= DEDUP_THRESHOLD) {
                        String beforeA = a.text, beforeB = b.text;
                        String merged = mergeText(beforeA, beforeB);
                        a.text = merged;
                        a.importance = Math.max(a.importance, b.importance);
                        if ("其他".equals(a.kind) && !"其他".equals(b.kind)) a.kind = b.kind;
                        a.createdAt = earlier(a.createdAt, b.createdAt);
                        a.updatedAt = Math.max(a.updatedAt, b.updatedAt);
                        a.lastUsedAt = Math.max(a.lastUsedAt, b.lastUsedAt);
                        d.facts.remove(j);
                        log(d, "合并", merged, "两条旧记忆相似（" + pct(score) + "）：\""
                                + limit(beforeA, 32) + "\" 与 \"" + limit(beforeB, 32) + "\" 已合并");
                        changed = true;
                        continue;
                    }
                }
                j++;
            }
        }
        if (changed) d.sinceCompile = Math.min(d.sinceCompile, d.facts.size());
        return changed;
    }

    private static String foldIntoSummary(String oldSummary, String folded) {
        String old = oldSummary == null ? "" : oldSummary.trim();
        folded = folded == null ? "" : folded.trim();
        if (folded.isEmpty()) return limit(old, MAX_SUMMARY_CHARS);
        if (old.isEmpty()) return limit(folded, MAX_SUMMARY_CHARS);
        if (old.length() + 1 + folded.length() <= MAX_SUMMARY_CHARS) return old + " " + folded;
        int keep = MAX_SUMMARY_CHARS - folded.length() - 1;
        if (keep <= 0) return limit(folded, MAX_SUMMARY_CHARS);
        String tail = old.substring(old.length() - keep).trim();
        return limit(tail + " " + folded, MAX_SUMMARY_CHARS);
    }

    /**
     * Folds low-value facts that have not been injected or updated for a long time into the
     * rolling summary. Core facts (importance 2) are never folded automatically.
     */
    static boolean foldStaleFacts(StoreData d, long now) {
        if (d == null) return false;
        List<Fact> candidates = new ArrayList<>();
        for (Fact f : d.facts) {
            if (f.importance >= 2) continue;
            long last = lastActive(f);
            long days = f.importance == 0 ? STALE_GENERAL_DAYS : STALE_IMPORTANT_DAYS;
            if (last > 0 && now - last >= days * DAY_MS) candidates.add(f);
        }
        if (candidates.isEmpty()) return false;
        Collections.sort(candidates, new Comparator<Fact>() {
            @Override public int compare(Fact a, Fact b) {
                int c = Long.compare(lastActive(a), lastActive(b));
                if (c != 0) return c;
                return Integer.compare(a.importance, b.importance);
            }
        });
        List<Fact> folded = new ArrayList<>();
        StringBuilder notes = new StringBuilder();
        for (Fact f : candidates) {
            if (folded.size() >= MAX_FOLD_PER_RUN) break;
            String piece = limit(f.text, 28);
            if (notes.length() > 0 && notes.length() + 1 + piece.length() > MAX_FOLDED_CHARS - 3) break;
            if (notes.length() > 0) notes.append("；");
            notes.append(piece);
            folded.add(f);
        }
        if (folded.isEmpty()) return false;
        d.summary = foldIntoSummary(d.summary, "旧事：" + notes);
        for (Fact f : folded) {
            long days = Math.max(1, (now - lastActive(f)) / DAY_MS);
            String level = f.importance == 0 ? "一般" : "重要";
            for (int i = d.facts.size() - 1; i >= 0; i--) {
                if (d.facts.get(i).id.equals(f.id)) {
                    d.facts.remove(i);
                    break;
                }
            }
            log(d, "折叠", f.text, level + "事实已 " + days + " 天未使用/更新，已折叠进摘要");
        }
        d.sinceCompile = Math.min(d.sinceCompile, d.facts.size());
        return true;
    }

    /** Runs local maintenance: approximate merge first, then stale-fact folding. */
    static synchronized boolean maintain(Context c) {
        StoreData d = load(c);
        long now = System.currentTimeMillis();
        boolean merged = mergeSimilarFacts(d);
        boolean folded = foldStaleFacts(d, now);
        if (merged || folded) save(c, d);
        return merged || folded;
    }

    static final class BuiltContext {
        String text = "";
        List<String> usedIds = new ArrayList<>();
    }

    static BuiltContext buildContextTracked(List<Fact> facts, String summary, String profile, int maxChars) {
        BuiltContext result = new BuiltContext();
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
                        int before = out.length();
                        appendLimited(out, line, maxChars);
                        if (out.length() > before) result.usedIds.add(f.id);
                        break;
                    }
                    out.append(line);
                    result.usedIds.add(f.id);
                }
            }
        }
        result.text = out.toString().trim();
        return result;
    }

    static String buildContext(List<Fact> facts, String summary, String profile, int maxChars) {
        return buildContextTracked(facts, summary, profile, maxChars).text;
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

    static synchronized String context(Context c) {
        maintain(c);
        StoreData d = load(c);
        BuiltContext built = buildContextTracked(d.facts, d.summary, d.profile, 1600);
        if (!built.usedIds.isEmpty()) {
            long now = System.currentTimeMillis();
            Set<String> used = new HashSet<>(built.usedIds);
            boolean changed = false;
            for (Fact f : d.facts) {
                if (used.contains(f.id) && now - f.lastUsedAt > 60_000L) {
                    f.lastUsedAt = now;
                    changed = true;
                }
            }
            if (changed) save(c, d);
        }
        return built.text;
    }
}
