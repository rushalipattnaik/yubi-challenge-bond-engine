package com.yubi.bond;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.function.Consumer;

/** Shared test helpers. */
final class Fixtures {
    private Fixtures() { }

    static BigDecimal D(String s) { return new BigDecimal(s); }

    static LocalDate ld(int y, int m, int d) { return LocalDate.of(y, m, d); }

    /** Semi-annual 5% 30/360 bond, 2024-01-15 .. 2034-01-15, unadjusted, no calendar. */
    static Bond semi(Consumer<Bond.Builder> mod) {
        Bond.Builder b = new Bond.Builder("T").couponRate("0.05").frequency(2).issueDate(ld(2024, 1, 15))
                .maturityDate(ld(2034, 1, 15)).dayCount(DayCount.THIRTY_360_US)
                .bdc(BusinessDayConvention.UNADJUSTED).calendar(HolidayCalendar.NONE);
        mod.accept(b);
        return b.build();
    }

    static Bond semi() { return semi(b -> { }); }

    /** Semi-annual 6% 30/360 bond, 2024-01-15 .. 2029-01-15, unadjusted, no calendar. */
    static Bond edge(Consumer<Bond.Builder> mod) {
        Bond.Builder b = new Bond.Builder("E").couponRate("0.06").frequency(2).issueDate(ld(2024, 1, 15))
                .maturityDate(ld(2029, 1, 15)).dayCount(DayCount.THIRTY_360_US)
                .bdc(BusinessDayConvention.UNADJUSTED).calendar(HolidayCalendar.NONE);
        mod.accept(b);
        return b.build();
    }

    static Bond edge() { return edge(b -> { }); }

    static Bond zero(LocalDate issue, LocalDate maturity, DayCount dc) {
        return new Bond.Builder("Z").couponRate(BigDecimal.ZERO).frequency(0).issueDate(issue).maturityDate(maturity)
                .dayCount(dc).bdc(BusinessDayConvention.UNADJUSTED).calendar(HolidayCalendar.NONE).build();
    }
}
