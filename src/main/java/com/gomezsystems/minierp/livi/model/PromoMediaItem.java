package com.gomezsystems.minierp.livi.model;

public record PromoMediaItem(
        String id,
        String title,
        String business,
        String mediaType,   // IMAGE | VIDEO
        String mediaUrl,
        String speechText,
        Emotion emotion,
        int durationSeconds,
        boolean active,
        String qrUrl
) {
    public PromoMediaItem withActive(boolean nextActive) {
        return new PromoMediaItem(id, title, business, mediaType, mediaUrl, speechText, emotion, durationSeconds, nextActive, qrUrl);
    }
}
