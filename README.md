# Yubi Challenge – Problem 1: High-Precision Bond Pricing Engine (Java)

Deterministic, offline bond pricing in **pure Java 17 – no Maven, no Gradle, no third-party libraries**.
Exact `BigDecimal` and fast `double` paths (parity < 1e-10), hybrid Newton → Brent → bisection YTM solver,
duration / convexity / DV01, a price-elasticity-of-demand module, and a primitive-array batch engine that
prices 50,000 bonds in about 3 ms.

## Run it (one command)

You only need a **JDK 17 or newer** (`javac` + `java`; e.g. Eclipse Temurin). Check with `javac -version`.

| Platform | Command |
|---|---|
| Linux / macOS / WSL | `make run`  (or `./run.sh`) |
| Windows PowerShell | `.\run.ps1`  (if blocked: `powershell -ExecutionPolicy Bypass -File .\run.ps1`) |
| Docker | `docker build -t yubi-bond-engine-java .` then `docker run --rm yubi-bond-engine-java` |

The pipeline: **compile → test suite (unit + seeded property tests) → price `data/sample_bonds.csv` → 50,000-bond
benchmark → terminal summary** (about 4 s of run time; the limit is 3 minutes). Exit code is non-zero if any check fails.

No `make`? Run these two steps by hand (PowerShell):

```powershell
if (Test-Path out) { Remove-Item -Recurse -Force out }; New-Item -ItemType Directory out | Out-Null
(Get-ChildItem -Recurse src -Filter *.java | Resolve-Path -Relative) -replace '\\','/' | Set-Content -Encoding ascii out/sources.txt
javac --release 17 -encoding UTF-8 -d out "@out/sources.txt"
java -cp out com.yubi.bond.Main
```

Other targets: `make test` (tests only), `make bench`, `make clean`. Flags: `--help`
(`--skip-tests`, `--skip-bench`, `--csv PATH`, `--bench-bonds N`, `--seed`, `--precision`, `--places`).

`.env` is **optional**. Precedence: real environment variables > `.env` > `.env.example` > built-in defaults.
No API, database or internet is used at build or run time.

## Architecture (`src/main/java/com/yubi/bond`)

```
Frac, BigMath         exact rationals; arbitrary-precision ln/exp (BigDecimal has no fractional power)
Conventions           day counts 30/360 US, 30E/360, ACT/360, ACT/365F, ACT/ACT ISDA & ICMA, business-day rolls,
DayCount, BusinessDayConvention, HolidayCalendar (US, TARGET, INDIA, custom)
      │
Bond, Schedule        regular, short/long first or last stub, penultimate date, zero-coupon
      │
Pricer                CashflowTable → priceDecimal (prec 50, HALF_EVEN) | priceFloat | checkParity
      ├── YieldSolver  bracket → safeguarded Newton → Brent → bisection; BigDecimal refinement
      ├── Risk         Macaulay, Modified, Convexity, DV01
      ├── Elasticity   linear / log-linear / yield-spread demand curves × investor cohorts
      └── Vectorized   closed-form batch pricer (sequential + ForkJoin parallel) and p50/p95/p99 benchmark
Main                  CLI runner & reporter
```

Pricing model (per 100 nominal): `Dirty = Σ CF_j · (1 + y/m)^(−e_j)`, `Clean = Dirty − Accrued`, with exponents `e_j`
kept as exact fractions of a coupon period (stub-aware). Accrual dates are unadjusted; only payment dates roll.
ICMA, 30/360 and ISDA bonds pay `c/f` per regular period; ACT/360 and ACT/365F pay actual-day coupons.

## Layout

```
README.md  SUBMISSION.md  Dockerfile  Makefile  run.sh  run.ps1  .env.example  .gitignore  .vscode/settings.json
data/sample_bonds.csv              29 synthetic bonds (all day counts, frequencies, stubs, holiday maturities, negative yields)
src/main/java/com/yubi/bond/       the engine
src/test/java/com/yubi/bond/       ConventionsTest, PricingTest, InvariantsTest (property-based), EdgeCasesTest
src/test/java/com/yubi/bond/testkit/   zero-dependency JUnit-style kit: @Test, Check, Prop (seeded generators), TestRunner
```

## Testing

70 tests, run in-process by `TestRunner` (alphabetical, deterministic). Property tests (`Prop.forAll`) draw 150
examples each from a fixed seed over random day counts, calendars, stubs and roll rules, proving: dirty = clean +
accrued, price → YTM → price within 1e-10, par bond = 100 on coupon dates, strict price monotonicity, and risk
sanity. A zero-dependency kit was chosen so the project builds with only a JDK (offline, nothing to pin or download);
the annotation/assert style mirrors JUnit 5 so migrating is mechanical.

## Determinism

Fixed seeds (`java.util.Random` is specified bit-for-bit), `StrictMath` for every transcendental function (identical
results on any JVM/OS), explicit `MathContext`. All numerical outputs are reproducible; only wall-clock timings vary.
Sample data is synthetic and illustrative, not real market data.

## VS Code

Open the folder with the *Extension Pack for Java*; `.vscode/settings.json` already declares both source roots.
Run `Main` or `TestRunner` with the ▶ buttons, or use the terminal commands above.
