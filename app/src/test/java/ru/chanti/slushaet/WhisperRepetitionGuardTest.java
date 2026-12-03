package ru.chanti.slushaet;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public final class WhisperRepetitionGuardTest {
    @Test public void flagsLongRunOfRepeatedWhisperSegments() {
        List<WhisperRepetitionGuard.Segment> segments = new ArrayList<>();
        for (int i = 0; i < 33; i++) {
            long start = i * 7000L;
            segments.add(new WhisperRepetitionGuard.Segment(
                start, start + 6500L, "Душа в нём остаётся."));
        }
        boolean[] flagged = WhisperRepetitionGuard.detect(segments);
        assertEquals(33, flagged.length);
        for (boolean value : flagged) assertTrue(value);
    }

    @Test public void flagsPhraseRepeatedInsideOneLongSegment() {
        assertTrue(WhisperRepetitionGuard.hasInternalLoop(
            "Душа в нём остаётся. Душа в нем остается. " +
            "Душа в нём остаётся. Душа в нём остаётся."));
    }

    @Test public void doesNotFlagShortNaturalRepetition() {
        List<WhisperRepetitionGuard.Segment> segments = new ArrayList<>();
        segments.add(new WhisperRepetitionGuard.Segment(0, 2000, "Душа в нём остаётся."));
        segments.add(new WhisperRepetitionGuard.Segment(2500, 4500, "Душа в нём остаётся."));
        boolean[] flagged = WhisperRepetitionGuard.detect(segments);
        assertFalse(flagged[0]);
        assertFalse(flagged[1]);
    }

    @Test public void doesNotJoinIdenticalPhrasesSeparatedByAnotherLine() {
        List<WhisperRepetitionGuard.Segment> segments = new ArrayList<>();
        segments.add(new WhisperRepetitionGuard.Segment(0, 5000, "Душа в нём остаётся."));
        segments.add(new WhisperRepetitionGuard.Segment(5000, 10000, "Что-то происходит."));
        segments.add(new WhisperRepetitionGuard.Segment(10000, 15000, "Душа в нём остаётся."));
        segments.add(new WhisperRepetitionGuard.Segment(15000, 20000, "Душа в нём остаётся."));
        boolean[] flagged = WhisperRepetitionGuard.detect(segments);
        for (boolean value : flagged) assertFalse(value);
    }

    @Test public void detectsSustainedTwoWordLoopWithoutFlaggingNaturalRepeat() {
        List<WhisperRepetitionGuard.Segment> segments = new ArrayList<>();
        for(int i=0;i<10;i++)segments.add(new WhisperRepetitionGuard.Segment(i*4000L,i*4000L+3800L,"Не знаю."));
        for(boolean value:WhisperRepetitionGuard.detect(segments))assertTrue(value);
        for(boolean value:WhisperRepetitionGuard.detect(segments.subList(0,3)))assertFalse(value);
        assertTrue(WhisperRepetitionGuard.hasInternalLoop("Не знаю ".repeat(8)));
        assertFalse(WhisperRepetitionGuard.hasInternalLoop("Не знаю не знаю не знаю"));
    }

    @Test public void normalizesPunctuationAndYo() {
        assertTrue(WhisperRepetitionGuard.hasInternalLoop(
            "Душа в нём остаётся! Душа в нем остается? " +
            "Душа в нём остаётся… Душа в нём остаётся."));
    }
}
