package com.gomezsystems.minierp.livi.controller;

import com.gomezsystems.minierp.livi.model.GestureDefinition;
import com.gomezsystems.minierp.livi.model.RobotCommandMessage;
import com.gomezsystems.minierp.livi.service.EventMemoryService;
import com.gomezsystems.minierp.livi.service.GestureCatalogService;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/gestures")
public class GestureController {

    private final GestureCatalogService catalog;
    private final SimpMessagingTemplate broker;
    private final EventMemoryService memory;

    public GestureController(
            GestureCatalogService catalog,
            SimpMessagingTemplate broker,
            EventMemoryService memory
    ) {
        this.catalog = catalog;
        this.broker = broker;
        this.memory = memory;
    }

    @GetMapping
    public List<GestureDefinition> listGestures() {
        return catalog.listAll();
    }

    @PostMapping("/{id}/trigger")
    public ResponseEntity<GestureDefinition> triggerGesture(@PathVariable("id") String id) {
        return catalog.findById(id)
                .map(def -> {
                    emit(def);
                    return ResponseEntity.ok(def);
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/random")
    public GestureDefinition triggerRandom(@RequestParam(value = "category", required = false) String category) {
        GestureDefinition def = catalog.pickRandom(category);
        emit(def);
        return def;
    }

    private void emit(GestureDefinition def) {
        memory.updateEmotion(def.emotion());
        RobotCommandMessage cmd = RobotCommandMessage.gesture(
                def.emotion(),
                def.handGesture(),
                def.soundEffect(),
                "BACKEND_GESTURE_" + def.id()
        );
        broker.convertAndSend("/topic/robot-state", cmd);
    }
}
