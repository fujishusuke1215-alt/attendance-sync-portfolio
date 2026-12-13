package jp.example.attendance.identity;

import java.util.UUID;

/** Claims supplied only by a server-verified identity provider. */
public record VerifiedExternalIdentity(
    UUID tenantId, UUID objectId, String verifiedEmail, String displayName) {}
