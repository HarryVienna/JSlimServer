package net.haraldkreuzer.jslimserver.core.i18n;

import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dates and times in the formats of the server settings (Perl: Slim::Utils::DateTime). The formats are read at each
 * call, so a change of the settings takes effect at once.
 * <p>
 * Unlike Perl: POSIX::strftime is replaced by {@link #strftime} (the conversions of the LMS formats, English names like
 * the C locale of the LMS on Windows).
 */
@Component
public class DateFormats {

    private static final Pattern DATE_LEADING_ZERO = Pattern.compile("\\|0*");
    private static final Pattern TIME_LEADING_ZERO = Pattern.compile("\\|0?(\\d+)");

    /**
     * A time of day split for showing (Perl: splitTime)
     *
     * @param pm null in the 24 hour format, else whether it is after noon
     */
    public record SplitTime(long hours, long minutes, Boolean pm) {
    }

    /**
     * The digits of a time of day (Perl: timeDigits — $h0, $h1, $m0, $m1, $p)
     *
     * @param amPm null in the 24 hour format, else "AM" or "PM"
     */
    public record TimeDigits(String h0, String h1, String m0, String m1, String amPm) {
    }

    /** A format to choose and how the LMS shows it in its choice (Perl: a key and its value in the lists below) */
    public record FormatChoice(String format, String shown) {
    }

    /** Perl: Slim::Utils::DateTime longDateFormats, in the order the settings offer them */
    public static final List<FormatChoice> LONG_DATE_FORMATS = choices(
            "%A, %B |%d, %Y", "WWWW, MMMM DD, YYYY", "%a, %b |%d, %Y", "WWW, MMM DD, YYYY",
            "%a, %b |%d, '%y", "WWW, MMM DD, 'YY", "%A, |%d %B %Y", "WWWW, DD MMMM YYYY",
            "%A, |%d. %B %Y", "WWWW, DD. MMMM YYYY", "%a, |%d %b %Y", "WWW, DD MMM YYYY",
            "%a, |%d. %b %Y", "WWW, DD. MMM YYYY", "%A |%d %B %Y", "WWWW DD MMMM YYYY",
            "%A |%d. %B %Y", "WWWW DD. MMMM YYYY", "%a |%d %b %Y", "WWW DD MMM YYYY",
            "%a |%d. %b %Y", "WWW DD. MMM YYYY", "%Y/%m/%d(%a)", "YYYY/MM/DD(WWW)",
            "%Y-%m-%d(%a)", "YYYY-MM-DD(WWW)", "%Y/%m/%d %A", "YYYY/MM/DD WWWW", "%Y-%m-%d %A", "YYYY-MM-DD WWWW");

    /** Perl: Slim::Utils::DateTime shortDateFormats */
    public static final List<FormatChoice> SHORT_DATE_FORMATS = choices(
            "%m/%d/%Y", "MM/DD/YYYY", "%m/%d/%y", "MM/DD/YY", "%m-%d-%Y", "MM-DD-YYYY", "%m-%d-%y", "MM-DD-YY",
            "%m.%d.%Y", "MM.DD.YYYY", "%m.%d.%y", "MM.DD.YY", "%d/%m/%Y", "DD/MM/YYYY", "%d/%m/%y", "DD/MM/YY",
            "%d-%m-%Y", "DD-MM-YYYY", "%d-%m-%y", "DD-MM-YY", "%d.%m.%Y", "DD.MM.YYYY", "%d.%m.%y", "DD.MM.YY",
            "%Y-%m-%d", "YYYY-MM-DD (ISO)", "%a |%m/%d", "WWW M/DD", "%a %d/|%m", "WWW DD/M", "%a %d.|%m", "WWW DD.M",
            "%Y/%m/%d", "YYYY/MM/DD");

    /** Perl: Slim::Utils::DateTime timeFormats */
    public static final List<FormatChoice> TIME_FORMATS = choices(
            "%I:%M:%S %p", "hh:mm:ss pm (12h)", "%I:%M %p", "hh:mm pm (12h)", "%H:%M:%S", "hh:mm:ss (24h)",
            "%H:%M", "hh:mm (24h)", "%H.%M.%S", "hh.mm.ss (24h)", "%H.%M", "hh.mm (24h)", "%H,%M,%S", "hh,mm,ss (24h)",
            "%H,%M", "hh,mm (24h)", "%Hh%M:%S", "hh'h'mm:ss (24h 03h00:00 15h00:00)",
            "%Hh%M", "hh'h'mm (24h 03h00 15h00)", "|%I:%M:%S %p", "h:mm:ss pm (12h)", "|%I:%M:%S", "h:mm:ss (12h)",
            "|%I:%M %p", "h:mm pm (12h)", "|%I:%M", "h:mm (12h)", "|%H:%M:%S", "h:mm:ss (24h)", "|%H:%M", "h:mm (24h)",
            "|%H.%M.%S", "h.mm.ss (24h)", "|%H.%M", "h.mm (24h)", "|%H,%M,%S", "h,mm,ss (24h)", "|%H,%M", "h,mm (24h)",
            "|%Hh%M:%S", "h'h'mm:ss (24h 3h00:00 15h00:00)", "|%Hh%M", "h'h'mm (24h 3h00 15h00)");

    private static List<FormatChoice> choices(String... formatsAndShown) {
        List<FormatChoice> choices = new ArrayList<>();
        for (int i = 0; i < formatsAndShown.length; i += 2)
            choices.add(new FormatChoice(formatsAndShown[i], formatsAndShown[i + 1]));
        return List.copyOf(choices);
    }

    private final Supplier<ServerSettings.Text> formats;

    public DateFormats(SettingsStore settings) {
        this.formats = () -> settings.get(ServerSettings.AREA).text();
    }

    /** Perl: longDateF($time, $format) — the date in this format, else the setting longdateFormat; null: now */
    public String longDate(Long epochSecond, String format) {
        if (format == null || format.isEmpty()) format = formats.get().longDate();
        return DATE_LEADING_ZERO.matcher(strftime(format, localtime(epochSecond))).replaceFirst("");
    }

    /** Perl: shortDateF($time, $format) — the date in this format, else the setting shortdateFormat; null: now */
    public String shortDate(Long epochSecond, String format) {
        if (format == null || format.isEmpty()) format = formats.get().shortDate();
        return DATE_LEADING_ZERO.matcher(strftime(format, localtime(epochSecond))).replaceFirst("");
    }

    /**
     * Perl: timeF($time, $format, $timeIsUTC) — the time in this format, else the setting timeFormat; null: now
     *
     * @param utc the time is shown in UTC (a duration since midnight), not in the local zone
     */
    public String time(Long epochSecond, String format, boolean utc) {
        if (format == null || format.isEmpty()) format = formats.get().time();
        long seconds = epochSecond == null || epochSecond == 0 ? now() : epochSecond;
        ZonedDateTime time = utc ? Instant.ofEpochSecond(seconds).atZone(ZoneOffset.UTC) : localtime(seconds);
        // remove leading zero if another digit follows
        String text = strftime(format, time);
        Matcher m = TIME_LEADING_ZERO.matcher(text);
        return m.find() ? text.substring(0, m.start()) + m.group(1) + text.substring(m.end()) : text;
    }

    /** Perl: secsToPrettyTime($secs) — seconds past midnight as "07:00" (24h) or " 7:00 AM" (12h) */
    public String prettyTime(long secondOfDay) {
        TimeDigits d = timeDigits(secondOfDay);
        String text = d.amPm() == null || !d.h0().equals("0") ? d.h0() : " ";
        text += d.h1() + ":" + d.m0() + d.m1();
        return d.amPm() != null ? text + " " + d.amPm() : text;
    }

    /** Perl: timeDigits($time) — the digits in the format of the setting timeFormat */
    public TimeDigits timeDigits(long secondOfDay) {
        SplitTime split = splitTime(secondOfDay, null);
        String h = (split.hours() < 10 ? "0" : "") + split.hours();
        String m = (split.minutes() < 10 ? "0" : "") + split.minutes();
        String amPm = split.pm() == null ? null : split.pm() ? "PM" : "AM";
        return new TimeDigits(h.substring(0, 1), h.substring(1, 2), m.substring(0, 1), m.substring(1, 2), amPm);
    }

    /**
     * Perl: splitTime($time, $twelveHour) — hours, minutes and after noon or not
     *
     * @param twelveHour the 12 hour format; null: as the setting timeFormat ({@link #hasAmPm})
     */
    public SplitTime splitTime(long secondOfDay, Boolean twelveHour) {
        if (twelveHour == null) twelveHour = hasAmPm();
        long h = secondOfDay / (60 * 60);
        long m = (secondOfDay - h * 60 * 60) / 60;
        Boolean pm = null;
        if (twelveHour) {
            pm = false;
            if (h > 11) {
                h -= 12;
                pm = true;
            }
            if (h == 0) h = 12;
        }
        return new SplitTime(h, m, pm);
    }

    /** Perl: hourMinToTime($h, $m, $p) — the reverse of splitTime(); pm null: the 24 hour format */
    public static long hourMinToTime(long h, long m, Boolean pm) {
        return ((((pm != null && pm ? 12 : 0) + h) * 60) + m) * 60;
    }

    /**
     * Perl: timeDigitsToTime($h0, $h1, $m0, $m1, $p) — the reverse of timeDigits(); pm null: the 24 hour format
     * (12am is midnight, 12pm is noon)
     */
    public static long timeDigitsToTime(long h0, long h1, long m0, long m1, Boolean pm) {
        long h = h0 * 10 + h1;
        long addHours = 0;
        if (pm != null) {
            // 12h - treat 12am as midnight and 12pm as noon
            if (h == 12) h = pm ? 12 : 0;
            else if (pm) addHours = 12;
        }
        return (((addHours + h) * 60) + (m0 * 10) + m1) * 60;
    }

    /** Perl: hasAmPm — the setting timeFormat =~ /(?:%p|%I)/ */
    public boolean hasAmPm() {
        String format = formats.get().time();
        return format != null && (format.contains("%p") || format.contains("%I"));
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    private static ZonedDateTime localtime(Long epochSecond) {
        long seconds = epochSecond == null || epochSecond == 0 ? now() : epochSecond;
        return Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault());
    }

    /** Perl: POSIX::strftime($format, @time) — the conversions used by the LMS date and time formats */
    static String strftime(String format, ZonedDateTime t) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < format.length(); i++) {
            char c = format.charAt(i);
            if (c != '%' || i + 1 >= format.length()) {
                sb.append(c);
                continue;
            }
            char conv = format.charAt(++i);
            switch (conv) {
                case 'A' -> sb.append(t.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH));
                case 'a' -> sb.append(t.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH));
                case 'B' -> sb.append(t.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH));
                case 'b', 'h' -> sb.append(t.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH));
                case 'd' -> sb.append(String.format("%02d", t.getDayOfMonth()));
                case 'e' -> sb.append(String.format("%2d", t.getDayOfMonth()));
                case 'm' -> sb.append(String.format("%02d", t.getMonthValue()));
                case 'Y' -> sb.append(t.getYear());
                case 'y' -> sb.append(String.format("%02d", t.getYear() % 100));
                case 'j' -> sb.append(String.format("%03d", t.getDayOfYear()));
                case 'H' -> sb.append(String.format("%02d", t.getHour()));
                case 'I' -> sb.append(String.format("%02d", t.getHour() % 12 == 0 ? 12 : t.getHour() % 12));
                case 'M' -> sb.append(String.format("%02d", t.getMinute()));
                case 'S' -> sb.append(String.format("%02d", t.getSecond()));
                case 'p' -> sb.append(t.getHour() < 12 ? "AM" : "PM");
                case '%' -> sb.append('%');
                default -> sb.append('%').append(conv);
            }
        }
        return sb.toString();
    }
}
