package com.yubi.bond;

import java.util.Map;

public enum DayCount {
    THIRTY_360_US("30/360US"), THIRTY_E_360("30E/360"), ACT_360("ACT/360"), ACT_365F("ACT/365F"),
    ACT_ACT_ISDA("ACT/ACT ISDA"), ACT_ACT_ICMA("ACT/ACT ICMA");

    public final String label;

    DayCount(String label) { this.label = label; }

    private static final Map<String, DayCount> ALIASES = Map.ofEntries(
            Map.entry("30/360", THIRTY_360_US), Map.entry("30/360US", THIRTY_360_US),
            Map.entry("30U/360", THIRTY_360_US), Map.entry("BONDBASIS", THIRTY_360_US),
            Map.entry("30/360BONDBASIS", THIRTY_360_US),
            Map.entry("30E/360", THIRTY_E_360), Map.entry("30/360E", THIRTY_E_360), Map.entry("EUROBOND", THIRTY_E_360),
            Map.entry("ACT/360", ACT_360), Map.entry("ACTUAL/360", ACT_360),
            Map.entry("ACT/365", ACT_365F), Map.entry("ACT/365F", ACT_365F), Map.entry("ACT/365FIXED", ACT_365F),
            Map.entry("ACTUAL/365F", ACT_365F), Map.entry("ACTUAL/365FIXED", ACT_365F),
            Map.entry("ACT/ACT", ACT_ACT_ISDA), Map.entry("ACT/ACTISDA", ACT_ACT_ISDA),
            Map.entry("ACTUAL/ACTUAL", ACT_ACT_ISDA), Map.entry("ACTUAL/ACTUALISDA", ACT_ACT_ISDA),
            Map.entry("ACT/ACTICMA", ACT_ACT_ICMA), Map.entry("ACTUAL/ACTUALICMA", ACT_ACT_ICMA),
            Map.entry("ACT/ACTISMA", ACT_ACT_ICMA));

    public static DayCount parse(String text) {
        String key = text.toUpperCase().replaceAll("\\s+", "").replace("(", "").replace(")", "").replace("-", "");
        DayCount dc = ALIASES.get(key);
        if (dc == null) throw new IllegalArgumentException("Unknown day-count convention: '" + text + "'");
        return dc;
    }
}
