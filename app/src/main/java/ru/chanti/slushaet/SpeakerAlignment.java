package ru.chanti.slushaet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pure timestamp alignment. Speaker ids must already be session-wide, not per part. */
final class SpeakerAlignment {
    private SpeakerAlignment(){}
    static final String UNKNOWN="unknown", MULTIPLE="multiple";
    static final class Turn {
        final long startMs,endMs;
        final String speaker;
        Turn(long start,long end,String id){
            if(start<0||end<=start||id==null||id.trim().isEmpty()
                    ||MULTIPLE.equals(id))
                throw new IllegalArgumentException("Invalid speaker interval");
            startMs=start;endMs=end;speaker=id;
        }
    }
    /**
     * Conservative preliminary thresholds, not calibrated confidence.
     * A second material speaker means the text cannot safely be assigned
     * as a whole. Never infer words for a particular speaker.
     */
    static final class Decision {
        final String speaker,reason;
        Decision(String speaker,String reason){this.speaker=speaker;this.reason=reason;}
    }
    static String assign(long start,long end,List<Turn> turns){
        return decide(start,end,turns).speaker;
    }
    static Decision decide(long start,long end,List<Turn> turns){
        if(start<0||end<=start||turns==null)return new Decision(UNKNOWN,"invalid_time");
        Map<String,List<long[]>> bySpeaker=new HashMap<>();
        for(Turn t:turns){
            long a=Math.max(start,t.startMs), b=Math.min(end,t.endMs);
            if(b>a)bySpeaker.computeIfAbsent(t.speaker,k->new ArrayList<>())
                .add(new long[]{a,b});
        }
        double duration=(double)(end-start), best=0, second=0;
        String winner=UNKNOWN;
        double unknown=0;
        for(Map.Entry<String,List<long[]>> e:bySpeaker.entrySet()){
            List<long[]> intervals=e.getValue();
            intervals.sort(Comparator.comparingLong(a->a[0]));
            long total=0, a=intervals.get(0)[0], b=intervals.get(0)[1];
            for(int i=1;i<intervals.size();i++){
                long[] x=intervals.get(i);
                if(x[0]<=b)b=Math.max(b,x[1]);
                else{total+=b-a;a=x[0];b=x[1];}
            }
            double share=(total+b-a)/duration;
            if(UNKNOWN.equals(e.getKey())){unknown=share;continue;}
            if(share>best){second=best;best=share;winner=e.getKey();}
            else if(share>second)second=share;
        }
        if(second>=0.20)return new Decision(MULTIPLE,"multiple_acoustic");
        // Unknown acoustic speech is evidence too: never discard it to make a
        // neighbouring named speaker appear to cover the entire dialogue.
        if(unknown>=0.20)return new Decision(UNKNOWN,"unknown_acoustic");
        if(best>=0.65)return new Decision(winner,"named");
        // Whisper windows can include trailing silence. Permit a single strong
        // isolated voice covering half the window, but not another speaker.
        if(best>=0.50&&best*duration>=350&&second==0&&unknown==0)return new Decision(winner,"named");
        // A single named voice on both edges of an interval, with an internal pause.
        // Do not fill gaps where another voice or an unknown acoustic interval exists.
        if(best>=0.35&&best*duration>=650&&second==0&&unknown==0){
            List<long[]> ranges=bySpeaker.get(winner);
            if(ranges!=null&&ranges.size()>=2){
                long[] first=ranges.get(0),last=ranges.get(ranges.size()-1);
                long tolerance=Math.min(250L,(end-start)/8);
                if(first[0]-start<=tolerance&&end-last[1]<=tolerance&&last[0]>first[1])
                    return new Decision(winner,"named");
            }
        }
        return new Decision(UNKNOWN,bySpeaker.isEmpty()?"no_acoustic_turn":"low_overlap");
    }
}
