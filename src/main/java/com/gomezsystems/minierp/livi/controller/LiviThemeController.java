package com.gomezsystems.minierp.livi.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/livi/theme")
public class LiviThemeController {

    private final Path configFile;
    private final ObjectMapper mapper;
    private final SimpMessagingTemplate broker;

    private String occasion = "NONE";
    private boolean hatEnabled = true;
    private boolean decorEnabled = true;

    public LiviThemeController(
            ObjectMapper mapper,
            SimpMessagingTemplate broker,
            @Value("${robot.media-dir:uploads/livi-media}") String mediaDir
    ) {
        this.mapper = mapper;
        this.broker = broker;
        Path dir = Paths.get(mediaDir).toAbsolutePath().normalize();
        this.configFile = dir.resolve("theme.json");
    }

    @PostConstruct
    public void init() {
        try {
            Files.createDirectories(configFile.getParent());
            if (Files.exists(configFile)) {
                Map<String, Object> loaded = mapper.readValue(
                        configFile.toFile(),
                        new TypeReference<Map<String, Object>>() {}
                );
                if (loaded != null) {
                    if (loaded.get("occasion") != null) occasion = String.valueOf(loaded.get("occasion"));
                    if (loaded.get("hatEnabled") instanceof Boolean b) hatEnabled = b;
                    if (loaded.get("decorEnabled") instanceof Boolean b) decorEnabled = b;
                }
            }
        } catch (Exception ignored) {
        }
    }

    @GetMapping
    public Map<String, Object> getTheme() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("occasion", occasion);
        res.put("hatEnabled", hatEnabled);
        res.put("decorEnabled", decorEnabled);
        return res;
    }

    @PostMapping
    public Map<String, Object> updateTheme(@RequestBody Map<String, Object> body) {
        if (body != null) {
            if (body.get("occasion") != null) {
                occasion = String.valueOf(body.get("occasion")).toUpperCase().trim();
            }
            if (body.get("hatEnabled") instanceof Boolean b) {
                hatEnabled = b;
            }
            if (body.get("decorEnabled") instanceof Boolean b) {
                decorEnabled = b;
            }
        }
        Map<String, Object> state = getTheme();
        try {
            Files.createDirectories(configFile.getParent());
            mapper.writerWithDefaultPrettyPrinter().writeValue(configFile.toFile(), state);
        } catch (Exception ignored) {
        }
        broker.convertAndSend("/topic/theme", state);
        return state;
    }
}
