package com.vyaparvoice.voice;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "voice_drafts")
public class VoiceDraftEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @NotNull
    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @NotBlank
    @Column(name = "action_type", nullable = false, length = 40)
    private String actionType;

    @NotBlank
    @Column(name = "language", nullable = false, length = 20)
    private String language;

    @NotBlank
    @Column(name = "raw_transcript", nullable = false, columnDefinition = "text")
    private String rawTranscript;

    @NotBlank
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "structured_payload_json", nullable = false, columnDefinition = "jsonb")
    private String structuredPayloadJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "clarification_options_json", columnDefinition = "jsonb")
    private String clarificationOptionsJson;

    @NotBlank
    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public void setStoreId(UUID storeId) {
        this.storeId = storeId;
    }

    public String getActionType() {
        return actionType;
    }

    public void setActionType(String actionType) {
        this.actionType = actionType;
    }

    public String getLanguage() {
        return language;
    }

    public void setLanguage(String language) {
        this.language = language;
    }

    public String getRawTranscript() {
        return rawTranscript;
    }

    public void setRawTranscript(String rawTranscript) {
        this.rawTranscript = rawTranscript;
    }

    public String getStructuredPayloadJson() {
        return structuredPayloadJson;
    }

    public void setStructuredPayloadJson(String structuredPayloadJson) {
        this.structuredPayloadJson = structuredPayloadJson;
    }

    public String getClarificationOptionsJson() {
        return clarificationOptionsJson;
    }

    public void setClarificationOptionsJson(String clarificationOptionsJson) {
        this.clarificationOptionsJson = clarificationOptionsJson;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }
}
