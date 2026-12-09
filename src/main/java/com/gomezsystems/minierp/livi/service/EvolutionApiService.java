package com.gomezsystems.minierp.livi.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.Map;

@Service
public class EvolutionApiService {

    private static final Logger log = LoggerFactory.getLogger(EvolutionApiService.class);

    private final String baseUrl;
    private final String instance;
    private final String apiKey;
    private final RestClient http;

    public EvolutionApiService(
            @Value("${robot.evolution.api-url:https://api.gomezsystems.online}") String apiUrl,
            @Value("${robot.evolution.instance:Raices}") String instance,
            @Value("${robot.evolution.api-key:7399A24922C5-40B0-A054-984C1A64DA4E}") String apiKey
    ) {
        String cleanUrl = apiUrl == null ? "" : apiUrl.trim();
        cleanUrl = cleanUrl.replaceAll("/manager/?$", "");
        while (cleanUrl.endsWith("/")) {
            cleanUrl = cleanUrl.substring(0, cleanUrl.length() - 1);
        }
        this.baseUrl = cleanUrl;
        this.instance = instance == null ? "Raices" : instance.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();

        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(5000);
        rf.setReadTimeout(10000);
        this.http = RestClient.builder().requestFactory(rf).build();
    }

    public boolean sendPrizeConfirmation(String fullName, String rawWhatsapp, String giftOption) {
        if (baseUrl.isEmpty() || apiKey.isEmpty()) {
            log.warn("Evolution API no configurada (url o apiKey vacia)");
            return false;
        }
        String normalized = normalizePhone(rawWhatsapp);
        if (normalized.length() < 8) {
            log.warn("Numero WhatsApp invalido para Evolution API: {}", rawWhatsapp);
            return false;
        }

        String safeName = fullName == null || fullName.isBlank() ? "invitado" : fullName.trim();
        String safeGift = giftOption == null || giftOption.isBlank() ? "Premio Gala 2026" : giftOption.trim();

        String text = String.format(
                "✨ ¡Hola %s! Gracias por asistir a la *Gala Networking 2026* 🌟🎁%n%n" +
                "Tu premio seleccionado: *%s* 💆‍♀️✨%n%n" +
                "Nos comunicaremos contigo para que agendes tu hora. 📲💖",
                safeName,
                safeGift
        );

        String endpoint = baseUrl + "/message/sendText/" + instance;
        try {
            String response = http.post()
                    .uri(endpoint)
                    .header("apikey", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "number", normalized,
                            "text", text
                    ))
                    .retrieve()
                    .body(String.class);
            log.info("Evolution API WhatsApp enviado a {} ({}): {}", normalized, instance, response);
            return true;
        } catch (Exception ex) {
            log.warn("Error enviando WhatsApp via Evolution API a {}: {}", normalized, ex.getMessage());
            return false;
        }
    }

    public String normalizePhone(String raw) {
        if (raw == null) {
            return "";
        }
        String digits = raw.replaceAll("[^0-9]", "");
        // Si es numero chileno de 9 digitos empezando por 9 (ej. 912345678), anteponer 56
        if (digits.length() == 9 && digits.startsWith("9")) {
            return "56" + digits;
        }
        // Si es 8 digitos (ej. 12345678), anteponer 569
        if (digits.length() == 8) {
            return "569" + digits;
        }
        return digits;
    }
}
