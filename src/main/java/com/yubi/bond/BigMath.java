package com.yubi.bond;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Arbitrary-precision ln / exp (java.math.BigDecimal has no fractional power).
 * Both work with {@code GUARD} extra digits and round once to the caller's context,
 * so results are accurate to well beyond the requested precision.
 */
public final class BigMath {
    private static final int GUARD = 15;
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final ConcurrentHashMap<Integer, BigDecimal> LN2 = new ConcurrentHashMap<>();

    private BigMath() { }

    private static MathContext work(MathContext mc) { return new MathContext(mc.getPrecision() + GUARD, RoundingMode.HALF_EVEN); }

    /** ln(2) = 2*atanh(1/3). */
    private static BigDecimal ln2(MathContext w) {
        return LN2.computeIfAbsent(w.getPrecision(), p -> atanhTimes2(BigDecimal.ONE.divide(BigDecimal.valueOf(3), w), w));
    }

    /** 2*atanh(z) = 2*(z + z^3/3 + z^5/5 + ...), |z| &lt; 1. */
    private static BigDecimal atanhTimes2(BigDecimal z, MathContext w) {
        BigDecimal z2 = z.multiply(z, w), term = z, sum = z;
        BigDecimal eps = BigDecimal.ONE.movePointLeft(w.getPrecision() + 2);
        for (int k = 3; k < 100000; k += 2) {
            term = term.multiply(z2, w);
            BigDecimal t = term.divide(BigDecimal.valueOf(k), w);
            sum = sum.add(t, w);
            if (t.abs().compareTo(eps) < 0) break;
        }
        return sum.multiply(TWO, w);
    }

    public static BigDecimal ln(BigDecimal x, MathContext mc) {
        if (x.signum() <= 0) throw new ArithmeticException("ln of non-positive number");
        MathContext w = work(mc);
        if (x.compareTo(BigDecimal.ONE) == 0) return BigDecimal.ZERO;
        int k = Math.getExponent(x.doubleValue());                  // x = m * 2^k
        BigDecimal m = k >= 0 ? x.divide(TWO.pow(k), w) : x.multiply(TWO.pow(-k), w);
        if (m.compareTo(BigDecimal.valueOf(1.5)) > 0) { m = m.divide(TWO, w); k++; }
        BigDecimal z = m.subtract(BigDecimal.ONE).divide(m.add(BigDecimal.ONE), w);
        BigDecimal r = atanhTimes2(z, w).add(ln2(w).multiply(BigDecimal.valueOf(k), w), w);
        return r.round(mc);
    }

    public static BigDecimal exp(BigDecimal x, MathContext mc) {
        if (x.signum() == 0) return BigDecimal.ONE;
        MathContext w = work(mc);
        BigDecimal l2 = ln2(w);
        long k = Math.round(x.doubleValue() / 0.6931471805599453);
        BigDecimal r = x.subtract(l2.multiply(BigDecimal.valueOf(k), w), w);      // |r| <= ~0.35
        BigDecimal term = BigDecimal.ONE, sum = BigDecimal.ONE;
        BigDecimal eps = BigDecimal.ONE.movePointLeft(w.getPrecision() + 2);
        for (int n = 1; n < 100000; n++) {
            term = term.multiply(r, w).divide(BigDecimal.valueOf(n), w);
            sum = sum.add(term, w);
            if (term.abs().compareTo(eps) < 0) break;
        }
        BigDecimal p2 = TWO.pow((int) Math.abs(k));
        BigDecimal res = k >= 0 ? sum.multiply(p2, w) : sum.divide(p2, w);
        return res.round(mc);
    }

    /** base^(-n) for an integer n &gt;= 0 given invBase = 1/base. */
    public static BigDecimal powInt(BigDecimal b, BigInteger n, MathContext mc) {
        if (n.signum() == 0) return BigDecimal.ONE;
        return b.pow(n.intValueExact(), work(mc)).round(mc);
    }
}
