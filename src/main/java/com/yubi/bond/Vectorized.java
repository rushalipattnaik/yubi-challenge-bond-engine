package com.yubi.bond;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Random;
import java.util.stream.IntStream;

/**
 * High-throughput batch pricing on primitive {@code double[]} arrays (JIT-friendly tight loops, no allocation).
 * For a regular-coupon bond with n periods left, accrued fraction a, i = y/m, v = 1/(1+i):
 * <pre>  Dirty = v^(1-a) * ( c' * sum_{j&lt;n} v^j + R * v^(n-1) ),   c' = 100*c/m </pre>
 * The geometric sum uses expm1/log1p, so it is stable as i -&gt; 0 and for negative yields. All transcendental
 * functions are {@link StrictMath}, so results are bit-identical across platforms and JVMs.
 */
public final class Vectorized {
    private Vectorized() { }

    public record Portfolio(double[] coupon, double[] m, double[] n, double[] accrual, double[] ytm) {
        public int size() { return coupon.length; }
    }

    public record Percentiles(double p50, double p95, double p99) { }

    public record Parity(double maxVsFloatScalar, double maxVsDecimal) { }

    public record BenchmarkReport(int nBonds, long seed, int chunk, int repeats, double throughputMedianBps,
                                  double throughputBestBps, double fullBatchMsMedian, Percentiles chunkLatencyUs,
                                  Percentiles perBondNs, Percentiles scalarLatencyUs, double scalarMeanUs,
                                  double speedupVsScalar, int threads, double parallelThroughputBps,
                                  boolean parallelIdentical, Parity parity, double checksum) { }

    /** Deterministic synthetic portfolio ({@link Random} with a fixed seed has a specified algorithm). */
    public static Portfolio generate(int nBonds, long seed) {
        Random rng = new Random(seed);
        double[] coupon = new double[nBonds], m = new double[nBonds], n = new double[nBonds],
                accrual = new double[nBonds], ytm = new double[nBonds];
        final double[] freqs = {1.0, 2.0, 4.0, 12.0};
        final double[] cum = {0.15, 0.70, 0.90, 1.0};
        for (int i = 0; i < nBonds; i++) {
            double u = rng.nextDouble();
            int k = 0;
            while (k < 3 && u >= cum[k]) k++;
            m[i] = freqs[k];
            int years = 1 + rng.nextInt(30);
            n[i] = (m[i] == 12.0 ? Math.min(years, 10) : years) * m[i];
            coupon[i] = Math.round(rng.nextDouble() * 0.12 * 800.0) / 800.0;     // 0.125% steps
            accrual[i] = rng.nextDouble();
            ytm[i] = -0.005 + rng.nextDouble() * 0.155;
        }
        return new Portfolio(coupon, m, n, accrual, ytm);
    }

    /** Prices bonds [from, to) into the output arrays (per 100 nominal). */
    public static void priceRange(Portfolio p, int from, int to, double[] clean, double[] dirty, double[] accrued) {
        for (int i = from; i < to; i++) {
            double lg = StrictMath.log1p(p.ytm[i] / p.m[i]);                 // ln(1 + i)
            double n = p.n[i];
            double ann = Math.abs(lg) < 1e-14 ? n : StrictMath.expm1(-n * lg) / StrictMath.expm1(-lg);
            double v1 = StrictMath.exp(-(1.0 - p.accrual[i]) * lg);
            double vn = StrictMath.exp(-(n - 1.0) * lg);
            double cpn = 100.0 * p.coupon[i] / p.m[i];
            double d = v1 * (cpn * ann + 100.0 * vn);
            double ai = cpn * p.accrual[i];
            dirty[i] = d;
            accrued[i] = ai;
            clean[i] = d - ai;
        }
    }

    public static void priceBatch(Portfolio p, double[] clean, double[] dirty, double[] accrued) {
        priceRange(p, 0, p.size(), clean, dirty, accrued);
    }

    /** Multi-core variant: independent chunks on the common ForkJoin pool (results identical to sequential). */
    public static void priceBatchParallel(Portfolio p, int chunk, double[] clean, double[] dirty, double[] accrued) {
        int chunks = (p.size() + chunk - 1) / chunk;
        IntStream.range(0, chunks).parallel().forEach(c -> priceRange(p, c * chunk, Math.min(p.size(), (c + 1) * chunk), clean, dirty, accrued));
    }

    /** Central-difference DV01 (price change per +1bp) for every bond. */
    public static double[] dv01Batch(Portfolio p, double bump) {
        int n = p.size();
        double[] up = new double[n], dn = new double[n], tmp1 = new double[n], tmp2 = new double[n];
        double[] y0 = p.ytm, yu = new double[n], yd = new double[n];
        for (int i = 0; i < n; i++) { yu[i] = y0[i] + bump; yd[i] = y0[i] - bump; }
        priceBatch(new Portfolio(p.coupon, p.m, p.n, p.accrual, yu), tmp1, up, tmp2);
        priceBatch(new Portfolio(p.coupon, p.m, p.n, p.accrual, yd), tmp1, dn, tmp2);
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = (dn[i] - up[i]) / (2.0 * bump) * 1e-4;
        return out;
    }

    static Pricer.CashflowTable scalarTable(Portfolio p, int i) {
        return Pricer.CashflowTable.regular(p.coupon[i], (int) p.m[i], (int) p.n[i], p.accrual[i], 100.0);
    }

    public static Parity parityVsScalar(Portfolio p, int kFloat, int kDecimal) {
        int n = p.size();
        double[] clean = new double[n], dirty = new double[n], ai = new double[n];
        priceBatch(p, clean, dirty, ai);
        double maxF = 0.0, maxD = 0.0;
        for (int i = 0; i < Math.min(kFloat, n); i++) {
            maxF = Math.max(maxF, Math.abs(Pricer.priceFloat(scalarTable(p, i), p.ytm[i]).dirty() - dirty[i]));
        }
        for (int i = 0; i < Math.min(kDecimal, n); i++) {
            Pricer.PriceResult ex = Pricer.priceDecimal(scalarTable(p, i), new BigDecimal(p.ytm[i]));
            maxD = Math.max(maxD, Math.max(Math.abs(ex.dirty().doubleValue() - dirty[i]), Math.abs(ex.clean().doubleValue() - clean[i])));
        }
        return new Parity(maxF, maxD);
    }

    /** Linear-interpolation percentile of an unsorted array. */
    public static double percentile(double[] samples, double q) {
        double[] s = samples.clone();
        Arrays.sort(s);
        double pos = (s.length - 1) * q / 100.0;
        int lo = (int) Math.floor(pos), hi = Math.min(lo + 1, s.length - 1);
        return s[lo] + (s[hi] - s[lo]) * (pos - lo);
    }

    private static Percentiles pct(double[] s, double scale) {
        return new Percentiles(percentile(s, 50) / scale, percentile(s, 95) / scale, percentile(s, 99) / scale);
    }

    private static double median(double[] s) { return percentile(s, 50); }

    public static BenchmarkReport runBenchmark(int nBonds, long seed, int chunk, int repeats, int scalarCalls) {
        Portfolio pf = generate(nBonds, seed);
        double[] clean = new double[nBonds], dirty = new double[nBonds], ai = new double[nBonds];
        System.gc();                                                            // drop garbage left by earlier phases
        for (int w = 0; w < 150; w++) priceBatch(pf, clean, dirty, ai);         // JIT warm-up (C2 compile)

        double[] fullNs = new double[repeats];
        for (int r = 0; r < repeats; r++) {
            long t0 = System.nanoTime();
            priceBatch(pf, clean, dirty, ai);
            fullNs[r] = System.nanoTime() - t0;
        }
        double medianS = median(fullNs) / 1e9;
        double bestS = Arrays.stream(fullNs).min().orElse(1e9) / 1e9;

        int perPass = (nBonds + chunk - 1) / chunk;
        double[] chunkNs = new double[perPass * repeats];
        int idx = 0;
        for (int r = 0; r < repeats; r++) {
            for (int a = 0; a < nBonds; a += chunk) {
                long t0 = System.nanoTime();
                priceRange(pf, a, Math.min(nBonds, a + chunk), clean, dirty, ai);
                chunkNs[idx++] = System.nanoTime() - t0;
            }
        }
        double[] perBond = new double[chunkNs.length];
        for (int i = 0; i < perBond.length; i++) perBond[i] = chunkNs[i] / chunk;

        int nTables = Math.min(500, nBonds);
        Pricer.CashflowTable[] tables = new Pricer.CashflowTable[nTables];
        for (int i = 0; i < nTables; i++) tables[i] = scalarTable(pf, i);
        double sink = 0.0;
        for (int k = 0; k < 5000; k++) sink += Pricer.priceFloat(tables[k % nTables], pf.ytm[k % nTables]).dirty();   // warm-up
        double[] scalarNs = new double[scalarCalls];
        for (int k = 0; k < scalarCalls; k++) {
            int j = k % nTables;
            long t0 = System.nanoTime();
            sink += Pricer.priceFloat(tables[j], pf.ytm[j]).dirty();
            scalarNs[k] = System.nanoTime() - t0;
        }
        if (sink == 42.0) System.out.print("");                                  // keep JIT from eliding the loop
        double scalarMean = Arrays.stream(scalarNs).average().orElse(0.0);
        double amortMean = Arrays.stream(perBond).average().orElse(1.0);

        double[] c2 = new double[nBonds], d2 = new double[nBonds], a2 = new double[nBonds];
        for (int w = 0; w < 30; w++) priceBatchParallel(pf, chunk, c2, d2, a2);
        double[] parNs = new double[repeats];
        for (int r = 0; r < repeats; r++) {
            long t0 = System.nanoTime();
            priceBatchParallel(pf, chunk, c2, d2, a2);
            parNs[r] = System.nanoTime() - t0;
        }
        boolean identical = Arrays.equals(dirty, d2) && Arrays.equals(clean, c2) && Arrays.equals(ai, a2);

        double checksum = 0.0;
        for (double v : dirty) checksum += v;                                     // fixed order => deterministic
        return new BenchmarkReport(nBonds, seed, chunk, repeats, nBonds / medianS, nBonds / bestS, medianS * 1e3,
                pct(chunkNs, 1e3), pct(perBond, 1.0), pct(scalarNs, 1e3), scalarMean / 1e3, scalarMean / amortMean,
                Runtime.getRuntime().availableProcessors(), nBonds / (median(parNs) / 1e9), identical,
                parityVsScalar(pf, 500, 20), checksum);
    }
}
