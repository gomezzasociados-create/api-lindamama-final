package com.gomezsystems.minierp.livi.model;

public record AdminConfigPatch(
        String robotName,
        String eventName,
        String systemPrompt,
        Boolean manualMode
) {
}
