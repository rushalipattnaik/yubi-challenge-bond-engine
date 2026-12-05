package com.yubi.bond;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.TreeSet;
import java.util.function.DoubleUnaryOperator;

/**
 * Yield-to-maturity solver: safeguarded Newton-Raphson, then Brent, then bisection.
 *
 * <p>Price is strictly decreasing and convex in yield for positive cash flows, so the root of
 * {@code f(y) = Dirty(y) - target} is unique and can always be bracketed:
 * <ol>
 *   <li>find {@code [lo, hi]} with f(lo) &gt; 0 &gt; f(hi) (overflow near the pole y = -m counts as +infinity);</li>
 *   <li>accept Newton steps only while they stay strictly inside the bracket, tightening it every iteration;</li>
 *   <li>on any violation fall back to Brent on the current bracket, and to bisection if Brent fails.</li>
 * </ol>
 */
public final class YieldSolver {
    private YieldSolver() { }

    public enum Method { HYBRID, NEWTON, BRENT, BISECTION }

    public static final class SolverException extends ArithmeticException {
        private static final long serialVersionUID = 1L;
        public SolverException(String msg) { super(msg); }
    }

    public record SolveResult(double ytm, int iterations, String method, double residual, boolean fellBack) { }

    /** Immutable solver options. */
    public record Options(Method method, Double guess, int maxNewton, double relTol) {
        public static final Options DEFAULT = new Options(Method.HYBRID, null, 40, 1e-15);
        public Options withMethod(Method m) { return new Options(m, guess, maxNewton, relTol); }
        public Options withGuess(double g) { return new Options(method, g, maxNewton, relTol); }
        public Options withMaxNewton(int n) { return new Options(method, guess, n, relTol); }
    }

    private static final double INF = Double.POSITIVE_INFINITY;

    /** {Dirty(y), dDirty/dy}. Overflow gives {+inf, -inf} so brackets stay valid. */
    static double[] dirtyAndSlope(Pricer.CashflowTable t, double y) {
        final int m = t.m;
        double base = 1.0 + y / m;
        if (base <= 0.0) return new double[]{INF, -INF};
        double s = 0.0, d = 0.0;
        for (int i = 0; i < t.amountsF.length; i++) {
            double e = t.exponentsF[i];
            double pv = t.amountsF[i] * StrictMath.pow(base, -e);
            s += pv;
            d -= e * pv / (m * base);
        }
        if (!Double.isFinite(s) || Double.isNaN(d)) return new double[]{INF, -INF};
        return new double[]{s, d};
    }

    private static double[] findBracket(DoubleUnaryOperator f, int m) {
        TreeSet<Double> lows = new TreeSet<>(Comparator.reverseOrder());
        for (double v : new double[]{-0.02, -0.1, -0.5, -0.9 * m, -0.99 * m, -0.9999 * m}) if (v > -m) lows.add(v);
        Double lo = null, hi = null;
        for (double v : lows) if (f.applyAsDouble(v) > 0.0) { lo = v; break; }
        for (double v : new double[]{0.2, 1.0, 10.0, 100.0, 1000.0}) if (f.applyAsDouble(v) < 0.0) { hi = v; break; }
        if (lo == null || hi == null) throw new SolverException("target price is outside the range attainable for yields in (-m, 1000]");
        return new double[]{lo, hi};
    }

    /** Brent's method. Returns {root, iterations}. */
    static double[] brent(DoubleUnaryOperator f, double a, double b, double xtol, int maxIter) {
        final double eps = Math.ulp(1.0);
        double fa = f.applyAsDouble(a), fb = f.applyAsDouble(b);
        if (fa * fb > 0.0) throw new SolverException("root not bracketed");
        double c = b, fc = fb, d = b - a, e = d;
        for (int it = 1; it <= maxIter; it++) {
            if ((fb > 0.0 && fc > 0.0) || (fb < 0.0 && fc < 0.0)) { c = a; fc = fa; d = b - a; e = d; }
            if (Math.abs(fc) < Math.abs(fb)) { a = b; b = c; c = a; fa = fb; fb = fc; fc = fa; }
            double tol1 = 2.0 * eps * Math.abs(b) + 0.5 * xtol;
            double xm = 0.5 * (c - b);
            if (Math.abs(xm) <= tol1 || fb == 0.0) return new double[]{b, it};
            if (Math.abs(e) >= tol1 && Math.abs(fa) > Math.abs(fb)) {
                double s = fb / fa, p, q;
                if (a == c) {
                    p = 2.0 * xm * s;
                    q = 1.0 - s;
                } else {
                    q = fa / fc;
                    double r = fb / fc;
                    p = s * (2.0 * xm * q * (q - r) - (b - a) * (r - 1.0));
                    q = (q - 1.0) * (r - 1.0) * (s - 1.0);
                }
                if (p > 0.0) q = -q;
                p = Math.abs(p);
                if (2.0 * p < Math.min(3.0 * xm * q - Math.abs(tol1 * q), Math.abs(e * q))) { e = d; d = p / q; }
                else { d = xm; e = d; }
            } else {
                d = xm; e = d;
            }
            a = b; fa = fb;
            b += Math.abs(d) > tol1 ? d : Math.copySign(tol1, xm);
            fb = f.applyAsDouble(b);
        }
        throw new SolverException("Brent did not converge");
    }

    static double[] bisect(DoubleUnaryOperator f, double lo, double hi, double tol, int maxIter) {
        double x = 0.5 * (lo + hi);
        for (int it = 1; it <= maxIter; it++) {
            x = 0.5 * (lo + hi);
            double fx = f.applyAsDouble(x);
            if (Math.abs(fx) <= tol || (hi - lo) <= 1e-16 * Math.max(1.0, Math.abs(x))) return new double[]{x, it};
            if (fx > 0.0) lo = x; else hi = x;
        }
        return new double[]{x, maxIter};
    }

    public static SolveResult solve(Pricer.CashflowTable t, double cleanPrice) { return solve(t, cleanPrice, Options.DEFAULT); }

    public static SolveResult solve(Pricer.CashflowTable t, double cleanPrice, Options opt) {
        final double target = cleanPrice + t.accruedF;
        if (!(target > 0.0) || !Double.isFinite(target)) throw new SolverException("dirty price must be positive and finite");
        final double tol = opt.relTol() * Math.max(1.0, Math.abs(target));
        final int m = t.m;
        DoubleUnaryOperator f = y -> dirtyAndSlope(t, y)[0] - target;
        double[] br = findBracket(f, m);
        double lo = br[0], hi = br[1];

        if (opt.method() == Method.BRENT || opt.method() == Method.BISECTION) {
            double[] r = opt.method() == Method.BRENT ? brent(f, lo, hi, 1e-15, 200) : bisect(f, lo, hi, tol, 400);
            return new SolveResult(r[0], (int) r[1], opt.method().name().toLowerCase(), Math.abs(f.applyAsDouble(r[0])), false);
        }

        double guess;
        if (opt.guess() != null) {
            guess = opt.guess();
        } else {
            double eLast = t.lastExponent(), total = 0.0;
            for (double a : t.amountsF) total += a;
            guess = eLast > 0 ? m * (Math.pow(total / target, 1.0 / eLast) - 1.0) : 0.05;
        }
        double x = Math.min(Math.max(guess, lo + 1e-12), hi - 1e-12);

        for (int it = 1; it <= opt.maxNewton(); it++) {
            double[] sd = dirtyAndSlope(t, x);
            double fx = sd[0] - target, d = sd[1];
            if (Math.abs(fx) <= tol) return new SolveResult(x, it, "newton", Math.abs(fx), false);
            if (fx > 0.0) lo = x; else hi = x;
            if (!Double.isFinite(fx) || d == 0.0 || !Double.isFinite(d)) break;
            double xn = x - fx / d;
            if (!(lo < xn && xn < hi)) break;                       // left the bracket -> fall back
            if (Math.abs(xn - x) <= 4e-16 * Math.max(1.0, Math.abs(xn))) {
                return new SolveResult(xn, it, "newton", Math.abs(f.applyAsDouble(xn)), false);
            }
            x = xn;
        }
        if (opt.method() == Method.NEWTON) throw new SolverException("pure Newton failed to converge inside the bracket");

        double y;
        int iters;
        String used;
        try {
            double[] r = brent(f, lo, hi, 1e-15, 200);
            y = r[0]; iters = (int) r[1]; used = "brent";
        } catch (SolverException ex) {
            double[] r = bisect(f, lo, hi, tol, 400);
            y = r[0]; iters = (int) r[1]; used = "bisection";
        }
        for (int k = 0; k < 2; k++) {                               // guarded Newton polish
            double[] sd = dirtyAndSlope(t, y);
            if (sd[1] == 0.0 || !Double.isFinite(sd[1])) break;
            double yn = y - (sd[0] - target) / sd[1];
            if (lo <= yn && yn <= hi && Math.abs(f.applyAsDouble(yn)) < Math.abs(sd[0] - target)) y = yn;
        }
        return new SolveResult(y, iters, used, Math.abs(f.applyAsDouble(y)), true);
    }

    /** Newton polish in arbitrary precision, seeded by the double solution. */
    public static BigDecimal refineDecimal(Pricer.CashflowTable t, BigDecimal clean, double y0, int iterations) {
        MathContext mc = Conventions.ctx();
        BigDecimal m = BigDecimal.valueOf(t.m);
        BigDecimal target = clean.add(t.accrued, mc);
        BigDecimal y = new BigDecimal(y0);
        BigDecimal stop = BigDecimal.ONE.movePointLeft(mc.getPrecision() - 8);
        MathContext w = new MathContext(mc.getPrecision() + 5, RoundingMode.HALF_EVEN);
        for (int it = 0; it < iterations; it++) {
            BigDecimal base = BigDecimal.ONE.add(y.divide(m, w), w);
            BigDecimal[] df = Pricer.discountFactors(t, base, w);
            BigDecimal f = BigDecimal.ZERO, d = BigDecimal.ZERO;
            for (int j = 0; j < df.length; j++) {
                BigDecimal pv = t.amounts[j].multiply(df[j], w);
                f = f.add(pv, w);
                d = d.subtract(t.exponents[j].toBigDecimal(w).multiply(pv, w).divide(m.multiply(base, w), w), w);
            }
            f = f.subtract(target, w);
            if (f.abs().compareTo(stop) < 0 || d.signum() == 0) break;
            y = y.subtract(f.divide(d, w), w);
        }
        return y.round(mc);
    }

    public static BigDecimal refineDecimal(Pricer.CashflowTable t, BigDecimal clean, double y0) { return refineDecimal(t, clean, y0, 8); }
}
