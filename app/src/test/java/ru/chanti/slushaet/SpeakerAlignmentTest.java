package ru.chanti.slushaet;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.Collections;

public class SpeakerAlignmentTest {
    private SpeakerAlignment.Turn t(long a,long b,String id){return new SpeakerAlignment.Turn(a,b,id);}
    @Test public void oneSpeaker(){assertEquals("s1",SpeakerAlignment.assign(1000,3000,
        Arrays.asList(t(0,3500,"s1"),t(4000,5000,"s2"))));}
    @Test public void overlappingVoicesAreNotGuessed(){assertEquals(SpeakerAlignment.MULTIPLE,
        SpeakerAlignment.assign(0,2000,Arrays.asList(t(0,2000,"s1"),t(500,1800,"s2"))));}
    @Test public void sequentialVoicesWithinOneTextAreAmbiguous(){assertEquals(SpeakerAlignment.MULTIPLE,
        SpeakerAlignment.assign(0,2000,Arrays.asList(t(0,1000,"s1"),t(1000,2000,"s2"))));}
    @Test public void littleEvidenceIsUnknown(){assertEquals(SpeakerAlignment.UNKNOWN,
        SpeakerAlignment.assign(0,3000,Arrays.asList(t(0,500,"s1"))));}
    @Test public void repeatedIntervalsDoNotInflateCoverage(){assertEquals(SpeakerAlignment.UNKNOWN,
        SpeakerAlignment.assign(0,2000,Arrays.asList(t(0,800,"s1"),t(0,800,"s1"))));}
    @Test public void isolatedVoiceWithSilence(){assertEquals("s1",
        SpeakerAlignment.assign(0,2000,Arrays.asList(t(200,1400,"s1"))));}
    @Test public void unknownSpeechBlocksGuess(){assertEquals(SpeakerAlignment.UNKNOWN,
        SpeakerAlignment.assign(0,2000,Arrays.asList(t(0,1500,"s1"),t(1500,2000,"unknown"))));}
    @Test public void smallCompetingVoiceBlocksRelaxedRule(){assertEquals(SpeakerAlignment.UNKNOWN,
        SpeakerAlignment.assign(0,2000,Arrays.asList(t(0,1100,"s1"),t(1100,1300,"s2"))));}
    @Test public void missingTimesStayUnknown(){assertEquals(SpeakerAlignment.UNKNOWN,
        SpeakerAlignment.assign(0,0,Collections.emptyList()));}
    @Test public void diagnosticReasonsDoNotChangeConservativeLabels(){
        assertEquals("no_acoustic_turn",SpeakerAlignment.decide(0,2000,Collections.emptyList()).reason);
        assertEquals("unknown_acoustic",SpeakerAlignment.decide(0,2000,Arrays.asList(t(0,1500,"unknown"))).reason);
        assertEquals("low_overlap",SpeakerAlignment.decide(0,2000,Arrays.asList(t(0,500,"s1"))).reason);
        assertEquals("named",SpeakerAlignment.decide(0,2000,Arrays.asList(t(0,1500,"s1"))).reason);
        assertEquals("multiple_acoustic",SpeakerAlignment.decide(0,2000,Arrays.asList(t(0,1500,"s1"),t(1000,2000,"s2"))).reason);
    }
    @Test public void noFixedSpeakerCount(){assertEquals("s17",SpeakerAlignment.assign(100,1000,
        Arrays.asList(t(0,1000,"s17"))));}
}
