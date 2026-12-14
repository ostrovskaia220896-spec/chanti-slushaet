package ru.chanti.slushaet;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Builds a separate, speaker-labelled transcript without modifying Whisper's source text. */
final class MagirDiarizationFiles {
    private MagirDiarizationFiles(){}

    static File sidecar(File dir,String audioName){
        return new File(dir,MagirFileRules.speakerTurnsForAudio(audioName));
    }

    static void writeSidecar(File target,long offsetMs,
            List<DetectedSpeakerTurn> turns)throws Exception{
        JSONObject root=new JSONObject();
        root.put("schema",1);
        root.put("offsetMs",offsetMs);
        JSONArray list=new JSONArray();
        for(DetectedSpeakerTurn turn:turns){
            JSONObject item=new JSONObject();
            item.put("startMs",turn.getStartMs());
            item.put("endMs",turn.getEndMs());
            item.put("speakerId",turn.getSpeakerId());
            item.put("confidence",turn.getConfidence());
            list.put(item);
        }
        root.put("turns",list);
        try(FileOutputStream out=new FileOutputStream(target,false)){
            out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
    }

    static int buildTranscript(File dir,File[] parts,File[] speakerFiles,
            File destination,String[] names)throws Exception{
        if(parts.length!=speakerFiles.length)throw new IllegalArgumentException("Part count mismatch");
        File temporary=new File(destination.getParentFile(),destination.getName()+".tmp");
        int suspiciousCount=0;
        java.util.Map<String,Integer> quality=new java.util.HashMap<>();
        try(BufferedWriter out=new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(temporary,false),StandardCharsets.UTF_8))){
            out.write("МИРЫ МАГИРА — черновая расшифровка с автоматическим разделением голосов\n");
            out.write("Имена определены автоматически по трём локальным образцам и требуют проверки.\n");
            out.write("Неопределённые и перекрывающиеся реплики отмечены отдельно. Исходный текст Whisper не изменён.\n");
            out.write("Подозрительные повторы Whisper помечены как «ПРОВЕРИТЬ»; таким фрагментам голос не назначается.\n\n");
            for(int p=0;p<parts.length;p++){
                File whisperFile=new File(dir,MagirFileRules.segmentsForAudio(parts[p].getName()));
                if(!whisperFile.isFile()||whisperFile.length()==0)
                    throw new IllegalStateException("Нет временных отметок Whisper для "+parts[p].getName());
                if(!speakerFiles[p].isFile()||speakerFiles[p].length()==0)
                    throw new IllegalStateException("Нет разметки голосов для "+parts[p].getName());
                JSONObject whisper=new JSONObject(read(whisperFile));
                JSONObject speakerData=new JSONObject(read(speakerFiles[p]));
                long whisperOffset=whisper.optLong("offsetMs",0L);
                long speakerOffset=speakerData.optLong("offsetMs",whisperOffset);
                JSONArray speakerSegments=speakerData.optJSONArray("turns");
                List<SpeakerAlignment.Turn> turns=new ArrayList<>();
                if(speakerSegments!=null){
                    for(int i=0;i<speakerSegments.length();i++){
                        JSONObject item=speakerSegments.optJSONObject(i);
                        if(item==null)continue;
                        String id=item.optString("speakerId","unknown");
                        if("multiple".equals(id)||id.isEmpty())continue;
                        long start=item.optLong("startMs",-1L);
                        long end=item.optLong("endMs",-1L);
                        if(start>=0&&end>start)
                            turns.add(new SpeakerAlignment.Turn(
                                speakerOffset+start,speakerOffset+end,id));
                    }
                }
                TranscriptRows sourceRows=new TranscriptRows();
                JSONArray textSegments=whisper.optJSONArray("segments");
                boolean[] detected=new boolean[textSegments==null?0:textSegments.length()];
                if(textSegments!=null){
                    List<WhisperRepetitionGuard.Segment> candidates=new ArrayList<>();
                    List<Integer> candidateIndices=new ArrayList<>();
                    for(int i=0;i<textSegments.length();i++){
                        JSONObject item=textSegments.optJSONObject(i);
                        if(item==null)continue;
                        String text=item.optString("text","").trim();
                        if(text.isEmpty())continue;
                        candidates.add(new WhisperRepetitionGuard.Segment(
                            item.optLong("startMs",-1L),item.optLong("endMs",-1L),text));
                        candidateIndices.add(i);
                    }
                    boolean[] repetition=WhisperRepetitionGuard.detect(candidates);
                    for(int i=0;i<repetition.length;i++)detected[candidateIndices.get(i)]=repetition[i];
                    for(int i=0;i<textSegments.length();i++){
                        JSONObject item=textSegments.optJSONObject(i);
                        if(item==null)continue;
                        String text=item.optString("text","").trim();
                        if(text.isEmpty())continue;
                        long start=item.optLong("startMs",-1L);
                        long end=item.optLong("endMs",-1L);
                        boolean suspicious=detected[i]||hasRepetitionFlag(item);
                        String speaker="unknown";
                        String reason=suspicious?"whisper_repetition":"invalid_time";
                        if(!suspicious&&start>=0&&end>start){
                            SpeakerAlignment.Decision decision=SpeakerAlignment.decide(
                                whisperOffset+start,whisperOffset+end,turns);
                            speaker=decision.speaker;reason=decision.reason;
                        }
                        // Whisper sometimes emits two dialogue turns in one segment.
                        // Without word timestamps, mark the ambiguity rather than invent a split.
                        if(!suspicious&&text.matches("(?s)^\\s*[-—–].*\\s[-—–]\\s+.+")&&!"unknown".equals(speaker))
                            {speaker="multiple";reason="dialogue_ambiguity";}
                        String time=start>=0?clock(whisperOffset+start):"время не определено";
                        sourceRows.add("["+time+"]",text,new TranscriptRows.Label(label(speaker,names),reason,suspicious));
                    }
                }
                JSONArray untimed=whisper.optJSONArray("untimedText");
                JSONArray untimedFlags=whisper.optJSONArray("untimedQualityFlags");
                if(untimed!=null){
                    for(int i=0;i<untimed.length();i++){
                        String text=untimed.optString(i,"").trim();
                        if(!text.isEmpty()){
                            boolean flagged=WhisperRepetitionGuard.hasInternalLoop(text);
                            if(untimedFlags!=null&&i<untimedFlags.length()){
                                JSONArray flags=untimedFlags.optJSONArray(i);
                                if(flags!=null){
                                    for(int f=0;f<flags.length();f++)
                                        if(WhisperRepetitionGuard.FLAG_REPETITION_LOOP.equals(flags.optString(f)))
                                            flagged=true;
                                }
                            }
                            sourceRows.add("["+clock(whisperOffset)+"]",text,new TranscriptRows.Label("Голос не определён",flagged?"whisper_repetition":"invalid_time",flagged));
                        }
                    }
                }
                File originalText=new File(dir,MagirFileRules.transcriptForAudio(parts[p].getName()));
                if(!originalText.isFile())throw new IllegalStateException("Нет исходного TXT: "+parts[p].getName());
                try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(originalText),StandardCharsets.UTF_8))){
                    String line;
                    while((line=reader.readLine())!=null){
                        if(line.trim().isEmpty())continue;
                        TranscriptRows.Label row=sourceRows.take(line);
                        quality.merge(row.reason,1,Integer::sum);
                        if(row.suspicious)suspiciousCount++;
                        out.write(TranscriptRows.render(line,row));out.newLine();
                    }
                }
                out.newLine();
            }
            out.write("Контроль качества: обнаружено подозрительных фрагментов Whisper — "+suspiciousCount+". ");
            out.write("Это предупреждение, а не автоматическое удаление текста: проверь исходное аудио.\n");
            out.write("Диагностика голосов (реплики с временными отметками, не оценка точности):\n");
            out.write("Голос назначен: "+quality.getOrDefault("named",0)
                +" · неизвестный акустический голос: "+quality.getOrDefault("unknown_acoustic",0)
                +" · нет совпадающего речевого интервала: "+quality.getOrDefault("no_acoustic_turn",0)
                +" · недостаточное пересечение: "+quality.getOrDefault("low_overlap",0)
                +" · несколько голосов: "+(quality.getOrDefault("multiple_acoustic",0)+quality.getOrDefault("dialogue_ambiguity",0))
                +" · некорректное время: "+quality.getOrDefault("invalid_time",0)
                +" · подозрительный текст: "+quality.getOrDefault("whisper_repetition",0)
                +" · исходная строка без совпадения: "+quality.getOrDefault("source_unmatched",0)+"\n");
        }catch(Exception error){
            temporary.delete();
            throw error;
        }
        MagirSessions.replaceFile(temporary,destination);
        return suspiciousCount;
    }

    private static boolean hasRepetitionFlag(JSONObject item){
        JSONArray flags=item.optJSONArray("qualityFlags");
        if(flags==null)return false;
        for(int i=0;i<flags.length();i++)
            if(WhisperRepetitionGuard.FLAG_REPETITION_LOOP.equals(flags.optString(i)))return true;
        return false;
    }

    private static String read(File file)throws Exception{
        try(FileInputStream in=new FileInputStream(file)){
            byte[] buffer=new byte[32768];
            java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
            int n;
            while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
            return out.toString("UTF-8");
        }
    }
    private static String clock(long millis){
        long seconds=Math.max(0,millis/1000L);
        return String.format(Locale.US,"%02d:%02d:%02d",
            seconds/3600,(seconds/60)%60,seconds%60);
    }
    private static String label(String id,String[] names){
        if(id!=null&&id.startsWith("profile_")){
            try{int index=Integer.parseInt(id.substring(8))-1;
                if(index>=0&&index<names.length)return names[index];
            }catch(NumberFormatException ignored){}
            return "Голос не определён";
        }
        if("multiple".equals(id))return "Несколько голосов";
        if("unknown".equals(id)||id==null||id.isEmpty())return "Голос не определён";
        if(id.startsWith("speaker_")){
            try{return "Голос "+Integer.parseInt(id.substring("speaker_".length()));}
            catch(NumberFormatException ignored){}
        }
        return "Голос не определён";
    }
}
