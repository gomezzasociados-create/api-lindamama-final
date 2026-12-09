package com.gomezsystems.minierp.livi.service;

import com.gomezsystems.minierp.livi.model.Emotion;
import com.gomezsystems.minierp.livi.model.EventStatusDto;
import com.gomezsystems.minierp.livi.model.EventStatusDto.ConversationTurn;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class EventMemoryService {

    private final AtomicReference<String> robotName;
    private final AtomicReference<String> eventName;
    private final AtomicReference<String> systemPrompt;
    private final long cooldownMillis;

    private final AtomicBoolean manualMode = new AtomicBoolean(false);
    private final AtomicReference<Emotion> activeEmotion = new AtomicReference<>(Emotion.IDLE);
    private final AtomicInteger greetedCount = new AtomicInteger(0);
    private final AtomicInteger smileCount = new AtomicInteger(0);
    private final AtomicInteger visibleFaces = new AtomicInteger(0);
    private final AtomicLong lastGreetingAt = new AtomicLong(0L);
    private final LinkedList<ConversationTurn> dialogueLog = new LinkedList<>();

    public EventMemoryService(
            @Value("${robot.name:LIVI}") String robotName,
            @Value("${robot.event-name:Gomez Systems Innovation Night}") String eventName,
            @Value("${robot.system-prompt:Eres LIVI, el anfitrión robótico de gala y experto asesor de Linda Mamá Spa en Antofagasta.}") String systemPrompt,
            @Value("${robot.welcome-cooldown-seconds:18}") long cooldownSeconds
    ) {
        this.robotName = new AtomicReference<>(robotName);
        this.eventName = new AtomicReference<>(eventName);
        this.systemPrompt = new AtomicReference<>(systemPrompt);
        this.cooldownMillis = cooldownSeconds * 1000L;
    }

    public synchronized void recordTurn(String speaker, String message, Emotion emotion) {
        while (dialogueLog.size() >= 14) {
            dialogueLog.removeFirst();
        }
        dialogueLog.addLast(new ConversationTurn(speaker, message, emotion, System.currentTimeMillis()));
        if (emotion != null) {
            activeEmotion.set(emotion);
        }
    }

    public synchronized List<ConversationTurn> recentTurns() {
        return new ArrayList<>(dialogueLog);
    }

    public boolean claimWelcomeWindow() {
        if (manualMode.get()) {
            return false;
        }
        long now = System.currentTimeMillis();
        long previous = lastGreetingAt.get();
        if (now - previous < cooldownMillis) {
            return false;
        }
        if (lastGreetingAt.compareAndSet(previous, now)) {
            greetedCount.incrementAndGet();
            return true;
        }
        return false;
    }

    public void incrementSmiles() {
        smileCount.incrementAndGet();
    }

    public void setVisibleFaces(int faces) {
        visibleFaces.set(Math.max(0, faces));
    }

    public void updateEmotion(Emotion emotion) {
        if (emotion != null) {
            activeEmotion.set(emotion);
        }
    }

    public boolean isManualMode() {
        return manualMode.get();
    }

    public void setManualMode(boolean enabled) {
        manualMode.set(enabled);
    }

    public String getRobotName() {
        return robotName.get();
    }

    public String getEventName() {
        return eventName.get();
    }

    public String getSystemPrompt() {
        return systemPrompt.get();
    }

    public void applyAdminSettings(String name, String event, String prompt, Boolean lockManual) {
        if (name != null && !name.isBlank()) {
            robotName.set(name.trim());
        }
        if (event != null && !event.isBlank()) {
            eventName.set(event.trim());
        }
        if (prompt != null && !prompt.isBlank()) {
            systemPrompt.set(prompt.trim());
        }
        if (lockManual != null) {
            manualMode.set(lockManual);
        }
    }

    public EventStatusDto snapshot(String providerLabel) {
        return new EventStatusDto(
                robotName.get(),
                eventName.get(),
                systemPrompt.get(),
                providerLabel,
                manualMode.get(),
                activeEmotion.get(),
                greetedCount.get(),
                smileCount.get(),
                visibleFaces.get(),
                recentTurns()
        );
    }
}
