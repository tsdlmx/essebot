package app.essebot;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.concurrent.atomic.AtomicBoolean;

/** Settings and explanation for occasional proactive check-ins. */
final class ProactiveView {
    private final Main a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean sending = new AtomicBoolean(false);

    ProactiveView(Main a) {
        this.a = a;
    }

    void show() {
        render();
    }

    private void render() {
        a.page("主动关心", "PROACTIVE");
        a.text("essebot会偶尔主动发来一句关心、提醒或对之前话题的跟进。它只在合适的时候出现，没有值得说的就保持安静。").setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        a.put(bar(), 4);

        if (!ModelClient.configured(a)) {
            LinearLayout warn = new LinearLayout(a);
            warn.setOrientation(LinearLayout.VERTICAL);
            warn.setBackground(a.bg(a.SUN, Main.INK, 1, 10));
            int wp = a.dp(12);
            warn.setPadding(wp, wp, wp, wp);
            TextView wt = a.type("还没有连接模型，主动关心暂时无法生成内容。", 13, true);
            wt.setTextColor(Main.INK);
            warn.addView(wt);
            TextView wa = a.type("去设置模型 →", 13, true);
            wa.setTextColor(Main.BLUE);
            wa.setMinHeight(a.dp(40));
            wa.setGravity(android.view.Gravity.CENTER_VERTICAL);
            wa.setOnClickListener(v -> a.talk.model(() -> {
                a.tab = 3;
                show();
            }));
            warn.addView(wa);
            a.put(warn, 10);
        }

        if (!Notifier.canNotify(a)) {
            LinearLayout warn = new LinearLayout(a);
            warn.setOrientation(LinearLayout.VERTICAL);
            warn.setBackground(a.bg(a.SUN, Main.INK, 1, 10));
            int wp = a.dp(12);
            warn.setPadding(wp, wp, wp, wp);
            TextView wt = a.type("系统通知未开启：主动关心的消息会出现在对话里，但不会弹出通知。", 13, true);
            wt.setTextColor(Main.INK);
            warn.addView(wt);
            TextView wa = a.type("开启系统通知 →", 13, true);
            wa.setTextColor(Main.BLUE);
            wa.setMinHeight(a.dp(40));
            wa.setGravity(android.view.Gravity.CENTER_VERTICAL);
            wa.setOnClickListener(v -> a.askNotification(this::show));
            warn.addView(wa);
            a.put(warn, 10);
        }

        LinearLayout status = new LinearLayout(a);
        status.setOrientation(LinearLayout.VERTICAL);
        status.setBackground(a.bg(Main.SUN, Main.INK, 1, 12));
        int p = a.dp(14);
        status.setPadding(p, p, p, p);
        TextView st = a.type(Proactive.enabled(a) ? "主动关心 · 已开启" : "主动关心 · 未开启", 16, true);
        st.setTextColor(Main.INK);
        status.addView(st);
        TextView detail = a.type(Proactive.describeStatus(a), 13, false);
        detail.setTextColor(Main.INK);
        detail.setLineSpacing(a.dp(3), 1f);
        detail.setPadding(0, a.dp(6), 0, 0);
        detail.setTextIsSelectable(true);
        status.addView(detail);
        a.put(status, 12);

        final boolean on = Proactive.enabled(a);
        a.button(on ? "关闭主动关心" : "开启主动关心", () -> {
            if (!on && !ModelClient.configured(a)) {
                a.toast("请先连接模型");
                a.talk.model(() -> {
                    a.tab = 3;
                    show();
                });
                return;
            }
            int h = Proactive.intervalHours(a);
            Proactive.setConfig(a, !on, h);
            a.toast(on ? "已关闭主动关心" : "已开启主动关心");
            render();
        });

        a.heading("发送间隔");
        final TextView hoursLabel = a.type(intervalText(Proactive.intervalHours(a)), 16, true);
        hoursLabel.setTextColor(Main.INK);
        a.put(hoursLabel, 4);
        SeekBar sb = new SeekBar(a);
        sb.setMax(23);
        sb.setProgress(Proactive.intervalHours(a) - 1);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                hoursLabel.setText(intervalText(progress + 1));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                int h = seekBar.getProgress() + 1;
                Proactive.setConfig(a, Proactive.enabled(a), h);
                a.toast("间隔已设为每 " + h + " 小时");
                render();
            }
        });
        a.put(sb, 4);
        a.muted("间隔只是检查节奏，不是每次都发；实际还会受每日上限和安静判断限制。");

        a.line();
        a.heading("规则");
        bullet("只在 08:00–22:00 之间打扰，其余时间保持安静。");
        bullet("每天最多 " + Proactive.MAX_DAILY + " 条，即使检查通过也不会超出。");
        bullet("模型认为没有自然、有价值的内容时会输出 SKIP，这时不发送。");
        bullet("参考你的长期记忆、未完成待办和最近 6 条对话；不会编造实时新闻或天气。");
        bullet("开启时使用系统定时机制，重启手机或省电模式下时间可能略有延迟，但会在允许时段内补上。");
        bullet("这里的手动发送同样会消耗当天 2 条额度。");

        a.line();
        a.heading("试一试");
        a.button(sending.get() ? "正在生成..." : "现在发一条（模型可能选择不发）", () -> {
            if (!ModelClient.configured(a)) {
                a.toast("请先连接模型");
                a.talk.model(() -> {
                    a.tab = 3;
                    show();
                });
                return;
            }
            if (!sending.compareAndSet(false, true)) {
                a.toast("正在生成，请稍候");
                return;
            }
            final android.content.Context app = a.getApplicationContext();
            a.toast("正在判断要不要开口…");
            render();
            new Thread(() -> {
                String msg;
                String err;
                try {
                    msg = Proactive.sendNow(app);
                    err = "";
                } catch (Throwable e) {
                    msg = null;
                    err = MemoryEngine.errorMessage(e);
                }
                final String result = msg;
                final String error = err;
                sending.set(false);
                ui.post(() -> {
                    if (a.isDestroyed()) return;
                    if (!error.isEmpty()) a.toast("发送失败：" + error);
                    else if (result == null) a.toast("这次没有开口（模型选择 SKIP）");
                    else a.toast("已发出一条主动关心，去对话里看看");
                    if (a.tab == 3 && "PROACTIVE".equals(a.viewTag)) render();
                });
            }, "proactive-now").start();
        });
        a.muted("今日已发送 " + Proactive.sentToday(a) + " / " + Proactive.MAX_DAILY + "。");
    }

    private String intervalText(int h) {
        return "每 " + h + " 小时检查一次";
    }

    private void bullet(String s) {
        TextView t = a.type("· " + s, 14, false);
        t.setTextColor(Main.INK);
        t.setLineSpacing(a.dp(3), 1f);
        t.setPadding(0, a.dp(4), 0, 0);
        a.put(t, 4);
    }

    private View bar() {
        View v = new View(a);
        v.setBackgroundColor(Main.INK);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, a.dp(1)));
        return v;
    }
}
