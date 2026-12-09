package com.gomezsystems.minierp.livi.controller;

import com.gomezsystems.minierp.livi.model.AdminOverrideRequest;
import com.gomezsystems.minierp.livi.model.BrainResponse;
import com.gomezsystems.minierp.livi.model.Emotion;
import com.gomezsystems.minierp.livi.model.EventStatusDto;
import com.gomezsystems.minierp.livi.model.PromoBroadcastMessage;
import com.gomezsystems.minierp.livi.model.RobotCommandMessage;
import com.gomezsystems.minierp.livi.model.VisionEventMessage;
import com.gomezsystems.minierp.livi.model.VoiceInputRequest;
import com.gomezsystems.minierp.livi.service.EventMemoryService;
import com.gomezsystems.minierp.livi.service.PromoMediaService;
import com.gomezsystems.minierp.livi.service.RobotBrainService;
import com.gomezsystems.minierp.livi.service.SpaCatalogSyncService;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;

@Controller
public class VisionWsController {

    private final SimpMessagingTemplate broker;
    private final RobotBrainService brain;
    private final EventMemoryService memory;
    private final SpaCatalogSyncService spaCatalog;
    private final PromoMediaService promoMedia;

    public VisionWsController(
            SimpMessagingTemplate broker,
            RobotBrainService brain,
            EventMemoryService memory,
            SpaCatalogSyncService spaCatalog,
            PromoMediaService promoMedia
    ) {
        this.broker = broker;
        this.brain = brain;
        this.memory = memory;
        this.spaCatalog = spaCatalog;
        this.promoMedia = promoMedia;
    }

    @MessageMapping("/vision")
    public void onVisionSignal(VisionEventMessage signal) {
        if (signal == null || signal.type() == null) {
            return;
        }
        memory.setVisibleFaces(signal.faceCount());

        switch (signal.type()) {
            case "PERSON_ARRIVED" -> {
                memory.claimWelcomeWindow();
                memory.updateEmotion(Emotion.HAPPY);
            }
            case "SMILE_DETECTED" -> {
                memory.incrementSmiles();
                if (!memory.isManualMode()) {
                    Emotion joy = signal.smileScore() > 0.75 ? Emotion.LOVE_IT : Emotion.HAPPY;
                    memory.updateEmotion(joy);
                }
            }
            case "PERSON_LEFT" -> {
                if (!memory.isManualMode()) {
                    memory.updateEmotion(Emotion.IDLE);
                }
            }
            default -> {
            }
        }
        pushTelemetry();
    }

    @MessageMapping("/voice")
    public void onVoiceInput(VoiceInputRequest voice) {
        if (voice == null || voice.transcript() == null || voice.transcript().isBlank() || memory.isManualMode()) {
            return;
        }
        BrainResponse answer = brain.processVisitorSpeech(voice.transcript());
        // Si pregunto por un tratamiento especifico de Linda Mama Spa o producto de Raices, proyectar Foto + Precio + Info + QR al instante!
        var matchedItem = spaCatalog.findBestMatch(voice.transcript())
                .map(spaCatalog::toPromoMediaItem)
                .or(() -> promoMedia.findBestMatch(voice.transcript()));

        matchedItem.ifPresent(item ->
                broker.convertAndSend(
                        "/topic/promo",
                        new PromoBroadcastMessage(
                                "SHOW_ITEM",
                                promoMedia.isAutoPromoMode(),
                                item,
                                System.currentTimeMillis()
                        )
                )
        );
        emitRobotCommand(RobotCommandMessage.speak(answer.emotion(), answer.text(), "AI_VOICE"));
        pushTelemetry();
    }

    @MessageMapping("/admin")
    public void onAdminSignal(AdminOverrideRequest req) {
        if (req == null) {
            return;
        }
        if (req.manualMode() != null) {
            memory.setManualMode(req.manualMode());
        }
        Emotion target = req.emotion() != null ? req.emotion() : Emotion.HAPPY;
        boolean speak = req.text() != null && !req.text().isBlank();
        if (speak) {
            memory.recordTurn("ADMIN_LIVE", req.text().trim(), target);
        } else {
            memory.updateEmotion(target);
        }
        emitRobotCommand(new RobotCommandMessage(
                target,
                speak ? req.text().trim() : null,
                req.gazeX(),
                req.gazeY(),
                speak,
                req.soundEffect(),
                "ADMIN_WS",
                System.currentTimeMillis(),
                null,
                req.remoteAction()
        ));
        pushTelemetry();
    }

    private void emitRobotCommand(RobotCommandMessage cmd) {
        broker.convertAndSend("/topic/robot-state", cmd);
    }

    private void pushTelemetry() {
        EventStatusDto status = memory.snapshot(brain.activeProviderName());
        broker.convertAndSend("/topic/telemetry", status);
    }
}
