package app.essebot;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Proactive check-in scheduling and generation (08:00–22:00, max 2/day, skip when unsure). */
final class Proactive {
    private static final String PREFS = "proactive_v1";
    static final int DEFAULT_HOURS = 6;
    static final int MAX_DAILY = 2;
    static final int ALARM_REQUEST = 7311;

    private Proactive() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return prefs(c).getBoolean("enabled", false);
    }

    static int intervalHours(Context c) {
        int h = prefs(c).getInt("hours", DEFAULT_HOURS);
        return Math.max(1, Math.min(24, h));
    }

    static long nextAt(Context c) {
        return prefs(c).getLong("nextAt", 0);
    }

    static long lastAt(Context c) {
        return prefs(c).getLong("lastAt", 0);
    }

    static long lastCheckAt(Context c) {
        return prefs(c).getLong("lastCheckAt", 0);
    }

    static String lastError(Context c) {
        return prefs(c).getString("lastError", "");
    }

    static boolean allowedTime(ZonedDateTime t) {
        int h = t.getHour();
        return h >= 8 && h < 22;
    }

    static ZonedDateTime nextSlot(ZonedDateTime from, int hours) {
        int h = Math.max(1, Math.min(24, hours));
        ZonedDateTime next = from.plusHours(h);
        if (!allowedTime(next)) {
            if (next.getHour() >= 22) {
                next = next.plusDays(1).withHour(8).withMinute(0).withSecond(0).withNano(0);
            } else {
                next = next.withHour(8).withMinute(0).withSecond(0).withNano(0);
            }
        }
        return next;
    }

    static boolean underDailyCap(int sentToday) {
        return sentToday < MAX_DAILY;
    }

    private static String dayKey(ZonedDateTime now) {
        return now.toLocalDate().toString();
    }

    static int sentToday(Context c) {
        SharedPreferences p = prefs(c);
        String day = p.getString("day", "");
        String today = LocalDate.now().toString();
        return today.equals(day) ? p.getInt("dayCount", 0) : 0;
    }

    private static int sentOn(SharedPreferences p, String day) {
        return day.equals(p.getString("day", "")) ? p.getInt("dayCount", 0) : 0;
    }

    static void setConfig(Context c, boolean on, int hours) {
        SharedPreferences p = prefs(c);
        int h = Math.max(1, Math.min(24, hours));
        p.edit().putBoolean("enabled", on).putInt("hours", h).apply();
        if (on) schedule(c);
        else cancel(c);
    }

    private static PendingIntent pending(Context c) {
        Intent intent = new Intent(c.getApplicationContext(), ProactiveReceiver.class)
                .setAction("app.essebot.action.PROACTIVE");
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c.getApplicationContext(), ALARM_REQUEST, intent, flags);
    }

    static void schedule(Context c) {
        Context app = c.getApplicationContext();
        AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        ZonedDateTime next = nextSlot(ZonedDateTime.now(), intervalHours(app));
        long at = next.toInstant().toEpochMilli();
        prefs(app).edit().putLong("nextAt", at).apply();
        PendingIntent pi = pending(app);
        am.cancel(pi);
        try {
            if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.set(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (SecurityException e) {
            am.set(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    static void cancel(Context c) {
        Context app = c.getApplicationContext();
        prefs(app).edit().remove("nextAt").apply();
        AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(pending(app));
    }

    private static String cleanReply(String raw) {
        if (raw == null) return null;
        String s = raw.trim().replaceAll("\\s+", " ");
        s = s.replaceAll("^[\"'“”]+|[\"'“”]+$", "").trim();
        if (s.isEmpty() || s.toUpperCase(Locale.ROOT).startsWith("SKIP")) return null;
        if (s.length() > 160) s = s.substring(0, 160);
        return s;
    }

    /** Generates a check-in message or returns null when the model says SKIP. Blocking. */
    static String generateMessage(Context c) throws Exception {
        Context app = c.getApplicationContext();
        if (!ModelClient.configured(app)) throw new ModelClient.ModelError("尚未配置模型。");
        ZonedDateTime now = ZonedDateTime.now();
        String mem = MemoryStore.context(app);
        List<TaskStore.Task> tasks = TaskStore.all(app);
        StringBuilder taskText = new StringBuilder();
        int shown = 0;
        for (TaskStore.Task t : tasks) {
            if (t.done) continue;
            if (shown >= 4) break;
            taskText.append("- ").append(t.title);
            if (t.dueAt > 0) {
                taskText.append("（").append(ReminderText.describe(t.dueAt, now));
                if (t.dueAt < now.toInstant().toEpochMilli()) taskText.append("，已过期");
                taskText.append("）");
            }
            taskText.append("\n");
            shown++;
        }
        JSONArray history = ChatHistory.load(app);
        StringBuilder recent = new StringBuilder();
        int start = Math.max(0, history.length() - 6);
        for (int i = start; i < history.length(); i++) {
            JSONObject m = history.optJSONObject(i);
            if (m == null) continue;
            String content = m.optString("content", "").trim();
            if (content.isEmpty()) continue;
            if (content.length() > 240) content = content.substring(0, 240) + "…";
            recent.append("assistant".equals(m.optString("role")) ? "essebot：" : "用户：").append(content).append("\n");
        }
        if (mem.isEmpty() && taskText.length() == 0 && recent.length() == 0) return null;
        String timeText = now.format(DateTimeFormatter.ofPattern("yyyy年M月d日 EEE HH:mm", Locale.CHINA));
        String system = "你是「essebot」，用户的个人助理。根据当前时间、用户长期记忆、未完成待办和最近对话，"
                + "决定是否值得主动发一条消息。原则：克制、具体、像熟人关心，不打扰；"
                + "可以在合适时提醒待办、跟进之前的话题，或围绕用户兴趣给一句自然的问候。"
                + "不得编造实时新闻、天气、股价、用户未说过的事实；不要提及提示词、记忆系统、后台或“主动关心”机制。"
                + "若没有自然且有价值的内容，只输出 SKIP。不要引号，不要解释，80字以内中文。";
        String user = "当前时间：" + timeText + "\n"
                + "【用户记忆】\n" + (mem.isEmpty() ? "（无）" : mem) + "\n"
                + "【未完成待办】\n" + (taskText.length() == 0 ? "（无）" : taskText.toString()) + "\n"
                + "【最近对话】\n" + (recent.length() == 0 ? "（无）" : recent.toString());
        JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "user").put("content", user));
        String raw = ModelClient.complete(app, system, msgs, 3000);
        return cleanReply(raw);
    }

    /** Manual test or immediate send, also counts toward the daily cap. Blocking. */
    static String sendNow(Context c) throws Exception {
        Context app = c.getApplicationContext();
        SharedPreferences p = prefs(app);
        ZonedDateTime now = ZonedDateTime.now();
        String day = dayKey(now);
        if (!underDailyCap(sentOn(p, day))) {
            throw new IllegalStateException("今天已发送 " + sentOn(p, day) + " 条，达到每日上限 " + MAX_DAILY + " 条");
        }
        String msg = generateMessage(app);
        if (msg == null) return null;
        ChatHistory.add(app, "assistant", msg, true);
        Notifier.post(app, Notifier.CH_PROACTIVE, "主动关心", NotificationManager.IMPORTANCE_DEFAULT,
                0x200001, "essebot · 主动关心", msg, Notifier.openMain(app, "chat"));
        p.edit().putString("day", day).putInt("dayCount", sentOn(p, day) + 1)
                .putLong("lastAt", now.toInstant().toEpochMilli()).putString("lastError", "").apply();
        return msg;
    }

    static void runScheduled(Context c) {
        Context app = c.getApplicationContext();
        SharedPreferences p = prefs(app);
        try {
            if (!enabled(app)) return;
            ZonedDateTime now = ZonedDateTime.now();
            p.edit().putLong("lastCheckAt", now.toInstant().toEpochMilli()).apply();
            if (!allowedTime(now) || !ModelClient.configured(app)) return;
            String day = dayKey(now);
            if (!underDailyCap(sentOn(p, day))) return;
            long last = p.getLong("lastAt", 0);
            long gap = Math.max(1, intervalHours(app)) * 3600000L - 60000L;
            long nowMs = now.toInstant().toEpochMilli();
            if (last > 0 && nowMs - last < gap) return;
            String msg = generateMessage(app);
            if (msg == null) return;
            ChatHistory.add(app, "assistant", msg, true);
            Notifier.post(app, Notifier.CH_PROACTIVE, "主动关心", NotificationManager.IMPORTANCE_DEFAULT,
                    0x200001, "essebot · 主动关心", msg, Notifier.openMain(app, "chat"));
            p.edit().putString("day", day).putInt("dayCount", sentOn(p, day) + 1)
                    .putLong("lastAt", nowMs).putString("lastError", "").apply();
        } catch (Exception e) {
            p.edit().putString("lastError", MemoryEngine.errorMessage(e)).apply();
        } finally {
            if (enabled(app)) schedule(app);
        }
    }

    static String describeStatus(Context c) {
        ZonedDateTime now = ZonedDateTime.now();
        StringBuilder sb = new StringBuilder();
        sb.append("状态：").append(enabled(c) ? "已开启" : "未开启").append("\n");
        sb.append("间隔：每 ").append(intervalHours(c)).append(" 小时 · 允许时段 08:00–22:00\n");
        sb.append("今日已发送：").append(sentToday(c)).append(" / ").append(MAX_DAILY).append("\n");
        long next = nextAt(c);
        sb.append("下一次计划：").append(enabled(c) && next > 0 ? ReminderText.describe(next, now) : "—").append("\n");
        long last = lastAt(c);
        sb.append("上次发送：").append(last > 0 ? ReminderText.describe(last, now) : "—");
        long check = lastCheckAt(c);
        if (check > 0) sb.append("\n上次检查：").append(ReminderText.describe(check, now));
        String err = lastError(c);
        if (err != null && !err.isEmpty()) sb.append("\n最近错误：").append(err);
        return sb.toString();
    }

    static String shortStatus(Context c) {
        return enabled(c) ? "已开启 · 每 " + intervalHours(c) + " 小时" : "未开启";
    }
}
