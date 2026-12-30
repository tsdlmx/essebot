package app.essebot;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.time.ZonedDateTime;

/** Fires a scheduled task reminder. */
public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Context app = context.getApplicationContext();
        String id = intent == null ? "" : intent.getStringExtra("id");
        if (id == null || id.isEmpty()) return;
        TaskStore.Fired fired = TaskStore.fire(app, id);
        if (fired == null) return;
        String text = "时间到了 · " + ReminderText.describe(fired.dueAt, ZonedDateTime.now());
        if (!ReminderText.NONE.equals(fired.repeat)) {
            text += " · " + ReminderText.repeatLabel(fired.repeat);
        }
        int nid = 0x100000 + (id.hashCode() & 0x0fffff);
        boolean posted = Notifier.post(app, Notifier.CH_REMINDERS, "任务提醒", NotificationManager.IMPORTANCE_HIGH,
                nid, "提醒 · " + fired.title, text, Notifier.openMain(app, "tasks"));
        if (!posted) {
            // Notification permission may have been revoked after scheduling; nothing else to do.
        }
    }
}
