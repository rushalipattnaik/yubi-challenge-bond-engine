package com.yubi.bond;

/**
 * Interest-rate risk. With base = 1 + y/m, exponents e_j (periods) and PV_j = CF_j * base^-e_j:
 * <pre>
 *   Macaulay  = sum((e_j/m) * PV_j) / Dirty                         [years]
 *   Modified  = Macaulay / base      (= -dDirty/dy / Dirty)
 *   Convexity = sum(e_j (e_j+1) / m^2 * PV_j) / base^2 / Dirty      [years^2]
 *   DV01      = Modified * Dirty * 1e-4                             [price per 1bp, per 100 nominal]
 * </pre>
 */
public final class Risk {
    private Risk() { }

    public record RiskMetrics(double dirty, double macaulay, double modified, double convexity, double dv01) {
        public double dv01ForFace(double face) { return dv01 * face / 100.0; }

        /** Second-order Taylor estimate of the dirty price change for a yield shift dy. */
        public double priceChangeEstimate(double dy) { return -modified * dirty * dy + 0.5 * convexity * dirty * dy * dy; }
    }

    public static RiskMetrics metrics(Pricer.CashflowTable t, double y) {
        final int m = t.m;
        double base = 1.0 + y / m;
        if (base <= 0.0) throw new IllegalArgumentException("yield <= -m is outside the domain");
        double p = 0.0, mac = 0.0, cx = 0.0;
        for (int i = 0; i < t.amountsF.length; i++) {
            double e = t.exponentsF[i];
            double pv = t.amountsF[i] * StrictMath.pow(base, -e);
            p += pv;
            mac += (e / m) * pv;
            cx += e * (e + 1.0) / ((double) m * m) * pv;
        }
        double macaulay = mac / p, modified = macaulay / base;
        return new RiskMetrics(p, macaulay, modified, cx / (base * base) / p, modified * p * 1e-4);
    }
}
