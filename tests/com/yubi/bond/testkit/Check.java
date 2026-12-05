package com.yubi.bond.testkit;

import java.math.BigDecimal;
import java.util.Objects;

/** Minimal assertion helpers. */
public final class Check {
    private Check() { }

    @FunctionalInterface
    public interface Thrower { void run() throws Exception; }

    public static void isTrue(boolean cond, String msg) { if (!cond) throw new AssertionError(msg); }

    public static void isTrue(boolean cond) { isTrue(cond, "expected true"); }

    public static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
    }

    public static void close(double expected, double actual, double tol) {
        if (!(Math.abs(expected - actual) <= tol)) {
            throw new AssertionError("expected " + expected + " ~ " + actual + " (|diff| = " + Math.abs(expected - actual) + " > " + tol + ")");
        }
    }

    /** |a - b| &lt; tol for BigDecimal values (tol given as text, e.g. "1e-40"). */
    public static void near(BigDecimal a, BigDecimal b, String tol) {
        BigDecimal diff = a.subtract(b).abs();
        if (diff.compareTo(new BigDecimal(tol)) >= 0) throw new AssertionError("|" + a + " - " + b + "| = " + diff + " >= " + tol);
    }

    public static void numEq(BigDecimal a, BigDecimal b) {
        if (a.compareTo(b) != 0) throw new AssertionError("expected " + b + " but was " + a);
    }

    public static void throwsEx(Class<? extends Throwable> type, Thrower t) {
        try {
            t.run();
        } catch (Throwable e) {
            if (type.isInstance(e)) return;
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + e, e);
        }
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown");
    }
}
