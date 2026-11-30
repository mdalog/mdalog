package com.mdalog.core.identity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * Expectations are the bytes jq 1.7 printed for the same input
 * ({@code jq -cn --arg c "$(printf …)" '{c:$c}' | od -An -tx1 -c}), not a reading of jq's source.
 */
class JqCompactJsonTest {

    @Test
    void delIsEscapedLowercaseAndNonAsciiPassesThroughRaw() {
        // printf 'a\x7fb\xc3\xa9\t\"\\/'  →  7b 22 63 22 3a 22 61 5c 75 30 30 37 66 62 c3 a9 5c 74 5c 22 5c 5c 2f 22 7d
        String in = "abé\t\"\\/";
        assertEquals("{\"c\":\"a\\u007fbé\\t\\\"\\\\/\"}", "{\"c\":" + JqCompactJson.string(in) + "}");
        byte[] expected = {0x7b, 0x22, 0x63, 0x22, 0x3a, 0x22, 0x61, 0x5c, 0x75, 0x30, 0x30, 0x37, 0x66, 0x62,
            (byte) 0xc3, (byte) 0xa9, 0x5c, 0x74, 0x5c, 0x22, 0x5c, 0x5c, 0x2f, 0x22, 0x7d};
        assertArrayEquals(expected, ("{\"c\":" + JqCompactJson.string(in) + "}").getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void controlCharactersUseShortFormsWhereJqHasThemAndU00xxElsewhere() {
        // printf '\x01\x08\x0c\x0b\x1f\r'  →  {"c":"\b\f\r"}
        assertEquals("\"\\u0001\\b\\f\\u000b\\u001f\\r\"", JqCompactJson.string("\b\f\r"));
    }

    @Test
    void multiByteAndAstralCodePointsAreNotEscaped() {
        // U+2028, U+1F600, U+0085, U+00A0 and the HTML-sensitive punctuation all pass through raw.
        String in = " 😀 <>&'";
        assertEquals("\"" + in + "\"", JqCompactJson.string(in));
        byte[] expected = {0x22, (byte) 0xe2, (byte) 0x80, (byte) 0xa8, (byte) 0xf0, (byte) 0x9f, (byte) 0x98,
            (byte) 0x80, (byte) 0xc2, (byte) 0x85, (byte) 0xc2, (byte) 0xa0, 0x3c, 0x3e, 0x26, 0x27, 0x22};
        assertArrayEquals(expected, JqCompactJson.string(in).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void identityRecordKeepsKeyOrderAndStringifiesTheSequence() {
        // jq -cn --arg w "" --arg s "1" --rawfile c <file with "x\n"> '{w:$w,s:$s,c:$c}'
        assertEquals("{\"w\":\"\",\"s\":\"1\",\"c\":\"x\\n\"}", JqCompactJson.identityRecord("", "1", "x\n"));
    }
}
