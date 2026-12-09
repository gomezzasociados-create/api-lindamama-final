package com.gomezsystems.minierp.livi.model;

public record GestureDefinition(
        String id,
        String category,
        String icon,
        String label,
        Emotion emotion,
        String handGesture,
        String soundEffect,
        int durationMs
) {
}
