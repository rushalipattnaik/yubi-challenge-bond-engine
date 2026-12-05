package com.yubi.bond;

import static com.yubi.bond.Fixtures.D;
import static com.yubi.bond.Fixtures.ld;
import static com.yubi.bond.Fixtures.semi;
import static com.yubi.bond.testkit.Check.close;
import static com.yubi.bond.testkit.Check.eq;
import static com.yubi.bond.testkit.Check.isTrue;
import static com.yubi.bond.testkit.Check.near;
import static com.yubi.bond.testkit.Check.throwsEx;

import com.yubi.bond.Elasticity.Cohort;
import com.yubi.bond.Elasticity.LinearDemand;
import com.yubi.bond.Elasticity.LogLinearDemand;
import com.yubi.bond.Elasticity.YieldSpreadDemand;
import com.yubi.bond.Pricer.CashflowTable;
import com.yubi.bond.YieldSolver.Method;
import com.yubi.bond.YieldSolver.Options;
import com.yubi.bond.YieldSolver.SolverException;
import com.yubi.bond.testkit.Test;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pricing vs independent references, parity, solver, risk, vectorized engine, elasticity. */
public class PricingTest {
    private static final MathContext MC = Conventions.ctx();

    private static CashflowTable mid() { return Pricer.buildTable(semi(), ld(2025, 3, 15)); }

    /** Textbook annuity formula (independent of the engine). */
    private static BigDecimal referencePrice(String c, String y, int m, int n) {
        BigDecimal i = new BigDecimal(y).divide(BigDecimal.valueOf(m), MC);
        BigDecimal cpn = BigDecimal.valueOf(100).multiply(new BigDecimal(c)).divide(BigDecimal.valueOf(m), MC);
        BigDecimal v = BigDecimal.ONE.divide(BigDecimal.ONE.add(i).pow(n, MC), MC);
        return cpn.multiply(BigDecimal.ONE.subtract(v), MC).divide(i, MC).add(BigDecimal.valueOf(100).multiply(v, MC), MC);
    }

    @Test public void textbookPriceOnCouponDate() {
        CashflowTable t = Pricer.buildTable(semi(), ld(2024, 1, 15));
        Pricer.PriceResult r = Pricer.priceDecimal(t, D("0.06"));
        near(r.clean(), referencePrice("0.05", "0.06", 2, 20), "1e-40");
        eq(D("92.5613"), Pricer.quantize(r.clean(), 4));
        eq(0, r.accrued().signum());
    }

    @Test public void accruedInterest30360() {
        Pricer.PriceResult r = Pricer.priceDecimal(Pricer.buildTable(semi(), ld(2025, 3, 15)), D("0.05"));   // 60 days after 2025-01-15
        near(r.accrued(), BigDecimal.valueOf(100).multiply(D("0.05")).multiply(BigDecimal.valueOf(60)).divide(BigDecimal.valueOf(360), MC), "1e-40");
    }

    @Test public void accruedActActIcmaUsesActualDays() {
        CashflowTable t = Pricer.buildTable(semi(b -> b.dayCount(DayCount.ACT_ACT_ICMA)), ld(2025, 3, 15));   // 59 of 181 days
        near(t.accrued, D("2.5").multiply(BigDecimal.valueOf(59)).divide(BigDecimal.valueOf(181), MC), "1e-40");
    }

    @Test public void dirtyEqualsCleanPlusAccruedAndBreakdownSums() {
        Pricer.PriceResult r = Pricer.priceDecimal(mid(), D("0.0731"));
        near(r.clean().add(r.accrued()), r.dirty(), "1e-40");
        BigDecimal sum = BigDecimal.ZERO;
        for (Pricer.CashflowPV cf : r.breakdown()) sum = sum.add(cf.pv());
        near(sum, r.dirty(), "1e-40");
        Pricer.FloatPrice fp = Pricer.priceFloat(mid(), 0.0731);
        close(fp.dirty(), fp.clean() + fp.accrued(), 1e-12);
    }

    @Test public void zeroCouponClosedForm() {
        Bond b = Fixtures.zero(ld(2025, 7, 1), ld(2028, 7, 1), DayCount.ACT_365F);
        CashflowTable t = Pricer.buildTable(b, ld(2026, 7, 1));
        Pricer.PriceResult r = Pricer.priceDecimal(t, D("0.094"));
        BigDecimal factor = BigMath.exp(BigMath.ln(D("1.094"), MC).multiply(BigDecimal.valueOf(731)).divide(BigDecimal.valueOf(365), MC), MC);
        near(r.clean(), BigDecimal.valueOf(100).divide(factor, MC), "1e-40");
        eq(0, r.accrued().signum());
        eq(r.clean(), r.dirty());
    }

    @Test public void quoteRoundingIsExplicit() {
        Pricer.PriceResult r = Pricer.priceDecimal(mid(), D("0.0731"));
        BigDecimal[] q = r.quoted(6);
        eq(6, q[0].scale());
        isTrue(q[0].add(q[2]).subtract(q[1]).abs().compareTo(D("0.000002")) <= 0, "rounded quotes consistent");
    }

    @Test public void parityDoubleVsBigDecimalAcrossSamplePortfolio() throws Exception {
        List<Main.Row> rows = Main.loadBonds(Paths.get("data/sample_bonds.csv"));
        isTrue(rows.size() >= 25, "need 25+ bonds");
        for (Main.Row row : rows) {
            CashflowTable t = Pricer.buildTable(row.bond(), row.settle());
            BigDecimal y = row.ytm() != null ? row.ytm() : D("0.05");
            isTrue(Pricer.checkParity(t, y) < 1e-10, row.bond().bondId);
        }
    }

    @Test public void samplePortfolioIsDiverse() throws Exception {
        List<Main.Row> rows = Main.loadBonds(Paths.get("data/sample_bonds.csv"));
        Set<DayCount> dcs = new HashSet<>();
        Set<Integer> freqs = new HashSet<>();
        boolean longStub = false, firstCpn = false, negative = false;
        for (Main.Row r : rows) {
            dcs.add(r.bond().dayCount);
            freqs.add(r.bond().frequency);
            longStub |= r.bond().stub.equals("long");
            firstCpn |= r.bond().firstCouponDate != null;
            negative |= r.ytm() != null && r.ytm().signum() < 0;
        }
        eq(6, dcs.size());
        eq(Set.of(0, 1, 2, 4, 12), freqs);
        isTrue(longStub && firstCpn && negative, "stubs and negative yields present");
    }

    // ------------------------------------------------------------------ yield solver
    @Test public void solverRecoversYield() {
        double clean = Pricer.priceDecimal(mid(), D("0.0731")).clean().doubleValue();
        YieldSolver.SolveResult s = YieldSolver.solve(mid(), clean);
        close(0.0731, s.ytm(), 1e-12);
        eq("newton", s.method());
        isTrue(!s.fellBack(), "no fallback");
    }

    @Test public void allMethodsAgree() {
        double clean = Pricer.priceDecimal(mid(), D("0.0731")).clean().doubleValue();
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (Method m : Method.values()) {
            double y = YieldSolver.solve(mid(), clean, Options.DEFAULT.withMethod(m)).ytm();
            lo = Math.min(lo, y);
            hi = Math.max(hi, y);
        }
        isTrue(hi - lo < 1e-11, "methods disagree by " + (hi - lo));
    }

    @Test public void forcedFallbackUsesBrent() {
        double clean = Pricer.priceDecimal(mid(), D("0.0731")).clean().doubleValue();
        YieldSolver.SolveResult s = YieldSolver.solve(mid(), clean, Options.DEFAULT.withMaxNewton(0));
        isTrue(s.fellBack() && (s.method().equals("brent") || s.method().equals("bisection")), "fallback used");
        close(0.0731, s.ytm(), 1e-11);
    }

    @Test public void solverRobustToTerribleGuesses() {
        double clean = Pricer.priceDecimal(mid(), D("0.0731")).clean().doubleValue();
        for (double g : new double[]{-0.9, -0.01, 0.0, 5.0, 500.0}) {
            close(0.0731, YieldSolver.solve(mid(), clean, Options.DEFAULT.withGuess(g)).ytm(), 1e-10);
        }
    }

    @Test public void unattainablePriceRaises() {
        throwsEx(SolverException.class, () -> YieldSolver.solve(mid(), -5.0));
        throwsEx(SolverException.class, () -> YieldSolver.solve(mid(), 1e300));
    }

    @Test public void decimalRefinementReachesHighPrecision() {
        BigDecimal clean = Pricer.priceDecimal(mid(), D("0.0731")).clean();
        BigDecimal y = YieldSolver.refineDecimal(mid(), clean, YieldSolver.solve(mid(), clean.doubleValue()).ytm());
        near(y, D("0.0731"), "1e-35");
    }

    // ------------------------------------------------------------------ risk
    @Test public void riskZeroCouponClosedForms() {
        Bond b = Fixtures.zero(ld(2025, 7, 1), ld(2030, 7, 1), DayCount.ACT_ACT_ISDA);
        CashflowTable t = Pricer.buildTable(b, ld(2025, 7, 1));
        double T = t.exponents[0].doubleValue();
        Risk.RiskMetrics rk = Risk.metrics(t, 0.05);
        close(T, rk.macaulay(), 1e-12);
        close(T / 1.05, rk.modified(), 1e-12);
        close(T * (T + 1) / (1.05 * 1.05), rk.convexity(), 1e-10);
    }

    @Test public void riskMatchesFiniteDifferences() {
        CashflowTable t = mid();
        double y = 0.0731, h = 1e-6;
        Risk.RiskMetrics rk = Risk.metrics(t, y);
        double dv01Num = (Pricer.dirtyFloat(t, y - h) - Pricer.dirtyFloat(t, y + h)) / (2 * h) * 1e-4;
        isTrue(Math.abs(rk.dv01() - dv01Num) / rk.dv01() < 1e-7, "DV01 vs finite difference");
        double h2 = 1e-4, p = Pricer.dirtyFloat(t, y);
        double cxNum = (Pricer.dirtyFloat(t, y + h2) + Pricer.dirtyFloat(t, y - h2) - 2 * p) / (h2 * h2) / p;
        isTrue(Math.abs(rk.convexity() - cxNum) / rk.convexity() < 1e-5, "convexity vs second difference");
        close(rk.modified(), rk.dv01() * 1e4 / rk.dirty(), 1e-12);
    }

    @Test public void taylorEstimateTracksRepricing() {
        CashflowTable t = mid();
        double y = 0.0731, dy = 0.01;
        Risk.RiskMetrics rk = Risk.metrics(t, y);
        double actual = Pricer.dirtyFloat(t, y + dy) - Pricer.dirtyFloat(t, y);
        isTrue(Math.abs(rk.priceChangeEstimate(dy) - actual) / Math.abs(actual) < 0.01, "second-order estimate within 1%");
    }

    // ------------------------------------------------------------------ vectorized
    @Test public void vectorizedMatchesScalarAndDecimal() {
        Vectorized.Portfolio pf = Vectorized.generate(2000, 7);
        Vectorized.Parity par = Vectorized.parityVsScalar(pf, 400, 15);
        isTrue(par.maxVsFloatScalar() < 1e-10 && par.maxVsDecimal() < 1e-10, "parity " + par);
    }

    @Test public void vectorizedZeroYieldBranchAndIdentity() {
        Vectorized.Portfolio p = new Vectorized.Portfolio(new double[]{0.05}, new double[]{2.0}, new double[]{10.0}, new double[]{0.3}, new double[]{0.0});
        double[] c = new double[1], d = new double[1], a = new double[1];
        Vectorized.priceBatch(p, c, d, a);
        close(2.5 * 10 + 100, d[0], 1e-12);
        close(d[0], c[0] + a[0], 1e-12);
    }

    @Test public void portfolioGenerationIsDeterministic() {
        Vectorized.Portfolio a = Vectorized.generate(1000, 42), b = Vectorized.generate(1000, 42), c = Vectorized.generate(1000, 43);
        isTrue(java.util.Arrays.equals(a.ytm(), b.ytm()) && java.util.Arrays.equals(a.coupon(), b.coupon()), "same seed, same data");
        isTrue(!java.util.Arrays.equals(a.ytm(), c.ytm()), "different seed, different data");
        Set<Double> freqs = new HashSet<>(), coupons = new HashSet<>();
        double max = 0;
        for (int i = 0; i < a.size(); i++) { freqs.add(a.m()[i]); coupons.add(a.coupon()[i]); max = Math.max(max, a.coupon()[i]); }
        eq(Set.of(1.0, 2.0, 4.0, 12.0), freqs);
        isTrue(max > 0.1 && coupons.size() > 50, "coupons span 0..12% in 0.125% steps");
    }

    @Test public void parallelBatchIsBitIdenticalToSequential() {
        Vectorized.Portfolio pf = Vectorized.generate(20_000, 5);
        int n = pf.size();
        double[] c1 = new double[n], d1 = new double[n], a1 = new double[n], c2 = new double[n], d2 = new double[n], a2 = new double[n];
        Vectorized.priceBatch(pf, c1, d1, a1);
        Vectorized.priceBatchParallel(pf, 777, c2, d2, a2);
        isTrue(java.util.Arrays.equals(d1, d2) && java.util.Arrays.equals(c1, c2) && java.util.Arrays.equals(a1, a2), "parallel == sequential");
    }

    @Test public void dv01BatchMatchesAnalyticRisk() {
        Vectorized.Portfolio pf = Vectorized.generate(50, 3);
        double[] dv = Vectorized.dv01Batch(pf, 1e-6);
        for (int i = 0; i < pf.size(); i++) {
            Risk.RiskMetrics rk = Risk.metrics(Vectorized.scalarTable(pf, i), pf.ytm()[i]);
            isTrue(Math.abs(rk.dv01() - dv[i]) <= 1e-6 * rk.dv01() + 1e-9, "dv01 bond " + i);
        }
    }

    @Test public void benchmarkRunsAndReportsOrderedPercentiles() {
        Vectorized.BenchmarkReport r = Vectorized.runBenchmark(5000, 42, 500, 3, 200);
        isTrue(r.throughputMedianBps() > 1e5, "throughput sanity");
        Vectorized.Percentiles l = r.chunkLatencyUs();
        isTrue(l.p50() > 0 && l.p50() <= l.p95() && l.p95() <= l.p99(), "percentiles ordered");
        isTrue(r.parallelIdentical(), "parallel identical");
    }

    @Test public void percentileUsesLinearInterpolation() {
        double[] x = {1, 2, 3, 4, 5};
        close(3.0, Vectorized.percentile(x, 50), 1e-12);
        close(4.8, Vectorized.percentile(x, 95), 1e-12);
        close(4.96, Vectorized.percentile(x, 99), 1e-12);
    }

    // ------------------------------------------------------------------ elasticity
    @Test public void linearElasticityFormulaAndNumericCheck() {
        LinearDemand d = new LinearDemand(400.0, 2.0);
        close(-1.0, d.elasticity(100.0), 1e-12);                                // unit elastic at a/(2b)
        close(100.0, d.revenueMaximizingPrice(), 0);
        eq("unit-elastic", Elasticity.classify(d.elasticity(100.0)));
        eq("elastic", Elasticity.classify(d.elasticity(150.0)));
        eq("inelastic", Elasticity.classify(d.elasticity(50.0)));
        close(d.elasticity(80.0), Elasticity.numericElasticity(d::quantity, 80.0), 1e-6);
    }

    @Test public void logLinearIsConstantElasticity() {
        LogLinearDemand d = new LogLinearDemand(1e4, 1.7);
        for (double p : new double[]{50.0, 100.0, 140.0}) {
            close(-1.7, Elasticity.numericElasticity(d::quantity, p), 1e-6);
            close(-1.7, d.elasticity(p), 0);
        }
    }

    @Test public void yieldSpreadElasticityIsMinusKappaOverDuration() {
        Risk.RiskMetrics rk = Risk.metrics(mid(), 0.0731);
        YieldSpreadDemand d = new YieldSpreadDemand(100.0, rk.dirty(), 8.0, rk.modified());
        close(-8.0 / rk.modified(), d.elasticity(rk.dirty()), 1e-12);
        close(d.elasticity(rk.dirty()), Elasticity.numericElasticity(d::quantity, rk.dirty()), 1e-6);
        double pNew = Pricer.dirtyFloat(mid(), 0.0731 + 0.0025);                // yields up -> price down -> demand up
        isTrue(d.quantity(pNew) > d.quantity(rk.dirty()), "demand rises when price falls");
    }

    @Test public void aggregateIsDemandWeightedAndArcElasticity() {
        List<Cohort> cs = List.of(new Cohort("a", new LogLinearDemand(100.0, 0.5)), new Cohort("b", new LogLinearDemand(300.0, 2.0)));
        close((100.0 * -0.5 + 300.0 * -2.0) / 400.0, Elasticity.aggregateElasticity(cs, 1.0), 1e-12);
        close((-10.0 / 190.0) / (1.0 / 21.0), Elasticity.arcElasticity(10, 100, 11, 90), 1e-12);
    }
}
