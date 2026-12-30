package app.essebot;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.FutureTask;

/** No resident process. Android owns the periodic network job and deferred local notices. */
public final class Pulse extends JobService {
    static final int FETCH = 7300, TEST = 7301, MORNING = 7302;
    static final long HALF_HOUR = 30L * 60 * 1000;
    static final String CHANNEL = "briefs";
    private final Map<Integer,FutureTask<Integer>> running = new HashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("delivery", MODE_PRIVATE);
    }

    static boolean muted(Context c) {
        return LocalDate.now().toString().equals(prefs(c).getString("mute", ""));
    }

    static boolean quiet(ZonedDateTime now) {
        return now.getHour() >= 22 || now.getHour() < 8;
    }

    static boolean permitted(Context c) {
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager m = c.getSystemService(NotificationManager.class);
        NotificationChannel ch = m.getNotificationChannel(CHANNEL);
        return m.areNotificationsEnabled() && (ch == null || ch.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    static int rate(Context c) { return prefs(c).getInt("rate", 0); }

    public static String status(Context c) {
        int n = rate(c);
        if (n == 0) return "自动提醒已关闭";
        if (c.getSystemService(JobScheduler.class).getPendingJob(FETCH) == null) return "计划中断，请重新设置频率";
        String hint = muted(c) ? " · 今天静音" : !permitted(c) ? " · 通知未开" : "";
        return "每天检查 " + n + " 次" + hint;
    }

    private static JobInfo.Builder job(Context c, int id) {
        return new JobInfo.Builder(id, new ComponentName(c, Pulse.class)).setPersisted(true);
    }

    private static boolean enqueue(Context c, JobInfo.Builder b) {
        try {
            return c.getSystemService(JobScheduler.class).schedule(b.build()) == JobScheduler.RESULT_SUCCESS;
        } catch (RuntimeException unavailable) { return false; }
    }

    static boolean configure(Context c, int n) {
        if (n < 0 || n > 3) return false;
        if (n == 0) {
            JobScheduler scheduler = c.getSystemService(JobScheduler.class);
            scheduler.cancel(FETCH);
            scheduler.cancel(MORNING);
            prefs(c).edit().remove("pending").remove("mute").remove("since").putInt("rate", 0).apply();
            return true;
        }
        if (!enqueue(c, job(c, FETCH).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true).setPeriodic(Duration.ofDays(1).toMillis() / n))) return false;
        prefs(c).edit().putInt("rate", n).putLong("since", System.currentTimeMillis()).apply();
        return true;
    }

    static boolean test(Context c) {
        if (!enqueue(c, job(c, TEST).setMinimumLatency(HALF_HOUR))) return false;
        prefs(c).edit().putLong("due", System.currentTimeMillis() + HALF_HOUR).apply();
        return true;
    }

    static void cancelTest(Context c) {
        c.getSystemService(JobScheduler.class).cancel(TEST);
        prefs(c).edit().remove("due").apply();
    }

    static void toggleMute(Context c) {
        if (muted(c)) {
            prefs(c).edit().remove("mute").apply();
        } else {
            prefs(c).edit().putString("mute", LocalDate.now().toString()).remove("pending").apply();
            c.getSystemService(JobScheduler.class).cancel(MORNING);
            cancelTest(c);
        }
    }

    private boolean post(boolean test, int count, String digest) {
        try {
            if (!permitted(this)) return false;
            NotificationManager m = getSystemService(NotificationManager.class);
            m.createNotificationChannel(new NotificationChannel(CHANNEL, "简报提醒", NotificationManager.IMPORTANCE_DEFAULT));
            Intent open = new Intent(this, Main.class).putExtra("open", "brief")
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent tap = PendingIntent.getActivity(this, FETCH, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            boolean hasDigest = digest != null && !digest.isEmpty();
            String plain = test ? "后台测试完成，点此打开简报。"
                    : hasDigest ? digest : "新增 " + count + " 条内容，点此查看简报。";
            String summary = hasDigest && plain.length() > 120 ? plain.substring(0, 120) + "…" : plain;
            String big = hasDigest ? plain + "\n\n共 " + count + " 条新内容，点此查看简报。" : plain;
            Notification note = new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.notice).setContentIntent(tap).setAutoCancel(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setContentTitle(test ? "提醒测试" : hasDigest ? "今日简报已整理好" : "关注有更新")
                    .setContentText(summary)
                    .setStyle(new Notification.BigTextStyle().bigText(big))
                    .build();
            m.notify(test ? TEST : FETCH, note);
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }

    private void deliver(String digest) {
        SharedPreferences p = prefs(this);
        int pending = p.getInt("pending", 0);
        if (pending <= 0 || rate(this) == 0 || muted(this)) return;
        ZonedDateTime now = ZonedDateTime.now();
        String day = now.toLocalDate().toString();
        int sent = day.equals(p.getString("day", "")) ? p.getInt("sent", 0) : 0;
        if (quiet(now) || sent >= rate(this)) {
            LocalDate next = now.getHour() < 8 && sent < rate(this) ? now.toLocalDate() : now.toLocalDate().plusDays(1);
            long delay = Duration.between(now, next.atTime(8, 0).atZone(now.getZone())).toMillis();
            boolean ok = enqueue(this, job(this, MORNING).setMinimumLatency(Math.max(1000L, delay)));
            p.edit().putString("result", ok ? "新内容留到早上再提醒" : "延后提醒失败，请在简报中补看").apply();
            return;
        }
        boolean ok = post(false, pending, digest);
        SharedPreferences.Editor e = p.edit().remove("pending");
        if (ok) e.putString("day", day).putInt("sent", sent + 1).putLong("posted", System.currentTimeMillis());
        e.putString("result", ok ? "已提交通知 · " + pending + " 条" : "未能发出通知，请在简报中补看").apply();
    }

    @Override public boolean onStartJob(JobParameters params) {
        int id = params.getJobId();
        SharedPreferences p = prefs(this);
        if (id == TEST) {
            if (p.getLong("due", 0) == 0) return false;
            String result = muted(this) || quiet(ZonedDateTime.now()) ? "静音时段，测试已跳过"
                    : post(true, 0, "") ? "已向系统提交测试通知" : "发送失败，请检查通知设置";
            p.edit().remove("due").putLong("tested", System.currentTimeMillis()).putString("testResult", result).apply();
            return false;
        }
        if (id == MORNING) {
            Digest.Note note = Digest.latest(this);
            deliver(note == null ? "" : note.text);
            return false;
        }
        if (id != FETCH || rate(this) == 0) return false;
        final long started = System.currentTimeMillis();
        FutureTask<Integer> task = new FutureTask<Integer>(() -> {
            int count = Feeds.refresh(getApplicationContext());
            if (count > 0 && !muted(getApplicationContext()) && Digest.auto(getApplicationContext())
                    && Digest.available(getApplicationContext())) {
                try { Digest.generate(getApplicationContext(), Feeds.items(getApplicationContext())); }
                catch (Exception ignored) { }
            }
            return count;
        }) {
            @Override protected void done() {
                main.post(() -> {
                    if (isCancelled() || !running.remove(id, this)) return;
                    if (rate(Pulse.this) != 0) {
                        long at = System.currentTimeMillis();
                        try {
                            int count = get();
                            if (count < 0) throw new IllegalStateException();
                            boolean silent = muted(Pulse.this);
                            p.edit().putLong("success", at)
                                    .putInt("pending", silent ? 0 : p.getInt("pending", 0) + count)
                                    .putString("result", count == 0 ? "暂无新增" : "新增 " + count + " 条" + (silent ? " · 已静音" : ""))
                                    .apply();
                            String digest = "";
                            if (count > 0) {
                                Digest.Note note = Digest.latest(Pulse.this);
                                if (note != null && note.at >= started) digest = note.text;
                            }
                            deliver(digest);
                        } catch (Exception e) {
                            p.edit().putLong("failure", at).putString("result", "检查失败，请确认网络和关注来源").apply();
                        }
                    }
                    jobFinished(params, false);
                });
            }
        };
        running.put(id, task);
        new Thread(task, "brief-check").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        FutureTask<Integer> task = running.remove(params.getJobId());
        if (task != null) {
            task.cancel(true);
            prefs(this).edit().putLong("failure", System.currentTimeMillis()).putString("result", "系统中断了上次检查").apply();
        }
        return false;
    }
}
