package app.essebot;

import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/** Tasks tab: natural-language quick add, editable reminders, completion history. */
final class TaskView {
    private final Main a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String quickDraft = "";
    private String editDraft = "";
    private String editWhenDraft = "";
    private int returnScroll = -1;

    TaskView(Main a) {
        this.a = a;
    }

    void show() {
        if (exactAllowed()) TaskStore.rescheduleAll(a);
        render();
    }

    private boolean exactAllowed() {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = (AlarmManager) a.getSystemService(Context.ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }

    private void render() {
        int keep = returnScroll >= 0 ? returnScroll : ("TASKS".equals(a.viewTag) ? a.scrollY() : 0);
        returnScroll = -1;
        a.tabPage("任务", "TASKS");
        a.text("告诉我什么时候要做什么，我会在本机拆出时间和事项，到点用系统通知提醒你。").setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        a.muted("例如：明天下午3点 提醒我给妈妈打电话 · 30分钟后 提醒我喝水 · 每天晚上8点 吃药 · 每周一 9点 交周报");

        if (!Notifier.canNotify(a)) {
            LinearLayout warn = new LinearLayout(a);
            warn.setOrientation(LinearLayout.VERTICAL);
            warn.setBackground(a.bg(a.SUN, Main.INK, 1, 10));
            int wp = a.dp(12);
            warn.setPadding(wp, wp, wp, wp);
            TextView wt = a.type("系统通知还没有开启，到点不会弹出提醒。", 13, true);
            wt.setTextColor(Main.INK);
            warn.addView(wt);
            TextView wa = a.type("点这里开启通知 →", 13, true);
            wa.setTextColor(Main.BLUE);
            wa.setMinHeight(a.dp(40));
            wa.setGravity(android.view.Gravity.CENTER_VERTICAL);
            wa.setOnClickListener(v -> a.askNotification(this::show));
            warn.addView(wa);
            a.put(warn, 10);
        }
        if (!exactAllowed()) {
            LinearLayout warn = new LinearLayout(a);
            warn.setOrientation(LinearLayout.VERTICAL);
            warn.setBackground(a.bg(a.SUN, Main.INK, 1, 10));
            int wp = a.dp(12);
            warn.setPadding(wp, wp, wp, wp);
            TextView wt = a.type("精确闹钟尚未授权，提醒可能会延迟几分钟。", 13, true);
            wt.setTextColor(Main.INK);
            warn.addView(wt);
            TextView wa = a.type("允许准时提醒 →", 13, true);
            wa.setTextColor(Main.BLUE);
            wa.setMinHeight(a.dp(40));
            wa.setGravity(android.view.Gravity.CENTER_VERTICAL);
            wa.setOnClickListener(v -> {
                try {
                    a.startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + a.getPackageName())));
                } catch (RuntimeException unavailable) {
                    a.toast("请到系统设置中开启“闹钟和提醒”权限");
                }
            });
            warn.addView(wa);
            a.put(warn, 10);
        }

        LinearLayout composer = new LinearLayout(a);
        composer.setOrientation(LinearLayout.VERTICAL);
        composer.setBackground(a.bg(a.SUN, Main.INK, 1, 12));
        int cp = a.dp(12);
        composer.setPadding(cp, cp, cp, cp);
        EditText input = a.rawField("例如：明天下午3点 提醒我给妈妈打电话", quickDraft, false);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
        composer.addView(input, new LinearLayout.LayoutParams(-1, -2));

        TextView preview = a.type("", 12, true);
        preview.setTextColor(Main.INK);
        preview.setPadding(a.dp(2), a.dp(8), a.dp(2), a.dp(4));
        preview.setLineSpacing(a.dp(2), 1f);
        composer.addView(preview, new LinearLayout.LayoutParams(-1, -2));
        updatePreview(preview, quickDraft);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                quickDraft = s.toString();
                updatePreview(preview, quickDraft);
            }
        });
        TextView add = a.type("解析并添加", 14, true);
        add.setMinHeight(a.dp(48));
        add.setGravity(android.view.Gravity.CENTER);
        add.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        add.setBackground(a.bg(Main.INK, Main.INK, 0, 0));
        add.setTextColor(Main.PAPER);
        add.setOnClickListener(v -> addFromInput(input));
        composer.addView(add, new LinearLayout.LayoutParams(-1, -2));
        a.put(composer, 12);

        LinearLayout examples = row();
        examples.addView(chip("10分钟后 喝水", () -> fillInput(input, "10分钟后 提醒我喝水")));
        examples.addView(space(6));
        examples.addView(chip("每天21点 背单词", () -> fillInput(input, "每天21点 提醒我背单词")));
        examples.addView(space(6));
        examples.addView(chip("每周一9点 交周报", () -> fillInput(input, "每周一9点 提醒我交周报")));
        a.put(examples, 10);

        List<TaskStore.Task> all = TaskStore.all(a);
        List<TaskStore.Task> pending = new ArrayList<>();
        List<TaskStore.Task> done = new ArrayList<>();
        for (TaskStore.Task t : all) {
            if (t.done) done.add(t);
            else pending.add(t);
        }

        a.line();
        a.heading("待完成 · " + pending.size());
        if (pending.isEmpty()) {
            a.muted("没有待办。上面输入一句话就能创建提醒。");
        } else {
            long now = System.currentTimeMillis();
            for (TaskStore.Task t : pending) taskCard(t, now);
        }

        if (!done.isEmpty()) {
            a.line();
            a.heading("已完成 · " + done.size());
            for (TaskStore.Task t : done) doneCard(t);
            a.link("清除已完成", () -> a.confirm("清除已完成任务？", "会永久删除这 " + done.size() + " 条完成记录。", () -> {
                for (TaskStore.Task t : done) TaskStore.delete(a, t.id);
                a.toast("已清除");
                render();
            }));
        }
        a.restoreScroll(keep);
    }

    private void fillInput(EditText input, String text) {
        input.setText(text);
        input.setSelection(text.length());
    }

    private void updatePreview(TextView preview, String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            preview.setText("写一句话，下面会先预览识别结果。");
            preview.setTextColor(a.INK);
            return;
        }
        ZonedDateTime now = ZonedDateTime.now();
        ReminderText.Parsed p = ReminderText.parse(s, now);
        if (!p.reminderIntent && !p.hasDate && !p.hasTime) {
            preview.setText("还没识别到时间。加上“明天8点”“30分钟后”或“每天21点”试试。");
            preview.setTextColor(a.RED);
        } else if (p.dueAt <= 0) {
            preview.setText("已识别事项「" + p.title + "」，还缺一个具体时间。");
            preview.setTextColor(a.RED);
        } else {
            preview.setText((p.reminderIntent ? "将创建：" : "没看到“提醒”等词，仍会按当前时间创建：") + "「" + p.title + "」\n" + ReminderText.describe(p.dueAt, now)
                    + " · " + ReminderText.repeatLabel(p.repeat) + (p.dueAt <= System.currentTimeMillis() ? " · 时间已过" : ""));
            preview.setTextColor(p.dueAt <= System.currentTimeMillis() ? a.RED : a.INK);
        }
    }

    private void addFromInput(EditText input) {
        String raw = input.getText().toString().trim();
        if (raw.isEmpty()) {
            a.toast("先写一句提醒");
            return;
        }
        ZonedDateTime now = ZonedDateTime.now();
        ReminderText.Parsed p = ReminderText.parse(raw, now);
        if (!p.reminderIntent && !p.hasDate && !p.hasTime) {
            a.toast("没认出时间，试试“明天8点 提醒我...”");
            return;
        }
        if (p.dueAt <= 0) {
            a.toast("请写清具体时间，例如“明天9点”");
            return;
        }
        long nowMs = now.toInstant().toEpochMilli();
        if (p.dueAt <= nowMs && !ReminderText.NONE.equals(p.repeat)) {
            p.dueAt = ReminderText.nextOccurrence(p.dueAt, p.repeat, nowMs);
        }
        if (p.dueAt <= nowMs) {
            a.toast("这个时间已经过去了，请写一个将来的时间");
            return;
        }
        TaskStore.add(a, p.title, p.dueAt, p.repeat);
        quickDraft = "";
        a.toast("已添加 · " + ReminderText.describe(p.dueAt, now));
        render();
    }

    private void taskCard(TaskStore.Task t, long now) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(a.bg(Main.PAPER, Main.INK, 1, 10));
        int p = a.dp(12);
        card.setPadding(p, p, p, p);

        TextView title = a.type(t.title, 16, true);
        title.setTextColor(Main.INK);
        title.setLineSpacing(a.dp(2), 1f);
        card.addView(title);

        boolean overdue = t.dueAt > 0 && t.dueAt < now;
        StringBuilder meta = new StringBuilder();
        if (t.dueAt > 0) meta.append(ReminderText.describe(t.dueAt, ZonedDateTime.now())).append(" · ").append(ReminderText.repeatLabel(t.repeat));
        else meta.append("未设置时间");
        if (overdue) meta.append(" · 已过期");
        TextView mt = a.type(meta.toString(), 12, true);
        mt.setTextColor(overdue ? Main.RED : Main.BLUE);
        mt.setPadding(0, a.dp(4), 0, a.dp(6));
        card.addView(mt);

        LinearLayout actions = row();
        actions.addView(chip("完成", () -> {
            TaskStore.setDone(a, t.id, true);
            a.toast("已完成");
            render();
        }));
        actions.addView(space(6));
        actions.addView(chip("编辑", () -> startEdit(t)));
        actions.addView(space(6));
        actions.addView(chip("删除", () -> a.confirm("删除这条任务？", t.title, () -> {
            TaskStore.delete(a, t.id);
            a.toast("已删除");
            render();
        })));
        card.addView(actions);
        a.put(card, 10);
    }

    private void doneCard(TaskStore.Task t) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(a.bg(a.SUN, Main.INK, 1, 10));
        int p = a.dp(10);
        card.setPadding(p, p, p, p);
        TextView title = a.type("✓ " + t.title, 14, true);
        title.setTextColor(a.INK);
        card.addView(title);
        TextView meta = a.type(ReminderText.repeatLabel(t.repeat), 12, false);
        meta.setTextColor(a.INK);
        meta.setPadding(0, a.dp(2), 0, a.dp(6));
        card.addView(meta);
        LinearLayout actions = row();
        actions.addView(chip("恢复", () -> {
            TaskStore.setDone(a, t.id, false);
            a.toast("已恢复");
            render();
        }));
        actions.addView(space(6));
        actions.addView(chip("删除", () -> {
            TaskStore.delete(a, t.id);
            render();
        }));
        card.addView(actions);
        a.put(card, 8);
    }

    private void startEdit(TaskStore.Task t) {
        editDraft = t.title;
        editWhenDraft = t.dueAt > 0 ? ReminderText.describe(t.dueAt, ZonedDateTime.now()) : "";
        editForm(t);
    }

    private void editForm(TaskStore.Task t) {
        returnScroll = a.scrollY();
        a.page("编辑任务", "TASKS");
        a.muted("修改事项、时间或重复方式。");
        EditText title = a.rawField("任务内容", editDraft, false);
        title.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        a.put(title, 10);
        EditText when = a.rawField("时间，例如：明天9点 / 12月31日 20:00", editWhenDraft, false);
        when.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        a.put(when, 10);

        a.text("重复").setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        final String[] repeat = {ReminderText.normalizeRepeat(t.repeat)};
        String[] opts = {"一次", "每天", "每周", "工作日"};
        String[] vals = {ReminderText.NONE, ReminderText.DAILY, ReminderText.WEEKLY, ReminderText.WEEKDAYS};
        LinearLayout rr = row();
        TextView[] chips = new TextView[4];
        for (int i = 0; i < 4; i++) {
            final String value = vals[i];
            chips[i] = chip(opts[i], repeat[0].equals(value), () -> {
                repeat[0] = value;
                for (int j = 0; j < 4; j++) paintChip(chips[j], repeat[0].equals(vals[j]));
            });
            rr.addView(chips[i]);
            rr.addView(space(5));
        }
        a.put(rr, 8);

        a.button("保存修改", () -> {
            String tt = title.getText().toString().trim();
            if (tt.isEmpty()) {
                a.toast("任务内容不能为空");
                return;
            }
            String wt = when.getText().toString().trim();
            ZonedDateTime now = ZonedDateTime.now();
            long dueAt = 0;
            if (!wt.isEmpty()) {
                ReminderText.Parsed p = ReminderText.parse(wt, now);
                if (p.dueAt <= 0) {
                    a.toast("没认出这个时间，试试“明天9点”或“12月31日 20:00”");
                    return;
                }
                dueAt = p.dueAt;
                long nowMs = now.toInstant().toEpochMilli();
                if (dueAt <= nowMs && !ReminderText.NONE.equals(repeat[0])) {
                    dueAt = ReminderText.nextOccurrence(dueAt, repeat[0], nowMs);
                }
                if (dueAt <= nowMs) {
                    a.toast("这个时间已经过去，请改到将来");
                    return;
                }
            } else if (!ReminderText.NONE.equals(repeat[0])) {
                a.toast("重复任务需要一个时间");
                return;
            }
            t.title = tt;
            t.dueAt = dueAt;
            t.repeat = repeat[0];
            TaskStore.update(a, t);
            a.toast("已保存");
            editDraft = "";
            editWhenDraft = "";
            render();
        });
        a.link("取消", () -> {
            editDraft = "";
            editWhenDraft = "";
            render();
        });
    }

    private TextView chip(String label, Runnable onClick) {
        TextView t = a.type(label, 12, true);
        t.setPadding(a.dp(9), a.dp(4), a.dp(9), a.dp(4));
        t.setMinHeight(a.dp(38));
        t.setGravity(android.view.Gravity.CENTER);
        paintChip(t, false);
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    private TextView chip(String label, boolean active, Runnable onClick) {
        TextView t = a.type(label, 12, true);
        t.setPadding(a.dp(9), a.dp(4), a.dp(9), a.dp(4));
        t.setMinHeight(a.dp(38));
        t.setGravity(android.view.Gravity.CENTER);
        paintChip(t, active);
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    private void paintChip(TextView t, boolean active) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(a.dp(8));
        g.setColor(active ? Main.INK : Main.PAPER);
        g.setStroke(a.dp(1), Main.INK);
        t.setBackground(g);
        t.setTextColor(active ? Main.PAPER : Main.INK);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return row;
    }

    private View space(int dp) {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(a.dp(dp), 1));
        return v;
    }
}
