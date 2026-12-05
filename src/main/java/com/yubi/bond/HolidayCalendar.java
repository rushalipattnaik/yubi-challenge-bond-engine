package com.yubi.bond;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;

/** Configurable calendar: weekend set + explicit dates + optional per-year rule. Immutable. */
public final class HolidayCalendar {
    public final String name;
    private final Set<DayOfWeek> weekend;
    private final Set<LocalDate> holidays;
    private final IntFunction<Set<LocalDate>> rule;

    public HolidayCalendar(String name, Set<DayOfWeek> weekend, Set<LocalDate> holidays, IntFunction<Set<LocalDate>> rule) {
        this.name = name;
        this.weekend = Set.copyOf(weekend);
        this.holidays = Set.copyOf(holidays);
        this.rule = rule;
    }

    public boolean isHoliday(LocalDate d) {
        return holidays.contains(d) || (rule != null && rule.apply(d.getYear()).contains(d));
    }

    public boolean isBusinessDay(LocalDate d) { return !weekend.contains(d.getDayOfWeek()) && !isHoliday(d); }

    public HolidayCalendar withHolidays(Collection<LocalDate> extra, String newName) {
        Set<LocalDate> all = new HashSet<>(holidays);
        all.addAll(extra);
        return new HolidayCalendar(newName != null ? newName : name + "+custom", weekend, all, rule);
    }

    // ---- built-in rules ----------------------------------------------------------------------
    private static final Set<DayOfWeek> SAT_SUN = Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
    private static final Map<Integer, Set<LocalDate>> US_CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, Set<LocalDate>> TARGET_CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, Set<LocalDate>> INDIA_CACHE = new ConcurrentHashMap<>();

    public static LocalDate easterSunday(int year) {
        int a = year % 19, b = year / 100, c = year % 100, d = b / 4, e = b % 4, f = (b + 8) / 25;
        int g = (b - f + 1) / 3, h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4;
        int l = (32 + 2 * e + 2 * i - h - k) % 7, m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31, day = (h + l - 7 * m + 114) % 31 + 1;
        return LocalDate.of(year, month, day);
    }

    private static LocalDate observed(LocalDate d) {
        if (d.getDayOfWeek() == DayOfWeek.SATURDAY) return d.minusDays(1);
        if (d.getDayOfWeek() == DayOfWeek.SUNDAY) return d.plusDays(1);
        return d;
    }

    private static LocalDate nth(int y, int m, DayOfWeek dow, int n) {
        return LocalDate.of(y, m, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, dow));
    }

    private static Set<LocalDate> usHolidays(int y) {
        return US_CACHE.computeIfAbsent(y, yy -> {
            Set<LocalDate> s = new TreeSet<>(Set.of(observed(LocalDate.of(yy, 1, 1)), nth(yy, 1, DayOfWeek.MONDAY, 3),
                    nth(yy, 2, DayOfWeek.MONDAY, 3), nth(yy, 5, DayOfWeek.MONDAY, -1), observed(LocalDate.of(yy, 7, 4)),
                    nth(yy, 9, DayOfWeek.MONDAY, 1), nth(yy, 10, DayOfWeek.MONDAY, 2), observed(LocalDate.of(yy, 11, 11)),
                    nth(yy, 11, DayOfWeek.THURSDAY, 4), observed(LocalDate.of(yy, 12, 25))));
            if (yy >= 2021) s.add(observed(LocalDate.of(yy, 6, 19)));
            return s;
        });
    }

    private static Set<LocalDate> targetHolidays(int y) {
        return TARGET_CACHE.computeIfAbsent(y, yy -> {
            LocalDate e = easterSunday(yy);
            return Set.of(LocalDate.of(yy, 1, 1), e.minusDays(2), e.plusDays(1), LocalDate.of(yy, 5, 1),
                    LocalDate.of(yy, 12, 25), LocalDate.of(yy, 12, 26));
        });
    }

    /** Simplified: fixed-date national holidays only (no lunar festivals). */
    private static Set<LocalDate> indiaHolidays(int y) {
        return INDIA_CACHE.computeIfAbsent(y, yy -> Set.of(LocalDate.of(yy, 1, 26), LocalDate.of(yy, 8, 15),
                LocalDate.of(yy, 10, 2), LocalDate.of(yy, 12, 25)));
    }

    public static final HolidayCalendar NONE = new HolidayCalendar("NONE", Set.of(), Set.of(), null);
    public static final HolidayCalendar WEEKEND = new HolidayCalendar("WEEKEND", SAT_SUN, Set.of(), null);
    public static final HolidayCalendar US = new HolidayCalendar("US", SAT_SUN, Set.of(), HolidayCalendar::usHolidays);
    public static final HolidayCalendar TARGET = new HolidayCalendar("TARGET", SAT_SUN, Set.of(), HolidayCalendar::targetHolidays);
    public static final HolidayCalendar INDIA = new HolidayCalendar("INDIA", SAT_SUN, Set.of(), HolidayCalendar::indiaHolidays);

    public static HolidayCalendar get(String name) {
        switch (name.trim().toUpperCase()) {
            case "NONE": return NONE;
            case "WEEKEND": return WEEKEND;
            case "US": return US;
            case "TARGET": return TARGET;
            case "INDIA": return INDIA;
            default: throw new IllegalArgumentException("Unknown calendar '" + name + "'; choose from NONE, WEEKEND, US, TARGET, INDIA");
        }
    }
}
