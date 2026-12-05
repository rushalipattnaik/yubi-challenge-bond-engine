# Yubi Challenge – Problem 1: High-Precision Bond Pricing Engine

**Name:** Rushali Pattnaik | **Roll No.:** 23BAI10871 | **GitHub:** https://github.com/rushalipattnaik/yubi-challenge-bond-engine.git | **Commit SHA:** d39684d8047af2239bb6ba9fb0319a3b8ccaefa1

## 1. Problem Definition
Price fixed-rate bonds exactly and fast: clean/dirty price, accrued interest, yield-to-maturity (YTM), duration, convexity and DV01 across day-count conventions, business-day rolls, stub periods, zero-coupons and negative yields, then batch-price 50,000+ bonds. Constraints: deterministic, offline, one command, under three minutes.

## 2. Solution Approach with Usecase
A discounted-cash-flow engine with two numerically linked paths: arbitrary-precision `BigDecimal` (reference truth) and `double` (fast), verified equal within 1e-10. Usecase: a debt-marketplace desk holds a 29-bond book (G-Secs, corporates, zero-coupons, EUR negative yields), each quoted by yield or by price. The engine returns price, accrued, YTM and risk, plus how demand from institutional cohorts reacts to repricing; the batch engine revalues the whole book on every rate tick.

## 3. User Interface Design
CLI-first: `make run`, `run.ps1` or `docker run` prints test results, a portfolio table, a cash-flow discount breakdown, cohort elasticities, benchmark percentiles and a PASS/FAIL summary. Exit code is non-zero on any failed check. Input is a plain CSV; `.env` and flags (`--skip-tests`, `--csv`, `--bench-bonds`) are optional.

## 4. System Architecture & Technical Approach
Pure Java 17, only a JDK required. Pipeline: `Conventions` → `Schedule` → `Pricer` → `YieldSolver` / `Risk` / `Elasticity` → `Vectorized` → `Main`.
- Year fractions are exact rationals (`Frac`); ICMA stubs use a quasi-coupon grid.
- Dirty = Σ CF·(1+y/m)^−e with exact fractional exponents. `BigDecimal` lacks fractional powers, so `BigMath` implements `ln`/`exp` (checked against known constants to 48 digits).
- Solver: bracket the root, accept Newton steps only inside it, else Brent, else bisection.
- Batch: closed-form annuity with `log1p`/`expm1` over `double[]`, plus a ForkJoin parallel variant.
- Elasticity: linear, constant-elasticity and yield-spread curves; the last gives E = −κ/ModifiedDuration.

## 5. Invariants, Concurrency & Edge Conditions
70 tests, including seeded property tests (150 examples each) over random day counts, calendars, stubs and roll rules:
- Dirty = Clean + Accrued (1e-40); discounted cash flows re-sum to Dirty.
- Price → YTM → Price within 1e-10; `double` equals `BigDecimal` within 1e-10.
- Par bond (coupon = YTM, coupon dates) prices at 100 (1e-35).
- Price strictly decreases in yield; risk measures match finite differences.

Edge cases: Feb-29 maturities, EOM grids, holiday rolls (payment date only), settling between accrual end and rolled payment, one day to maturity, yields ≤ −m rejected, unattainable prices raise `SolverException`. Concurrency: pricing code is pure over immutable objects; the parallel batch is verified bit-identical to sequential. `StrictMath` and fixed seeds make results reproducible on any JVM. Mutation checks confirmed tests catch injected bugs.

## 6. Empirical Benchmarks & Performance Metrics
Measured on my laptop: Intel Core i3-10110U (2 cores / 4 threads, 2.10 GHz), 8 GB RAM, Windows 11 Home, Oracle JDK 21.0.4, single thread, median of 9 runs, seed 42:

| Metric | Value |
|---|---|
| Tests + pricing + benchmark (excl. compile) | 5.6 s |
| Throughput, 50,000 bonds, 1 thread | ≈9.9 M bonds/s (5.0 ms/batch) |
| Latency per 1,000-bond chunk p50/p95/p99 | 90 / 143 / 218 µs |
| Scalar `double` path p50/p95/p99 | 6.3 / 28 / 50 µs |
| Max `double` vs `BigDecimal` difference | 1.3e-12 |

## 7. Trade-Off Analysis & Scalability Limits
- `BigDecimal` pricing costs milliseconds per bond: the audit reference, not the hot path.
- The batch path covers regular coupon-aligned bonds; stubs and ACT/360-style coupons use the scalar engine.
- Calendars are simplified (INDIA: fixed dates only); no ex-coupon periods or settlement lags.
- `StrictMath` trades some speed for cross-platform determinism.
- Memory is 8 bytes per bond per array; 10 M bonds need chunking. Next: vectorized solver, JUnit/JMH.

## 8. AI Assistance Audit Log
Tool: Claude (Anthropic) generated the initial code and tests from my specification. Human review: I read each module against the requirements, ran the full suite and pipeline locally, checked the pricer against a hand-calculated textbook bond (5% semi-annual, 10 years, 6% yield: 92.5613), and confirmed the tests fail when I deliberately break the code (for example the 30/360 rule or the accrued-interest formula). I also re-ran the benchmark on my own machine and recorded those results.
- **Issue 1 (benchmark noise):** after the in-process tests, throughput halved and p99 hit 4 ms. Diagnosis: leftover `BigDecimal` garbage and incomplete JIT warm-up. Fix: `System.gc()` before timing and 150 warm-up batches; three reruns stayed within 2%.
- **Issue 2 (missing primitive):** `BigDecimal` has no fractional power. Wrote `BigMath` (atanh/Taylor series), validated against known constants (ln 2, e) to 48 digits and the textbook bond price.

Word count: 773
