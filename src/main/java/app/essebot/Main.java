package app.essebot;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.*;

public class Main extends Activity {
    static final int INK = Color.BLACK, PAPER = Color.WHITE, BLUE = Color.BLUE, SUN = 0xffffcc00, RED = Color.RED;
    static final AtomicBoolean fetching = new AtomicBoolean();
    static final AtomicBoolean digesting = new AtomicBoolean();
    int generation, tab;
    ScrollView scroll;
    LinearLayout body, nav, composerBar;
    Talk talk;
    Delivery delivery;
    MemoryView memoryView;
    TaskView taskView;
    KnowledgeView knowledgeView;
    ProactiveView proactiveView;
    SharedPreferences prefs;
    boolean sub;
    String result = "";
    String viewTag = "";
    private Runnable notifyAfter;
    final String[] tabs = {"对话", "记忆", "任务", "更多"};

    final Runnable historyListener = () -> runOnUiThread(() -> {
        if (isFinishing() || isDestroyed()) return;
        if (tab == 0 && !sub && talk != null) talk.home();
    });

    int dp(int x) { return Math.round(x * getResources().getDisplayMetrics().density); }
    int scrollY() { return scroll == null ? 0 : scroll.getScrollY(); }
    void restoreScroll(int y) {
        if (y > 0 && scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
    }
    GradientDrawable bg(int fill, int stroke, int strokeDp, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), stroke);
        return g;
    }
    LinearLayout.LayoutParams box(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    LinearLayout stack() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("paper", MODE_PRIVATE);
        Notifier.ensureChannels(this);
        talk = new Talk(this);
        delivery = new Delivery(this);
        memoryView = new MemoryView(this);
        taskView = new TaskView(this);
        knowledgeView = new KnowledgeView(this);
        proactiveView = new ProactiveView(this);

        LinearLayout root = stack();
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        body = stack();
        body.setPadding(dp(20), dp(16), dp(20), dp(28));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        composerBar = stack();
        composerBar.setBackgroundColor(PAPER);
        composerBar.setVisibility(View.GONE);
        root.addView(composerBar, new LinearLayout.LayoutParams(-1, -2));

        View rule = new View(this);
        rule.setBackgroundColor(INK);
        root.addView(rule, box(-1, dp(1)));

        nav = new LinearLayout(this);
        root.addView(nav, box(-1, -2));
        setContentView(root);
        for (int i = 0; i < tabs.length; i++) {
            int n = i;
            TextView t = type(tabs[i], 14, true);
            t.setMinHeight(dp(56));
            t.setPadding(dp(12), 0, 0, 0);
            t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            t.setOnClickListener(v -> go(n));
            t.setFocusable(true);
            nav.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        }
        go(0);
        routeOpen(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        routeOpen(i);
    }

    private void routeOpen(Intent i) {
        if (i == null) return;
        String open = i.getStringExtra("open");
        if (open == null) return;
        i.removeExtra("open");
        if ("chat".equals(open)) go(0);
        else if ("memory".equals(open)) go(1);
        else if ("tasks".equals(open)) go(2);
        else if ("knowledge".equals(open)) { tab = 3; knowledgeView.show(); }
        else if ("proactive".equals(open)) { tab = 3; proactiveView.show(); }
        else if ("brief".equals(open)) openBrief();
        else if ("model".equals(open)) { tab = 0; talk.model(() -> { tab = 0; talk.home(); }); }
    }

    @Override protected void onResume() {
        super.onResume();
        ChatHistory.addListener(historyListener);
        if (tab == 0 && !sub) talk.home();
        else if (tab == 2 && !sub) taskView.show();
        else if (tab == 3 && sub && "PROACTIVE".equals(viewTag)) proactiveView.show();
    }

    @Override protected void onPause() {
        ChatHistory.removeListener(historyListener);
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (r == 7303 && tab == 3 && sub && "DELIVERY".equals(viewTag)) delivery.show();
        if (r == 7304) {
            Runnable after = notifyAfter;
            notifyAfter = null;
            boolean granted = g != null && g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                if (after != null) after.run();
            } else {
                toast("通知权限未授予，到点时不会弹出提醒");
            }
        }
    }

    @Override public void onBackPressed() {
        if (sub) go(tab);
        else if (tab != 0) go(0);
        else super.onBackPressed();
    }

    void go(int n) {
        tab = n;
        sub = false;
        viewTag = "";
        if (n == 0) talk.home();
        else if (n == 1) memoryView.show();
        else if (n == 2) taskView.show();
        else more();
        sub = false;
    }

    /** Opens today's brief as a subpage of More regardless of the current tab. */
    void openBrief() {
        tab = 3;
        brief();
    }

    /** Top-level tab page; back from here returns to chat, not to itself. */
    void tabPage(String title, String label) {
        page(title, label);
        sub = false;
    }

    /** Ask for POST_NOTIFICATIONS (API 33+) or open the app's notification settings. */
    void askNotification(Runnable after) {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifyAfter = after;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7304);
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Exception e) {
            toast("无法打开通知设置，请到系统设置中开启通知");
        }
    }

    void updateNav() {
        for (int i = 0; i < tabs.length; i++) {
            TextView t = (TextView) nav.getChildAt(i);
            t.setBackgroundColor(i == tab ? INK : PAPER);
            t.setTextColor(i == tab ? PAPER : INK);
            t.setSelected(i == tab);
        }
    }

    TextView type(String s, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(INK);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        if (size >= 28) t.setLetterSpacing(-.02f);
        if (size == 12) t.setLetterSpacing(.14f);
        t.setLineSpacing(0, size >= 28 ? 1f : 1.14f);
        return t;
    }

    <V extends View> V put(V t, int gap) {
        LinearLayout.LayoutParams lp = box(-1, -2);
        lp.topMargin = dp(gap);
        body.addView(t, lp);
        return t;
    }

    void hideKeyboard() {
        View focus = getCurrentFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null && focus != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
    }

    void clearChrome() {
        composerBar.setVisibility(View.GONE);
        composerBar.removeAllViews();
        body.removeAllViews();
        scroll.scrollTo(0, 0);
        updateNav();
    }

    void page(String title, String label) {
        generation++;
        sub = true;
        viewTag = label;
        hideKeyboard();
        clearChrome();
        LinearLayout strip = put(new LinearLayout(this), 0);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.logo);
        strip.addView(mark, box(dp(30), dp(30)));
        TextView brand = type("essebot   /   " + label.toUpperCase(Locale.ROOT), 12, true);
        brand.setPadding(dp(14), 0, 0, 0);
        strip.addView(brand);
        put(type(title, title.length() > 5 ? 28 : 42, true), 14);
    }

    /** Chat home: compact header, message list in scroll, composer fixed at the bottom. */
    void chatShell() {
        generation++;
        sub = false;
        viewTag = "CHAT";
        hideKeyboard();
        clearChrome();
        LinearLayout strip = put(new LinearLayout(this), 0);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.logo);
        strip.addView(mark, box(dp(30), dp(30)));
        TextView brand = type("essebot   /   对话", 12, true);
        brand.setPadding(dp(14), 0, 0, 0);
        strip.addView(brand);
    }

    void scrollBottom() {
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    TextView text(String s) { return put(type(s, 14, false), 8); }
    TextView muted(String s) {
        TextView t = put(type(s, 12, true), 6);
        t.setTextColor(Color.rgb(70, 70, 70));
        return t;
    }
    TextView heading(String s) { return put(type(s, 18, true), 22); }

    TextView action(String s, Runnable r, boolean solid) {
        TextView t = put(type(s, 14, true), solid ? 16 : 0);
        t.setMinHeight(dp(48));
        t.setFocusable(true);
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        t.setPadding(solid ? dp(16) : 0, dp(8), dp(8), dp(8));
        t.setTextColor(solid ? PAPER : BLUE);
        StateListDrawable bg = new StateListDrawable();
        for (int state : new int[]{android.R.attr.state_pressed, android.R.attr.state_focused})
            bg.addState(new int[]{state}, new ColorDrawable(solid ? BLUE : SUN));
        bg.addState(new int[]{}, new ColorDrawable(solid ? INK : PAPER));
        t.setBackground(bg);
        t.setOnClickListener(v -> r.run());
        return t;
    }

    TextView button(String s, Runnable r) { return action(s, r, true); }
    TextView link(String s, Runnable r) { return action(s, r, false); }

    EditText rawField(String hint, String value, boolean multi) {
        EditText e = new EditText(this);
        e.setTextSize(14);
        e.setTextColor(INK);
        e.setHintTextColor(BLUE);
        e.setHint(hint);
        e.setText(value);
        e.setMinHeight(dp(48));
        e.setSingleLine(!multi);
        e.setMaxLines(multi ? 5 : 1);
        GradientDrawable border = new GradientDrawable();
        border.setStroke(dp(1), INK);
        border.setColor(PAPER);
        e.setBackground(border);
        e.setPadding(dp(14), dp(8), dp(14), dp(8));
        return e;
    }

    EditText field(String hint, String value) { return put(rawField(hint, value, true), 8); }

    void line() {
        View v = put(new View(this), 16);
        v.setBackgroundColor(INK);
        v.getLayoutParams().height = dp(1);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void confirm(String title, String detail, Runnable yes) {
        int page = generation;
        new AlertDialog.Builder(this).setTitle(title).setMessage(detail)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认", (d, i) -> {
                    if (!isFinishing() && !isDestroyed() && page == generation) yes.run();
                }).show();
    }

    void feature(String label, String headline, String desc, Runnable r) {
        LinearLayout block = put(stack(), 24);
        block.setBackgroundColor(SUN);
        block.setPadding(dp(20), dp(20), dp(20), dp(20));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(RED);
        dot.setBackground(circle);
        top.addView(dot, box(dp(14), dp(14)));
        TextView tag = type(label, 12, true);
        tag.setPadding(dp(8), 0, 0, 0);
        top.addView(tag);
        block.addView(top);
        TextView h = type(headline, 26, true);
        h.setPadding(0, dp(14), 0, dp(8));
        block.addView(h);
        TextView d = type(desc, 16, false);
        block.addView(d);
        block.setFocusable(true);
        block.setOnClickListener(v -> r.run());
    }

    // ---------- Feeds / Briefing (optional module under 更多) ----------

    void brief() {
        page("今日简报", "BRIEF");
        List<Feeds.Item> list = activeList();
        Set<String> read = Reading.read(this);
        int count = Feeds.sources(this).size();
        int unread = 0;
        for (Feeds.Item x : list) if (!read.contains(x.url)) unread++;
        if (list.isEmpty()) {
            feature("FIRST EDITION", count == 0 ? "先选一个信息源" : "最近在关注什么？",
                    count == 0 ? "添加你常读的网站订阅。" : "已选 " + count + " 个信息源。可以直接读，也可以先挑感兴趣的关键词。",
                    this::topics);
        } else {
            Feeds.Item x = list.get(0);
            String s = x.summary == null ? "" : x.summary;
            feature(x.source, x.title, s.isEmpty() ? "查看详情与原文" : s.substring(0, Math.min(84, s.length())) + (s.length() > 84 ? "…" : ""),
                    () -> detail(x));
            if (unread > 0) text("还有 " + unread + " 条未读 · 共 " + list.size() + " 条，按关键词、未读和你的反馈排序。");
        }
        if (!result.isEmpty()) text(result);
        if (count > 0) button(fetching.get() ? "正在读取信息源…" : list.isEmpty() ? "获取第一份简报" : "检查更新", this::refresh);
        link(list.isEmpty() ? "选择信息源与关键词" : "提醒设置 · " + Pulse.status(this), () -> {
            if (list.isEmpty()) topics(); else delivery.show();
        });
        if (count > 0) link(Digest.available(this) ? "AI 整理今日简报" : "配置模型后让 AI 整理简报", this::makeDigest);
        if (list.isEmpty()) {
            line();
            heading("让essebot主动找你");
            text("打开定期更新，有新内容时再提醒你。无需常驻，也不需要模型密钥。");
            link("设置提醒", delivery::show);
        } else {
            if (unread > 0) link("把 " + unread + " 条未读标为已读", () -> {
                Reading.markAllRead(this, list);
                brief();
            });
            Digest.Note note = Digest.latest(this);
            if (note != null) digestCard(note);
            for (int i = 1; i < list.size(); i++) {
                Feeds.Item x = list.get(i);
                line();
                TextView label = put(type(x.source + "  ·  " + (read.contains(x.url) ? "已读" : "新")
                        + (Reading.feedback(this, x.url) > 0 ? "  ·  有用" : ""), 12, true), 16);
                label.setTextColor(BLUE);
                TextView title = put(type(x.title, 18, true), 8);
                title.setMinHeight(dp(48));
                title.setOnClickListener(v -> detail(x));
                title.setFocusable(true);
                label.setOnClickListener(v -> detail(x));
            }
        }
        link("返回更多", () -> go(3));
    }

    void refresh() {
        if (!fetching.compareAndSet(false, true)) { toast("正在更新"); return; }
        result = "";
        if ("BRIEF".equals(viewTag)) brief();
        new Thread(() -> {
            String message;
            try {
                int n = Feeds.refresh(getApplicationContext());
                message = n == 0 ? "已检查，暂无符合条件的新内容。" : "新增 " + n + " 条内容";
            } catch (Exception e) {
                message = "更新失败，请检查网络和订阅地址。";
            }
            fetching.set(false);
            String done = message;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                result = done;
                if ("BRIEF".equals(viewTag)) brief(); else toast(done);
            });
        }, "essebot-feeds").start();
    }

    static boolean safe(String url) {
        try {
            URI u = URI.create(url);
            return "https".equalsIgnoreCase(u.getScheme()) && u.getHost() != null && u.getUserInfo() == null;
        } catch (Exception ex) { return false; }
    }

    List<Feeds.Item> activeList() {
        List<Feeds.Item> source = new ArrayList<>(Feeds.items(this));
        source.removeIf(x -> prefs.getBoolean("hide:" + x.url, false));
        return Reading.rank(source, Feeds.keywords(this), Reading.read(this), Reading.weights(this));
    }

    void digestCard(Digest.Note note) {
        LinearLayout block = put(stack(), 24);
        block.setBackgroundColor(BLUE);
        block.setPadding(dp(20), dp(20), dp(20), dp(20));
        TextView tag = type("AI BRIEFING", 12, true);
        tag.setTextColor(PAPER);
        block.addView(tag);
        TextView bodyText = type(note.text, 16, false);
        bodyText.setTextColor(PAPER);
        bodyText.setPadding(0, dp(12), 0, dp(12));
        bodyText.setTextIsSelectable(true);
        block.addView(bodyText);
        String model = (note.model == null || note.model.isEmpty()) ? ModelClient.modelName(this) : note.model;
        TextView meta = type("由 " + model + " 整理 · " + time(note.at), 12, true);
        meta.setTextColor(PAPER);
        block.addView(meta);
    }

    void makeDigest() {
        if (!ModelClient.configured(this)) {
            toast("请先配置模型");
            talk.model(this::openBrief);
            return;
        }
        List<Feeds.Item> list = activeList();
        if (list.isEmpty()) { toast("先获取一些内容再整理简报"); return; }
        if (!digesting.compareAndSet(false, true)) { toast("正在整理 AI 简报"); return; }
        result = "正在整理 AI 简报…";
        brief();
        new Thread(() -> {
            String failure = "";
            try {
                Digest.generate(getApplicationContext(), list);
            } catch (Exception e) {
                String m = MemoryEngine.errorMessage(e);
                failure = "AI 简报整理失败：" + (m == null || m.isEmpty() ? "请检查网络和模型设置" : m);
            }
            String done = failure;
            digesting.set(false);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                result = done;
                if ("BRIEF".equals(viewTag)) brief(); else toast(done.isEmpty() ? "AI 简报已更新" : done);
            });
        }, "essebot-digest").start();
    }

    String time(long ms) {
        return ms <= 0 ? "刚刚" : java.time.Instant.ofEpochMilli(ms)
                .atZone(java.time.ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA));
    }

    void detail(Feeds.Item x) {
        Reading.markRead(this, x.url);
        page("读一读", "READ");
        text(x.source);
        put(type(x.title, 26, true), 14);
        if (x.summary != null && !x.summary.isEmpty()) text(x.summary).setTextIsSelectable(true);
        link("在浏览器打开原文", () -> {
            try {
                if (!safe(x.url)) { toast("仅打开 HTTPS 链接"); return; }
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(x.url)));
            } catch (Exception ex) { toast("找不到浏览器"); }
        });
        button("和essebot聊聊这篇", () -> {
            tab = 0;
            sub = false;
            talk.prefill("请根据以下摘录分析核心观点，区分事实和推测：\n" + x.title + "\n"
                    + (x.summary == null ? "" : x.summary) + "\n" + x.url);
        });
        int vote = Reading.feedback(this, x.url);
        link(vote == 1 ? "已标记有用 · 点击取消" : "有用，多推这类", () -> {
            Reading.setVote(this, x, vote == 1 ? 0 : 1);
            detail(x);
            toast(vote == 1 ? "已取消标记" : "已记录，来自「" + x.source + "」的内容会排在更前面");
        });
        link("少看这类（降低「" + x.source + "」的排序）", () -> {
            Reading.setVote(this, x, -1);
            prefs.edit().putBoolean("hide:" + x.url, true).apply();
            brief();
            toast("已减少「" + x.source + "」的排序，可在「更多」中恢复隐藏");
        });
        String key = "star:" + x.url;
        boolean saved = prefs.contains(key);
        link(saved ? "取消收藏" : "收藏到更多", () -> {
            if (saved) prefs.edit().remove(key).apply();
            else prefs.edit().putString(key, new JSONArray(Arrays.asList(x.title, x.summary, x.source, x.url)).toString()).apply();
            detail(x);
        });
        link("不感兴趣，隐藏这篇", () -> {
            prefs.edit().putBoolean("hide:" + x.url, true).apply();
            brief();
        });
        link("返回简报", this::brief);
    }

    void topics() {
        page("关注", "FOLLOW");
        heading("只看喜欢的内容");
        text("多个关键词用逗号隔开，匹配任意一个即可。留空就看全部。");
        EditText kw = field("例如：文学，电影，人工智能", Feeds.keywords(this));
        button("保存并更新", () -> {
            Feeds.keywords(this, kw.getText().toString().trim());
            brief();
            refresh();
        });
        line();
        heading("我的信息源");
        Map<String, String> sources = new LinkedHashMap<>(Feeds.sources(this));
        if (sources.isEmpty()) text("还没有信息源，请在下方添加。");
        for (Map.Entry<String, String> entry : sources.entrySet()) {
            String name = entry.getKey();
            int weight = Reading.weight(this, name);
            text(name + (weight != 0 ? "  ·  偏好 " + (weight > 0 ? "+" : "") + weight : "") + "\n" + entry.getValue());
            link("移除「" + name + "」", () -> {
                sources.remove(name);
                Feeds.saveSources(this, sources);
                topics();
            });
        }
        line();
        heading("添加 RSS / Atom");
        EditText name = field("名称", ""), url = field("https:// 网站订阅地址", "");
        button("添加信息源", () -> {
            String n = name.getText().toString().trim(), u = url.getText().toString().trim();
            if (n.isEmpty() || n.length() > 40 || !Feeds.safe(u)) {
                toast("请输入 1–40 字的名称和有效 HTTPS 地址");
                return;
            }
            if (sources.containsKey(n) || sources.containsValue(u)) { toast("名称或地址已存在"); return; }
            if (sources.size() >= 8) { toast("最多添加 8 个信息源"); return; }
            sources.put(n, u);
            Feeds.saveSources(this, sources);
            topics();
            toast("已添加");
        });
        link("返回简报", this::brief);
    }

    // ---------- More ----------

    void more() {
        tabPage("更多", "MORE");
        heading("发现与资讯");
        text("简报和 RSS 是可选内容模块；主页优先用于对话。");
        link("今日简报", this::brief);
        link("信息源与关键词", this::topics);

        line();
        heading("知识库");
        text("把想记住的资料放进笔记，聊天时会按问题检索相关片段一并参考。");
        link("知识笔记本 · " + Knowledge.count(this) + " 条", () -> { tab = 3; knowledgeView.show(); });

        line();
        heading("主动关心");
        text("在白天按间隔判断是否需要主动问候、提醒待办或跟进话题。");
        link("主动关心 · " + Proactive.shortStatus(this), () -> { tab = 3; proactiveView.show(); });

        line();
        heading("助理设置");
        link("模型与 API 密钥", () -> talk.model(this::more));
        link("后台可靠性与通知", delivery::show);

        line();
        heading("阅读与反馈");
        int hidden = 0;
        for (String k : prefs.getAll().keySet()) if (k.startsWith("hide:")) hidden++;
        text("已读 " + Reading.read(this).size() + " 条 · 隐藏 " + hidden + " 条 · 信息源偏好会在排序中生效。");
        link("全部标为已读", () -> {
            Reading.markAllRead(this, new ArrayList<>(Feeds.items(this)));
            more();
        });
        link("清空已读记录", () -> {
            Reading.clearRead(this);
            more();
        });
        if (Digest.latest(this) != null) link("清除已生成的 AI 简报", () -> {
            Digest.clear(this);
            more();
        });

        line();
        heading("收藏");
        int count = 0;
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) if (e.getKey().startsWith("star:")) {
            try {
                JSONArray a = new JSONArray((String) e.getValue());
                String url = a.getString(3);
                count++;
                link(a.getString(0), () -> {
                    try {
                        if (safe(url)) startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (Exception ex) { toast("无法打开原文"); }
                });
                link("取消收藏", () -> {
                    prefs.edit().remove(e.getKey()).apply();
                    more();
                });
            } catch (JSONException ignored) {}
        }
        if (count == 0) text("在简报中打开文章，就可以收藏原文。");
        link("恢复隐藏的文章", () -> {
            SharedPreferences.Editor editor = prefs.edit();
            for (String k : prefs.getAll().keySet()) if (k.startsWith("hide:")) editor.remove(k);
            editor.apply();
            toast("已恢复");
            more();
        });

        line();
        text("essebot  0.3.0\n订阅直接访问来源网站。聊天、记忆整理或生成简报时，相关内容会发送到你选择的模型服务。卸载将清除本机数据。");
    }
}
