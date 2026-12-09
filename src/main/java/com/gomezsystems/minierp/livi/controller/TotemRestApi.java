package com.gomezsystems.minierp.livi.controller;

import com.gomezsystems.minierp.livi.model.AdminConfigPatch;
import com.gomezsystems.minierp.livi.model.AdminOverrideRequest;
import com.gomezsystems.minierp.livi.model.BrainResponse;
import com.gomezsystems.minierp.livi.model.Emotion;
import com.gomezsystems.minierp.livi.model.EventStatusDto;
import com.gomezsystems.minierp.livi.model.PromoBroadcastMessage;
import com.gomezsystems.minierp.livi.model.RobotCommandMessage;
import com.gomezsystems.minierp.livi.model.VoiceInputRequest;
import com.gomezsystems.minierp.livi.service.EventMemoryService;
import com.gomezsystems.minierp.livi.service.NeuralVoiceTtsService;
import com.gomezsystems.minierp.livi.service.PromoMediaService;
import com.gomezsystems.minierp.livi.service.RobotBrainService;
import com.gomezsystems.minierp.livi.service.SpaCatalogSyncService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class TotemRestApi {

    private final RobotBrainService brain;
    private final EventMemoryService memory;
    private final NeuralVoiceTtsService ttsService;
    private final SpaCatalogSyncService spaCatalog;
    private final PromoMediaService promoMedia;
    private final SimpMessagingTemplate broker;

    public TotemRestApi(
            RobotBrainService brain,
            EventMemoryService memory,
            NeuralVoiceTtsService ttsService,
            SpaCatalogSyncService spaCatalog,
            PromoMediaService promoMedia,
            SimpMessagingTemplate broker
    ) {
        this.brain = brain;
        this.memory = memory;
        this.ttsService = ttsService;
        this.spaCatalog = spaCatalog;
        this.promoMedia = promoMedia;
        this.broker = broker;
    }

    @GetMapping(value = "/tts", produces = "audio/mpeg")
    public ResponseEntity<byte[]> streamNeuralVoice(@RequestParam("text") String text) {
        byte[] mp3 = ttsService.synthesizeMp3(text);
        if (mp3.length == 0) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType("audio/mpeg"))
                .body(mp3);
    }

    @PostMapping("/chat")
    public RobotCommandMessage handleVisitorSpeech(@RequestBody VoiceInputRequest payload) {
        String transcript = payload != null ? payload.transcript() : "";
        BrainResponse reply = brain.processVisitorSpeech(transcript);
        spaCatalog.findBestMatch(transcript).ifPresent(item ->
                broker.convertAndSend(
                        "/topic/promo",
                        new PromoBroadcastMessage(
                                "SHOW_ITEM",
                                promoMedia.isAutoPromoMode(),
                                spaCatalog.toPromoMediaItem(item),
                                System.currentTimeMillis()
                        )
                )
        );
        RobotCommandMessage outbound = RobotCommandMessage.speak(reply.emotion(), reply.text(), "REST_VOICE");
        broker.convertAndSend("/topic/robot-state", outbound);
        broker.convertAndSend("/topic/telemetry", memory.snapshot(brain.activeProviderName()));
        return outbound;
    }

    @PostMapping("/welcome")
    public RobotCommandMessage triggerProactiveGreeting() {
        BrainResponse greeting = brain.buildArrivalGreeting(false);
        RobotCommandMessage outbound = RobotCommandMessage.speak(greeting.emotion(), greeting.text(), "PROACTIVE_WELCOME");
        broker.convertAndSend("/topic/robot-state", outbound);
        broker.convertAndSend("/topic/telemetry", memory.snapshot(brain.activeProviderName()));
        return outbound;
    }

    @GetMapping("/admin/status")
    public EventStatusDto currentTelemetry() {
        return memory.snapshot(brain.activeProviderName());
    }

    @PostMapping("/admin/command")
    public RobotCommandMessage dispatchManualOverride(@RequestBody AdminOverrideRequest req) {
        if (req.manualMode() != null) {
            memory.setManualMode(req.manualMode());
        }
        Emotion targetEmotion = req.emotion() != null ? req.emotion() : Emotion.HAPPY;
        boolean hasSpeech = req.text() != null && !req.text().isBlank();
        if (hasSpeech) {
            memory.recordTurn("ADMIN_LIVE", req.text().trim(), targetEmotion);
        } else {
            memory.updateEmotion(targetEmotion);
        }
        RobotCommandMessage cmd = new RobotCommandMessage(
                targetEmotion,
                hasSpeech ? req.text().trim() : null,
                req.gazeX(),
                req.gazeY(),
                hasSpeech,
                req.soundEffect(),
                "ADMIN_PUPPET",
                System.currentTimeMillis(),
                null,
                req.remoteAction()
        );
        broker.convertAndSend("/topic/robot-state", cmd);
        broker.convertAndSend("/topic/telemetry", memory.snapshot(brain.activeProviderName()));
        return cmd;
    }

    @PutMapping("/admin/config")
    public EventStatusDto patchEventConfig(@RequestBody AdminConfigPatch patch) {
        memory.applyAdminSettings(patch.robotName(), patch.eventName(), patch.systemPrompt(), patch.manualMode());
        EventStatusDto snap = memory.snapshot(brain.activeProviderName());
        broker.convertAndSend("/topic/telemetry", snap);
        return snap;
    }
}
