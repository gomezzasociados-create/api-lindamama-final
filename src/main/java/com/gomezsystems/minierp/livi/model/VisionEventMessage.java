package com.gomezsystems.minierp.livi.model;

public record VisionEventMessage(
        String type,       // PERSON_ARRIVED | SMILE_DETECTED | PERSON_LEFT | GAZE_UPDATE
        double gazeX,
        double gazeY,
        double smileScore,
        double proximity,
        int faceCount
) {
}
