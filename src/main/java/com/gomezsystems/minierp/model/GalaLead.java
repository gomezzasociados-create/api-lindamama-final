package com.gomezsystems.minierp.model;

import jakarta.persistence.*;

@Entity
@Table(name = "gala_lead")
public class GalaLead {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false, length = 32)
    private String claimId;

    @Column(nullable = false)
    private String fullName;

    @Column(length = 64)
    private String whatsapp;

    @Column(nullable = false)
    private String giftOption;

    private boolean whatsappSent;

    private long createdAt;

    public GalaLead() {
    }

    public GalaLead(String claimId, String fullName, String whatsapp, String giftOption, boolean whatsappSent, long createdAt) {
        this.claimId = claimId;
        this.fullName = fullName;
        this.whatsapp = whatsapp != null ? whatsapp : "";
        this.giftOption = giftOption;
        this.whatsappSent = whatsappSent;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getClaimId() { return claimId; }
    public void setClaimId(String claimId) { this.claimId = claimId; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public String getWhatsapp() { return whatsapp; }
    public void setWhatsapp(String whatsapp) { this.whatsapp = whatsapp; }
    public String getGiftOption() { return giftOption; }
    public void setGiftOption(String giftOption) { this.giftOption = giftOption; }
    public boolean isWhatsappSent() { return whatsappSent; }
    public void setWhatsappSent(boolean whatsappSent) { this.whatsappSent = whatsappSent; }
    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
}
