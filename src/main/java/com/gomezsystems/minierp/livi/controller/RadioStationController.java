package com.gomezsystems.minierp.livi.controller;

import com.gomezsystems.minierp.livi.model.MusicTrack;
import com.gomezsystems.minierp.livi.model.RadioStateDto;
import com.gomezsystems.minierp.livi.service.RadioStationService;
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
import java.util.Map;

@RestController
@RequestMapping("/api/radio")
public class RadioStationController {

    private final RadioStationService radioService;
    private final SimpMessagingTemplate broker;

    public RadioStationController(RadioStationService radioService, SimpMessagingTemplate broker) {
        this.radioService = radioService;
        this.broker = broker;
    }

    @GetMapping("/state")
    public RadioStateDto getState() {
        return radioService.getState();
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public RadioStateDto uploadAudio(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title
    ) throws Exception {
        radioService.uploadMp3(file, title);
        return broadcastState();
    }

    @PostMapping("/youtube")
    public RadioStateDto addYoutube(@RequestBody Map<String, String> body) {
        String url = body.getOrDefault("url", "");
        String title = body.getOrDefault("title", "");
        if (!url.isBlank()) {
            radioService.addYoutubeUrl(url, title);
        }
        return broadcastState();
    }

    @PostMapping("/config")
    public RadioStateDto updateConfig(@RequestBody Map<String, Object> body) {
        Boolean enabled = body.get("enabled") instanceof Boolean b ? b : null;
        Integer normalVol = body.get("normalVolume") instanceof Number n ? n.intValue() : null;
        Integer duckVol = body.get("duckVolume") instanceof Number n ? n.intValue() : null;
        String trackId = body.get("currentTrackId") instanceof String s ? s : null;
        radioService.updateConfig(enabled, normalVol, duckVol, trackId);
        return broadcastState();
    }

    @PostMapping("/next")
    public RadioStateDto nextTrack() {
        radioService.nextTrack();
        return broadcastState();
    }

    @PostMapping("/toggle/{id}")
    public ResponseEntity<RadioStateDto> toggleTrack(@PathVariable String id) {
        return radioService.toggleTrack(id)
                .map(t -> ResponseEntity.ok(broadcastState()))
                .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<RadioStateDto> deleteTrack(@PathVariable String id) {
        if (!radioService.deleteTrack(id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(broadcastState());
    }

    @GetMapping("/files/{filename}")
    public ResponseEntity<Resource> streamAudio(@PathVariable String filename) throws Exception {
        Path file = radioService.resolveAudioFile(filename);
        if (!Files.exists(file)) {
            return ResponseEntity.notFound().build();
        }
        Resource resource = new UrlResource(file.toUri());
        MediaType mediaType = MediaTypeFactory.getMediaType(resource)
                .orElse(MediaType.parseMediaType("audio/mpeg"));

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                .contentType(mediaType)
                .body(resource);
    }

    private RadioStateDto broadcastState() {
        RadioStateDto state = radioService.getState();
        broker.convertAndSend("/topic/radio", state);
        return state;
    }
}
