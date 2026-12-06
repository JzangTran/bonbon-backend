package com.bonbon.backend.identity.legal.events;

import com.bonbon.backend.identity.legal.models.DocumentType;

import com.bonbon.backend.identity.legal.services.LegalAudienceService;

import java.time.Instant;
import java.util.UUID;

/**
 * A version was published, will take effect on {@code effectiveAt} and, when {@code material}, must be accepted again. The affected
 * people are found with {@link LegalAudienceService}. Published inside the administrator's transaction.
 */
public record LegalDocumentPublished(UUID documentId, DocumentType type, int version, String title, String summary, Instant effectiveAt, boolean material) {
}
