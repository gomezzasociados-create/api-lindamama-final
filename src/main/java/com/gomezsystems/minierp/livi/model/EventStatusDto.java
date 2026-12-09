package com.gomezsystems.minierp.livi.model;

import java.util.List;

public record EventStatusDto(
        String robotName,
        String eventName,
        String systemPrompt,
        String activeLlmProvider,
        boolean manualMode,
        Emotion currentEmotion,
        int visitorsGreeted,
        int smilesDetected,
        int activeFaces,
        List<ConversationTurn> recentHistory
) {
    public record ConversationTurn(
            String role,
            String text,
            Emotion emotion,
            long timestamp
    ) {
    }
}
