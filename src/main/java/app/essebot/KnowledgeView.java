package app.essebot;

import android.text.InputFilter;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Local notebook whose relevant snippets are retrieved during chat. */
final class KnowledgeView {
    private final Main a;
    private String query = "";
    private String draftTitle = "";
    private String draftText = "";
    private int returnScroll = -1;

    KnowledgeView(Main a) {
        this.a = a;
    }

    void show() {
        list();
    }

    private void list() {
        int keep = returnScroll >= 0 ? returnScroll : ("NOTES".equals(a.viewTag) ? a.scrollY() : 0);
        returnScroll = -1;
        a.page("知识笔记本", "NOTES");
        a.text("把不想忘的资料、会议记录和个人笔记放进来。对话时我会按关键词检索最相关的片段，只发送 1–2 条给模型作参考；笔记本身不会离开手机。").setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        a.put(bar(), 4);

        List<Knowledge.Note> all = Knowledge.all(a);
        a.button("＋ 新建笔记", () -> edit(null));
        EditText search = a.rawField("搜索标题或正文关键词", query, false);
        search.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});
        a.put(search, 10);
        LinearLayout srow = row();
        srow.addView(chip("搜索", () -> {
            query = search.getText().toString().trim();
            list();
        }));
        srow.addView(space(6));
        srow.addView(chip("清除", () -> {
            query = "";
            list();
        }));
        a.put(srow, 8);

        List<Knowledge.Note> shown;
        boolean searching = !query.trim().isEmpty();
        if (searching) {
            shown = Knowledge.search(a, query, 12);
            a.muted("搜索“" + query + "” · " + shown.size() + " 条相关");
        } else {
            shown = all;
            a.muted("共 " + all.size() + " 条笔记" + (all.size() >= 100 ? "（已满 100 条）" : ""));
        }
        if (all.isEmpty()) {
            a.muted("笔记本还是空的。点「新建笔记」添加第一条。");
        } else if (shown.isEmpty()) {
            a.muted("没有匹配的笔记，换个关键词试试。");
        } else {
            for (Knowledge.Note n : shown) card(n, searching);
        }
        a.restoreScroll(keep);
    }

    private View bar() {
        View v = new View(a);
        v.setBackgroundColor(Main.INK);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, a.dp(1)));
        return v;
    }

    private void card(Knowledge.Note n, boolean searching) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(a.bg(Main.PAPER, Main.INK, 1, 10));
        int p = a.dp(12);
        card.setPadding(p, p, p, p);

        TextView title = a.type(n.title.isEmpty() ? "（无标题）" : n.title, 16, true);
        title.setTextColor(Main.INK);
        title.setLineSpacing(a.dp(2), 1f);
        card.addView(title);

        TextView meta = a.type(fmt(n.createdAt) + (n.text.length() > 280 ? " · " + n.text.length() + " 字" : ""), 12, true);
        meta.setTextColor(Main.BLUE);
        meta.setPadding(0, a.dp(4), 0, a.dp(4));
        card.addView(meta);

        String body = n.text.replaceAll("\\s+", " ").trim();
        if (body.length() > 280) body = body.substring(0, 280) + "…";
        TextView bodyView = a.type(body, 14, false);
        bodyView.setTextColor(Main.INK);
        bodyView.setLineSpacing(a.dp(2), 1f);
        card.addView(bodyView);

        LinearLayout actions = row();
        actions.addView(chip(searching ? "查看 / 编辑" : "编辑", () -> {
            draftTitle = n.title;
            draftText = n.text;
            edit(n);
        }));
        actions.addView(space(6));
        actions.addView(chip("删除", () -> a.confirm("删除这条笔记？", n.title + "\n删除后无法恢复。", () -> {
            Knowledge.delete(a, n.id);
            a.toast("已删除");
            list();
        })));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = a.dp(8);
        card.addView(actions, alp);
        a.put(card, 10);
    }

    private void edit(Knowledge.Note note) {
        final boolean creating = note == null;
        returnScroll = a.scrollY();
        a.page(creating ? "新建笔记" : "编辑笔记", "NOTES");
        a.muted("标题和正文都会参与检索；正文建议写清主题，最多 4000 字。");
        EditText title = a.rawField("标题", creating ? "" : draftTitle, false);
        title.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        a.put(title, 10);
        EditText text = a.rawField("笔记正文", creating ? "" : draftText, true);
        text.setMinLines(8);
        text.setMaxLines(16);
        text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4000)});
        a.put(text, 10);
        a.button(creating ? "保存笔记" : "保存修改", () -> {
            String t = title.getText().toString().trim();
            String body = text.getText().toString().trim();
            if (t.isEmpty()) {
                a.toast("请填写标题");
                return;
            }
            if (body.isEmpty()) {
                a.toast("请填写正文");
                return;
            }
            if (creating) {
                int r = Knowledge.add(a, t, body);
                if (r == 1) {
                    a.toast("已存在相同笔记");
                    return;
                }
                if (r == -1) {
                    a.toast("内容无效");
                    return;
                }
                if (r == -2) {
                    a.toast("笔记本已满（最多 100 条），请先删除旧笔记");
                    return;
                }
                a.toast("已保存");
            } else {
                boolean ok = Knowledge.update(a, note.id, t, body);
                a.toast(ok ? "已更新" : "这条笔记已不存在");
            }
            draftTitle = "";
            draftText = "";
            list();
        });
        a.link("取消", () -> {
            draftTitle = "";
            draftText = "";
            list();
        });
    }

    private TextView chip(String label, Runnable onClick) {
        TextView t = a.type(label, 12, true);
        t.setPadding(a.dp(9), a.dp(4), a.dp(9), a.dp(4));
        t.setMinHeight(a.dp(38));
        t.setGravity(android.view.Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(a.dp(8));
        g.setColor(Main.PAPER);
        g.setStroke(a.dp(1), Main.INK);
        t.setBackground(g);
        t.setTextColor(Main.INK);
        t.setOnClickListener(v -> onClick.run());
        return t;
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

    private String fmt(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(ms));
    }
}
