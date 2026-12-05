package com.yubi.bond;

import static com.yubi.bond.Fixtures.ld;
import static com.yubi.bond.testkit.Check.eq;
import static com.yubi.bond.testkit.Check.isTrue;
import static com.yubi.bond.testkit.Check.throwsEx;

import com.yubi.bond.testkit.Test;
import java.time.LocalDate;
import java.util.List;

/** Day counts, business-day rolls, calendars. */
public class ConventionsTest {
    @Test public void thirty360UsBondBasis() {
        eq(29, Conventions.days30360(ld(2024, 1, 31), ld(2024, 2, 29), DayCount.THIRTY_360_US));
        eq(60, Conventions.days30360(ld(2024, 1, 30), ld(2024, 3, 31), DayCount.THIRTY_360_US));   // D2 31 -> 30
        eq(76, Conventions.days30360(ld(2024, 1, 15), ld(2024, 3, 31), DayCount.THIRTY_360_US));   // D2 stays 31
        eq(60, Conventions.days30360(ld(2024, 1, 31), ld(2024, 3, 31), DayCount.THIRTY_360_US));
    }

    @Test public void thirtyEEurobond() {
        eq(75, Conventions.days30360(ld(2024, 1, 15), ld(2024, 3, 31), DayCount.THIRTY_E_360));    // both capped
        eq(60, Conventions.days30360(ld(2024, 1, 31), ld(2024, 3, 31), DayCount.THIRTY_E_360));
        eq(Frac.ONE, Conventions.yearFraction(ld(2024, 1, 1), ld(2025, 1, 1), DayCount.THIRTY_E_360));
    }

    @Test public void act360And365Fixed() {
        eq(Frac.of(60, 360), Conventions.yearFraction(ld(2024, 1, 1), ld(2024, 3, 1), DayCount.ACT_360));
        eq(Frac.of(366, 365), Conventions.yearFraction(ld(2024, 1, 1), ld(2025, 1, 1), DayCount.ACT_365F));
    }

    @Test public void actActIsdaSplitsByCalendarYear() {
        eq(Frac.of(184, 365).add(Frac.of(182, 366)), Conventions.yearFraction(ld(2023, 7, 1), ld(2024, 7, 1), DayCount.ACT_ACT_ISDA));
        eq(Frac.of(29, 366), Conventions.yearFraction(ld(2024, 2, 1), ld(2024, 3, 1), DayCount.ACT_ACT_ISDA));
        eq(Frac.of(3), Conventions.yearFraction(ld(2022, 1, 1), ld(2025, 1, 1), DayCount.ACT_ACT_ISDA));
    }

    @Test public void actActIcmaRegularAndStub() {
        LocalDate anchor = ld(2024, 7, 15);
        eq(Frac.of(1, 2), Conventions.yearFraction(ld(2024, 1, 15), anchor, DayCount.ACT_ACT_ICMA, 2, anchor, false));
        eq(Frac.of(1, 4), Conventions.yearFraction(ld(2024, 1, 15), ld(2024, 4, 15), DayCount.ACT_ACT_ICMA, 2, anchor, false));
        LocalDate a2 = ld(2024, 10, 1);                                // 9 months on a semi-annual grid = 1 + 91/183
        eq(Frac.ONE.add(Frac.of(91, 183)), Conventions.icmaUnits(ld(2024, 1, 1), a2, 2, a2, false));
        isTrue(Conventions.icmaUnits(ld(2024, 5, 1), a2, 2, a2, false).compareTo(Frac.ONE) < 0, "short stub < 1");
        throwsEx(IllegalArgumentException.class, () -> Conventions.yearFraction(ld(2024, 1, 1), ld(2024, 2, 1), DayCount.ACT_ACT_ICMA));
    }

    @Test public void yearFractionRejectsReversedDates() {
        throwsEx(IllegalArgumentException.class, () -> Conventions.yearFraction(ld(2024, 2, 1), ld(2024, 1, 1), DayCount.ACT_360));
    }

    @Test public void businessDayConventions() {
        LocalDate sat = ld(2024, 8, 31);                               // Saturday, month-end
        HolidayCalendar w = HolidayCalendar.WEEKEND;
        eq(ld(2024, 9, 2), Conventions.adjust(sat, BusinessDayConvention.FOLLOWING, w));
        eq(ld(2024, 8, 30), Conventions.adjust(sat, BusinessDayConvention.PRECEDING, w));
        eq(ld(2024, 8, 30), Conventions.adjust(sat, BusinessDayConvention.MODIFIED_FOLLOWING, w));   // would cross month
        eq(ld(2024, 8, 19), Conventions.adjust(ld(2024, 8, 17), BusinessDayConvention.MODIFIED_FOLLOWING, w));
        eq(sat, Conventions.adjust(sat, BusinessDayConvention.UNADJUSTED, w));
        eq(sat, Conventions.adjust(sat, BusinessDayConvention.FOLLOWING, HolidayCalendar.NONE));
    }

    @Test public void calendarsAndCustomHolidays() {
        HolidayCalendar us = HolidayCalendar.get("US"), target = HolidayCalendar.get("TARGET");
        eq(ld(2027, 3, 28), HolidayCalendar.easterSunday(2027));
        eq(ld(2024, 3, 31), HolidayCalendar.easterSunday(2024));
        isTrue(target.isHoliday(ld(2027, 3, 26)) && target.isHoliday(ld(2027, 3, 29)), "Good Friday & Easter Monday");
        isTrue(us.isHoliday(ld(2026, 11, 26)), "Thanksgiving");
        isTrue(us.isHoliday(ld(2026, 7, 3)), "Jul-4 on Saturday observed Friday");
        isTrue(!us.isBusinessDay(ld(2026, 7, 4)), "Saturday");
        HolidayCalendar custom = HolidayCalendar.WEEKEND.withHolidays(List.of(ld(2025, 3, 5)), null);
        eq(ld(2025, 3, 6), Conventions.adjust(ld(2025, 3, 5), BusinessDayConvention.FOLLOWING, custom));
        eq(ld(2025, 3, 5), Conventions.adjust(ld(2025, 3, 5), BusinessDayConvention.FOLLOWING, HolidayCalendar.WEEKEND));
        throwsEx(IllegalArgumentException.class, () -> HolidayCalendar.get("MARS"));
    }

    @Test public void addMonthsClampAndEom() {
        eq(ld(2025, 2, 28), Conventions.addMonths(ld(2024, 2, 29), 12, false));
        eq(ld(2024, 2, 29), Conventions.addMonths(ld(2024, 1, 31), 1, false));
        eq(ld(2025, 8, 31), Conventions.addMonths(ld(2025, 2, 28), 6, true));
        eq(ld(2025, 8, 28), Conventions.addMonths(ld(2025, 2, 28), 6, false));
        eq(ld(2023, 12, 15), Conventions.addMonths(ld(2025, 3, 15), -15, false));
    }

    @Test public void parsers() {
        eq(DayCount.ACT_ACT_ICMA, DayCount.parse("Act/Act (ICMA)"));
        eq(DayCount.THIRTY_360_US, DayCount.parse("30/360"));
        eq(DayCount.THIRTY_E_360, DayCount.parse("Eurobond"));
        eq(DayCount.ACT_365F, DayCount.parse("actual/365 fixed"));
        eq(BusinessDayConvention.MODIFIED_FOLLOWING, BusinessDayConvention.parse("Modified Following"));
        throwsEx(IllegalArgumentException.class, () -> DayCount.parse("ACT/999"));
        throwsEx(IllegalArgumentException.class, () -> BusinessDayConvention.parse("sideways"));
    }

    @Test public void fracArithmeticIsExact() {
        eq(Frac.of(1, 2), Frac.of(1, 3).add(Frac.of(1, 6)));
        eq(Frac.of(-1, 2), Frac.of(1, -2));
        eq(3L, Frac.of(7, 2).floor().longValue());
        eq(-4L, Frac.of(-7, 2).floor().longValue());
        eq(Frac.of(1, 8), Frac.fromDouble(0.125));
        isTrue(Frac.of(1, 3).compareTo(Frac.of(1, 2)) < 0, "ordering");
    }
}
