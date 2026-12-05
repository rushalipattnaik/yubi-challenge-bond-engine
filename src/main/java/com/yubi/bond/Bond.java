package com.yubi.bond;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Fixed-rate bond. {@code couponRate} is an annual fraction (0.05 == 5%). Build with {@link Builder}. */
public final class Bond {
    public final String bondId;
    public final BigDecimal couponRate;
    public final int frequency;
    public final LocalDate issueDate;
    public final LocalDate maturityDate;
    public final DayCount dayCount;
    public final BigDecimal face;
    public final LocalDate firstCouponDate;
    public final LocalDate penultimateDate;
    public final String stub;
    public final BusinessDayConvention bdc;
    public final HolidayCalendar calendar;
    public final boolean eom;
    public final BigDecimal redemption;
    public final int yieldFrequency;           // compounding for zero-coupon yields (0 => annual)

    private volatile Schedule schedule;

    private Bond(Builder b) {
        bondId = b.bondId; couponRate = b.couponRate; frequency = b.frequency; issueDate = b.issueDate;
        maturityDate = b.maturityDate; dayCount = b.dayCount; face = b.face; firstCouponDate = b.firstCouponDate;
        penultimateDate = b.penultimateDate; stub = b.stub; bdc = b.bdc; calendar = b.calendar; eom = b.eom;
        redemption = b.redemption; yieldFrequency = b.yieldFrequency;
    }

    /** Lazily built, memoised cash-flow schedule (validation errors surface here). */
    public Schedule schedule() {
        Schedule s = schedule;
        if (s == null) { s = Schedule.build(this); schedule = s; }
        return s;
    }

    /** Compounding periods per year used by the yield. */
    public int compounding() { return frequency > 0 ? frequency : (yieldFrequency > 0 ? yieldFrequency : 1); }

    public Builder toBuilder() {
        return new Builder(bondId).couponRate(couponRate).frequency(frequency).issueDate(issueDate).maturityDate(maturityDate)
                .dayCount(dayCount).face(face).firstCouponDate(firstCouponDate).penultimateDate(penultimateDate).stub(stub)
                .bdc(bdc).calendar(calendar).eom(eom).redemption(redemption).yieldFrequency(yieldFrequency);
    }

    public static final class Builder {
        private final String bondId;
        private BigDecimal couponRate = BigDecimal.ZERO;
        private int frequency = 2;
        private LocalDate issueDate, maturityDate, firstCouponDate, penultimateDate;
        private DayCount dayCount = DayCount.THIRTY_360_US;
        private BigDecimal face = BigDecimal.valueOf(100), redemption = BigDecimal.valueOf(100);
        private String stub = "short";
        private BusinessDayConvention bdc = BusinessDayConvention.MODIFIED_FOLLOWING;
        private HolidayCalendar calendar = HolidayCalendar.WEEKEND;
        private boolean eom;
        private int yieldFrequency;

        public Builder(String bondId) { this.bondId = bondId; }
        public Builder couponRate(BigDecimal v) { couponRate = v; return this; }
        public Builder couponRate(String v) { couponRate = new BigDecimal(v); return this; }
        public Builder frequency(int v) { frequency = v; return this; }
        public Builder issueDate(LocalDate v) { issueDate = v; return this; }
        public Builder maturityDate(LocalDate v) { maturityDate = v; return this; }
        public Builder dayCount(DayCount v) { dayCount = v; return this; }
        public Builder face(BigDecimal v) { face = v; return this; }
        public Builder firstCouponDate(LocalDate v) { firstCouponDate = v; return this; }
        public Builder penultimateDate(LocalDate v) { penultimateDate = v; return this; }
        public Builder stub(String v) { stub = v; return this; }
        public Builder bdc(BusinessDayConvention v) { bdc = v; return this; }
        public Builder calendar(HolidayCalendar v) { calendar = v; return this; }
        public Builder eom(boolean v) { eom = v; return this; }
        public Builder redemption(BigDecimal v) { redemption = v; return this; }
        public Builder yieldFrequency(int v) { yieldFrequency = v; return this; }
        public Bond build() { return new Bond(this); }
    }
}
