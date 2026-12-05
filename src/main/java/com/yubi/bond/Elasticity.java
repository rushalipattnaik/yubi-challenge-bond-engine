package com.yubi.bond;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;

/**
 * Price Elasticity of Demand for bonds across institutional investor cohorts.
 *
 * <p>Point elasticity w.r.t. price: {@code E = (dQ/Q)/(dP/P) = (dQ/dP) * (P/Q)}. E &lt; -1 elastic,
 * -1 &lt; E &lt; 0 inelastic, E = -1 unit elastic. Q is the par amount a cohort wants to buy. Curves:
 * <ol>
 *   <li><b>Linear</b> {@code Q = a - bP}: {@code E = -bP/(a - bP)}; revenue-maximising price {@code a/(2b)}.</li>
 *   <li><b>Log-linear (constant elasticity)</b> {@code ln Q = ln A - eps ln P}: {@code E = -eps}.</li>
 *   <li><b>Yield-spread sensitivity</b> {@code Q = Q0 exp(kappa (s - s0))}, s = spread (decimal). Since
 *       dlnP/dy = -ModifiedDuration, a parallel yield move dy changes lnQ by kappa*dy and lnP by -D*dy, so
 *       {@code E_price = -kappa / D_mod} (links demand to Risk). In price space Q = Q0 (P/P0)^(-kappa/D).</li>
 * </ol>
 * Cohort aggregate elasticity is the demand-weighted mean sum(Q_i E_i)/sum(Q_i).
 */
public final class Elasticity {
    private Elasticity() { }

    public interface DemandCurve {
        double quantity(double price);
        double elasticity(double price);
    }

    public record LinearDemand(double a, double b) implements DemandCurve {
        public double quantity(double price) { return Math.max(a - b * price, 0.0); }
        public double elasticity(double price) {
            double q = a - b * price;
            return q <= 0.0 ? Double.NEGATIVE_INFINITY : -b * price / q;
        }
        public double revenueMaximizingPrice() { return a / (2.0 * b); }
    }

    public record LogLinearDemand(double scale, double eps) implements DemandCurve {
        public double quantity(double price) { return scale * StrictMath.pow(price, -eps); }
        public double elasticity(double price) { return -eps; }
    }

    public record YieldSpreadDemand(double q0, double p0, double kappa, double modifiedDuration) implements DemandCurve {
        public double quantity(double price) { return q0 * StrictMath.pow(price / p0, -kappa / modifiedDuration); }
        public double elasticity(double price) { return -kappa / modifiedDuration; }
    }

    public record Cohort(String name, DemandCurve curve) { }

    public static String classify(double e) {
        if (e < -1.0 - 1e-12) return "elastic";
        if (e > -1.0 + 1e-12) return "inelastic";
        return "unit-elastic";
    }

    /** Central-difference check of the analytic elasticity. */
    public static double numericElasticity(DoubleUnaryOperator demand, double price, double relH) {
        double h = price * relH;
        double dq = (demand.applyAsDouble(price + h) - demand.applyAsDouble(price - h)) / (2.0 * h);
        return dq * price / demand.applyAsDouble(price);
    }

    public static double numericElasticity(DoubleUnaryOperator demand, double price) { return numericElasticity(demand, price, 1e-6); }

    /** Midpoint (arc) elasticity between two observed (price, quantity) points. */
    public static double arcElasticity(double p1, double q1, double p2, double q2) {
        return ((q2 - q1) / (q1 + q2)) / ((p2 - p1) / (p1 + p2));
    }

    /** name -> {quantity, elasticity}. */
    public static Map<String, double[]> cohortReport(List<Cohort> cohorts, double price) {
        Map<String, double[]> out = new LinkedHashMap<>();
        for (Cohort c : cohorts) out.put(c.name(), new double[]{c.curve().quantity(price), c.curve().elasticity(price)});
        return out;
    }

    public static double aggregateElasticity(List<Cohort> cohorts, double price) {
        double total = 0.0, weighted = 0.0;
        for (Cohort c : cohorts) {
            double q = c.curve().quantity(price);
            total += q;
            weighted += q * c.curve().elasticity(price);
        }
        return total <= 0.0 ? Double.NEGATIVE_INFINITY : weighted / total;
    }

    /** Illustrative cohorts calibrated around {@code price}. */
    public static List<Cohort> defaultCohorts(double price, double modifiedDuration) {
        return List.of(
                new Cohort("Banks (linear)", new LinearDemand(400.0, 400.0 / (2.6 * price))),
                new Cohort("Insurers (log-linear, eps=0.6)", new LogLinearDemand(250.0 * StrictMath.pow(price, 0.6), 0.6)),
                new Cohort("Pension funds (log-linear, eps=0.35)", new LogLinearDemand(300.0 * StrictMath.pow(price, 0.35), 0.35)),
                new Cohort("Mutual funds (yield-spread, k=6)", new YieldSpreadDemand(180.0, price, 6.0, modifiedDuration)),
                new Cohort("Hedge funds (yield-spread, k=25)", new YieldSpreadDemand(90.0, price, 25.0, modifiedDuration)));
    }
}
