package com.yubi.bond;

import static com.yubi.bond.testkit.Check.isTrue;
import static com.yubi.bond.testkit.Check.near;
import static com.yubi.bond.testkit.Check.numEq;

import com.yubi.bond.Pricer.CashflowTable;
import com.yubi.bond.testkit.Prop;
import com.yubi.bond.testkit.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Random;

/**
 * Property-based proofs of financial invariants. A fixed seed drives every generator, so each run executes the
 * identical 150 examples per property.
 */
public class InvariantsTest {
    private static final int EXAMPLES = 150;
    private static final DayCount[] ALL_DCS = DayCount.values();
    private static final DayCount[] LEVEL_DCS = {DayCount.THIRTY_360_US, DayCount.THIRTY_E_360, DayCount.ACT_ACT_ISDA, DayCount.ACT_ACT_ICMA};
    private static final String[] CALS = {"NONE", "WEEKEND", "US", "TARGET", "INDIA"};
    private static final int[] FREQS = {1, 2, 4, 12};
    private static final int[] OFFSETS = {0, 0, 0, 1, 17, 45, 91, 119};

    record Case(Bond bond, LocalDate settle, BigDecimal y) { }

    private static LocalDate randomDate(Random r, LocalDate lo, LocalDate hi) {
        return LocalDate.ofEpochDay(lo.toEpochDay() + (long) r.nextInt((int) (hi.toEpochDay() - lo.toEpochDay() + 1)));
    }

    /** Random bond with stubs, holidays, every day count / roll rule; settlement and yield. */
    static Case genCase(Random r) {
        int freq = FREQS[r.nextInt(4)];
        int years = 1 + r.nextInt(freq == 12 ? 10 : 30);
        LocalDate issue = randomDate(r, LocalDate.of(2005, 1, 1), LocalDate.of(2035, 12, 31));
        LocalDate maturity = Conventions.addMonths(issue, 12 * years, false).plusDays(OFFSETS[r.nextInt(OFFSETS.length)]);
        Bond bond = new Bond.Builder("H").couponRate(BigDecimal.valueOf(r.nextInt(2001), 4)).frequency(freq)
                .issueDate(issue).maturityDate(maturity).dayCount(ALL_DCS[r.nextInt(ALL_DCS.length)])
                .bdc(BusinessDayConvention.values()[r.nextInt(4)]).calendar(HolidayCalendar.get(CALS[r.nextInt(CALS.length)]))
                .eom(r.nextBoolean()).stub(r.nextBoolean() ? "short" : "long").build();
        int span = (int) (maturity.toEpochDay() - issue.toEpochDay()) - 6;        // stay clear of the final-pay roll window
        LocalDate settle = issue.plusDays(r.nextInt(span + 1));
        return new Case(bond, settle, BigDecimal.valueOf(-200 + r.nextInt(3201), 4));   // -2% .. 30%
    }

    @Test public void dirtyEqualsCleanPlusAccrued() {
        Prop.forAll("dirty == clean + accrued", 101, EXAMPLES, InvariantsTest::genCase, c -> {
            CashflowTable t = Pricer.buildTable(c.bond(), c.settle());
            Pricer.PriceResult r = Pricer.priceDecimal(t, c.y());
            near(r.clean().add(r.accrued()), r.dirty(), "1e-40");
            BigDecimal sum = BigDecimal.ZERO;
            for (Pricer.CashflowPV cf : r.breakdown()) sum = sum.add(cf.pv());      // independent re-sum
            near(sum, r.dirty(), "1e-40");
            isTrue(r.accrued().signum() >= 0, "accrued >= 0");
            Pricer.FloatPrice fp = Pricer.priceFloat(t, c.y().doubleValue());
            isTrue(Math.abs(fp.clean() + fp.accrued() - fp.dirty()) < 1e-10 * Math.max(1.0, fp.dirty()), "float identity");
            isTrue(Pricer.checkParity(t, c.y()) < 1e-10, "double == BigDecimal");
        });
    }

    @Test public void priceYieldPriceRoundTrip() {
        Prop.forAll("price -> ytm -> price", 102, EXAMPLES, InvariantsTest::genCase, c -> {
            CashflowTable t = Pricer.buildTable(c.bond(), c.settle());
            BigDecimal clean = Pricer.priceDecimal(t, c.y()).clean();
            YieldSolver.SolveResult sol = YieldSolver.solve(t, clean.doubleValue());
            isTrue(Math.abs(Pricer.priceFloat(t, sol.ytm()).clean() - clean.doubleValue()) < 1e-10, "price round trip");
            BigDecimal yd = YieldSolver.refineDecimal(t, clean, sol.ytm());
            near(Pricer.priceDecimal(t, yd).clean(), clean, "1e-30");
            if (Risk.metrics(t, c.y().doubleValue()).modified() > 0.05) {            // yield identifiable from price
                isTrue(Math.abs(sol.ytm() - c.y().doubleValue()) < 1e-8, "yield recovered");
            }
        });
    }

    record ParCase(Bond bond, LocalDate settle, BigDecimal coupon) { }

    static ParCase genPar(Random r) {
        int freq = FREQS[r.nextInt(4)];
        int n = 1 + r.nextInt(freq == 12 ? 120 : 30 * freq);
        BigDecimal c = BigDecimal.valueOf(r.nextInt(2001), 4);
        LocalDate maturity = randomDate(r, LocalDate.of(2010, 1, 1), LocalDate.of(2050, 12, 31));
        int step = 12 / freq;
        LocalDate issue = Conventions.addMonths(maturity, -n * step, false);
        int j = 1 + r.nextInt(n);                                                     // remaining periods at settle
        Bond b = new Bond.Builder("P").couponRate(c).frequency(freq).issueDate(issue).maturityDate(maturity)
                .dayCount(LEVEL_DCS[r.nextInt(LEVEL_DCS.length)]).bdc(BusinessDayConvention.UNADJUSTED)
                .calendar(HolidayCalendar.NONE).build();
        return new ParCase(b, Conventions.addMonths(maturity, -j * step, false), c);
    }

    @Test public void parBondPricesAt100OnCouponDates() {
        Prop.forAll("coupon == ytm => clean == 100", 103, EXAMPLES, InvariantsTest::genPar, c -> {
            CashflowTable t = Pricer.buildTable(c.bond(), c.settle());
            isTrue(t.accrued.signum() == 0, "no accrued on a coupon date");
            near(Pricer.priceDecimal(t, c.coupon()).clean(), BigDecimal.valueOf(100), "1e-35");
            isTrue(Math.abs(Pricer.priceFloat(t, c.coupon().doubleValue()).clean() - 100.0) < 1e-9, "float par");
        });
    }

    record MonoCase(Case c, int y1Bps, int gapBps) { }

    @Test public void priceStrictlyDecreasingInYield() {
        Prop.forAll("strict monotonicity", 104, EXAMPLES,
                r -> new MonoCase(genCase(r), -200 + r.nextInt(2701), 1 + r.nextInt(500)), m -> {
                    CashflowTable t = Pricer.buildTable(m.c().bond(), m.c().settle());
                    BigDecimal y1 = BigDecimal.valueOf(m.y1Bps(), 4), y2 = BigDecimal.valueOf(m.y1Bps() + m.gapBps(), 4);
                    Pricer.PriceResult a = Pricer.priceDecimal(t, y1), b = Pricer.priceDecimal(t, y2);
                    isTrue(a.clean().compareTo(b.clean()) > 0 && a.dirty().compareTo(b.dirty()) > 0, "exact arithmetic");
                    isTrue(Pricer.dirtyFloat(t, y1.doubleValue()) > Pricer.dirtyFloat(t, y2.doubleValue()), "double agrees");
                });
    }

    @Test public void riskMeasuresAreSane() {
        Prop.forAll("duration/convexity/DV01", 105, EXAMPLES, InvariantsTest::genCase, c -> {
            CashflowTable t = Pricer.buildTable(c.bond(), c.settle());
            double y = c.y().doubleValue();
            Risk.RiskMetrics rk = Risk.metrics(t, y);
            double horizon = t.lastExponent() / t.m;
            isTrue(rk.macaulay() > 0 && rk.macaulay() <= horizon + 1e-9, "Macaulay is a weighted mean of cash-flow times");
            isTrue(rk.modified() > 0 && rk.convexity() > 0 && rk.dv01() > 0, "positive risk measures");
            double h = 1e-6;
            double num = (Pricer.dirtyFloat(t, y - h) - Pricer.dirtyFloat(t, y + h)) / (2 * h) * 1e-4;
            isTrue(Math.abs(rk.dv01() - num) <= 1e-6 * rk.dv01() + 1e-12, "DV01 matches finite difference");
        });
    }

    @Test public void zeroCouponAndCouponEquivalenceOfDirtyAtPar() {
        // a bond whose coupon equals the yield on a coupon date is worth exactly its redemption (regression guard)
        Bond b = Fixtures.edge(x -> x.couponRate("0.06"));
        CashflowTable t = Pricer.buildTable(b, Fixtures.ld(2025, 1, 15));
        numEq(Pricer.quantize(Pricer.priceDecimal(t, new BigDecimal("0.06")).dirty(), 20), new BigDecimal("100.00000000000000000000"));
    }
}
