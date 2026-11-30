package com.mdalog.core.ingest;

import com.mdalog.core.write.Ulids;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Random;

/**
 * Workflow ids for {@code ingest} runs, {@code ingest-<corpus>-<6 Crockford chars>}, in the
 * {@code <slug>-<suffix>} shape {@code WritePreflight} accepts. Entries from one run can be grouped
 * by the {@code author.workflow_id} prefix.
 */
public final class WorkflowIds {

    private WorkflowIds() {
    }

    public static String forCorpus(String corpusId, Random random) {
        String slug = sanitize(corpusId);
        if (slug.isEmpty()) {
            throw new IllegalArgumentException("corpusId must contain at least one letter or digit: " + corpusId);
        }
        StringBuilder suffix = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            suffix.append(Ulids.CROCKFORD.charAt(random.nextInt(Ulids.CROCKFORD.length())));
        }
        return "ingest-" + slug + "-" + suffix;
    }

    /**
     * A deterministic {@code prevent-<reference-slug>-<6 Crockford chars>} workflow id for a
     * {@link LinkedPrEventOp} write. The suffix is six bytes of
     * {@code sha256(reference + NUL + sourceRevision)} mapped onto Crockford (unbiased, since 256 is
     * a multiple of 32). Different pairs can collide on the suffix.
     */
    public static String forPrEvent(String reference, String sourceRevision) {
        String slug = sanitize(reference);
        if (slug.isEmpty()) {
            throw new IllegalArgumentException("reference must contain at least one letter or digit: " + reference);
        }
        byte[] digest = sha256((reference + "\u0000" + sourceRevision).getBytes(StandardCharsets.UTF_8));
        StringBuilder suffix = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            suffix.append(Ulids.CROCKFORD.charAt((digest[i] & 0xff) % Ulids.CROCKFORD.length()));
        }
        return "prevent-" + slug + "-" + suffix;
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is mandatory in every JDK", e);
        }
    }

    /** Lowercase alphanumeric segments; anything else collapses into a single dash. */
    private static String sanitize(String corpusId) {
        String lowered = corpusId.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        lowered = lowered.replaceAll("^-+", "").replaceAll("-+$", "").replaceAll("-{2,}", "-");
        return lowered;
    }
}
