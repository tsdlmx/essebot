package app.essebot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Runs a proactive check without blocking the broadcast main thread. */
public class ProactiveReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        final Context app = context.getApplicationContext();
        final PendingResult pending = goAsync();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Proactive.runScheduled(app);
                } catch (RuntimeException ignored) {
                } finally {
                    pending.finish();
                }
            }
        }, "essebot-proactive").start();
    }
}
