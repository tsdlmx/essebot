package app.essebot;

import android.Manifest;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Delivery controls share the app's typography, dividers and touch targets. */
final class Delivery {
    private final Main a;
    private static final String[] OPTIONS = {"关闭自动提醒", "每天 1 次", "每天 2 次", "每天 3 次"};

    Delivery(Main a) { this.a = a; }

    void show() {
        a.page("提醒","DELIVERY");
        SharedPreferences p = Pulse.prefs(a);
        int rate = Pulse.rate(a);
        boolean allowed = Pulse.permitted(a);
        a.heading(Pulse.status(a));
        a.text("只在关注有更新时提醒。22:00 至次日 08:00 不打扰，夜间更新留到早上。省电或离线时，检查可能延后。");
        a.button(rate == 0 ? "选择提醒频率" : "调整频率或关闭", this::choose);
        if (rate > 0 || Pulse.muted(a)) a.link(Pulse.muted(a) ? "恢复今天的提醒" : "今天不打扰我", () -> {
            Pulse.toggleMute(a);
            show();
        });
        a.line();
        a.heading("最近的检查");
        long success = p.getLong("success", 0), failure = p.getLong("failure", 0);
        a.text(p.getString("result", "暂无后台检查记录") + "\n上次成功　" + time(success)
                + (failure == 0 ? "" : "\n上次失败　" + time(failure))
                + "\n上次提交通知　" + time(p.getLong("posted", 0)));
        if (rate > 0 && System.currentTimeMillis() - Math.max(p.getLong("since", 0), success)
                > 2L * 86400000 / rate) {
            a.text("已超过两个检查周期。请检查网络、关注来源和下方的后台设置。");
        }
        a.link("去简报补看", a::openBrief);
        a.line();
        a.heading(allowed ? "系统通知已开启" : "系统通知未开启");
        if (!allowed) a.button("开启通知", this::permission);
        a.link("系统通知设置", this::notificationSettings);
        long due = p.getLong("due", 0);
        if (due != 0) {
            a.text("测试预计在 " + time(due) + " 后执行，系统可能延迟。");
            a.link("取消测试", () -> { Pulse.cancelTest(a); show(); });
        } else {
            if (p.contains("tested")) a.text(time(p.getLong("tested", 0)) + " · " + p.getString("testResult", ""));
            a.link("30 分钟后测试通知", () -> {
                if (!Pulse.permitted(a)) { permission(); return; }
                if (Pulse.muted(a) || Pulse.quiet(ZonedDateTime.now().plusMinutes(30))) {
                    a.toast("测试时间在静音时段，请在白天且未静音时再试");
                    return;
                }
                if (!Pulse.test(a)) a.toast("未能安排测试，请稍后重试");
                else show();
            });
        }
        a.line();
        a.heading("收不到提醒？");
        PowerManager pm = a.getSystemService(PowerManager.class);
        boolean limited = Build.VERSION.SDK_INT >= 28 && a.getSystemService(ActivityManager.class).isBackgroundRestricted();
        a.text((limited ? "系统已限制后台活动" : pm.isIgnoringBatteryOptimizations(a.getPackageName())
                ? "已豁免系统电池优化" : "正在使用系统电池优化") + (pm.isPowerSaveMode() ? " · 当前省电模式" : ""));
        a.text(guide(Build.MANUFACTURER + " " + Build.BRAND));
        a.text("不同系统菜单名称可能略有不同。若清理后台后收不到通知，可在最近任务中锁定应用。强行停止后需重新打开应用。");
        a.link("打开应用详情", this::details);
        a.link("查看电池优化", () -> open(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        a.link("重新检查状态", this::show);
    }

    private void choose() {
        new AlertDialog.Builder(a).setTitle("每天检查几次？")
                .setSingleChoiceItems(OPTIONS, Pulse.rate(a), (dialog, n) -> {
                    dialog.dismiss();
                    if (!Pulse.configure(a, n)) { a.toast("未能保存检查计划，请稍后再试"); return; }
                    show();
                    if (n > 0 && !Pulse.permitted(a)) permission();
                }).setNegativeButton("取消", null).show();
    }

    private void permission() {
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && (!Pulse.prefs(a).getBoolean("asked", false)
                || a.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            Pulse.prefs(a).edit().putBoolean("asked", true).apply();
            a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7303);
        } else notificationSettings();
    }

    private void notificationSettings() {
        open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName()));
    }

    private void details() {
        try { a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.getPackageName()))); }
        catch (RuntimeException e) { a.toast("请在系统设置中查找本应用"); }
    }

    private void open(Intent intent) {
        try { a.startActivity(intent); } catch (RuntimeException e) { details(); }
    }

    private static String time(long ms) {
        return ms == 0 ? "暂无" : Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA));
    }

    static String guide(String device) {
        String brand = device.toLowerCase(Locale.ROOT);
        if (brand.matches(".*(xiaomi|redmi|poco).*")) return "小米：应用管理 → 自启动管理，允许自启动。仍有延迟时，在应用省电策略中选「无限制」。";
        if (brand.matches(".*(huawei|honor).*")) return "华为 / 荣耀：在设置中搜索「应用启动管理」，找到本应用并改为手动管理，允许自启动和后台活动。";
        if (brand.matches(".*(oppo|oneplus|realme).*")) return "在应用详情中打开「耗电管理」，允许后台活动；在应用管理中允许自启动。";
        if (brand.matches(".*(vivo|iqoo).*")) return "在设置中搜索「后台耗电管理」，允许本应用后台运行；在权限管理中检查自启动。";
        if (brand.contains("samsung")) return "三星：在电池设置中打开「后台使用限制」，从深度休眠应用中移除本应用。";
        return "先在应用详情 → 电池中允许后台活动。如果系统另有自启动管理，请允许本应用自启动。";
    }
}
