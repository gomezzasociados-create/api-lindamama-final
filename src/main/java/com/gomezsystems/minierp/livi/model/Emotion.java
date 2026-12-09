package com.gomezsystems.minierp.livi.model;

public enum Emotion {
    IDLE,
    HAPPY,
    LOVE_IT,
    SURPRISED,
    LISTENING,
    SPEAKING,
    KISS,
    WINK_TONGUE,
    SASSY_BROW,
    DIZZY,
    FIRE_EYES,
    TEARY_EYES,
    STAR_EYES,
    HYPNO_EYES,
    SLEEPY_EYES,
    BLUSH_WINK,
    DIAMOND_EYES,
    SPARKLE_WINK,
    CAT_EYES,
    LASER_PARTY,
    LOW_BATTERY;

    public static Emotion fromStringOrDefault(String value, Emotion fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Emotion.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }
}
