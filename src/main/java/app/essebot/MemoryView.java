package app.essebot;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The memory tab: summary, compiled portrait, and user-editable long-term facts. */
final class MemoryView {
    private final Main a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean busy;
    private String query = "";
    private int returnScroll = -1;

    MemoryView(Main a) {
        this.a = a;
    }

    void show() {
        render();
    }

    private void render() {
        int keep = returnScroll >= 0 ? returnScroll : ("MEMORY".equals(a.viewTag) ? a.scrollY() : 0);
        returnScroll = -1;
        a.tabPage("记忆", "MEMORY");
        a.text("你的长期记忆：越用越懂你。所有内容只保存在这台手机上，可随时查看与修改。").setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        a.muted("一般事实 14 天、重要事实 30 天未被注入或更新会自动折叠进摘要；近似事实自动合并，核心事实保留。");
        a.put(spacer(4), 0);

        List<MemoryStore.Fact> facts = MemoryStore.facts(a);
        String summary = MemoryStore.summary(a);
        String profile = MemoryStore.profile(a);
        long last = MemoryStore.lastExtractAt(a);
        boolean ok = MemoryStore.lastOk(a);
        String err = MemoryStore.error(a);

        LinearLayout status = new LinearLayout(a);
        status.setOrientation(LinearLayout.VERTICAL);
        status.setBackground(a.bg(a.SUN, a.INK, 1, 12));
        int p = a.dp(14);
        status.setPadding(p, p, p, p);
        TextView st = a.type(busy ? "正在整理记忆..." : "记忆状态", 14, true);
        st.setTextColor(a.INK);
        status.addView(st);
        TextView detail = a.type(statusLine(ok, err, last, facts.size(), summary.isEmpty() && profile.isEmpty()), 13, false);
        detail.setTextColor(a.INK);
        detail.setPadding(0, a.dp(4), 0, 0);
        status.addView(detail);
        a.put(status, 10);

        LinearLayout tools = row();
        tools.addView(chip("从最近对话整理", false, this::extractFromChat));
        tools.addView(space(8));
        tools.addView(chip("重新生成画像", false, this::compile));
        a.put(tools, 10);
        LinearLayout logRow = row();
        logRow.addView(chip("记忆日志 · " + MemoryStore.logs(a).size(), false, this::showLogs));
        a.put(logRow, 8);
        a.muted("整理与画像会调用一次模型（" + ModelClient.modelName(a) + "）。");
        a.put(spacer(2), 0);
        if (!ModelClient.configured(a)) {
            a.link("尚未连接模型 · 去设置", () -> a.talk.model(() -> {
                a.tab = 1;
                show();
            }));
        } else if (ok && !err.isEmpty()) {
            a.muted(err);
        }

        a.line();
        a.heading("用户画像");
        if (!profile.isEmpty()) {
            LinearLayout card = new LinearLayout(a);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(a.bg(a.BLUE, a.PAPER, 0, 12));
            int q = a.dp(14);
            card.setPadding(q, q, q, q);
            long at = MemoryStore.profileAt(a);
            TextView cap = a.type(at > 0 ? "画像 · " + fmt(at) : "画像", 12, true);
            cap.setTextColor(a.PAPER);
            card.addView(cap);
            TextView body = a.type(profile, 15, false);
            body.setTextColor(a.PAPER);
            body.setLineSpacing(a.dp(3), 1f);
            body.setTextIsSelectable(true);
            body.setPadding(0, a.dp(6), 0, 0);
            card.addView(body);
            a.put(card, 6);
            a.link("编辑画像", this::editProfile);
            if (facts.size() < 3) a.muted("事实还不够多；多聊几句后画像会更准确。");
        } else {
            a.muted("还没有画像。积累一些事实后，可以让模型把它们编译成一段个人理解。");
            if (!facts.isEmpty() && !summary.isEmpty()) a.link("用当前记忆生成画像", this::compile);
        }

        a.line();
        a.heading("最近摘要");
        if (summary.isEmpty()) {
            a.muted("还没有摘要。每聊几句会自动更新，也可以手动整理。");
        } else {
            TextView s = a.type(summary, 14, false);
            s.setTextColor(a.INK);
            s.setLineSpacing(a.dp(3), 1f);
            s.setTextIsSelectable(true);
            a.put(s, 4);
        }
        a.link("编辑摘要", this::editSummary);

        a.line();
        a.heading("长期事实 · " + facts.size() + "/" + MemoryStore.MAX_FACTS);
        a.muted("★ 核心（长期不变） · ◆ 重要 · ○ 一般。点选星级调整重要程度。");
        a.button("＋ 添加一条记忆", this::addFact);
        EditText filter = a.rawField("筛选事实（关键词）", query, false);
        filter.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});
        a.put(filter, 8);
        LinearLayout frow = row();
        frow.addView(chip("筛选", false, () -> {
            query = filter.getText().toString().trim();
            render();
        }));
        frow.addView(space(8));
        frow.addView(chip("清除筛选", false, () -> {
            query = "";
            render();
        }));
        a.put(frow, 8);

        List<MemoryStore.Fact> shown = new ArrayList<>();
        String q = query.toLowerCase(Locale.ROOT);
        for (MemoryStore.Fact f : facts) {
            if (q.isEmpty() || f.text.toLowerCase(Locale.ROOT).contains(q)
                    || f.kind.toLowerCase(Locale.ROOT).contains(q)
                    || f.source.toLowerCase(Locale.ROOT).contains(q)) {
                shown.add(f);
            }
        }
        if (facts.isEmpty()) {
            a.muted("还没有长期事实。聊几句后我会自动提取，也可以点上方手动添加。");
        } else if (shown.isEmpty()) {
            a.muted("没有匹配的事实。");
        } else {
            for (MemoryStore.Fact f : shown) factCard(f);
        }
        a.restoreScroll(keep);
    }

    private String statusLine(boolean ok, String err, long last, int facts, boolean empty) {
        StringBuilder sb = new StringBuilder();
        if (last > 0) sb.append("上次整理 ").append(fmt(last));
        else sb.append("尚未整理过");
        sb.append(" · 事实 ").append(facts).append(" 条");
        if (!ok && !err.isEmpty()) sb.append("\n").append(err);
        else if (empty && !busy) sb.append("\n先聊聊，或从对话中提取记忆。");
        return sb.toString();
    }

    private void factCard(MemoryStore.Fact f) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(a.bg(a.PAPER, a.INK, 1, 10));
        int p = a.dp(12);
        card.setPadding(p, a.dp(10), p, a.dp(10));

        TextView meta = a.type(star(f.importance) + " · " + sanitize(f.kind) + " · 来自" + sanitize(f.source) + " · " + fmt(f.updatedAt), 12, true);
        meta.setTextColor(a.BLUE);
        card.addView(meta);
        TextView body = a.type(f.text, 15, false);
        body.setTextColor(a.INK);
        body.setLineSpacing(a.dp(2), 1f);
        body.setTextIsSelectable(true);
        body.setPadding(0, a.dp(5), 0, a.dp(8));
        card.addView(body);

        LinearLayout row = row();
        row.addView(chip("○", f.importance == 0, () -> setImp(f.id, 0)));
        row.addView(space(4));
        row.addView(chip("◆", f.importance == 1, () -> setImp(f.id, 1)));
        row.addView(space(4));
        row.addView(chip("★", f.importance == 2, () -> setImp(f.id, 2)));
        row.addView(spacer(1, 1f));
        row.addView(chip("编辑", false, () -> editFact(f)));
        row.addView(space(4));
        row.addView(chip("删除", false, () -> confirmDelete(f)));
        card.addView(row);
        a.put(card, 10);
    }

    private void setImp(String id, int imp) {
        MemoryStore.setImportance(a, id, imp);
        render();
    }

    private void confirmDelete(MemoryStore.Fact f) {
        a.confirm("删除这条记忆？", "\"" + f.text + "\"\n\n删除后不会再被记住，且无法恢复。", () -> {
            MemoryStore.deleteFact(a, f.id);
            a.toast("已删除");
            render();
        });
    }

    private void extractFromChat() {
        if (busy) {
            a.toast("正在整理，请稍候");
            return;
        }
        if (!ModelClient.configured(a)) {
            a.toast("请先设置模型");
            a.talk.model(() -> {
                a.tab = 1;
                show();
            });
            return;
        }
        final org.json.JSONArray chat = ChatHistory.load(a);
        if (chat.length() == 0) {
            a.toast("还没有可整理的对话");
            return;
        }
        busy = true;
        render();
        final Context app = a.getApplicationContext();
        new Thread(() -> {
            String outcome;
            try {
                MemoryEngine.afterReply(app, chat);
                outcome = "";
            } catch (Throwable e) {
                MemoryStore.markStatus(app, false, MemoryEngine.errorMessage(e));
                outcome = MemoryEngine.errorMessage(e);
            }
            final String err = outcome;
            ui.post(() -> {
                if (a.isDestroyed()) return;
                busy = false;
                a.toast(err.isEmpty() ? "记忆已整理" : "整理失败：" + err);
                if (a.tab == 1 && "MEMORY".equals(a.viewTag)) render();
            });
        }, "memory-manual-extract").start();
    }

    private void compile() {
        if (busy) {
            a.toast("正在整理，请稍候");
            return;
        }
        if (!ModelClient.configured(a)) {
            a.toast("请先设置模型");
            a.talk.model(() -> {
                a.tab = 1;
                show();
            });
            return;
        }
        if (MemoryStore.facts(a).isEmpty() && MemoryStore.summary(a).isEmpty()) {
            a.toast("还没有可编译的记忆");
            return;
        }
        busy = true;
        render();
        final Context app = a.getApplicationContext();
        new Thread(() -> {
            String outcome;
            try {
                MemoryEngine.compileProfile(app);
                outcome = "";
            } catch (Throwable e) {
                outcome = MemoryEngine.errorMessage(e);
            }
            final String err = outcome;
            ui.post(() -> {
                if (a.isDestroyed()) return;
                busy = false;
                a.toast(err.isEmpty() ? "画像已更新" : "生成画像失败：" + err);
                if (a.tab == 1 && "MEMORY".equals(a.viewTag)) render();
            });
        }, "memory-profile").start();
    }

    private void addFact() {
        editForm(null);
    }

    private void editFact(MemoryStore.Fact f) {
        editForm(f);
    }

    private void editForm(MemoryStore.Fact f) {
        final boolean creating = f == null;
        returnScroll = a.scrollY();
        a.page(creating ? "添加记忆" : "编辑记忆", "MEMORY");
        a.muted("写成一句独立的陈述，例如“用户喜欢在早上喝美式咖啡”。");
        EditText text = a.rawField("记忆内容", creating ? "" : f.text, true);
        text.setMinLines(3);
        text.setMaxLines(6);
        text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(240)});
        a.put(text, 10);

        a.text("重要程度").setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        final int[] imp = {creating ? 1 : f.importance};
        LinearLayout impRow = row();
        TextView[] impChips = new TextView[3];
        String[] labels = {"○ 一般", "◆ 重要", "★ 核心"};
        for (int i = 0; i < 3; i++) {
            final int level = i;
            impChips[i] = chip(labels[i], imp[0] == i, () -> {
                imp[0] = level;
                for (int j = 0; j < 3; j++) paintChip(impChips[j], imp[0] == j);
            });
            impRow.addView(impChips[i]);
            impRow.addView(space(6));
        }
        a.put(impRow, 10);

        EditText kind = a.rawField("分类（偏好 / 习惯 / 关系 / 计划 / 身份 / 其他）", creating ? "其他" : f.kind, false);
        kind.setFilters(new InputFilter[]{new InputFilter.LengthFilter(12)});
        a.put(kind, 10);
        a.button("保存", () -> {
            String t = text.getText().toString().trim();
            if (t.isEmpty()) {
                a.toast("写点内容再保存");
                return;
            }
            if (!text.getText().toString().equals(t)) text.setText(t);
            String k = kind.getText().toString().trim();
            if (k.isEmpty()) k = "其他";
            String result;
            if (creating) {
                int r = MemoryStore.addFact(a, t, imp[0], k, "手动");
                if (r == -1) result = "内容无效";
                else if (r == -2) result = "记忆已满，请先删除或合并旧记忆";
                else if (r == 1) result = "与已有记忆相似，已合并加强";
                else result = "已添加";
            } else {
                boolean ok = MemoryStore.updateFact(a, f.id, t, imp[0], k);
                result = ok ? "已更新" : "这条记忆已不存在";
            }
            a.toast(result);
            render();
        });
        a.link("取消", this::render);
    }

    private void showLogs() {
        returnScroll = a.scrollY();
        a.page("记忆日志", "MEMORY");
        a.text("每次新增、更新、合并、忽略或折叠都会在这里留下原因，最新在最前。").setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        a.muted("只保存在本机；最多保留最近 " + MemoryStore.MAX_LOGS + " 条。");
        List<MemoryStore.LogEntry> logs = MemoryStore.logs(a);
        if (logs.isEmpty()) {
            a.muted("还没有操作日志。聊几句、手动调整记忆或等待自动维护后，这里会出现记录。");
        } else {
            for (MemoryStore.LogEntry e : logs) logCard(e);
            a.link("清空日志", () -> a.confirm("清空记忆日志？", "只清空日志，不会删除事实、摘要和画像。", () -> {
                MemoryStore.clearLogs(a);
                a.toast("日志已清空");
                showLogs();
            }));
        }
        a.link("返回记忆", this::render);
    }

    private void logCard(MemoryStore.LogEntry e) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(a.bg(a.PAPER, a.INK, 1, 10));
        int p = a.dp(12);
        card.setPadding(p, a.dp(10), p, a.dp(10));
        TextView meta = a.type(e.action + " · " + fmt(e.at), 12, true);
        meta.setTextColor(a.BLUE);
        card.addView(meta);
        if (e.text != null && !e.text.isEmpty()) {
            TextView body = a.type(e.text, 14, true);
            body.setTextColor(a.INK);
            body.setLineSpacing(a.dp(2), 1f);
            body.setTextIsSelectable(true);
            body.setPadding(0, a.dp(5), 0, a.dp(2));
            card.addView(body);
        }
        if (e.detail != null && !e.detail.isEmpty()) {
            TextView detail = a.type(e.detail, 12, false);
            detail.setTextColor(a.INK);
            detail.setLineSpacing(a.dp(2), 1f);
            card.addView(detail);
        }
        a.put(card, 8);
    }

    private void editProfile() {
        returnScroll = a.scrollY();
        a.page("编辑画像", "MEMORY");
        a.muted("画像会随聊天注入上下文，写你希望它记住的“你”的概述。");
        EditText body = a.rawField("关于你的画像", MemoryStore.profile(a), true);
        body.setMinLines(8);
        body.setMaxLines(14);
        body.setFilters(new InputFilter[]{new InputFilter.LengthFilter(600)});
        a.put(body, 10);
        a.button("保存画像", () -> {
            String v = body.getText().toString().trim();
            MemoryStore.saveProfile(a, v);
            a.toast(v.isEmpty() ? "画像已清空" : "画像已保存");
            render();
        });
        a.link("取消", this::render);
    }

    private void editSummary() {
        returnScroll = a.scrollY();
        a.page("编辑摘要", "MEMORY");
        a.muted("摘要是最近一段对话的压缩记录，会随下次对话继续更新。");
        EditText body = a.rawField("最近摘要", MemoryStore.summary(a), true);
        body.setMinLines(6);
        body.setMaxLines(10);
        body.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});
        a.put(body, 10);
        a.button("保存摘要", () -> {
            MemoryStore.saveSummary(a, body.getText().toString().trim());
            a.toast("摘要已保存");
            render();
        });
        a.link("取消", this::render);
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
        g.setColor(active ? a.INK : a.PAPER);
        g.setStroke(a.dp(1), a.INK);
        t.setBackground(g);
        t.setTextColor(active ? a.PAPER : a.INK);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return row;
    }

    private View space(int dp) {
        View v = new View(a);
        rowParam(v, dp, 1);
        return v;
    }

    private View spacer(int dp) {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, Math.max(1, a.dp(dp))));
        return v;
    }

    private View spacer(int dp, float weight) {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, Math.max(1, a.dp(dp)), weight));
        return v;
    }

    private void rowParam(View v, int dp, float weight) {
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, weight));
    }

    private static String star(int imp) {
        return imp >= 2 ? "★ 核心" : imp == 1 ? "◆ 重要" : "○ 一般";
    }

    private static String sanitize(String s) {
        if (s == null || s.trim().isEmpty()) return "其他";
        String v = s.trim();
        return v.length() > 8 ? v.substring(0, 8) + "…" : v;
    }

    private String fmt(long ms) {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(ms));
    }
}
