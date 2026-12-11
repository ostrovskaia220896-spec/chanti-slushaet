package ru.chanti.slushaet;
import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;
public class RC11RulesTest {
    @Test public void pausedOldPlayerIsNotViewing(){
        assertFalse(VideoStore.shouldLog(false,false,false,false));
        assertTrue(VideoStore.shouldLog(false,false,true,false));
        assertTrue(VideoStore.shouldLog(true,true,false,false));
        assertFalse(VideoStore.shouldLog(true,false,false,false));
        assertTrue(VideoStore.shouldLog(true,false,true,false));
        assertFalse(VideoStore.shouldLog(true,true,false,true));
        assertFalse(VideoStore.inWindow(10,20,30));
        assertTrue(VideoStore.inWindow(25,20,30));
        assertFalse(VideoStore.inWindow(31,20,30));
    }
    @Test public void voicesAdaptWithHysteresis(){
        assertEquals(2,ProcessingTelemetry.speakerThreads(2,2,370,0));
        assertEquals(1,ProcessingTelemetry.speakerThreads(2,2,390,0));
        assertEquals(1,ProcessingTelemetry.speakerThreads(2,1,385,0));
        assertEquals(2,ProcessingTelemetry.speakerThreads(2,1,375,0));
        assertEquals(1,ProcessingTelemetry.speakerThreads(1,2,350,0));
        assertEquals(1,ProcessingTelemetry.speakerThreads(2,2,350,2));
    }
    @Test public void retryOnlyAffectedMinutes(){
        java.util.List<WhisperRepetitionGuard.Segment> s=Arrays.asList(
            new WhisperRepetitionGuard.Segment(0,2000,"clean"),
            new WhisperRepetitionGuard.Segment(125000,190000,"suspect"));
        boolean[] flags={false,true};
        assertFalse(WhisperRepetitionGuard.needsRetryWindow(s,flags,0,60000));
        assertFalse(WhisperRepetitionGuard.needsRetryWindow(s,flags,60000,120000));
        assertTrue(WhisperRepetitionGuard.needsRetryWindow(s,flags,120000,180000));
        assertTrue(WhisperRepetitionGuard.needsRetryWindow(s,flags,180000,240000));
        assertFalse(WhisperRepetitionGuard.needsRetryWindow(s,flags,240000,300000));
    }
}
