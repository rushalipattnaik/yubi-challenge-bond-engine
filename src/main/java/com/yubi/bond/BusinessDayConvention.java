package com.yubi.bond;

public enum BusinessDayConvention {
    UNADJUSTED, FOLLOWING, MODIFIED_FOLLOWING, PRECEDING;

    public static BusinessDayConvention parse(String text) {
        String key = text.trim().toUpperCase().replace(' ', '_');
        switch (key) {
            case "MODFOLLOWING": case "MOD_FOLLOWING": key = "MODIFIED_FOLLOWING"; break;
            case "NONE": key = "UNADJUSTED"; break;
            default: break;
        }
        try {
            return valueOf(key);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown business-day convention: '" + text + "'");
        }
    }
}
