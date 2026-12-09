package com.gomezsystems.minierp.livi.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/livi/backgrounds")
public class LiviBackgroundController {

    private final Path mediaDir;
    private final Path configFile;
    private final ObjectMapper mapper;
    private final SimpMessagingTemplate broker;

    private final Map<String, Map<String, String>> backgrounds = new LinkedHashMap<>();

    public LiviBackgroundController(
            ObjectMapper mapper,
            SimpMessagingTemplate broker,
            @Value("${robot.media-dir:uploads/livi-media}") String mediaDir
    ) {
        this.mapper = mapper;
        this.broker = broker;
        this.mediaDir = Paths.get(mediaDir).toAbsolutePath().normalize();
        this.configFile = this.mediaDir.resolve("backgrounds.json");
    }

    @PostConstruct
    public void init() {
        try {
            Files.createDirectories(mediaDir);
            if (Files.exists(configFile)) {
                Map<String, Map<String, String>> loaded = mapper.readValue(
                        configFile.toFile(),
                        new TypeReference<Map<String, Map<String, String>>>() {}
                );
                if (loaded != null) {
                    backgrounds.putAll(loaded);
                }
            }
        } catch (Exception ignored) {
        }
    }

    @GetMapping
    public Map<String, Map<String, String>> getAll() {
        return new LinkedHashMap<>(backgrounds);
    }

    @PostMapping(value = "/{mode}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Map<String, String>> uploadBackground(
            @PathVariable("mode") String mode,
            @RequestParam("file") MultipartFile file
    ) throws Exception {
        String cleanMode = mode == null ? "normal" : mode.toLowerCase().replaceAll("[^a-z0-9_-]", "");
        if (cleanMode.isEmpty()) cleanMode = "normal";

        String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "bg.jpg";
        String ext = "";
        int dot = original.lastIndexOf('.');
        if (dot >= 0) ext = original.substring(dot).toLowerCase();

        String contentType = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        boolean isVideo = contentType.startsWith("video/")
                || ext.equals(".mp4") || ext.equals(".webm") || ext.equals(".mov") || ext.equals(".m4v");

        Files.createDirectories(mediaDir);
        String filename = "bg-" + cleanMode + "-" + System.currentTimeMillis() + (ext.isEmpty() ? (isVideo ? ".mp4" : ".jpg") : ext);
        Path target = mediaDir.resolve(filename).normalize();
        Files.copy(file.getInputStream(), target, StandardCopyOption.REPLACE_EXISTING);

        Map<String, String> entry = new LinkedHashMap<>();
        entry.put("url", "/api/livi/backgrounds/file/" + filename);
        entry.put("type", isVideo ? "video" : "image");
        entry.put("filename", filename);
        backgrounds.put(cleanMode, entry);

        saveAndBroadcast();
        return getAll();
    }

    @DeleteMapping("/{mode}")
    public Map<String, Map<String, String>> resetBackground(@PathVariable("mode") String mode) {
        String cleanMode = mode == null ? "normal" : mode.toLowerCase().replaceAll("[^a-z0-9_-]", "");
        backgrounds.remove(cleanMode);
        saveAndBroadcast();
        return getAll();
    }

    @GetMapping("/file/{filename}")
    public ResponseEntity<Resource> serveBackgroundFile(@PathVariable("filename") String filename) throws Exception {
        Path target = mediaDir.resolve(filename).normalize();
        if (!target.startsWith(mediaDir) || !Files.exists(target)) {
            return ResponseEntity.notFound().build();
        }
        Resource resource = new UrlResource(target.toUri());
        MediaType mediaType = MediaTypeFactory.getMediaType(resource)
                .orElse(MediaType.APPLICATION_OCTET_STREAM);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                .contentType(mediaType)
                .body(resource);
    }

    private void saveAndBroadcast() {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(configFile.toFile(), backgrounds);
        } catch (Exception ignored) {
        }
        broker.convertAndSend("/topic/backgrounds", getAll());
    }
}
