package com.gomezsystems.minierp.livi.model;

public record GalaPrizeClaimResponse(
        boolean success,
        String message,
        boolean whatsappSent,
        String claimId,
        String fullName,
        String whatsapp,
        String giftOption,
        long createdAt
) {
}
