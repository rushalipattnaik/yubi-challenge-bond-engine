package com.yubi.bond;

import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Day-count conventions, business-day adjustment, calendar arithmetic and the shared Decimal context.
 *
 * <ul>
 *   <li>Every year fraction is an exact {@link Frac}; floats never touch a convention.</li>
 *   <li>30/360 US = NASD bond basis: D1=31 -&gt; 30; D2=31 and D1=30 -&gt; D2=30.</li>
 *   <li>30E/360 = Eurobond basis: D1=min(D1,30), D2=min(D2,30).</li>
 *   <li>ACT/ACT ICMA is evaluated on a quasi-coupon grid anchored on a regular coupon date, so
 *       short and long stubs follow the ICMA rule.</li>
 * </ul>
 */
public final class Conventions {
    private Conventions() { }

    private static volatile MathContext decimalCtx = new MathContext(50, RoundingMode.HALF_EVEN);

    /** Shared explicit Decimal context (precision + rounding). Set once at start-up. */
    public static MathContext ctx() { return decimalCtx; }

    public static void setDecimalPrecision(int prec) {
        if (prec < 28) throw new IllegalArgumentException("Decimal precision must be >= 28 digits");
        decimalCtx = new MathContext(prec, RoundingMode.HALF_EVEN);
    }

    // ------------------------------------------------------------------ calendar arithmetic
    public static boolean isMonthEnd(LocalDate d) { return d.getDayOfMonth() == d.lengthOfMonth(); }

    /** Add n months (n may be negative), clamping to month end; eom keeps month-end anchors at month end. */
    public static LocalDate addMonths(LocalDate d, int n, boolean eom) {
        YearMonth ym = YearMonth.from(d).plusMonths(n);
        int last = ym.lengthOfMonth();
        int day = (eom && isMonthEnd(d)) ? last : Math.min(d.getDayOfMonth(), last);
        return ym.atDay(day);
    }

    public static LocalDate adjust(LocalDate d, BusinessDayConvention bdc, HolidayCalendar cal) {
        if (bdc == BusinessDayConvention.UNADJUSTED || cal.isBusinessDay(d)) return d;
        switch (bdc) {
            case FOLLOWING: return roll(d, +1, cal);
            case PRECEDING: return roll(d, -1, cal);
            default: {                                   // MODIFIED_FOLLOWING
                LocalDate fwd = roll(d, +1, cal);
                return fwd.getMonth() == d.getMonth() ? fwd : roll(d, -1, cal);
            }
        }
    }

    private static LocalDate roll(LocalDate start, int step, HolidayCalendar cal) {
        LocalDate cur = start;
        for (int i = 0; i < 60; i++) {
            cur = cur.plusDays(step);
            if (cal.isBusinessDay(cur)) return cur;
        }
        throw new IllegalArgumentException("No business day within 60 days of " + start + " in calendar " + cal.name);
    }

    // ------------------------------------------------------------------ day counts
    public static int days30360(LocalDate d1, LocalDate d2, DayCount dc) {
        int dd1 = d1.getDayOfMonth(), dd2 = d2.getDayOfMonth();
        if (dc == DayCount.THIRTY_360_US) {
            if (dd1 == 31) dd1 = 30;
            if (dd2 == 31 && dd1 == 30) dd2 = 30;
        } else if (dc == DayCount.THIRTY_E_360) {
            dd1 = Math.min(dd1, 30);
            dd2 = Math.min(dd2, 30);
        } else {
            throw new IllegalArgumentException(dc + " is not a 30/360 convention");
        }
        return 360 * (d2.getYear() - d1.getYear()) + 30 * (d2.getMonthValue() - d1.getMonthValue()) + (dd2 - dd1);
    }

    private static long days(LocalDate a, LocalDate b) { return b.toEpochDay() - a.toEpochDay(); }

    private static Frac actActIsda(LocalDate d1, LocalDate d2) {
        if (d1.getYear() == d2.getYear()) return Frac.of(days(d1, d2), d1.lengthOfYear());
        return Frac.of(days(d1, LocalDate.of(d1.getYear() + 1, 1, 1)), d1.lengthOfYear())
                .add(d2.getYear() - d1.getYear() - 1)
                .add(Frac.of(days(LocalDate.of(d2.getYear(), 1, 1), d2), d2.lengthOfYear()));
    }

    /**
     * Length of [d1, d2] in regular coupon periods (ICMA quasi-period rule): a regular period is exactly 1,
     * a short stub &lt; 1 and a long stub &gt; 1.
     */
    public static Frac icmaUnits(LocalDate d1, LocalDate d2, int freq, LocalDate anchor, boolean eom) {
        if (freq <= 0) throw new IllegalArgumentException("ICMA requires a positive coupon frequency");
        if (d2.isBefore(d1)) throw new IllegalArgumentException("d2 must not precede d1");
        if (d1.equals(d2)) return Frac.ZERO;
        final int step = 12 / freq;
        int months = (d1.getYear() - anchor.getYear()) * 12 + (d1.getMonthValue() - anchor.getMonthValue());
        int k = Math.floorDiv(months, step);
        while (!addMonths(anchor, (k + 1) * step, eom).isAfter(d1)) k++;
        while (addMonths(anchor, k * step, eom).isAfter(d1)) k--;
        Frac total = Frac.ZERO;
        LocalDate pos = d1;
        while (pos.isBefore(d2)) {
            LocalDate lo = addMonths(anchor, k * step, eom), hi = addMonths(anchor, (k + 1) * step, eom);
            LocalDate end = hi.isBefore(d2) ? hi : d2;
            total = total.add(Frac.of(days(pos, end), days(lo, hi)));
            pos = end;
            k++;
        }
        return total;
    }

    /** Exact year fraction. {@code freq} and {@code anchor} (a regular coupon date) are needed for ICMA only. */
    public static Frac yearFraction(LocalDate d1, LocalDate d2, DayCount dc, int freq, LocalDate anchor, boolean eom) {
        if (d2.isBefore(d1)) throw new IllegalArgumentException("d2 (" + d2 + ") precedes d1 (" + d1 + ")");
        switch (dc) {
            case THIRTY_360_US: case THIRTY_E_360: return Frac.of(days30360(d1, d2, dc), 360);
            case ACT_360: return Frac.of(days(d1, d2), 360);
            case ACT_365F: return Frac.of(days(d1, d2), 365);
            case ACT_ACT_ISDA: return actActIsda(d1, d2);
            case ACT_ACT_ICMA:
                if (freq <= 0 || anchor == null) throw new IllegalArgumentException("ACT/ACT ICMA needs freq and a regular-coupon anchor date");
                return icmaUnits(d1, d2, freq, anchor, eom).div(freq);
            default: throw new IllegalArgumentException("Unsupported day count " + dc);
        }
    }

    public static Frac yearFraction(LocalDate d1, LocalDate d2, DayCount dc) { return yearFraction(d1, d2, dc, 0, null, false); }
}
