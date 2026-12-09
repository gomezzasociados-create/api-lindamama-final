package com.gomezsystems.minierp.livi.controller;

import com.gomezsystems.minierp.livi.model.Emotion;
import com.gomezsystems.minierp.livi.model.PromoBroadcastMessage;
import com.gomezsystems.minierp.livi.model.PromoMediaItem;
import com.gomezsystems.minierp.livi.model.RobotCommandMessage;
import com.gomezsystems.minierp.livi.service.PromoMediaService;
import com.gomezsystems.minierp.livi.service.SpaCatalogSyncService;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/media")
public class PromoMediaController {

    private final PromoMediaService mediaService;
    private final SpaCatalogSyncService spaCatalog;
    private final SimpMessagingTemplate broker;

    public PromoMediaController(
            PromoMediaService mediaService,
            SpaCatalogSyncService spaCatalog,
            SimpMessagingTemplate broker
    ) {
        this.mediaService = mediaService;
        this.spaCatalog = spaCatalog;
        this.broker = broker;
    }

    @PostMapping("/sync-spa")
    public Map<String, Object> syncSpaFromEasyPanel() {
        int count = spaCatalog.syncFromEasyPanel();
        return Map.of("syncedCount", count, "items", spaCatalog.getCatalog());
    }

    @GetMapping("/spa-catalog")
    public Map<String, Object> getSpaCatalog() {
        return Map.of("count", spaCatalog.getCatalog().size(), "items", spaCatalog.getCatalog());
    }

    @GetMapping("/list")
    public Map<String, Object> getPlaylistAndState() {
        return Map.of(
                "autoMode", mediaService.isAutoPromoMode(),
                "items", mediaService.getAll()
        );
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public PromoMediaItem uploadMedia(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "business", required = false, defaultValue = "RAICES") String business,
            @RequestParam(value = "speechText", required = false) String speechText,
            @RequestParam(value = "emotion", required = false, defaultValue = "HAPPY") String emotionStr,
            @RequestParam(value = "durationSeconds", required = false, defaultValue = "14") int durationSeconds,
            @RequestParam(value = "qrUrl", required = false) String qrUrl
    ) throws Exception {
        Emotion emo = Emotion.fromStringOrDefault(emotionStr, Emotion.HAPPY);
        PromoMediaItem saved = mediaService.saveUploadedMedia(file, title, business, speechText, emo, durationSeconds, qrUrl);
        broadcastPromo("PLAYLIST_UPDATED", null);
        return saved;
    }

    @PostMapping("/toggle/{id}")
    public ResponseEntity<PromoMediaItem> toggleItem(@PathVariable String id) {
        return mediaService.toggleActive(id)
                .map(updated -> {
                    broadcastPromo("PLAYLIST_UPDATED", updated);
                    return ResponseEntity.ok(updated);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteItem(@PathVariable String id) {
        boolean removed = mediaService.deleteById(id);
        if (!removed) return ResponseEntity.notFound().build();
        broadcastPromo("PLAYLIST_UPDATED", null);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/auto-mode")
    public Map<String, Object> setAutoMode(@RequestBody Map<String, Boolean> body) {
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        mediaService.setAutoPromoMode(enabled);
        broadcastPromo("AUTO_STATE", null);
        return Map.of("autoMode", enabled);
    }

    @PostMapping("/play/{id}")
    public ResponseEntity<PromoMediaItem> playNow(@PathVariable String id) {
        return mediaService.findById(id)
                .map(item -> {
                    broadcastPromo("SHOW_ITEM", item);
                    if (item.speechText() != null && !item.speechText().isBlank()) {
                        broker.convertAndSend(
                                "/topic/robot-state",
                                RobotCommandMessage.speak(item.emotion(), item.speechText(), "PROMO_SPOT")
                        );
                    }
                    return ResponseEntity.ok(item);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/hide")
    public void hideShowcase() {
        broadcastPromo("HIDE_ITEM", null);
    }

    @PostMapping("/spa-show/{id}")
    public ResponseEntity<PromoMediaItem> showSpaTreatment(
            @PathVariable String id,
            @RequestParam(value = "speak", defaultValue = "true") boolean speak
    ) {
        return spaCatalog.getCatalog().stream()
                .filter(it -> id.equals(it.id()))
                .findFirst()
                .map(it -> {
                    PromoMediaItem promo = spaCatalog.toPromoMediaItem(it);
                    broadcastPromo("SHOW_ITEM", promo);
                    if (speak) {
                        broker.convertAndSend(
                                "/topic/robot-state",
                                RobotCommandMessage.speak(Emotion.LOVE_IT, spaCatalog.buildSpokenPitch(it), "ADMIN_SPA_SHOW")
                        );
                    }
                    return ResponseEntity.ok(promo);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/files/{filename}")
    public ResponseEntity<Resource> serveFile(@PathVariable String filename) throws Exception {
        Path file = mediaService.resolveMediaFile(filename);
        if (!Files.exists(file)) {
            return ResponseEntity.notFound().build();
        }
        Resource resource = new UrlResource(file.toUri());
        MediaType mediaType = MediaTypeFactory.getMediaType(resource)
                .orElse(MediaType.APPLICATION_OCTET_STREAM);

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                .contentType(mediaType)
                .body(resource);
    }

    private void broadcastPromo(String action, PromoMediaItem item) {
        broker.convertAndSend(
                "/topic/promo",
                new PromoBroadcastMessage(action, mediaService.isAutoPromoMode(), item, System.currentTimeMillis())
        );
    }
}
