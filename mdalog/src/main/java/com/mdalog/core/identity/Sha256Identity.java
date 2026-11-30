package com.mdalog.core.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * The reference {@link IdentityEncoder}. The address equals the output of this shell pipeline:
 *
 * <pre>
 * jq -cn --arg w "$WORKFLOW" --arg s "$SEQ" --rawfile c "$CONTENT_FILE" '{w:$w,s:$s,c:$c}' \
 *   | shasum -a 256 | cut -c1-12   →   entry_&lt;12 hex&gt;
 * </pre>
 *
 * <p>{@code s} is hashed as a JSON string holding the plain decimal ({@code "7"}, not {@code "07"}),
 * the hashed bytes include the newline {@code jq -c} prints after the object, and an empty
 * workflow id is valid. The content is the trimmed authored text (the index's {@code content}
 * field), not the pipe-escaped markdown cell.
 */
public final class Sha256Identity implements IdentityEncoder {

    public static final String PREFIX = "entry_";
    public static final int HEX_LENGTH = 12;

    @Override
    public String address(String workflowId, int seq, String content) {
        return address(workflowId, Integer.toString(seq), content);
    }

    /**
     * The address with the sequence as the caller spelled it. Since the sequence is hashed as a
     * string, {@code 07} and {@code 7} differ; {@code mdalog identity compute} passes its raw argument.
     */
    public String address(String workflowId, String seq, String content) {
        String json = JqCompactJson.identityRecord(workflowId, seq, content) + "\n";
        byte[] digest = sha256().digest(json.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(PREFIX);
        for (int i = 0; i < HEX_LENGTH / 2; i++) {
            hex.append(Character.forDigit((digest[i] >> 4) & 0xf, 16))
               .append(Character.forDigit(digest[i] & 0xf, 16));
        }
        return hex.toString();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is mandatory in every JDK", e);
        }
    }
}
