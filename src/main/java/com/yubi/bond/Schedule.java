package com.yubi.bond;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Cash-flow schedule: regular, short/long stub, zero-coupon.
 *
 * <p>Coupon cash flow per 100 nominal:
 * ICMA: {@code 100*c/f*units}; 30/360 US, 30E/360, ISDA: {@code 100*c/f} on regular periods and
 * {@code 100*c*yf} on stubs; ACT/360 and ACT/365F: {@code 100*c*yf} (actual-day coupons).
 * Accrual dates are unadjusted; only payment dates roll. Stubs: backward from maturity (first period is the stub),
 * forward from {@code firstCouponDate} (last period is the stub), or backward from {@code penultimateDate}.
 */
public record Schedule(List<Period> periods, int frequency, DayCount dayCount, LocalDate anchor, boolean eom,
                       BigDecimal redemption) {

    public static final int[] VALID_FREQUENCIES = {0, 1, 2, 4, 12};

    /** One accrual period. {@code units} is its length in regular coupon periods (1 = regular). */
    public record Period(LocalDate start, LocalDate end, LocalDate payDate, BigDecimal coupon, Frac units) {
        public boolean isStub() { return !units.equals(Frac.ONE); }
    }

    public LocalDate finalPayDate() { return periods.get(periods.size() - 1).payDate(); }

    private static BigDecimal couponAmount(BigDecimal rate, DayCount dc, int freq, LocalDate start, LocalDate end,
                                           Frac units, LocalDate anchor, boolean eom) {
        MathContext mc = Conventions.ctx();
        BigDecimal hundred = BigDecimal.valueOf(100);
        if (dc == DayCount.ACT_ACT_ICMA) {
            return hundred.multiply(rate, mc).divide(BigDecimal.valueOf(freq), mc).multiply(units.toBigDecimal(mc), mc);
        }
        boolean levelFamily = dc == DayCount.THIRTY_360_US || dc == DayCount.THIRTY_E_360 || dc == DayCount.ACT_ACT_ISDA;
        if (levelFamily && units.equals(Frac.ONE)) {
            return hundred.multiply(rate, mc).divide(BigDecimal.valueOf(freq), mc);
        }
        Frac yf = Conventions.yearFraction(start, end, dc, freq, anchor, eom);
        return hundred.multiply(rate, mc).multiply(yf.toBigDecimal(mc), mc);
    }

    public static Schedule build(Bond b) {
        boolean freqOk = false;
        for (int f : VALID_FREQUENCIES) freqOk |= (f == b.frequency);
        if (!freqOk) throw new IllegalArgumentException("frequency must be one of 0, 1, 2, 4, 12, got " + b.frequency);
        if (b.issueDate == null || b.maturityDate == null) throw new IllegalArgumentException("issue and maturity dates are required");
        if (!b.issueDate.isBefore(b.maturityDate)) throw new IllegalArgumentException("issue date must precede maturity");
        if (b.couponRate.signum() < 0) throw new IllegalArgumentException("coupon rate must be >= 0");
        if (!b.stub.equals("short") && !b.stub.equals("long")) throw new IllegalArgumentException("stub must be 'short' or 'long'");
        if (b.firstCouponDate != null && b.penultimateDate != null) {
            throw new IllegalArgumentException("give firstCouponDate or penultimateDate, not both");
        }
        final LocalDate issue = b.issueDate, maturity = b.maturityDate;
        final boolean eom = b.eom;

        if (b.frequency == 0) {                                   // zero-coupon: one redemption cash flow
            Period p = new Period(issue, maturity, Conventions.adjust(maturity, b.bdc, b.calendar), BigDecimal.ZERO, Frac.ONE);
            return new Schedule(List.of(p), 0, b.dayCount, maturity, eom, b.redemption);
        }

        final int step = 12 / b.frequency;
        final LocalDate anchor;
        List<LocalDate> ends = new ArrayList<>();
        if (b.firstCouponDate != null) {
            LocalDate first = b.firstCouponDate;
            if (!(issue.isBefore(first) && !first.isAfter(maturity))) throw new IllegalArgumentException("firstCouponDate must lie in (issue, maturity]");
            anchor = first;
            for (int k = 0; ; k++) {
                LocalDate d = Conventions.addMonths(first, k * step, eom);
                if (!d.isBefore(maturity)) break;
                ends.add(d);
            }
            ends.add(maturity);
            if (b.stub.equals("long") && ends.size() >= 3
                    && Conventions.icmaUnits(ends.get(ends.size() - 2), maturity, b.frequency, anchor, eom).compareTo(Frac.ONE) < 0) {
                ends.remove(ends.size() - 2);                      // merge short last stub into previous period
            }
        } else {
            anchor = b.penultimateDate != null ? b.penultimateDate : maturity;
            if (b.penultimateDate != null && !(issue.isBefore(anchor) && anchor.isBefore(maturity))) {
                throw new IllegalArgumentException("penultimateDate must lie in (issue, maturity)");
            }
            for (int k = 0; ; k++) {
                LocalDate d = Conventions.addMonths(anchor, -k * step, eom);
                if (!d.isAfter(issue)) break;
                ends.add(d);
            }
            Collections.reverse(ends);
            if (b.penultimateDate != null) {
                ends.add(maturity);
            } else if (b.stub.equals("long") && ends.size() >= 2
                    && !Conventions.addMonths(ends.get(0), -step, eom).equals(issue)) {
                ends.remove(0);                                    // merge short first stub into next period
            }
        }

        List<Period> periods = new ArrayList<>();
        LocalDate start = issue;
        for (LocalDate end : ends) {
            Frac units = Conventions.icmaUnits(start, end, b.frequency, anchor, eom);
            BigDecimal cpn = couponAmount(b.couponRate, b.dayCount, b.frequency, start, end, units, anchor, eom);
            periods.add(new Period(start, end, Conventions.adjust(end, b.bdc, b.calendar), cpn, units));
            start = end;
        }
        return new Schedule(List.copyOf(periods), b.frequency, b.dayCount, anchor, eom, b.redemption);
    }
}
