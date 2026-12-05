package ru.chanti.slushaet;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import java.io.File;

/** One bounded recovery attempt, only while the user is in the foreground Activity.
 * Never starts recording, never initiates model downloads and never overrides explicit stop. */
final class MagirRecovery {
    static final String AUTO="magir_auto_resume";
    private static final String PENDING="resume_session_v1",STOPPED="resume_stopped_v1";
    private static String used(String name){return "resume_used_v1_"+name;}
    private MagirRecovery(){}
    static void started(SharedPreferences p,String name,boolean automatic){
        SharedPreferences.Editor e=p.edit().putBoolean(STOPPED,false).remove(PENDING);
        if(!automatic)e.remove(used(name));
        else e.putBoolean(used(name),true);
        e.commit();
    }
    static void stopped(SharedPreferences p){
        p.edit().putBoolean(STOPPED,true).remove(PENDING).commit();
    }
    static void finished(SharedPreferences p){
        p.edit().remove(PENDING).commit();
    }
    static boolean eligible(boolean stopped,boolean used,boolean systemUserStop){
        return !stopped&&!used&&!systemUserStop;
    }
    static boolean request(SharedPreferences p,String name,boolean userStop){
        if(!MagirQueueRules.validSessionName(name)||!eligible(p.getBoolean(STOPPED,false),
            p.getBoolean(used(name),false),userStop))return false;
        return p.edit().putString(PENDING,name).commit();
    }
    static boolean resumeForeground(Context c,String currentRecording){
        if(MagirWhisperService.isBusy(c)||MagirDiarizationService.isBusy(c))return false;
        return resume(c,MagirWhisperService.PREF,true,currentRecording)||
            resume(c,MagirDiarizationService.PREF,false,currentRecording);
    }
    private static boolean resume(Context c,String pref,boolean whisper,String currentRecording){
        SharedPreferences p=c.getSharedPreferences(pref,Context.MODE_PRIVATE);
        String name=p.getString(PENDING,"");
        if(!MagirQueueRules.validSessionName(name))return false;
        if(!eligible(p.getBoolean(STOPPED,false),p.getBoolean(used(name),false),false)){
            p.edit().remove(PENDING).apply();return false;
        }
        File dir=MagirSessions.find(c,name);
        if(dir==null||MagirSessions.audio(dir).length==0){finished(p);return false;}
        if(dir.getAbsolutePath().equals(currentRecording))return false;
        if(whisper){
            if(MagirSessions.fullyTranscribed(dir)&&MagirSessions.fullyTimed(dir)){
                finished(p);return false;
            }
            if(!WhisperModelInstaller.installed(c))return false;
        }else if(!MagirSessions.fullyTranscribed(dir)||!MagirSessions.fullyTimed(dir)
            ||!VoiceProfileStore.ready(c)||!SpeakerModelInstaller.INSTANCE.installed(c))return false;
        Intent i=new Intent(c,whisper?MagirWhisperService.class:MagirDiarizationService.class)
            .setAction(whisper?MagirWhisperService.START:MagirDiarizationService.START)
            .putExtra("session_name",name).putExtra(AUTO,true);
        // Persist the attempt before dispatch so repeated crashes do not cause a loop.
        if(!p.edit().putBoolean(used(name),true).remove(PENDING).commit())return false;
        try{
            if(Build.VERSION.SDK_INT>=26)c.startForegroundService(i);else c.startService(i);
            return true;
        }catch(RuntimeException error){
            p.edit().remove(used(name)).putString(PENDING,name).apply();
            return false;
        }
    }
}
