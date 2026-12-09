package com.gomezsystems.minierp.livi.model;

public record VoiceInputRequest(
        String transcript,
        String visitorHint
) {
}
