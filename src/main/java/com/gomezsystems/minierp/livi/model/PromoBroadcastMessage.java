package com.gomezsystems.minierp.livi.model;

public record PromoBroadcastMessage(
        String action,      // AUTO_STATE | SHOW_ITEM | HIDE_ITEM | PLAYLIST_UPDATED
        boolean autoMode,
        PromoMediaItem item,
        long timestamp
) {
}
