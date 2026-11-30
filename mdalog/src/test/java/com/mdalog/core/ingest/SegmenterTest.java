package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mdalog.core.ingest.Segmenter.Segment;
import java.util.List;
import org.junit.jupiter.api.Test;

class SegmenterTest {

    @Test
    void splitsOnBlankLines() {
        List<Segment> segs = Segmenter.segment("first paragraph\nstill first\n\nsecond paragraph");
        assertEquals(2, segs.size());
        assertEquals("first paragraph\nstill first", segs.get(0).text());
        assertEquals(1, segs.get(0).startLine());
        assertEquals("second paragraph", segs.get(1).text());
        assertEquals(4, segs.get(1).startLine());
    }

    @Test
    void headingIsABoundaryButNotItsOwnSegment() {
        List<Segment> segs = Segmenter.segment("## Decision: X\n\nWe decided this.\n\n## Next\n\nMore text.");
        assertEquals(2, segs.size());
        assertEquals("We decided this.", segs.get(0).text());
        assertEquals("More text.", segs.get(1).text());
    }

    @Test
    void headingWithNoBlankLineStillEndsTheParagraph() {
        List<Segment> segs = Segmenter.segment("trailing text\n## Heading\nmore text");
        assertEquals(2, segs.size());
        assertEquals("trailing text", segs.get(0).text());
        assertEquals("more text", segs.get(1).text());
    }

    @Test
    void blankOnlyDocumentHasNoSegments() {
        assertEquals(List.of(), Segmenter.segment("\n\n   \n\n"));
    }

    @Test
    void emptyDocumentHasNoSegments() {
        assertEquals(List.of(), Segmenter.segment(""));
    }
}
