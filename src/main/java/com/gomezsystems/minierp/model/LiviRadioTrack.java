package com.gomezsystems.minierp.model;

import jakarta.persistence.*;

@Entity
@Table(name = "livi_radio_track")
public class LiviRadioTrack {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false, length = 64)
    private String trackId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false, length = 32)
    private String sourceType; // YOUTUBE | MP3

    @Column(nullable = false, columnDefinition = "TEXT")
    private String url;

    private boolean active = true;

    private long createdAt;

    public LiviRadioTrack() {
    }

    public LiviRadioTrack(String trackId, String title, String sourceType, String url, boolean active, long createdAt) {
        this.trackId = trackId;
        this.title = title;
        this.sourceType = sourceType;
        this.url = url;
        this.active = active;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getTrackId() { return trackId; }
    public void setTrackId(String trackId) { this.trackId = trackId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
}
