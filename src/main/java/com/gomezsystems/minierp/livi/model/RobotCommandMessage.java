package com.gomezsystems.minierp.livi.model;

public record RobotCommandMessage(
        Emotion emotion,
        String text,
        Double gazeX,
        Double gazeY,
        boolean speak,
        String soundEffect,
        String source,
        long timestamp,
        String handGesture,
        String remoteAction
) {
    public RobotCommandMessage(
            Emotion emotion,
            String text,
            Double gazeX,
            Double gazeY,
            boolean speak,
            String soundEffect,
            String source,
            long timestamp
    ) {
        this(emotion, text, gazeX, gazeY, speak, soundEffect, source, timestamp, null, null);
    }

    public RobotCommandMessage(
            Emotion emotion,
            String text,
            Double gazeX,
            Double gazeY,
            boolean speak,
            String soundEffect,
            String source,
            long timestamp,
            String handGesture
    ) {
        this(emotion, text, gazeX, gazeY, speak, soundEffect, source, timestamp, handGesture, null);
    }

    public static RobotCommandMessage speak(Emotion emotion, String text, String source) {
        return new RobotCommandMessage(emotion, text, null, null, true, null, source, System.currentTimeMillis(), null, null);
    }

    public static RobotCommandMessage expression(Emotion emotion, Double gazeX, Double gazeY, String soundEffect, String source) {
        return new RobotCommandMessage(emotion, null, gazeX, gazeY, false, soundEffect, source, System.currentTimeMillis(), null, null);
    }

    public static RobotCommandMessage gesture(Emotion emotion, String handGesture, String soundEffect, String source) {
        return new RobotCommandMessage(emotion, null, null, null, false, soundEffect, source, System.currentTimeMillis(), handGesture, null);
    }
}
