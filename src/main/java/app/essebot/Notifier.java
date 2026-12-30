package app.essebot;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;

/** Creates notification channels and posts reminders / proactive check-ins. */
final class Notifier {
    static final String CH_BRIEFS = "briefs";
    static final String CH_REMINDERS = "reminders";
    static final String CH_PROACTIVE = "proactive";

    private Notifier() {}

    static void ensureChannel(Context c, String id, String name, int importance) {
        NotificationManager nm = (NotificationManager) c.getApplicationContext().getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = nm.getNotificationChannel(id);
            if (ch == null) {
                ch = new NotificationChannel(id, name, importance);
                ch.enableLights(false);
                ch.enableVibration(importance >= NotificationManager.IMPORTANCE_HIGH);
                ch.setShowBadge(true);
                nm.createNotificationChannel(ch);
            }
        }
    }

    static void ensureChannels(Context c) {
        ensureChannel(c, CH_REMINDERS, "任务提醒", NotificationManager.IMPORTANCE_HIGH);
        ensureChannel(c, CH_PROACTIVE, "主动关心", NotificationManager.IMPORTANCE_DEFAULT);
    }

    static boolean canNotify(Context c) {
        NotificationManager nm = (NotificationManager) c.getApplicationContext().getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 33
                && c.getApplicationContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    static boolean post(Context c, String channel, String channelName, int importance, int id,
                        String title, String text, Intent open) {
        Context app = c.getApplicationContext();
        ensureChannel(app, channel, channelName, importance);
        if (!canNotify(app)) return false;
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return false;
        try {
            open = new Intent(open).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(app, id, open, flags);
            Notification.Builder b = new Notification.Builder(app, channel)
                    .setSmallIcon(R.drawable.notice)
                    .setColor(Color.BLACK)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE);
            nm.notify(id, b.build());
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static Intent openMain(Context c, String page) {
        return new Intent(c.getApplicationContext(), Main.class).putExtra("open", page);
    }
}
