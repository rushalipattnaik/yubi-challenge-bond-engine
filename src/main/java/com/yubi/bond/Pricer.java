package com.yubi.bond;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Exact (BigDecimal) and fast (double) bond pricing, per 100 nominal.
 *
 * <pre>
 *   Dirty = sum_j CF_j * (1 + y/m)^(-e_j)      Clean = Dirty - Accrued     Accrued = coupon_0 * a
 *   e_0 = (1 - a) * units_0,   e_j = e_{j-1} + units_j
 * </pre>
 * {@code a} is the accrued fraction of the current period in the bond's day count
 * (yf(start, settle) / yf(start, end), clamped to [0,1]); {@code units} is the period length in regular
 * coupon periods. Zero-coupon bonds use {@code e = m * yf(settle, maturity)} (ICMA falls back to ISDA).
 */
public final class Pricer {
    private Pricer() { }

    /** Everything needed to price one bond at one settlement date, at any yield. Immutable. */
    public static final class CashflowTable {
        public final LocalDate settle;
        public final int m;
        public final List<LocalDate> payDates;
        public final BigDecimal[] amounts;
        public final Frac[] exponents;
        public final BigDecimal accrued;
        public final Frac accrualFraction;
        public final double[] amountsF;
        public final double[] exponentsF;
        public final double accruedF;

        public CashflowTable(LocalDate settle, int m, List<LocalDate> payDates, BigDecimal[] amounts, Frac[] exponents,
                             BigDecimal accrued, Frac accrualFraction) {
            this.settle = settle; this.m = m; this.payDates = payDates; this.amounts = amounts.clone();
            this.exponents = exponents.clone(); this.accrued = accrued; this.accrualFraction = accrualFraction;
            amountsF = new double[amounts.length];
            exponentsF = new double[amounts.length];
            for (int i = 0; i < amounts.length; i++) { amountsF[i] = amounts[i].doubleValue(); exponentsF[i] = exponents[i].doubleValue(); }
            accruedF = accrued.doubleValue();
        }

        /** Synthetic regular-coupon table (used by the vectorized parity checks). */
        public static CashflowTable regular(double couponRate, int m, int nPeriods, double accrual, double redemption) {
            MathContext mc = Conventions.ctx();
            BigDecimal cpn = new BigDecimal(couponRate).multiply(BigDecimal.valueOf(100), mc).divide(BigDecimal.valueOf(m), mc);
            Frac a = Frac.fromDouble(accrual);
            BigDecimal[] amts = new BigDecimal[nPeriods];
            Frac[] exps = new Frac[nPeriods];
            List<LocalDate> dates = new ArrayList<>();
            for (int j = 0; j < nPeriods; j++) {
                amts[j] = cpn;
                exps[j] = Frac.ONE.sub(a).add(j);
                dates.add(null);
            }
            amts[nPeriods - 1] = cpn.add(new BigDecimal(redemption));
            return new CashflowTable(null, m, dates, amts, exps, cpn.multiply(a.toBigDecimal(mc), mc), a);
        }

        public int size() { return amounts.length; }
        public double lastExponent() { return exponentsF[exponentsF.length - 1]; }
    }

    public static CashflowTable buildTable(Bond bond, LocalDate settle) {
        Schedule sch = bond.schedule();
        if (settle.isBefore(sch.periods().get(0).start())) {
            throw new IllegalArgumentException(bond.bondId + ": settlement " + settle + " precedes issue date");
        }
        List<Schedule.Period> rem = new ArrayList<>();
        for (Schedule.Period p : sch.periods()) if (p.payDate().isAfter(settle)) rem.add(p);
        if (rem.isEmpty()) throw new IllegalArgumentException(bond.bondId + ": settlement " + settle + " is on/after final payment");
        int m = bond.compounding();
        MathContext mc = Conventions.ctx();

        if (sch.frequency() == 0) {
            Schedule.Period p = rem.get(0);
            DayCount dc = bond.dayCount == DayCount.ACT_ACT_ICMA ? DayCount.ACT_ACT_ISDA : bond.dayCount;
            LocalDate end = p.end().isBefore(settle) ? settle : p.end();
            Frac t = Conventions.yearFraction(settle, end, dc);
            return new CashflowTable(settle, m, List.of(p.payDate()), new BigDecimal[]{sch.redemption()},
                    new Frac[]{t.mul(m)}, BigDecimal.ZERO, Frac.ZERO);
        }

        Schedule.Period cur = rem.get(0);
        Frac a;
        if (!settle.isAfter(cur.start())) {
            a = Frac.ZERO;
        } else {
            LocalDate upTo = settle.isBefore(cur.end()) ? settle : cur.end();
            Frac num = Conventions.yearFraction(cur.start(), upTo, sch.dayCount(), sch.frequency(), sch.anchor(), sch.eom());
            Frac den = Conventions.yearFraction(cur.start(), cur.end(), sch.dayCount(), sch.frequency(), sch.anchor(), sch.eom());
            a = Frac.min(num.div(den), Frac.ONE);
        }
        Frac e = Frac.ONE.sub(a).mul(cur.units());
        Frac[] exps = new Frac[rem.size()];
        BigDecimal[] amts = new BigDecimal[rem.size()];
        List<LocalDate> pay = new ArrayList<>();
        exps[0] = e;
        for (int i = 0; i < rem.size(); i++) {
            if (i > 0) { e = e.add(rem.get(i).units()); exps[i] = e; }
            amts[i] = rem.get(i).coupon();
            pay.add(rem.get(i).payDate());
        }
        amts[amts.length - 1] = amts[amts.length - 1].add(sch.redemption());
        BigDecimal accrued = cur.coupon().multiply(a.toBigDecimal(mc), mc);
        return new CashflowTable(settle, m, pay, amts, exps, accrued, a);
    }

    // ------------------------------------------------------------------------------ Decimal path
    public record CashflowPV(LocalDate payDate, BigDecimal amount, Frac exponent, BigDecimal discountFactor, BigDecimal pv) { }

    public record PriceResult(BigDecimal clean, BigDecimal dirty, BigDecimal accrued, List<CashflowPV> breakdown) {
        /** (clean, dirty, accrued) rounded to {@code places} decimals, HALF_EVEN. */
        public BigDecimal[] quoted(int places) { return new BigDecimal[]{quantize(clean, places), quantize(dirty, places), quantize(accrued, places)}; }
    }

    public static BigDecimal quantize(BigDecimal x, int places) { return x.setScale(places, RoundingMode.HALF_EVEN); }

    /** Discount factors base^(-e_j): integer part by exact repeated multiplication, fractional part via exp/ln (cached). */
    static BigDecimal[] discountFactors(CashflowTable t, BigDecimal base, MathContext mc) {
        MathContext w = new MathContext(mc.getPrecision() + 10, RoundingMode.HALF_EVEN);
        BigDecimal inv = BigDecimal.ONE.divide(base, w);
        BigDecimal lnBase = null;
        Map<Frac, BigDecimal> fracCache = new HashMap<>();
        BigDecimal[] out = new BigDecimal[t.size()];
        for (int j = 0; j < out.length; j++) {
            BigInteger n = t.exponents[j].floor();
            Frac f = t.exponents[j].sub(Frac.of(n, BigInteger.ONE));
            BigDecimal fracPart = BigDecimal.ONE;
            if (f.signum() != 0) {
                fracPart = fracCache.get(f);
                if (fracPart == null) {
                    if (lnBase == null) lnBase = BigMath.ln(base, w);
                    fracPart = BigMath.exp(f.toBigDecimal(w).multiply(lnBase, w).negate(), w);
                    fracCache.put(f, fracPart);
                }
            }
            out[j] = BigMath.powInt(inv, n, w).multiply(fracPart, w).round(mc);
        }
        return out;
    }

    /**
     * Arbitrary-precision price. {@code clean = dirty - accrued} by construction; the independent check is
     * {@code sum(breakdown.pv) == dirty}.
     */
    public static PriceResult priceDecimal(CashflowTable t, BigDecimal y) {
        MathContext mc = Conventions.ctx();
        BigDecimal base = BigDecimal.ONE.add(y.divide(BigDecimal.valueOf(t.m), mc), mc);
        if (base.signum() <= 0) throw new IllegalArgumentException("yield <= -m is outside the domain (1 + y/m must be > 0)");
        BigDecimal[] df = discountFactors(t, base, mc);
        List<CashflowPV> rows = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int j = 0; j < df.length; j++) {
            BigDecimal pv = t.amounts[j].multiply(df[j], mc);
            total = total.add(pv, mc);
            rows.add(new CashflowPV(t.payDates.get(j), t.amounts[j], t.exponents[j], df[j], pv));
        }
        return new PriceResult(total.subtract(t.accrued, mc), total, t.accrued, List.copyOf(rows));
    }

    // ------------------------------------------------------------------------------ double path
    public record FloatPrice(double clean, double dirty, double accrued) { }

    public static double dirtyFloat(CashflowTable t, double y) {
        double base = 1.0 + y / t.m;
        if (base <= 0.0) throw new IllegalArgumentException("yield <= -m is outside the domain");
        double sum = 0.0, comp = 0.0;                         // Neumaier compensated summation
        for (int i = 0; i < t.amountsF.length; i++) {
            double v = t.amountsF[i] * StrictMath.pow(base, -t.exponentsF[i]);
            double s = sum + v;
            comp += Math.abs(sum) >= Math.abs(v) ? (sum - s) + v : (v - s) + sum;
            sum = s;
        }
        return sum + comp;
    }

    public static FloatPrice priceFloat(CashflowTable t, double y) {
        double dirty = dirtyFloat(t, y);
        return new FloatPrice(dirty - t.accruedF, dirty, t.accruedF);
    }

    /** max |double - BigDecimal| over clean / dirty / accrued (must be &lt; 1e-10). */
    public static double checkParity(CashflowTable t, BigDecimal y) {
        PriceResult ex = priceDecimal(t, y);
        FloatPrice fp = priceFloat(t, y.doubleValue());
        return Math.max(Math.abs(ex.clean().doubleValue() - fp.clean()),
                Math.max(Math.abs(ex.dirty().doubleValue() - fp.dirty()), Math.abs(ex.accrued().doubleValue() - fp.accrued())));
    }
}
