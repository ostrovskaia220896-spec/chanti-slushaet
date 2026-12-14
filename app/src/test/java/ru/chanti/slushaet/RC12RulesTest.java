package ru.chanti.slushaet;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
public class RC12RulesTest {
    @Test public void shortNineSecondLoop(){
        List<WhisperRepetitionGuard.Segment> s=new ArrayList<>();
        for(int i=0;i<9;i++)s.add(new WhisperRepetitionGuard.Segment(1000L*i,1000L*(i+1),"Тебе божаком будет."));
        for(boolean flag:WhisperRepetitionGuard.detect(s))assertTrue(flag);
    }
    @Test public void alternatingLoop(){
        List<WhisperRepetitionGuard.Segment> s=new ArrayList<>();
        for(int i=0;i<12;i++)s.add(new WhisperRepetitionGuard.Segment(2000L*i,2000L*(i+1),i%2==0?"Алиса ты же не знаешь что это за север":"Да я не знаю"));
        for(boolean flag:WhisperRepetitionGuard.detect(s))assertTrue(flag);
    }
    @Test public void sourceRowsKeepDuplicateTimestampAndText(){
        TranscriptRows r=new TranscriptRows();
        r.add("[03:56:43]","Вторая.",new TranscriptRows.Label("Катя","named",false));
        String first="[03:56:43] Да.";
        String second="[03:56:43] Вторая.";
        assertEquals("[03:56:43] [Голос не определён] Да.",TranscriptRows.render(first,r.take(first)));
        assertEquals("[03:56:43] [Катя] Вторая.",TranscriptRows.render(second,r.take(second)));
        r.add("[00:00:01]","Да.",new TranscriptRows.Label("Уля","named",false));
        r.add("[00:00:01]","Да.",new TranscriptRows.Label("Селя","named",false));
        assertEquals("Уля",r.take("[00:00:01] Да.").speaker);
        assertEquals("Селя",r.take("[00:00:01] Да.").speaker);
        assertEquals("source_unmatched",r.take("[00:00:01] Да.").reason);
    }
    @Test public void internalPauseOnlyWithUnambiguousEdges(){
        List<SpeakerAlignment.Turn> s=new ArrayList<>();
        s.add(new SpeakerAlignment.Turn(0,400,"profile_1"));s.add(new SpeakerAlignment.Turn(1600,2000,"profile_1"));
        assertEquals("profile_1",SpeakerAlignment.assign(0,2000,s));
        s.add(new SpeakerAlignment.Turn(900,1200,"unknown"));
        assertEquals("unknown",SpeakerAlignment.assign(0,2000,s));
    }
}
