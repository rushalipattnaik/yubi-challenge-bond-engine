**Submission Header:** Problem 1 – High-Precision Bond Pricing Engine  
**Candidate Name:** Rushali Pattnaik  
**Institution & Roll Identifier:** VIT Bhopal University | 23BAI10871  
**GitHub Repository Link:** https://github.com/rushalipattnaik/yubi-challenge-bond-engine.git  
**Target Commit Hash:** 604540e955b75cdd48186639570267f9988fd741

## 1. Problem Definition
- Price fixed-rate bonds exactly and fast: clean/dirty price, accrued interest, yield-to-maturity (YTM), duration, convexity, DV01, price elasticity of demand.
- Term sheets vary: six day counts, holiday rolls, stubs, zero-coupons, negative yields.
- Constraints: deterministic, offline, one command, under three minutes, 50,000+ bonds per batch.

## 2. Solution Approach with Usecase
1. The user supplies a term-sheet CSV (coupon, frequency, dates, day count, calendar) with a yield or a quoted price per bond.
2. One command compiles, runs the tests, prices every bond, then benchmarks.
3. Per bond: schedule → cash flows → clean/dirty/accrued, solved YTM, risk, discount breakdown and cohort elasticity.
4. A desk revalues 50,000 bonds per rate tick in milliseconds.

Trade-offs: exact `BigDecimal` audit reference versus `double` speed (proven within 1e-10); zero dependencies (nothing to pin) versus a hand-written test kit; `StrictMath` determinism versus raw speed.

## 3. User Interface Design
CLI only (evaluation is automated): test result, portfolio table, cash-flow breakdown, cohort elasticity, benchmark percentiles, PASS/FAIL summary; non-zero exit on failure. Flags: `--csv`, `--skip-tests`, `--bench-bonds`.

## 4. System Architecture & Technical Approach
Formulation (per 100 nominal): Dirty = Σ CF·(1+y/m)^−e; Clean = Dirty − Accrued; exponents e are exact fractions of a period (ICMA quasi-coupon grid for stubs). Macaulay = Σ(e/m)·PV/Dirty; Modified = Macaulay/(1+y/m); DV01 = Modified·Dirty·1e-4. Elasticity E = (dQ/Q)/(dP/P): linear −bP/(a−bP), constant −ε, yield-spread −κ/Modified.
- `Frac` (BigInteger rationals): day counts never touch floats.
- `BigMath`: `BigDecimal` lacks fractional powers, so ln/exp are implemented.
- Price is strictly decreasing and convex in yield, so the root is bracketed; safeguarded Newton, then Brent, then bisection cannot diverge.
- Batch: closed-form annuity (`log1p`/`expm1`) over `double[]`, O(N), allocation-free; ForkJoin chunks.

## 5. Invariants, Concurrency & Edge Conditions
Property tests (150 seeded examples each) over random day counts, calendars, stubs and rolls prove:
- Dirty = Clean + Accrued (1e-40); cash flows re-sum to Dirty.
- Price → YTM → Price within 1e-10; `double` equals `BigDecimal` within 1e-10.
- Par bond (coupon = YTM, coupon dates) = 100 (1e-35); price strictly falls as yield rises.

Edge cases: Feb-29 maturities, EOM grids, holiday rolls, settling between accrual end and rolled payment, one day to maturity, yields ≤ −m rejected, unattainable prices raise. 70 tests. Pricing is pure over immutable objects; parallel output is bit-identical to sequential.

## 6. Empirical Benchmarks & Performance Metrics
Environment: Intel i3-10110U (2 cores/4 threads), 8 GB RAM, Windows 11, Oracle JDK 21.0.4, one thread, median of 9 runs, 150 warm-up batches, seed 42. Data: 29 synthetic sample bonds; 50,000 synthetic bonds (coupon 0–12%, 1–30 years, yields −0.5% to 15%).

| Metric | Value |
|---|---|
| Tests + pricing + benchmark (excl. compile) | 5.9 s |
| Throughput, 50,000 bonds | ≈11.2 M bonds/s (4.5 ms/batch) |
| Latency per 1,000-bond chunk p50/p95/p99 | 79 / 122 / 195 µs |
| Scalar `double` path p50/p95/p99 | 4.0 / 13 / 15 µs |
| Max `double` vs `BigDecimal` difference | 1.3e-12 |

## 7. Trade-Off Analysis & Scalability Limits
Trade-offs: prebuilt cash-flow tables cost memory but make repricing cheap; calendars are simplified; no ex-coupon periods.

At 10× (500,000 bonds) the batch kernel stays at tens of milliseconds (≈45 ms). Measured per-bond scalar costs expose the real bottlenecks: schedule and table construction ≈145 µs (≈72 s single-threaded), exact `BigDecimal` pricing ≈232 µs (≈116 s), YTM solve ≈12 µs, against ≈2 µs for a `double` reprice. Remediation:
- Cache schedules by convention and dates; build `double`-only tables, skipping `Frac`/`BigDecimal` allocation.
- Shard bonds across cores or JVMs (independent, deterministic).
- Exact audit on a seeded 1% sample online, full audit offline.
- Columnar arrays, Vector API, vectorized solver.

## 8. AI Assistance Audit Log
Engines: Used Gemini 4 Hydrogen (Google) to understand problem statements and refine the specifications, and Claude Sonnet 5.5 (Anthropic) for code and test generation. No other AI tools were used. Human review: I read each module against the requirements, ran everything locally, checked the pricer against a hand-calculated textbook bond (5% semi-annual, 10 years, 6% yield: 92.5613), confirmed tests fail when I deliberately break the code, and re-ran the benchmark on my machine.
- **Flawed test:** an AI-written assertion used a ternary that could never fail. Caught in review; replaced with direct assertions, including a negative-floor case.
- **Flawed benchmark assumption:** the AI assumed 40 warm-up batches sufficed. After the in-process tests, throughput halved and p99 hit 4 ms. Diagnosis: leftover `BigDecimal` garbage and incomplete JIT compilation. Fix: `System.gc()` before timing, 150 warm-up batches; reruns within 2%.

Word count: 788