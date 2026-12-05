package com.yubi.bond;

import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * End-to-end runner: tests -&gt; sample-portfolio pricing -&gt; 50k-bond benchmark -&gt; summary.
 * No network, no database, no third-party libraries. {@code .env} is optional: precedence is
 * real environment variables &gt; .env &gt; .env.example &gt; built-in defaults.
 */
public final class Main {
    public static final String VERSION = "1.0.0";
    private static final double PARITY_LIMIT = 1e-10;

    private Main() { }

    private static String f(String fmt, Object... a) { return String.format(Locale.ROOT, fmt, a); }

    // ---------------------------------------------------------------------------- config
    static void loadEnvFile(Path p, Map<String, String> cfg) throws IOException {
        if (!Files.isRegularFile(p)) return;
        for (String raw : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            String line = raw.trim();
            int eq = line.indexOf('=');
            if (line.isEmpty() || line.startsWith("#") || eq < 0) continue;
            String v = line.substring(eq + 1).trim();
            if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("'") && v.endsWith("'"))) v = v.substring(1, v.length() - 1);
            cfg.put(line.substring(0, eq).trim(), v);
        }
    }

    static Map<String, String> loadConfig(Path root) throws IOException {
        Map<String, String> cfg = new HashMap<>(Map.of("DATA_FILE", "data/sample_bonds.csv", "BENCH_BONDS", "50000",
                "BENCH_SEED", "42", "BENCH_CHUNK", "1000", "BENCH_REPEATS", "9", "DECIMAL_PRECISION", "50",
                "PRICE_QUOTE_PLACES", "6", "RUN_TESTS", "1"));
        loadEnvFile(root.resolve(".env.example"), cfg);          // safe defaults
        loadEnvFile(root.resolve(".env"), cfg);                  // optional user overrides
        for (String k : new ArrayList<>(cfg.keySet())) {
            String env = System.getenv(k);
            if (env != null && !env.isEmpty()) cfg.put(k, env);  // real environment wins
        }
        return cfg;
    }

    // ---------------------------------------------------------------------------- CSV -> Bond
    record Row(Bond bond, LocalDate settle, BigDecimal ytm, BigDecimal marketClean) { }

    private static LocalDate date(String s) { return s.isBlank() ? null : LocalDate.parse(s.trim()); }

    static List<Row> loadBonds(Path csv) throws IOException {
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        String[] header = lines.get(0).split(",", -1);
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < header.length; i++) col.put(header[i].trim(), i);
        List<Row> rows = new ArrayList<>();
        for (int ln = 1; ln < lines.size(); ln++) {
            if (lines.get(ln).isBlank()) continue;
            String[] c = lines.get(ln).split(",", -1);
            java.util.function.Function<String, String> g = k -> c[col.get(k)].trim();
            String id = g.apply("bond_id");
            Bond bond = new Bond.Builder(id).face(new BigDecimal(g.apply("face")))
                    .couponRate(new BigDecimal(g.apply("coupon_pct")).divide(BigDecimal.valueOf(100)))
                    .frequency(Integer.parseInt(g.apply("frequency"))).dayCount(DayCount.parse(g.apply("day_count")))
                    .bdc(BusinessDayConvention.parse(g.apply("bdc"))).calendar(HolidayCalendar.get(g.apply("calendar")))
                    .issueDate(date(g.apply("issue_date"))).maturityDate(date(g.apply("maturity_date")))
                    .firstCouponDate(date(g.apply("first_coupon_date"))).penultimateDate(date(g.apply("penultimate_date")))
                    .stub(g.apply("stub").isEmpty() ? "short" : g.apply("stub")).eom(g.apply("eom").equals("1")).build();
            BigDecimal ytm = g.apply("ytm_pct").isEmpty() ? null : new BigDecimal(g.apply("ytm_pct")).divide(BigDecimal.valueOf(100));
            BigDecimal mc = g.apply("market_clean").isEmpty() ? null : new BigDecimal(g.apply("market_clean"));
            if (ytm == null && mc == null) throw new IllegalArgumentException(id + ": need ytm_pct or market_clean");
            rows.add(new Row(bond, date(g.apply("settlement_date")), ytm, mc));
        }
        return rows;
    }

    record Priced(String id, String dc, BigDecimal clean, BigDecimal dirty, BigDecimal ai, double ytmPct, double mac,
                  double mod, double cvx, double dv01Face, double parity, double roundTrip,
                  YieldSolver.SolveResult solver, Pricer.CashflowTable table, Pricer.PriceResult result,
                  Risk.RiskMetrics risk) { }

    static Priced priceRow(Row row, int places) {
        Pricer.CashflowTable t = Pricer.buildTable(row.bond(), row.settle());
        BigDecimal y;
        Pricer.PriceResult res;
        YieldSolver.SolveResult sol;
        double rt;
        if (row.ytm() != null) {
            y = row.ytm();
            res = Pricer.priceDecimal(t, y);
            sol = YieldSolver.solve(t, res.clean().doubleValue());
            rt = Math.abs(Pricer.priceFloat(t, sol.ytm()).clean() - res.clean().doubleValue());
        } else {
            sol = YieldSolver.solve(t, row.marketClean().doubleValue());
            y = YieldSolver.refineDecimal(t, row.marketClean(), sol.ytm());
            res = Pricer.priceDecimal(t, y);
            rt = res.clean().subtract(row.marketClean()).abs().doubleValue();
        }
        Risk.RiskMetrics rk = Risk.metrics(t, y.doubleValue());
        BigDecimal[] q = res.quoted(places);
        return new Priced(row.bond().bondId, row.bond().dayCount.label, q[0], q[1], q[2], y.doubleValue() * 100, rk.macaulay(),
                rk.modified(), rk.convexity(), rk.dv01ForFace(row.bond().face.doubleValue()), Pricer.checkParity(t, y), rt, sol, t, res, rk);
    }


    /** Measured per-bond cost of each scalar stage on the sample portfolio (microseconds). */
    static double[] stageCosts(List<Row> rows) {
        final int warm = 40, reps = 120;
        double sink = 0.0;
        long build = 0, dec = 0, flt = 0, solve = 0, n = 0;
        for (int rep = 0; rep < warm + reps; rep++) {
            for (Row r : rows) {
                long t0 = System.nanoTime();
                Bond fresh = r.bond().toBuilder().build();                       // defeats schedule memoisation
                Pricer.CashflowTable t = Pricer.buildTable(fresh, r.settle());
                long t1 = System.nanoTime();
                BigDecimal y = r.ytm() != null ? r.ytm() : new BigDecimal("0.05");
                Pricer.PriceResult res = Pricer.priceDecimal(t, y);
                long t2 = System.nanoTime();
                sink += Pricer.priceFloat(t, y.doubleValue()).clean();
                long t3 = System.nanoTime();
                sink += YieldSolver.solve(t, res.clean().doubleValue()).ytm();
                long t4 = System.nanoTime();
                if (rep >= warm) { build += t1 - t0; dec += t2 - t1; flt += t3 - t2; solve += t4 - t3; n++; }
            }
        }
        if (sink == 42.0) System.out.print("");
        return new double[]{build / 1e3 / n, dec / 1e3 / n, flt / 1e3 / n, solve / 1e3 / n};
    }

    // ---------------------------------------------------------------------------- reporting
    private static void hr(String title) {
        if (title.isEmpty()) { System.out.println("-".repeat(118)); return; }
        String s = "\n" + "=".repeat(8) + " " + title + " ";
        System.out.println(s + "=".repeat(Math.max(0, 118 - s.length() + 1)));
    }

    record TestOutcome(boolean ok, String summary) { }

    /** Runs the in-process test suite via reflection (absent from production builds => skipped). */
    static TestOutcome runTests() {
        long t0 = System.nanoTime();
        try {
            Class<?> runner = Class.forName("com.yubi.bond.testkit.TestRunner");
            Method m = runner.getMethod("runAll");
            int[] r = (int[]) m.invoke(null);
            double sec = (System.nanoTime() - t0) / 1e9;
            return new TestOutcome(r[1] == 0, f("%d passed, %d failed in %.1fs", r[0], r[1], sec));
        } catch (ClassNotFoundException e) {
            return new TestOutcome(true, "test classes not on classpath (skipped)");
        } catch (ReflectiveOperationException e) {
            return new TestOutcome(false, "could not run tests: " + e);
        }
    }

    public static void main(String[] argv) throws Exception {
        Locale.setDefault(Locale.ROOT);
        Path root = Paths.get("").toAbsolutePath();
        Map<String, String> cfg = loadConfig(root);
        String csvArg = cfg.get("DATA_FILE");
        boolean skipTests = cfg.get("RUN_TESTS").equals("0"), skipBench = false;
        int benchBonds = Integer.parseInt(cfg.get("BENCH_BONDS")), chunk = Integer.parseInt(cfg.get("BENCH_CHUNK")),
                repeats = Integer.parseInt(cfg.get("BENCH_REPEATS")), precision = Integer.parseInt(cfg.get("DECIMAL_PRECISION")),
                places = Integer.parseInt(cfg.get("PRICE_QUOTE_PLACES"));
        long seed = Long.parseLong(cfg.get("BENCH_SEED"));
        for (int i = 0; i < argv.length; i++) {
            switch (argv[i]) {
                case "--csv": csvArg = argv[++i]; break;
                case "--skip-tests": skipTests = true; break;
                case "--skip-bench": skipBench = true; break;
                case "--bench-bonds": benchBonds = Integer.parseInt(argv[++i]); break;
                case "--seed": seed = Long.parseLong(argv[++i]); break;
                case "--chunk": chunk = Integer.parseInt(argv[++i]); break;
                case "--repeats": repeats = Integer.parseInt(argv[++i]); break;
                case "--precision": precision = Integer.parseInt(argv[++i]); break;
                case "--places": places = Integer.parseInt(argv[++i]); break;
                case "--help": case "-h":
                    System.out.println("Usage: java -cp out com.yubi.bond.Main [--skip-tests] [--skip-bench] [--csv PATH] [--bench-bonds N]\n"
                            + "       [--seed S] [--chunk N] [--repeats N] [--precision DIGITS] [--places N]");
                    return;
                default:
                    System.err.println("Unknown argument: " + argv[i]);
                    System.exit(2);
            }
        }

        Conventions.setDecimalPrecision(precision);
        long start = System.nanoTime();
        boolean okAll = true;
        System.out.println("Yubi Challenge - Problem 1: High-Precision Bond Pricing Engine (Java) v" + VERSION);
        System.out.println(f("Java %s | Decimal precision %d | quotes at %d dp", System.getProperty("java.version"), precision, places));

        // 1) tests ------------------------------------------------------------------
        TestOutcome tests = null;
        if (!skipTests) {
            hr("1/3  TEST SUITE (unit + seeded property-based tests)");
            tests = runTests();
            okAll &= tests.ok();
            System.out.println((tests.ok() ? "PASS  " : "FAIL  ") + tests.summary());
        }

        // 2) sample portfolio ----------------------------------------------------------
        hr("2/3  SAMPLE PORTFOLIO  (BigDecimal pricing; double parity; YTM solver; risk)");
        Path csv = Paths.get(csvArg);
        if (!csv.isAbsolute()) csv = root.resolve(csv);
        List<Priced> rows = new ArrayList<>();
        for (Row r : loadBonds(csv)) rows.add(priceRow(r, places));
        System.out.println(f("%-19s%-13s%13s%13s%11s%9s%8s%8s%9s%11s", "Bond", "DayCount", "Clean", "Dirty", "Accrued", "YTM %", "MacD", "ModD", "Convex", "DV01/face"));
        hr("");
        double maxPar = 0, maxRt = 0;
        List<String> fallbacks = new ArrayList<>();
        Map<String, Integer> methods = new TreeMap<>();
        for (Priced r : rows) {
            System.out.println(f("%-19s%-13s%13s%13s%11s%9.4f%8.3f%8.3f%9.2f%11.2f", r.id(), r.dc(), r.clean().toPlainString(),
                    r.dirty().toPlainString(), r.ai().toPlainString(), r.ytmPct(), r.mac(), r.mod(), r.cvx(), r.dv01Face()));
            maxPar = Math.max(maxPar, r.parity());
            maxRt = Math.max(maxRt, r.roundTrip());
            if (r.solver().fellBack()) fallbacks.add(r.id());
            methods.merge(r.solver().method(), 1, Integer::sum);
        }
        boolean parityOk = maxPar < PARITY_LIMIT, rtOk = maxRt < PARITY_LIMIT;
        okAll &= parityOk && rtOk;
        System.out.println(f("%nBonds priced: %d | max |double-BigDecimal| = %.2e (%s < 1e-10) | max round-trip price residual = %.2e (%s)",
                rows.size(), maxPar, parityOk ? "OK" : "FAIL", maxRt, rtOk ? "OK" : "FAIL"));
        System.out.println("Solver: methods used " + methods + "; Newton->Brent fallbacks: " + (fallbacks.isEmpty() ? "none" : fallbacks));

        Priced demo = rows.get(0);
        for (Priced r : rows) if (r.table().size() >= 3 && r.table().size() <= 8) { demo = r; break; }
        hr(f("Cash-flow discount breakdown: %s @ YTM %.4f%% (settle %s)", demo.id(), demo.ytmPct(), demo.table().settle));
        System.out.println(f("%-12s%14s%12s%16s%16s", "Pay date", "Cash flow", "Exponent", "Disc. factor", "PV"));
        for (Pricer.CashflowPV cf : demo.result().breakdown()) {
            System.out.println(f("%-12s%14s%12.6f%16s%16s", cf.payDate(), Pricer.quantize(cf.amount(), 6).toPlainString(),
                    cf.exponent().doubleValue(), Pricer.quantize(cf.discountFactor(), 10).toPlainString(),
                    Pricer.quantize(cf.pv(), 8).toPlainString()));
        }
        System.out.println(f("Sum PV (dirty) = %s | Accrued = %s | Clean = %s", Pricer.quantize(demo.result().dirty(), 8).toPlainString(),
                Pricer.quantize(demo.result().accrued(), 8).toPlainString(), Pricer.quantize(demo.result().clean(), 8).toPlainString()));

        double pRef = demo.result().dirty().doubleValue();
        List<Elasticity.Cohort> cohorts = Elasticity.defaultCohorts(pRef, demo.risk().modified());
        hr(f("Price elasticity of demand by cohort: %s @ dirty %.4f", demo.id(), pRef));
        for (Map.Entry<String, double[]> e : Elasticity.cohortReport(cohorts, pRef).entrySet()) {
            System.out.println(f("  %-42s Q=%8.2f   E=%7.3f  (%s)", e.getKey(), e.getValue()[0], e.getValue()[1], Elasticity.classify(e.getValue()[1])));
        }
        double agg = Elasticity.aggregateElasticity(cohorts, pRef);
        System.out.println(f("  %-42s %10s   E=%7.3f  (%s)", "Demand-weighted aggregate", "", agg, Elasticity.classify(agg)));

        // 3) benchmark -------------------------------------------------------------------
        Vectorized.BenchmarkReport b = null;
        if (!skipBench) {
            hr(f("3/3  VECTORIZED BENCHMARK  (%,d synthetic bonds, seed %d)", benchBonds, seed));
            b = Vectorized.runBenchmark(benchBonds, seed, chunk, repeats, 2000);
            System.out.println(f("Throughput (median full batch, 1 thread): %,14.0f bonds/sec (best %,.0f); full batch %.2f ms",
                    b.throughputMedianBps(), b.throughputBestBps(), b.fullBatchMsMedian()));
            System.out.println(f("Batch latency / %d-bond chunk:   p50 %.1f us | p95 %.1f us | p99 %.1f us", chunk,
                    b.chunkLatencyUs().p50(), b.chunkLatencyUs().p95(), b.chunkLatencyUs().p99()));
            System.out.println(f("Amortised per-bond latency:         p50 %.1f ns | p95 %.1f ns | p99 %.1f ns",
                    b.perBondNs().p50(), b.perBondNs().p95(), b.perBondNs().p99()));
            System.out.println(f("Scalar double path (1 bond/call):   p50 %.1f us | p95 %.1f us | p99 %.1f us  -> batch speed-up x%.0f",
                    b.scalarLatencyUs().p50(), b.scalarLatencyUs().p95(), b.scalarLatencyUs().p99(), b.speedupVsScalar()));
            System.out.println(f("Parallel (%d threads, ForkJoin):    %,14.0f bonds/sec | bit-identical to sequential: %s",
                    b.threads(), b.parallelThroughputBps(), b.parallelIdentical()));
            boolean bOk = b.parity().maxVsFloatScalar() < PARITY_LIMIT && b.parity().maxVsDecimal() < PARITY_LIMIT && b.parallelIdentical();
            okAll &= bOk;
            System.out.println(f("Parity: batch vs scalar double %.2e | vs BigDecimal %.2e (%s < 1e-10) | deterministic checksum %.6f",
                    b.parity().maxVsFloatScalar(), b.parity().maxVsDecimal(), bOk ? "OK" : "FAIL", b.checksum()));

            // measured scalar stage costs -> 10x scale projection (500,000 bonds)
            double[] sc = stageCosts(loadBonds(csv));
            final double n10 = 10.0 * benchBonds;
            System.out.println(f("%nScalar stage cost per bond (sample portfolio): schedule+table %.1f us | BigDecimal price %.1f us | double price %.2f us | YTM solve %.1f us",
                    sc[0], sc[1], sc[2], sc[3]));
            System.out.println(f("10x scale (%,.0f bonds), single thread: batch kernel %.0f ms | schedule+table build %.1f s | BigDecimal audit of every bond %.1f s | YTM solve for every bond %.1f s",
                    n10, n10 / b.throughputMedianBps() * 1e3, n10 * sc[0] / 1e6, n10 * sc[1] / 1e6, n10 * sc[3] / 1e6));
        }

        // summary -----------------------------------------------------------------------
        double elapsed = (System.nanoTime() - start) / 1e9;
        hr("SUMMARY");
        if (tests != null) System.out.println("  Tests ........ " + (tests.ok() ? "PASS" : "FAIL") + "  (" + tests.summary() + ")");
        System.out.println(f("  Pricing ...... %s  (%d bonds, parity %.1e, round-trip %.1e)", parityOk && rtOk ? "PASS" : "FAIL", rows.size(), maxPar, maxRt));
        if (b != null) System.out.println(f("  Benchmark .... %s  (%,.0f bonds/sec, p99 %.0f us / %d-bond chunk)", okAll ? "PASS" : "CHECK",
                b.throughputMedianBps(), b.chunkLatencyUs().p99(), chunk));
        System.out.println(f("  Total runtime: %.1fs   RESULT: %s", elapsed, okAll ? "ALL CHECKS PASSED" : "FAILURES DETECTED"));
        System.exit(okAll ? 0 : 1);
    }
}
