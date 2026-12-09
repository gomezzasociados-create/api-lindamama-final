package com.gomezsystems.minierp.livi.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

@Service
public class NeuralVoiceTtsService {

    private static final Logger log = LoggerFactory.getLogger(NeuralVoiceTtsService.class);
    private static final String EDGE_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final String CHROMIUM_FULL_VER = "130.0.2849.68";

    private final HttpClient httpClient;
    private final String edgeVoiceName;
    private final String openaiApiKey;

    public NeuralVoiceTtsService(
            @Value("${robot.tts.voice:es-CO-SalomeNeural}") String edgeVoiceName,
            @Value("${robot.llm.openai-api-key:}") String openaiApiKey
    ) {
        this.edgeVoiceName = edgeVoiceName;
        this.openaiApiKey = openaiApiKey == null ? "" : openaiApiKey.trim();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public byte[] synthesizeMp3(String rawText) {
        String clean = sanitizeForSpeech(rawText);
        if (clean.isEmpty()) {
            return new byte[0];
        }

        // 1. Si hay OpenAI API Key configurada, voz "nova" ultra-humana
        if (!openaiApiKey.isEmpty()) {
            try {
                byte[] oa = fetchOpenAiNovaVoice(clean);
                if (oa.length > 512) {
                    return oa;
                }
            } catch (Exception ex) {
                log.debug("OpenAI TTS no disponible, pasando a voz neural gratuita: {}", ex.getMessage());
            }
        }

        // 2. Voz Neural Humana Microsoft Edge (SalomeNeural / DaliaNeural - dulce, natural y expresiva)
        try {
            byte[] edgeAudio = fetchEdgeNeuralMp3(clean);
            if (edgeAudio.length > 512) {
                return edgeAudio;
            }
        } catch (Exception ex) {
            log.debug("Edge Neural WS fallback a Google TTS: {}", ex.getMessage());
        }

        // 3. Respaldo instantaneo Google Spanish Neural TTS
        try {
            return fetchGoogleSpanishMp3(clean);
        } catch (Exception ex) {
            log.warn("No se pudo sintetizar audio MP3 externo: {}", ex.getMessage());
            return new byte[0];
        }
    }

    private byte[] fetchEdgeNeuralMp3(String text) throws Exception {
        String secMsGec = generateSecMsGec();
        String connId = UUID.randomUUID().toString().replace("-", "");
        String wsUrl = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
                + "?TrustedClientToken=" + EDGE_TOKEN
                + "&Sec-MS-GEC=" + secMsGec
                + "&Sec-MS-GEC-Version=1-" + CHROMIUM_FULL_VER
                + "&ConnectionId=" + connId;

        ByteArrayOutputStream audioOut = new ByteArrayOutputStream();
        CompletableFuture<byte[]> doneFuture = new CompletableFuture<>();

        WebSocket.Listener listener = new WebSocket.Listener() {
            private final ByteArrayOutputStream frameBuffer = new ByteArrayOutputStream();

            @Override
            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                String msg = data.toString();
                if (msg.contains("Path:turn.end")) {
                    doneFuture.complete(audioOut.toByteArray());
                }
                webSocket.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                byte[] chunk = new byte[data.remaining()];
                data.get(chunk);
                frameBuffer.writeBytes(chunk);
                if (last) {
                    byte[] fullFrame = frameBuffer.toByteArray();
                    frameBuffer.reset();
                    if (fullFrame.length > 2) {
                        int headerLen = ((fullFrame[0] & 0xFF) << 8) | (fullFrame[1] & 0xFF);
                        int audioStart = 2 + headerLen;
                        if (audioStart < fullFrame.length) {
                            audioOut.write(fullFrame, audioStart, fullFrame.length - audioStart);
                        }
                    }
                }
                webSocket.request(1);
                return null;
            }

            @Override
            public void onError(WebSocket webSocket, Throwable error) {
                doneFuture.completeExceptionally(error);
            }
        };

        WebSocket ws = httpClient.newWebSocketBuilder()
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0")
                .connectTimeout(Duration.ofSeconds(3))
                .buildAsync(URI.create(wsUrl), listener)
                .get(3, TimeUnit.SECONDS);

        String configMsg = "Content-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n"
                + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},"
                + "\"outputFormat\":\"audio-24khz-96kbitrate-mono-mp3\"}}}}";
        ws.sendText(configMsg, true).get(2, TimeUnit.SECONDS);

        String reqId = UUID.randomUUID().toString().replace("-", "");
        String escaped = escapeXml(text);
        String ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='es-CO'>"
                + "<voice name='" + edgeVoiceName + "'>"
                + "<prosody pitch='+4Hz' rate='+3%'>" + escaped + "</prosody>"
                + "</voice></speak>";

        String ssmlFrame = "X-RequestId:" + reqId + "\r\nContent-Type:application/ssml+xml\r\nPath:ssml\r\n\r\n" + ssml;
        ws.sendText(ssmlFrame, true).get(2, TimeUnit.SECONDS);

        try {
            return doneFuture.get(6, TimeUnit.SECONDS);
        } finally {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "ok");
        }
    }

    private byte[] fetchGoogleSpanishMp3(String text) throws Exception {
        List<String> segments = splitIntoShortSentences(text, 175);
        ByteArrayOutputStream combined = new ByteArrayOutputStream();

        for (String seg : segments) {
            String encoded = URLEncoder.encode(seg, StandardCharsets.UTF_8);
            String url = "https://translate.googleapis.com/translate_tts?ie=UTF-8&client=tw-ob&tl=es-US&q=" + encoded;
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("User-Agent", "Mozilla/5.0")
                    .timeout(Duration.ofSeconds(4))
                    .GET()
                    .build();
            HttpResponse<byte[]> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() == 200 && resp.body() != null) {
                combined.write(resp.body());
            }
        }
        return combined.toByteArray();
    }

    private byte[] fetchOpenAiNovaVoice(String text) throws Exception {
        String jsonBody = "{\"model\":\"tts-1\",\"voice\":\"nova\",\"speed\":1.03,\"input\":\""
                + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://api.openai.com/v1/audio/speech"))
                .header("Authorization", "Bearer " + openaiApiKey)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(6))
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        HttpResponse<byte[]> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
        return resp.statusCode() == 200 ? resp.body() : new byte[0];
    }

    private static String generateSecMsGec() throws Exception {
        long unixSeconds = System.currentTimeMillis() / 1000L;
        long winEpochSeconds = unixSeconds + 11644473600L;
        long rounded = winEpochSeconds - (winEpochSeconds % 300L);
        long ticks = rounded * 10_000_000L;
        String toHash = ticks + EDGE_TOKEN;
        MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
        byte[] digest = sha256.digest(toHash.getBytes(StandardCharsets.US_ASCII));
        return HexFormat.of().withUpperCase().formatHex(digest);
    }

    private static String sanitizeForSpeech(String text) {
        if (text == null) return "";
        return text.replaceAll("[*#_`~<>]", " ").replaceAll("\\s+", " ").trim();
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static List<String> splitIntoShortSentences(String text, int maxLen) {
        List<String> out = new ArrayList<>();
        String[] parts = text.split("(?<=[.!?¡¿,;])\\s+");
        StringBuilder current = new StringBuilder();
        for (String part : parts) {
            if (current.length() + part.length() + 1 > maxLen && !current.isEmpty()) {
                out.add(current.toString().trim());
                current.setLength(0);
            }
            if (!current.isEmpty()) current.append(' ');
            current.append(part);
        }
        if (!current.isEmpty()) {
            out.add(current.toString().trim());
        }
        return out;
    }
}
