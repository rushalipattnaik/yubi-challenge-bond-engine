package com.yubi.bond;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

/** Exact rational number (immutable, always normalised, denominator &gt; 0). */
public final class Frac implements Comparable<Frac> {
    public static final Frac ZERO = new Frac(BigInteger.ZERO, BigInteger.ONE);
    public static final Frac ONE = new Frac(BigInteger.ONE, BigInteger.ONE);

    private final BigInteger num;
    private final BigInteger den;

    private Frac(BigInteger n, BigInteger d) {
        this.num = n;
        this.den = d;
    }

    public static Frac of(BigInteger n, BigInteger d) {
        if (d.signum() == 0) throw new ArithmeticException("zero denominator");
        if (d.signum() < 0) { n = n.negate(); d = d.negate(); }
        BigInteger g = n.gcd(d);
        if (g.signum() != 0 && !g.equals(BigInteger.ONE)) { n = n.divide(g); d = d.divide(g); }
        return new Frac(n, d);
    }

    public static Frac of(long n, long d) { return of(BigInteger.valueOf(n), BigInteger.valueOf(d)); }

    public static Frac of(long n) { return new Frac(BigInteger.valueOf(n), BigInteger.ONE); }

    /** Exact value of a binary double (no rounding). */
    public static Frac fromDouble(double v) {
        if (!Double.isFinite(v)) throw new ArithmeticException("non-finite double");
        BigDecimal bd = new BigDecimal(v);
        BigInteger u = bd.unscaledValue();
        int s = bd.scale();
        return s >= 0 ? of(u, BigInteger.TEN.pow(s)) : of(u.multiply(BigInteger.TEN.pow(-s)), BigInteger.ONE);
    }

    public Frac add(Frac o) { return of(num.multiply(o.den).add(o.num.multiply(den)), den.multiply(o.den)); }
    public Frac sub(Frac o) { return of(num.multiply(o.den).subtract(o.num.multiply(den)), den.multiply(o.den)); }
    public Frac mul(Frac o) { return of(num.multiply(o.num), den.multiply(o.den)); }
    public Frac div(Frac o) { return of(num.multiply(o.den), den.multiply(o.num)); }
    public Frac add(long v) { return add(of(v)); }
    public Frac sub(long v) { return sub(of(v)); }
    public Frac mul(long v) { return mul(of(v)); }
    public Frac div(long v) { return div(of(v)); }
    public Frac negate() { return new Frac(num.negate(), den); }

    public int signum() { return num.signum(); }
    public boolean isInteger() { return den.equals(BigInteger.ONE); }
    public BigInteger numerator() { return num; }
    public BigInteger denominator() { return den; }

    /** Largest integer &lt;= this. */
    public BigInteger floor() {
        BigInteger[] qr = num.divideAndRemainder(den);
        return (qr[1].signum() < 0) ? qr[0].subtract(BigInteger.ONE) : qr[0];
    }

    public static Frac min(Frac a, Frac b) { return a.compareTo(b) <= 0 ? a : b; }
    public static Frac max(Frac a, Frac b) { return a.compareTo(b) >= 0 ? a : b; }

    public BigDecimal toBigDecimal(MathContext mc) {
        return new BigDecimal(num).divide(new BigDecimal(den), mc);
    }

    public double doubleValue() { return toBigDecimal(MathContext.DECIMAL128).doubleValue(); }

    @Override public int compareTo(Frac o) { return num.multiply(o.den).compareTo(o.num.multiply(den)); }
    @Override public boolean equals(Object o) { return o instanceof Frac f && f.num.equals(num) && f.den.equals(den); }
    @Override public int hashCode() { return num.hashCode() * 31 + den.hashCode(); }
    @Override public String toString() { return isInteger() ? num.toString() : num + "/" + den; }
}
