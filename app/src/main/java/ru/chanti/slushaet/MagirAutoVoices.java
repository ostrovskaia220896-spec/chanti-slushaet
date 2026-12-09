package ru.chanti.slushaet;
import android.content.Context;
import java.io.File;
final class MagirAutoVoices {
    private static final String KEY="auto_voices_after_whisper_v1";
    private MagirAutoVoices(){}
    static boolean enabled(Context c){return c.getSharedPreferences("magir_performance",0).getBoolean(KEY,true);}
    static void enabled(Context c,boolean value){c.getSharedPreferences("magir_performance",0).edit().putBoolean(KEY,value).apply();}
    static boolean eligible(boolean enabled,boolean complete,boolean ready,boolean installed,boolean existing,boolean stopped){
        return enabled&&complete&&ready&&installed&&!existing&&!stopped;
    }
    static boolean shouldRun(Context c,File dir,boolean stopped){
        File out=new File(dir,"transcript_diarized_ru.txt");
        return eligible(enabled(c),MagirSessions.fullyTranscribed(dir)&&MagirSessions.fullyTimed(dir),
            VoiceProfileStore.ready(c),SpeakerModelInstaller.INSTANCE.installed(c),
            out.isFile()&&out.length()>0,stopped);
    }
}
