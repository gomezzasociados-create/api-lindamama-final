package com.gomezsystems.minierp.livi.model;

public record MusicTrack(
        String id,
        String title,
        String sourceType,  // MP3 | YOUTUBE
        String url,
        boolean active
) {
    public MusicTrack withActive(boolean next) {
        return new MusicTrack(id, title, sourceType, url, next);
    }
}
