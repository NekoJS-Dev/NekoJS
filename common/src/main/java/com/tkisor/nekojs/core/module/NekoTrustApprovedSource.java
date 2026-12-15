package com.tkisor.nekojs.core.module;

import java.nio.file.Path;
import java.util.Objects;

/// Authorizes one file by exact normalized path ([#covers(Path)]). Use [#local(Path)]
/// for trusted local files. Issue [#remote(Path, String, String)] or [#remoteUnsigned]
/// only after the corresponding remote approval.
///
/// [NekoModulePipeline#prepare(Path, String, NekoTrustApprovedSource)] checks the proof
/// before preparing the source. Authorization does not select the language or module mode.
/// A missing or mismatched proof yields [NekoModuleError#denied] with the path, language and mode.
public record NekoTrustApprovedSource(Kind kind, String subject, String packId, String keyId) {
    /// Remote approval distinguishes signed packs from explicitly approved unsigned packs.
    public enum Kind {
        LOCAL_TRUSTED,
        REMOTE_AUTHORIZED,
        REMOTE_UNSIGNED_AUTHORIZED
    }

    public NekoTrustApprovedSource {
        Objects.requireNonNull(kind, "kind");
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Trust subject path must not be blank");
        }
        // Factory-created subjects are already canonicalized with their Path provider. Re-parsing
        // that string through the default provider would corrupt ZIP/custom-provider paths.
        subject = normalizeSubject(subject);
        if (kind == Kind.REMOTE_AUTHORIZED && (keyId == null || keyId.isBlank())) {
            throw new IllegalArgumentException("Remote authorization requires an explicit key id");
        }
        if (kind == Kind.REMOTE_UNSIGNED_AUTHORIZED && keyId != null) {
            throw new IllegalArgumentException("Unsigned remote approval must not carry signing key evidence");
        }
    }

    /**
     * Proof for a locally trusted file; the subject is the real path when the file exists, otherwise
     * the normalized absolute path.
     */
    public static NekoTrustApprovedSource local(Path file) {
        return new NekoTrustApprovedSource(Kind.LOCAL_TRUSTED, subjectOf(file), null, null);
    }

    /// Proof for a materialized remote file authorized by signing key.
    ///
    /// @param packId identifies the pack for diagnostics, not path matching
    /// @param keyId  nonblank identifier of the authorized signing key
    public static NekoTrustApprovedSource remote(Path file, String packId, String keyId) {
        return new NekoTrustApprovedSource(Kind.REMOTE_AUTHORIZED, subjectOf(file), packId, keyId);
    }

    /** Issued by the sync owner only after server trust and explicit unsigned policy approval. */
    public static NekoTrustApprovedSource remoteUnsigned(Path file, String packId) {
        return new NekoTrustApprovedSource(Kind.REMOTE_UNSIGNED_AUTHORIZED, subjectOf(file), packId, null);
    }

    /** Whether this proof covers the given file by exact path match. Other files in the pack need their own proofs. */
    public boolean covers(Path file) {
        return file != null && subject.equals(subjectOf(file));
    }

    /** Human-readable description for diagnostics. It contains no key material; keyId is only an identifier. */
    public String describe() {
        return switch (kind) {
            case LOCAL_TRUSTED -> "local-trusted:" + subject;
            case REMOTE_AUTHORIZED -> "remote-authorized:" + subject
                    + " (pack=" + packId + ", key=" + keyId + ")";
            case REMOTE_UNSIGNED_AUTHORIZED -> "remote-unsigned-authorized:" + subject + " (pack=" + packId + ")";
        };
    }

    static String subjectOf(Path file) {
        return NekoCanonicalPath.of(file);
    }

    private static String normalizeSubject(String subject) {
        return subject.replace('\\', '/');
    }

}
