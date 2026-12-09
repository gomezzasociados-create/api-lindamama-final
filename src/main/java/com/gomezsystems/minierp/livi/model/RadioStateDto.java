package com.gomezsystems.minierp.livi.model;

import java.util.List;

public record RadioStateDto(
        boolean enabled,
        int normalVolume,
        int duckVolume,
        String currentTrackId,
        List<MusicTrack> tracks
) {
}
