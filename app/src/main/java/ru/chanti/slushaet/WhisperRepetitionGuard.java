package ru.chanti.slushaet;

import java.text.Normalizer;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;

/**
 * Conservative Whisper loop detector. It never edits or deletes recognized text;
 * it only marks suspicious repetition so downstream speaker attribution can abstain.
 */
final class WhisperRepetitionGuard {
    static final String FLAG_REPETITION_LOOP = "repetition_loop_suspected";
    private static final int MIN_REPEATED_SEGMENTS = 4;
    private static final long MIN_REPEATED_SPAN_MS = 15_000L;
    private static final long MAX_GAP_MS = 2_500L;

    static final class Segment {
        final long startMs;
        final long endMs;
        final String text;

        Segment(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text == null ? "" : text;
        }
    }

    static boolean[] detect(List<Segment> segments) {
        boolean[] flagged = new boolean[segments == null ? 0 : segments.size()];
        if (segments == null || segments.isEmpty()) return flagged;

        for (int i = 0; i < segments.size(); i++) {
            if (hasInternalLoop(segments.get(i).text)) flagged[i] = true;
        }

        int start = 0;
        while (start < segments.size()) {
            String phrase = normalize(segments.get(start).text);
            int words=wordCount(phrase);
            if (words < 2) {
                start++;
                continue;
            }
            int end = start + 1;
            while (end < segments.size()) {
                Segment previous = segments.get(end - 1);
                Segment current = segments.get(end);
                if (!phrase.equals(normalize(current.text))) break;
                if (previous.endMs >= 0 && current.startMs >= 0
                        && current.startMs - previous.endMs > MAX_GAP_MS) break;
                end++;
            }
            if (end - start >= (words==2?8:MIN_REPEATED_SEGMENTS)) {
                Segment first = segments.get(start);
                Segment last = segments.get(end - 1);
                long span = last.endMs - first.startMs;
                if (first.startMs >= 0 && last.endMs > first.startMs
                        && (span >= (words==2?30_000L:MIN_REPEATED_SPAN_MS)
                            || (words>=3&&end-start>=5&&span>=5_000L))) {
                    for (int i = start; i < end; i++) flagged[i] = true;
                }
            }
            start = end > start + 1 ? end : start + 1;
        }
        markAlternatingLoops(segments,flagged);
        return flagged;
    }

    /** Also catch repeating dialogue cycles, not just identical adjacent segments. */
    private static void markAlternatingLoops(List<Segment> segments,boolean[] flagged){
        List<String> phrases=new ArrayList<>();
        for(Segment seg:segments)phrases.add(normalize(seg.text));
        for(int i=0;i<segments.size();i++)for(int period=2;period<=4;period++){
            if(i+period*4>segments.size())continue;
            int words=0;boolean distinct=false,valid=true;
            for(int j=0;j<period;j++){
                String p=phrases.get(i+j);words+=wordCount(p);
                if(p.isEmpty())valid=false;
                if(!p.equals(phrases.get(i)))distinct=true;
            }
            if(!valid||!distinct||words<6)continue;
            int end=i+period;
            while(end<segments.size()&&phrases.get(end).equals(phrases.get(i+(end-i)%period))){
                Segment prev=segments.get(end-1),cur=segments.get(end);
                if(prev.endMs>=0&&cur.startMs>=0&&cur.startMs-prev.endMs>MAX_GAP_MS)break;
                end++;
            }
            int repeats=(end-i)/period;
            if(repeats>=4){
                int limit=i+repeats*period;
                long span=segments.get(limit-1).endMs-segments.get(i).startMs;
                if(segments.get(i).startMs>=0&&span>=8_000L)
                    for(int j=i;j<limit;j++)flagged[j]=true;
            }
        }
    }

    /**
     * Replace only flagged intervals with a non-looping alternative that covers
     * a substantial portion of that interval. Keep every unflagged original
     * segment verbatim. Missing/ambiguous replacement audio stays flagged.
     */
    static List<Segment> mergeRetry(List<Segment> original,List<Segment> retry){
        boolean[] suspect=detect(original);
        boolean[] retryFlags=detect(retry);
        List<Segment> out=new ArrayList<>();
        int i=0;
        while(i<original.size()){
            if(!suspect[i]){out.add(original.get(i++));continue;}
            int first=i;
            long from=original.get(i).startMs,to=original.get(i).endMs;
            i++;
            while(i<original.size()&&suspect[i]&&original.get(i).startMs>=0
                    &&original.get(i).startMs<=to+MAX_GAP_MS){
                to=Math.max(to,original.get(i).endMs);i++;
            }
            List<Segment> candidate=new ArrayList<>();
            if(from>=0&&to>from){
                for(int j=0;j<retry.size();j++){
                    Segment part=retry.get(j);
                    if(retryFlags[j]||part.startMs<from||part.endMs>to
                            ||part.endMs<=part.startMs||normalize(part.text).isEmpty())continue;
                    boolean overlapsClean=false;
                    for(int k=0;k<original.size();k++){
                        Segment clean=original.get(k);
                        if(!suspect[k]&&clean.startMs<part.endMs&&clean.endMs>part.startMs){
                            overlapsClean=true;break;
                        }
                    }
                    if(!overlapsClean)candidate.add(part);
                }
            }
            candidate.sort(Comparator.comparingLong(x->x.startMs));
            long covered=0,last=from;
            for(Segment part:candidate){
                covered+=Math.max(0,part.endMs-Math.max(last,part.startMs));
                last=Math.max(last,part.endMs);
            }
            if(!candidate.isEmpty()&&covered>=Math.max(1000L,(to-from)/2)){
                out.addAll(candidate);
            }else{
                out.addAll(original.subList(first,i));
            }
        }
        // A join must not create another long repetition across the boundaries.
        boolean[] after=detect(out);
        for(int k=0;k<out.size();k++)
            if(after[k]&&!original.contains(out.get(k)))return new ArrayList<>(original);
        return out;
    }

    static boolean needsRetryWindow(List<Segment> original,boolean[] flags,long from,long to){
        if(original.isEmpty())return true;
        for(int i=0;i<original.size();i++){
            if(!flags[i])continue;
            Segment x=original.get(i);
            if(x.startMs<0||x.endMs<=x.startMs)return true;
            if(x.startMs<to&&x.endMs>from)return true;
        }
        return false;
    }

    static boolean hasInternalLoop(String text) {
        String normalized = normalize(text);
        if (normalized.isEmpty()) return false;
        String[] words = normalized.split(" ");
        if (words.length < 12) return false;
        int maxPhraseLength = Math.min(10, words.length / 4);
        for (int phraseLength = 2; phraseLength <= maxPhraseLength; phraseLength++) {
            int minimum=phraseLength==2?8:4;
            for (int start = 0; start + phraseLength * minimum <= words.length; start++) {
                int repetitions = 1;
                while (start + (repetitions + 1) * phraseLength <= words.length
                        && sameBlock(words, start, start + repetitions * phraseLength, phraseLength)) {
                    repetitions++;
                }
                if (repetitions >= minimum) return true;
            }
        }
        return false;
    }

    private static boolean sameBlock(String[] words, int left, int right, int length) {
        for (int i = 0; i < length; i++) {
            if (!words[left + i].equals(words[right + i])) return false;
        }
        return true;
    }

    private static int wordCount(String normalized) {
        return normalized.isEmpty() ? 0 : normalized.split(" ").length;
    }

    private static String normalize(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        String value = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replace('ё', 'е');
        return value.replaceAll("[^\\p{L}\\p{N}]+", " ").trim().replaceAll("\\s+", " ");
    }

    private WhisperRepetitionGuard() {}
}
