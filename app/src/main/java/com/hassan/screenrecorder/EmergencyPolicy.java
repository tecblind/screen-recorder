package com.hassan.screenrecorder;

/** Pure decision for the emergency save: when the phone is too hot or storage is nearly full. */
final class EmergencyPolicy {
    private EmergencyPolicy() { }
    static final long MIN_FREE_BYTES = 100L * 1024 * 1024;
    /** PowerManager.THERMAL_STATUS_SEVERE */
    static final int THERMAL_SEVERE = 3;
    static final String HOT = "حُفظ التسجيل فورًا لأن حرارة الهاتف مرتفعة جدًا";
    static final String LOW_SPACE = "حُفظ التسجيل فورًا لأن المساحة المتبقية قليلة";

    /** Returns the spoken reason, or null when recording may continue. A negative free value means unknown. */
    static String reason(int thermalStatus, long freeBytes) {
        if (thermalStatus >= THERMAL_SEVERE) return HOT;
        if (freeBytes >= 0 && freeBytes < MIN_FREE_BYTES) return LOW_SPACE;
        return null;
    }
}
