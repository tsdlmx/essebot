package app.essebot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restores alarm schedules after reboot or app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Context app = context.getApplicationContext();
        String action = intent == null ? "" : intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "app.essebot.action.RESTORE".equals(action)) {
            try {
                TaskStore.rescheduleAll(app);
                if (Proactive.enabled(app)) Proactive.schedule(app);
                int rate = Pulse.rate(app);
                if (rate > 0) Pulse.configure(app, rate);
            } catch (RuntimeException ignored) {}
        }
    }
}
