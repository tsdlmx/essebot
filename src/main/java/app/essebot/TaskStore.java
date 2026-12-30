package app.essebot;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Local task list plus exact/inexact AlarmManager scheduling. */
final class TaskStore {
    private static final String PREFS = "tasks_v1";
    private static final String KEY = "tasks";

    private TaskStore() {}

    static final class Task {
        String id = "";
        String title = "";
        long dueAt = 0;
        String repeat = ReminderText.NONE;
        boolean done = false;
        long createdAt = 0;

        JSONObject json() throws Exception {
            return new JSONObject().put("id", id).put("title", title).put("dueAt", dueAt)
                    .put("repeat", repeat).put("done", done).put("createdAt", createdAt);
        }

        static Task from(JSONObject o) {
            Task t = new Task();
            t.id = o.optString("id", "");
            t.title = o.optString("title", "");
            t.dueAt = o.optLong("dueAt", 0);
            t.repeat = ReminderText.normalizeRepeat(o.optString("repeat", ReminderText.NONE));
            t.done = o.optBoolean("done", false);
            t.createdAt = o.optLong("createdAt", 0);
            return t;
        }
    }

    static final class Fired {
        String id;
        String title;
        String repeat;
        long firedAt;
        long dueAt;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static synchronized List<Task> all(Context c) {
        List<Task> out = new ArrayList<>();
        String raw = prefs(c).getString(KEY, "[]");
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) {
                    Task t = Task.from(o);
                    if (!t.id.isEmpty() && !t.title.isEmpty()) out.add(t);
                }
            }
        } catch (Exception ignored) {}
        sort(out);
        return out;
    }

    static void sort(List<Task> list) {
        Collections.sort(list, new Comparator<Task>() {
            @Override public int compare(Task a, Task b) {
                if (a.done != b.done) return a.done ? 1 : -1;
                boolean ad = a.dueAt > 0, bd = b.dueAt > 0;
                if (ad != bd) return ad ? -1 : 1;
                if (ad && a.dueAt != b.dueAt) return Long.compare(a.dueAt, b.dueAt);
                return Long.compare(b.createdAt, a.createdAt);
            }
        });
    }

    private static void save(Context c, List<Task> list) {
        JSONArray a = new JSONArray();
        try {
            for (Task t : list) a.put(t.json());
        } catch (Exception ignored) {}
        prefs(c).edit().putString(KEY, a.toString()).apply();
    }

    private static Task find(List<Task> list, String id) {
        for (Task t : list) if (t.id.equals(id)) return t;
        return null;
    }

    static synchronized Task add(Context c, String title, long dueAt, String repeat) {
        List<Task> list = all(c);
        Task t = new Task();
        t.id = "t_" + UUID.randomUUID().toString().replace("-", "");
        title = title == null ? "" : title.trim();
        if (title.isEmpty()) title = "提醒";
        if (title.length() > 120) title = title.substring(0, 120);
        t.title = title;
        t.repeat = ReminderText.normalizeRepeat(repeat);
        long now = System.currentTimeMillis();
        if (dueAt <= 0 && !ReminderText.NONE.equals(t.repeat)) dueAt = now + 3600000L;
        t.dueAt = Math.max(0, dueAt);
        t.createdAt = now;
        list.add(t);
        save(c, list);
        schedule(c, t);
        return t;
    }

    static synchronized boolean update(Context c, Task t) {
        if (t == null || t.id.isEmpty()) return false;
        List<Task> list = all(c);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(t.id)) {
                Task old = list.get(i);
                t.createdAt = old.createdAt;
                t.done = old.done;
                t.title = t.title == null ? "" : t.title.trim();
                if (t.title.isEmpty()) t.title = "提醒";
                if (t.title.length() > 120) t.title = t.title.substring(0, 120);
                t.repeat = ReminderText.normalizeRepeat(t.repeat);
                if (t.dueAt < 0) t.dueAt = 0;
                list.set(i, t);
                save(c, list);
                schedule(c, t);
                return true;
            }
        }
        return false;
    }

    static synchronized boolean setDone(Context c, String id, boolean done) {
        List<Task> list = all(c);
        Task t = find(list, id);
        if (t == null) return false;
        t.done = done;
        long now = System.currentTimeMillis();
        if (!ReminderText.NONE.equals(t.repeat)) {
            if (done) {
                // Completing a repeating task finishes this occurrence and moves
                // the same task to its next occurrence instead of retiring it.
                long next = ReminderText.nextOccurrence(t.dueAt, t.repeat, now);
                if (next > 0) {
                    t.dueAt = next;
                    t.done = false;
                }
            } else if (t.dueAt <= 0 || t.dueAt <= now) {
                long next = ReminderText.nextOccurrence(t.dueAt, t.repeat, now);
                if (next > 0) t.dueAt = next;
            }
        } else if (!done && t.dueAt > 0 && t.dueAt <= now) {
            t.dueAt = now + 3600000L;
        }
        save(c, list);
        schedule(c, t);
        return true;
    }

    static synchronized boolean delete(Context c, String id) {
        List<Task> list = all(c);
        Task t = find(list, id);
        if (t == null) return false;
        list.remove(t);
        save(c, list);
        cancel(c, id);
        return true;
    }

    static int pendingCount(Context c) {
        int n = 0;
        for (Task t : all(c)) if (!t.done) n++;
        return n;
    }

    private static PendingIntent pending(Context c, String id) {
        Intent intent = new Intent(c.getApplicationContext(), ReminderReceiver.class)
                .setAction("app.essebot.action.REMINDER")
                .putExtra("id", id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c.getApplicationContext(), id.hashCode(), intent, flags);
    }

    static void cancel(Context c, String id) {
        AlarmManager am = (AlarmManager) c.getApplicationContext().getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(pending(c, id));
    }

    static void schedule(Context c, Task t) {
        if (t == null) return;
        AlarmManager am = (AlarmManager) c.getApplicationContext().getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = pending(c, t.id);
        am.cancel(pi);
        if (t.done || t.dueAt <= 0) return;
        long now = System.currentTimeMillis();
        long at = t.dueAt;
        if (at <= now) {
            if (ReminderText.NONE.equals(t.repeat)) {
                at = now + 1500;
            } else {
                at = ReminderText.nextOccurrence(t.dueAt, t.repeat, now);
                if (at <= 0) return;
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (SecurityException e) {
            am.set(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    /** Called by ReminderReceiver: advances repeating tasks and marks one-shot tasks done. */
    static synchronized Fired fire(Context c, String id) {
        List<Task> list = all(c);
        Task t = find(list, id);
        if (t == null || t.done) return null;
        long now = System.currentTimeMillis();
        if (t.dueAt > now + 5000) {
            schedule(c, t);
            return null;
        }
        Fired fired = new Fired();
        fired.id = t.id;
        fired.title = t.title;
        fired.repeat = t.repeat;
        fired.firedAt = now;
        fired.dueAt = t.dueAt;
        if (ReminderText.NONE.equals(t.repeat)) {
            t.done = true;
        } else {
            long next = ReminderText.nextOccurrence(t.dueAt, t.repeat, now);
            if (next <= 0) t.done = true;
            else t.dueAt = next;
        }
        save(c, list);
        if (!t.done) schedule(c, t);
        return fired;
    }

    static void rescheduleAll(Context c) {
        for (Task t : all(c)) {
            if (t.done || t.dueAt <= 0) continue;
            long now = System.currentTimeMillis();
            if (!ReminderText.NONE.equals(t.repeat) && t.dueAt <= now) {
                long next = ReminderText.nextOccurrence(t.dueAt, t.repeat, now);
                if (next > 0) {
                    t.dueAt = next;
                    synchronized (TaskStore.class) {
                        List<Task> list = all(c);
                        Task stored = find(list, t.id);
                        if (stored != null) {
                            stored.dueAt = next;
                            save(c, list);
                        }
                    }
                }
            }
            schedule(c, t);
        }
    }
}
