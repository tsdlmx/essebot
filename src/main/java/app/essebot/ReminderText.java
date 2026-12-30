package app.essebot;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure Chinese reminder parser. No Android or network calls. */
final class ReminderText {
    static final String NONE = "none";
    static final String DAILY = "daily";
    static final String WEEKLY = "weekly";
    static final String WEEKDAYS = "weekdays";

    private static final Pattern INTENT = Pattern.compile(
            "(提醒|叫我|记得|记一下|记下|记着|别忘了|别忘|待办|任务|闹钟|安排|定时)");
    private static final Pattern REL_MIN = Pattern.compile(
            "(\\d+(?:\\.\\d+)?|[零一二两三四五六七八九十]+)\\s*(?:个)?\\s*(分钟|分)\\s*(?:后|之后|以后|过后)");
    private static final Pattern REL_HOUR_HALF = Pattern.compile(
            "(\\d+|[零一二两三四五六七八九十]+)\\s*个半小时\\s*(?:后|之后|以后|过后)");
    private static final Pattern REL_HALF = Pattern.compile(
            "(?:半|半个)\\s*(?:小时|钟头)\\s*(?:后|之后|以后|过后)");
    private static final Pattern REL_HOUR = Pattern.compile(
            "(\\d+(?:\\.\\d+)?|[零一二两三四五六七八九十半]+)\\s*(?:个)?\\s*(小时|钟头)\\s*(?:后|之后|以后|过后)");
    private static final Pattern REL_DAY = Pattern.compile(
            "大后天|后天|明天|明日|明晚|明早|今天|今日|今晚|今早");
    private static final Pattern REP_WEEK = Pattern.compile(
            "每(?:周|星期|礼拜)\\s*([一二三四五六日天1-7])");
    private static final Pattern WORKDAYS = Pattern.compile(
            "每个?工作日|周一到周五|周一至周五|星期一到星期五");
    private static final Pattern DAILY_RE = Pattern.compile("每天|每日|天天");
    private static final Pattern WEEKDAY = Pattern.compile(
            "(下下|下|这|本)?\\s*(?:周|星期|礼拜)\\s*([一二三四五六日天1-7])");
    private static final Pattern DATE = Pattern.compile(
            "(?:(\\d{4})\\s*年\\s*)?(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]?");
    private static final Pattern TIME = Pattern.compile(
            "(上午|早上|早晨|清晨|凌晨|中午|下午|傍晚|晚上|夜里|夜间)?\\s*"
                    + "(?<![早晚快慢多少好差])(\\d{1,2}|[零一二两三四五六七八九十]+)\\s*(?:点|时|:)\\s*"
                    + "(半|\\d{1,2}|[一二三四五六七八九十]+)?\\s*分?");
    private static final Pattern PERIOD = Pattern.compile(
            "上午|早上|早晨|清晨|凌晨|中午|下午|傍晚|晚上|夜里|夜间");
    private static final Pattern HELP = Pattern.compile(
            "(?:请|麻烦)?(?:你)?(?:帮我|替我|给我|我想|我要)");

    private ReminderText() {}

    static final class Parsed {
        String title = "";
        long dueAt = 0;
        String repeat = NONE;
        boolean reminderIntent = false;
        boolean hasDate = false;
        boolean hasTime = false;
    }

    static String normalize(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '０' && c <= '９') c = (char) ('0' + (c - '０'));
            switch (c) {
                case '：': c = ':'; break;
                case '，': c = ','; break;
                case '。': c = '.'; break;
                case '！': c = '!'; break;
                case '？': c = '?'; break;
                case '；': c = ';'; break;
                case '\u3000': c = ' '; break;
                default: break;
            }
            out.append(c);
        }
        return out.toString().replaceAll("[ \\t]+", " ").trim();
    }

    private static String cut(String text, Matcher m) {
        return (text.substring(0, m.start()) + " " + text.substring(m.end())).trim();
    }

    private static int cnInt(String s) {
        if (s == null || s.isEmpty()) return 0;
        s = s.trim();
        if (s.matches("\\d+")) return Integer.parseInt(s);
        int ten = s.indexOf('十');
        if (ten >= 0) {
            int head = ten == 0 ? 1 : digit(s.charAt(ten - 1));
            int tail = ten == s.length() - 1 ? 0 : digit(s.charAt(s.length() - 1));
            return head * 10 + tail;
        }
        int value = 0;
        for (int i = 0; i < s.length(); i++) {
            int d = digit(s.charAt(i));
            if (d < 0) return value;
            value = value * 10 + d;
        }
        return value;
    }

    private static int digit(char c) {
        switch (c) {
            case '零': return 0;
            case '一': return 1;
            case '二':
            case '两': return 2;
            case '三': return 3;
            case '四': return 4;
            case '五': return 5;
            case '六': return 6;
            case '七': return 7;
            case '八': return 8;
            case '九': return 9;
            default: return -1;
        }
    }

    private static int dow(String s) {
        if (s == null || s.isEmpty()) return 0;
        char c = s.charAt(0);
        if (c >= '1' && c <= '7') return c - '0';
        switch (c) {
            case '一': return 1;
            case '二': return 2;
            case '三': return 3;
            case '四': return 4;
            case '五': return 5;
            case '六': return 6;
            case '日':
            case '天': return 7;
            default: return 0;
        }
    }

    private static Integer periodHour(String word) {
        if (word == null) return null;
        switch (word) {
            case "上午":
            case "早上":
            case "早晨":
            case "清晨": return 9;
            case "凌晨": return 6;
            case "中午": return 12;
            case "下午":
            case "傍晚": return 15;
            case "晚上":
            case "夜里":
            case "夜间": return 20;
            default: return null;
        }
    }

    private static int adjustHour(int hour, String period) {
        if (period == null) return hour;
        switch (period) {
            case "下午":
            case "傍晚":
            case "晚上":
            case "夜里":
            case "夜间":
                return hour < 12 ? hour + 12 : hour;
            case "中午":
                return hour < 11 ? hour + 12 : hour;
            case "凌晨":
                return hour == 12 ? 0 : hour;
            case "上午":
            case "早上":
            case "早晨":
            case "清晨":
                return hour == 12 ? 0 : hour;
            default:
                return hour;
        }
    }

    private static boolean isWeekend(LocalDate d) {
        DayOfWeek day = d.getDayOfWeek();
        return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY;
    }

    static Parsed parse(String input, ZonedDateTime now) {
        Parsed out = new Parsed();
        String work = normalize(input);
        if (work.isEmpty()) return out;
        out.reminderIntent = INTENT.matcher(work).find();

        boolean relativeSet = false;
        long relativeDue = 0;
        Matcher m = REL_MIN.matcher(work);
        if (m.find()) {
            String num = m.group(1);
            double value;
            try {
                value = num.matches("[0-9.]+") ? Double.parseDouble(num) : cnInt(num);
            } catch (Exception e) {
                value = 0;
            }
            if (value > 0) {
                relativeDue = now.plusSeconds(Math.round(value * 60)).toInstant().toEpochMilli();
                relativeSet = true;
                out.hasDate = true;
                out.hasTime = true;
                work = cut(work, m);
            }
        }
        if (!relativeSet) {
            m = REL_HOUR_HALF.matcher(work);
            if (m.find()) {
                int h = cnInt(m.group(1));
                if (h > 0) {
                    relativeDue = now.plusMinutes(h * 60L + 30).toInstant().toEpochMilli();
                    relativeSet = true;
                    out.hasDate = true;
                    out.hasTime = true;
                    work = cut(work, m);
                }
            }
        }
        if (!relativeSet) {
            m = REL_HALF.matcher(work);
            if (m.find()) {
                relativeDue = now.plusMinutes(30).toInstant().toEpochMilli();
                relativeSet = true;
                out.hasDate = true;
                out.hasTime = true;
                work = cut(work, m);
            }
        }
        if (!relativeSet) {
            m = REL_HOUR.matcher(work);
            if (m.find()) {
                String num = m.group(1);
                double value;
                try {
                    if ("半".equals(num)) value = 0.5;
                    else value = num.matches("[0-9.]+") ? Double.parseDouble(num) : cnInt(num);
                } catch (Exception e) {
                    value = 0;
                }
                if (value > 0) {
                    relativeDue = now.plusSeconds(Math.round(value * 3600)).toInstant().toEpochMilli();
                    relativeSet = true;
                    out.hasDate = true;
                    out.hasTime = true;
                    work = cut(work, m);
                }
            }
        }

        boolean dayOffsetSet = false;
        int dayOffset = 0;
        Integer defaultHour = null;
        if (!relativeSet) {
            m = REL_DAY.matcher(work);
            if (m.find()) {
                String token = m.group();
                switch (token) {
                    case "大后天": dayOffset = 3; break;
                    case "后天": dayOffset = 2; break;
                    case "明天":
                    case "明日": dayOffset = 1; break;
                    case "明晚": dayOffset = 1; defaultHour = 20; break;
                    case "明早": dayOffset = 1; defaultHour = 8; break;
                    case "今晚": dayOffset = 0; defaultHour = 20; break;
                    case "今早": dayOffset = 0; defaultHour = 8; break;
                    default: dayOffset = 0; break;
                }
                dayOffsetSet = true;
                out.hasDate = true;
                work = cut(work, m);
            }
        }

        boolean repeatFound = false;
        String repeat = NONE;
        Integer targetDow = null;
        if (!relativeSet) {
            m = REP_WEEK.matcher(work);
            if (m.find()) {
                repeat = WEEKLY;
                targetDow = dow(m.group(1));
                repeatFound = true;
                work = cut(work, m);
            }
            if (!repeatFound) {
                m = WORKDAYS.matcher(work);
                if (m.find()) {
                    repeat = WEEKDAYS;
                    repeatFound = true;
                    work = cut(work, m);
                }
            }
            if (!repeatFound) {
                m = DAILY_RE.matcher(work);
                if (m.find()) {
                    repeat = DAILY;
                    repeatFound = true;
                    work = cut(work, m);
                }
            }
            if (!repeatFound) {
                m = WEEKDAY.matcher(work);
                if (m.find()) {
                    targetDow = dow(m.group(2));
                    String prefix = m.group(1);
                    if ("下".equals(prefix)) dayOffset = 7;
                    else if ("下下".equals(prefix)) dayOffset = 14;
                    else dayOffset = 0;
                    dayOffsetSet = true;
                    out.hasDate = true;
                    work = cut(work, m);
                }
            }
        }

        boolean monthDaySet = false;
        int month = 0, day = 0, year = 0;
        boolean explicitYear = false;
        if (!relativeSet) {
            m = DATE.matcher(work);
            if (m.find()) {
                try {
                    month = Integer.parseInt(m.group(2));
                    day = Integer.parseInt(m.group(3));
                    if (m.group(1) != null) {
                        year = Integer.parseInt(m.group(1));
                        explicitYear = true;
                    }
                    LocalDate probe = explicitYear ? LocalDate.of(year, month, day) : LocalDate.of(2024, month, day);
                    if (month >= 1 && month <= 12 && day >= 1 && day <= probe.lengthOfMonth()) {
                        monthDaySet = true;
                        out.hasDate = true;
                        work = cut(work, m);
                    }
                } catch (Exception ignored) {
                    monthDaySet = false;
                }
            }
        }

        boolean hasExplicitTime = false;
        int hour = 9, minute = 0;
        if (!relativeSet) {
            m = TIME.matcher(work);
            while (m.find()) {
                int h;
                String hourText = m.group(2);
                try {
                    h = hourText.matches("\\d+") ? Integer.parseInt(hourText) : cnInt(hourText);
                } catch (Exception e) {
                    h = -1;
                }
                String minuteText = m.group(3);
                int min = 0;
                if ("半".equals(minuteText)) min = 30;
                else if (minuteText != null && !minuteText.isEmpty()) {
                    try {
                        min = minuteText.matches("\\d+") ? Integer.parseInt(minuteText) : cnInt(minuteText);
                    } catch (Exception e) {
                        min = -1;
                    }
                }
                if (h >= 0 && h <= 23 && min >= 0 && min <= 59) {
                    String period = m.group(1);
                    if (period == null) {
                        String before = work.substring(Math.max(0, m.start() - 2), m.start());
                        if (before.endsWith("上午") || before.endsWith("早上")) period = "上午";
                    }
                    h = adjustHour(h, period);
                    if (h == 24) h = 0;
                    if (h < 0 || h > 23) {
                        h = 9;
                        min = 0;
                    }
                    hour = h;
                    minute = min;
                    hasExplicitTime = true;
                    out.hasTime = true;
                    work = cut(work, m);
                    break;
                }
                work = cut(work, m);
                m = TIME.matcher(work);
            }
        }
        if (!relativeSet && !hasExplicitTime) {
            m = PERIOD.matcher(work);
            if (m.find()) {
                String word = m.group();
                Integer dh = periodHour(word);
                if (dh != null) {
                    defaultHour = dh;
                    out.hasTime = true;
                }
                work = cut(work, m);
            }
        }

        if (relativeSet) {
            out.dueAt = relativeDue;
        } else if (repeatFound || dayOffsetSet || monthDaySet || targetDow != null || hasExplicitTime || defaultHour != null) {
            int useHour = hasExplicitTime ? hour : (defaultHour != null ? defaultHour : 9);
            int useMinute = hasExplicitTime ? minute : 0;
            LocalDate base;
            boolean fixedDate = false;
            if (dayOffsetSet) {
                base = now.toLocalDate().plusDays(dayOffset);
                fixedDate = true;
            } else if (monthDaySet) {
                int useYear = explicitYear ? year : now.getYear();
                base = LocalDate.of(useYear, month, day);
                if (!explicitYear && base.isBefore(now.toLocalDate())) base = base.plusYears(1);
                fixedDate = true;
            } else if (targetDow != null) {
                DayOfWeek target = DayOfWeek.of(targetDow);
                LocalDate today = now.toLocalDate();
                LocalDate candidate;
                if (dayOffset >= 7) {
                    LocalDate weekStart = today.minusDays(today.getDayOfWeek().getValue() - 1);
                    candidate = weekStart.plusWeeks(dayOffset / 7).plusDays(targetDow - 1);
                } else {
                    candidate = today.with(TemporalAdjusters.nextOrSame(target));
                }
                base = candidate;
                fixedDate = true;
            } else {
                base = now.toLocalDate();
            }
            ZonedDateTime due = ZonedDateTime.of(base, LocalTime.of(useHour, useMinute), now.getZone());
            if (repeatFound) {
                int guard = 0;
                while (!due.isAfter(now) && guard++ < 400) {
                    switch (repeat) {
                        case DAILY: due = due.plusDays(1); break;
                        case WEEKLY: due = due.plusWeeks(1); break;
                        case WEEKDAYS:
                            due = due.plusDays(1);
                            while (isWeekend(due.toLocalDate())) due = due.plusDays(1);
                            break;
                        default: break;
                    }
                }
            } else if (!due.isAfter(now)) {
                if (monthDaySet) {
                    if (!explicitYear || due.toLocalDate().isEqual(now.toLocalDate())) {
                        due = explicitYear ? due.plusDays(1) : due.plusYears(1);
                    }
                } else if (dayOffsetSet) {
                    if (dayOffset == 0) due = due.plusDays(1);
                } else if (targetDow != null) {
                    due = due.plusWeeks(1);
                } else if (!fixedDate && (hasExplicitTime || defaultHour != null)) {
                    due = due.plusDays(1);
                }
            }
            if (due.isAfter(now) || dayOffsetSet || monthDaySet) {
                out.dueAt = due.toInstant().toEpochMilli();
                out.repeat = repeat;
            }
        }

        String title = work;
        title = HELP.matcher(title).replaceAll(" ");
        title = title.replaceAll("(?:请|麻烦)?(?:设置|设|定|创建|添加|加)?(?:一个|个)?(?:提醒我|提醒一下|提醒|闹钟)", " ");
        title = title.replaceAll("(?:记得|叫我|别忘了|别忘|记一下|记下|记着)", " ");
        title = title.replaceAll("^(?:待办|任务)[:：\\s]*", " ");
        title = title.replaceAll("\\s+", " ").trim();
        title = title.replaceAll("^[，。,.!！?？;；:：\\-\\s]+", "").replaceAll("[，。,.!！?？;；:：\\-\\s]+$", "");
        title = title.replaceAll("(?:吧|哦|啊|呀|呢)$", "").trim();
        if (title.isEmpty()) title = "提醒";
        if (title.length() > 80) title = title.substring(0, 80);
        out.title = title;
        return out;
    }

    static long nextOccurrence(long dueAt, String repeat, long now) {
        if (dueAt <= 0 || repeat == null || NONE.equals(repeat)) return 0;
        ZonedDateTime z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(dueAt), ZoneId.systemDefault());
        int guard = 0;
        do {
            switch (repeat) {
                case DAILY: z = z.plusDays(1); break;
                case WEEKLY: z = z.plusWeeks(1); break;
                case WEEKDAYS:
                    z = z.plusDays(1);
                    while (isWeekend(z.toLocalDate())) z = z.plusDays(1);
                    break;
                default: return 0;
            }
            guard++;
        } while (z.toInstant().toEpochMilli() <= now && guard < 400);
        return z.toInstant().toEpochMilli();
    }

    static String describe(long ms, ZonedDateTime now) {
        if (ms <= 0) return "未设置时间";
        ZonedDateTime t = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault());
        LocalDate d = t.toLocalDate();
        LocalDate today = now.toLocalDate();
        String day;
        if (d.equals(today)) day = "今天";
        else if (d.equals(today.plusDays(1))) day = "明天";
        else if (d.equals(today.plusDays(2))) day = "后天";
        else if (d.getYear() != today.getYear()) day = d.format(DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA));
        else day = d.format(DateTimeFormatter.ofPattern("M月d日", Locale.CHINA));
        return day + " " + String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute());
    }

    static String repeatLabel(String repeat) {
        if (DAILY.equals(repeat)) return "每天";
        if (WEEKLY.equals(repeat)) return "每周";
        if (WEEKDAYS.equals(repeat)) return "工作日";
        return "一次";
    }

    static String normalizeRepeat(String repeat) {
        if (DAILY.equals(repeat) || WEEKLY.equals(repeat) || WEEKDAYS.equals(repeat)) return repeat;
        return NONE;
    }
}
