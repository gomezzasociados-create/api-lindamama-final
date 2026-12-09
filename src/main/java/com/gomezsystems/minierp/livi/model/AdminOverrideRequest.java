package com.gomezsystems.minierp.livi.model;

public record AdminOverrideRequest(
        String text,
        Emotion emotion,
        Double gazeX,
        Double gazeY,
        String soundEffect,
        Boolean manualMode,
        String remoteAction
) {
}
