package com.yubi.bond;

import static com.yubi.bond.Fixtures.D;
import static com.yubi.bond.Fixtures.edge;
import static com.yubi.bond.Fixtures.ld;
import static com.yubi.bond.Fixtures.zero;
import static com.yubi.bond.testkit.Check.close;
import static com.yubi.bond.testkit.Check.eq;
import static com.yubi.bond.testkit.Check.isTrue;
import static com.yubi.bond.testkit.Check.near;
import static com.yubi.bond.testkit.Check.numEq;
import static com.yubi.bond.testkit.Check.throwsEx;

import com.yubi.bond.Pricer.CashflowTable;
import com.yubi.bond.testkit.Test;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Leap years, holiday rolls, stubs, zero-coupon, negative / extreme yields, input validation. */
public class EdgeCasesTest {
    private static final MathContext MC = Conventions.ctx();

    private static List<LocalDate> ends(Bond b) {
        List<LocalDate> out = new ArrayList<>();
        for (Schedule.Period p : b.schedule().periods()) out.add(p.end());
        return out;
    }

    // ------------------------------------------------------------------ leap years
    @Test public void feb29MaturityGridAndParOnClampedDates() {
        Bond b = edge(x -> x.issueDate(ld(2023, 8, 29)).maturityDate(ld(2028, 2, 29)).dayCount(DayCount.ACT_ACT_ICMA).couponRate("0.035"));
        List<LocalDate> e = ends(b);
        isTrue(e.contains(ld(2027, 2, 28)) && e.contains(ld(2027, 8, 29)), "clamped Feb-28 and Aug-29");
        eq(ld(2028, 2, 29), e.get(e.size() - 1));
        for (Schedule.Period p : b.schedule().periods()) eq(Frac.ONE, p.units());
        for (LocalDate settle : new LocalDate[]{ld(2027, 2, 28), ld(2027, 8, 29)}) {
            near(Pricer.priceDecimal(Pricer.buildTable(b, settle), D("0.035")).clean(), BigDecimal.valueOf(100), "1e-35");
        }
    }

    @Test public void eomRuleKeepsMonthEndThroughLeapFebruary() {
        Bond b = edge(x -> x.issueDate(ld(2023, 8, 31)).maturityDate(ld(2028, 2, 29)).eom(true));
        List<LocalDate> e = ends(b);
        isTrue(e.contains(ld(2027, 8, 31)) && e.contains(ld(2027, 2, 28)) && e.contains(ld(2026, 8, 31)), "EOM grid " + e);
    }

    @Test public void leapDayAccrualIsdaAndIcma() {
        eq(Frac.of(31, 366), Conventions.yearFraction(ld(2024, 2, 29), ld(2024, 3, 31), DayCount.ACT_ACT_ISDA));
        Bond b = edge(x -> x.dayCount(DayCount.ACT_ACT_ICMA).issueDate(ld(2023, 7, 31)).maturityDate(ld(2026, 1, 31)).couponRate("0.05"));
        CashflowTable t = Pricer.buildTable(b, ld(2024, 2, 29));                      // settle ON the leap day
        near(t.accrued, D("2.5").multiply(BigDecimal.valueOf(29)).divide(BigDecimal.valueOf(182), MC), "1e-40");
    }

    @Test public void settlementOnLeapDayPricesConsistently() {
        CashflowTable t = Pricer.buildTable(edge(), ld(2024, 2, 29));
        close(Pricer.priceDecimal(t, D("0.04")).clean().doubleValue(), Pricer.priceFloat(t, 0.04).clean(), 1e-10);
    }

    // ------------------------------------------------------------------ holidays / rolls
    private static Bond holidayBond(BusinessDayConvention bdc) {
        return new Bond.Builder("H").couponRate("0.04").frequency(2).issueDate(ld(2022, 6, 25)).maturityDate(ld(2027, 12, 25))
                .dayCount(DayCount.THIRTY_360_US).bdc(bdc).calendar(HolidayCalendar.US).build();
    }

    @Test public void holidayMaturityRollChangesPaymentDateNotYieldMath() {
        Bond fol = holidayBond(BusinessDayConvention.FOLLOWING), mod = holidayBond(BusinessDayConvention.MODIFIED_FOLLOWING),
                pre = holidayBond(BusinessDayConvention.PRECEDING);
        eq(ld(2027, 12, 27), fol.schedule().finalPayDate());          // Sat 25th; Fri 24th is the observed holiday
        eq(ld(2027, 12, 27), mod.schedule().finalPayDate());
        eq(ld(2027, 12, 23), pre.schedule().finalPayDate());
        BigDecimal p1 = Pricer.priceDecimal(Pricer.buildTable(fol, ld(2026, 12, 3)), D("0.045")).clean();
        BigDecimal p2 = Pricer.priceDecimal(Pricer.buildTable(mod, ld(2026, 12, 3)), D("0.045")).clean();
        BigDecimal p3 = Pricer.priceDecimal(Pricer.buildTable(pre, ld(2026, 12, 3)), D("0.045")).clean();
        numEq(p1, p2);
        numEq(p2, p3);                                                // accrual & discounting use unadjusted dates
    }

    @Test public void goodFridayEasterMondayDoubleRoll() {
        Bond b = new Bond.Builder("G").couponRate("0.0175").frequency(1).issueDate(ld(2022, 3, 26)).maturityDate(ld(2027, 3, 26))
                .dayCount(DayCount.THIRTY_E_360).bdc(BusinessDayConvention.FOLLOWING).calendar(HolidayCalendar.TARGET).build();
        eq(ld(2027, 3, 30), b.schedule().finalPayDate());             // skips Good Friday, weekend, Easter Monday
    }

    @Test public void monthEndModifiedFollowingStaysInMonth() {
        Bond b = new Bond.Builder("M").couponRate("0.05").frequency(2).issueDate(ld(2024, 2, 29)).maturityDate(ld(2026, 8, 31))
                .dayCount(DayCount.THIRTY_360_US).bdc(BusinessDayConvention.MODIFIED_FOLLOWING).calendar(HolidayCalendar.WEEKEND).build();
        for (Schedule.Period p : b.schedule().periods()) eq(p.end().getMonth(), p.payDate().getMonth());
    }

    @Test public void settlingBetweenAccrualEndAndRolledPayDateIsHandled() {
        Bond b = holidayBond(BusinessDayConvention.FOLLOWING);
        CashflowTable t = Pricer.buildTable(b, ld(2027, 12, 25));      // coupon fully accrued, not yet paid
        eq(Frac.ONE, t.accrualFraction);
        eq(Frac.ZERO, t.exponents[0]);
        near(Pricer.priceDecimal(t, D("0.07")).dirty(), BigDecimal.valueOf(102), "1e-35");   // undiscounted final flow
    }

    @Test public void settlementOnCouponDateExcludesThatCoupon() {
        CashflowTable t = Pricer.buildTable(edge(), ld(2025, 1, 15));
        eq(0, t.accrued.signum());
        eq(8, t.size());
        eq(Frac.ONE, t.exponents[0]);
    }

    // ------------------------------------------------------------------ stubs
    @Test public void shortAndLongFirstStub() {
        Bond sh = edge(x -> x.issueDate(ld(2024, 4, 1))), lg = edge(x -> x.issueDate(ld(2024, 4, 1)).stub("long"));
        Schedule.Period s0 = sh.schedule().periods().get(0), l0 = lg.schedule().periods().get(0);
        isTrue(s0.units().compareTo(Frac.ONE) < 0 && l0.units().compareTo(Frac.ONE) > 0, "short < 1 < long");
        eq(sh.schedule().periods().get(1).end(), l0.end());
        eq(sh.schedule().periods().size() - 1, lg.schedule().periods().size());
    }

    @Test public void forwardScheduleShortAndLongLastStub() {
        java.util.function.Consumer<Bond.Builder> kw = x -> x.issueDate(ld(2024, 1, 10)).maturityDate(ld(2029, 4, 20))
                .firstCouponDate(ld(2024, 7, 10)).dayCount(DayCount.ACT_ACT_ICMA);
        Bond s = edge(kw), l = edge(x -> { kw.accept(x); x.stub("long"); });
        Schedule.Period ls = s.schedule().periods().get(s.schedule().periods().size() - 1);
        Schedule.Period ll = l.schedule().periods().get(l.schedule().periods().size() - 1);
        isTrue(ls.units().compareTo(Frac.ONE) < 0 && ll.units().compareTo(Frac.ONE) > 0, "last stub short vs long");
        BigDecimal expect = BigDecimal.valueOf(100).multiply(D("0.06"), MC).divide(BigDecimal.valueOf(2), MC).multiply(ls.units().toBigDecimal(MC), MC);
        numEq(ls.coupon(), expect);
    }

    @Test public void penultimateDateSchedule() {
        Bond b = edge(x -> x.issueDate(ld(2025, 2, 14)).maturityDate(ld(2030, 5, 20)).penultimateDate(ld(2029, 11, 14)));
        Schedule.Period last = b.schedule().periods().get(b.schedule().periods().size() - 1);
        eq(ld(2029, 11, 14), last.start());
        eq(ld(2030, 5, 20), last.end());
        isTrue(b.schedule().periods().get(0).units().compareTo(Frac.ONE) < 0, "short first stub");
    }

    @Test public void frequencyPeriodCounts() {
        int[][] cases = {{1, 5}, {2, 10}, {4, 20}, {12, 60}};
        for (int[] c : cases) eq(c[1], edge(x -> x.frequency(c[0])).schedule().periods().size());
    }

    @Test public void totalCouponEqualsRateTimesTermOnRegularSchedule() {
        BigDecimal total = BigDecimal.ZERO;
        for (Schedule.Period p : edge().schedule().periods()) total = total.add(p.coupon());
        numEq(total, BigDecimal.valueOf(30));                          // 100 * 6% * 5 years
    }

    // ------------------------------------------------------------------ zero-coupon
    @Test public void zeroCouponProperties() {
        Bond b = new Bond.Builder("Z").couponRate(BigDecimal.ZERO).frequency(0).issueDate(ld(2024, 1, 15)).maturityDate(ld(2029, 1, 15))
                .dayCount(DayCount.ACT_ACT_ISDA).bdc(BusinessDayConvention.UNADJUSTED).calendar(HolidayCalendar.NONE).yieldFrequency(2).build();
        CashflowTable t = Pricer.buildTable(b, ld(2025, 3, 3));
        Pricer.PriceResult r = Pricer.priceDecimal(t, D("0.05"));
        eq(1, b.schedule().periods().size());
        eq(0, r.accrued().signum());
        numEq(r.clean(), r.dirty());
        Frac yrs = Conventions.yearFraction(ld(2025, 3, 3), ld(2029, 1, 15), DayCount.ACT_ACT_ISDA);
        BigDecimal growth = BigMath.exp(BigMath.ln(D("1.025"), MC).multiply(yrs.mul(2).toBigDecimal(MC), MC), MC);
        near(r.clean().multiply(growth, MC), BigDecimal.valueOf(100), "1e-35");
        close(yrs.doubleValue(), Risk.metrics(t, 0.05).macaulay(), 1e-12);
        close(0.05, YieldSolver.solve(t, r.clean().doubleValue()).ytm(), 1e-12);
    }

    @Test public void zeroCouponIcmaFallsBackToIsda() {
        Bond b = zero(ld(2024, 1, 15), ld(2029, 1, 15), DayCount.ACT_ACT_ICMA);
        isTrue(Pricer.buildTable(b, ld(2025, 1, 15)).exponents[0].doubleValue() > 3.9, "about 4 years");
    }

    // ------------------------------------------------------------------ negative yields
    @Test public void negativeYieldsPriceAbovePar() {
        for (String ys : new String[]{"-0.0001", "-0.005", "-0.02", "-0.5"}) {
            CashflowTable t = Pricer.buildTable(edge(x -> x.couponRate("0.01").frequency(1)), ld(2025, 1, 15));
            Pricer.PriceResult r = Pricer.priceDecimal(t, D(ys));
            isTrue(r.clean().compareTo(BigDecimal.valueOf(100)) > 0, "premium at y=" + ys);       // coupon > yield
            YieldSolver.SolveResult sol = YieldSolver.solve(t, r.clean().doubleValue());
            isTrue(Math.abs(Pricer.priceFloat(t, sol.ytm()).clean() - r.clean().doubleValue()) <= 1e-10 * r.clean().doubleValue(), "price round trip");
            isTrue(Math.abs(sol.ytm() - Double.parseDouble(ys)) < 1e-9, "yield recovered at " + ys);
        }
    }

    @Test public void negativeYieldZeroCouponTradesAboveRedemption() {
        Bond b = zero(ld(2024, 1, 15), ld(2029, 1, 15), DayCount.ACT_365F);
        isTrue(Pricer.priceDecimal(Pricer.buildTable(b, ld(2024, 1, 15)), D("-0.002")).clean().compareTo(BigDecimal.valueOf(100)) > 0, "above 100");
    }

    @Test public void yieldAtOrBelowPoleIsRejected() {
        CashflowTable t = Pricer.buildTable(edge(), ld(2025, 1, 15));
        for (String y : new String[]{"-2", "-3"}) throwsEx(IllegalArgumentException.class, () -> Pricer.priceDecimal(t, D(y)));
        throwsEx(IllegalArgumentException.class, () -> Pricer.dirtyFloat(t, -2.0));
    }

    // ------------------------------------------------------------------ extreme yields / near maturity
    @Test public void solverNeverDivergesOnExtremeYields() {
        Bond b = edge(x -> x.frequency(1).maturityDate(ld(2054, 1, 15)).couponRate("0.04"));
        CashflowTable t = Pricer.buildTable(b, ld(2025, 1, 15));
        for (double y : new double[]{-0.9, -0.5, 0.0, 0.05, 1.0, 10.0, 100.0}) {
            double target = Pricer.dirtyFloat(t, y) - t.accruedF;
            YieldSolver.SolveResult s = YieldSolver.solve(t, target);
            isTrue(Math.abs(Pricer.priceFloat(t, s.ytm()).clean() - target) <= 1e-10 * Math.max(1.0, target), "price round trip at y=" + y);
            isTrue(Math.abs(s.ytm() - y) <= 1e-8 * Math.max(1.0, Math.abs(y)), "yield recovered at y=" + y + " got " + s.ytm());
        }
    }

    @Test public void nearMaturityOneDayToGo() {
        CashflowTable t = Pricer.buildTable(edge(), ld(2029, 1, 14));
        eq(1, t.size());
        isTrue(t.exponents[0].doubleValue() < 0.01, "tiny exponent");
        Pricer.PriceResult r = Pricer.priceDecimal(t, D("0.07"));
        YieldSolver.SolveResult s = YieldSolver.solve(t, r.clean().doubleValue());
        isTrue(Math.abs(Pricer.priceFloat(t, s.ytm()).clean() - r.clean().doubleValue()) < 1e-10, "price round trip");
        isTrue(r.dirty().doubleValue() > 100.0 && r.dirty().doubleValue() < 103.0, "dirty about 103");
    }

    @Test public void distressedBondDeepDiscountRoundTrip() {
        CashflowTable t = Pricer.buildTable(edge(x -> x.maturityDate(ld(2054, 1, 15)).couponRate("0.02")), ld(2025, 1, 15));
        Pricer.PriceResult r = Pricer.priceDecimal(t, D("0.35"));
        isTrue(r.clean().doubleValue() < 10, "deep discount");
        close(0.35, YieldSolver.solve(t, r.clean().doubleValue()).ytm(), 1e-9);
    }

    // ------------------------------------------------------------------ validation / config
    @Test public void invalidInputsAreRejected() {
        throwsEx(IllegalArgumentException.class, () -> edge(x -> x.frequency(3)).schedule());
        throwsEx(IllegalArgumentException.class, () -> edge(x -> x.issueDate(ld(2030, 1, 1))).schedule());
        throwsEx(IllegalArgumentException.class, () -> edge(x -> x.couponRate("-0.01")).schedule());
        throwsEx(IllegalArgumentException.class, () -> edge(x -> x.stub("medium")).schedule());
        throwsEx(IllegalArgumentException.class, () -> Pricer.buildTable(edge(), ld(2023, 12, 31)));      // before issue
        throwsEx(IllegalArgumentException.class, () -> Pricer.buildTable(edge(), ld(2029, 1, 15)));      // at maturity
        throwsEx(IllegalArgumentException.class, () -> edge(x -> x.issueDate(ld(2024, 1, 1)).maturityDate(ld(2026, 1, 1))
                .firstCouponDate(ld(2024, 7, 1)).penultimateDate(ld(2025, 7, 1))).schedule());
        throwsEx(YieldSolver.SolverException.class, () -> YieldSolver.solve(Pricer.buildTable(edge(), ld(2025, 1, 15)), Double.NaN));
    }

    @Test public void decimalPrecisionIsConfigurableAndRestorable() {
        CashflowTable t = Pricer.buildTable(edge(), ld(2025, 3, 15));
        try {
            Conventions.setDecimalPrecision(80);
            isTrue(Pricer.priceDecimal(t, D("0.0731")).dirty().precision() > 60, "more digits at precision 80");
            throwsEx(IllegalArgumentException.class, () -> Conventions.setDecimalPrecision(10));
        } finally {
            Conventions.setDecimalPrecision(50);
        }
    }

    @Test public void bigMathAccuracy() {
        BigDecimal x = D("1.0312345");
        near(BigMath.exp(BigMath.ln(x, MC), MC), x, "1e-45");
        near(BigMath.ln(BigDecimal.valueOf(2), MC), D("0.693147180559945309417232121458176568075500134360255"), "1e-48");
        near(BigMath.exp(BigDecimal.ONE, MC), D("2.71828182845904523536028747135266249775724709369996"), "1e-48");
        near(BigMath.exp(D("-123.456"), MC).multiply(BigMath.exp(D("123.456"), MC), MC), BigDecimal.ONE, "1e-45");
    }
}
