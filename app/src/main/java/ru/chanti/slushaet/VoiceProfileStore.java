package ru.chanti.slushaet;

import android.content.Context;
import android.net.Uri;
import android.database.Cursor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Explicitly imported local samples; excluded from game ZIPs and never uploaded. */
final class VoiceProfileStore {
    private static final String PREF="magir_voice_profiles_v1";
    private VoiceProfileStore(){}
    static File file(Context c,int i){
        if(i<0||i>=3)throw new IllegalArgumentException("Invalid profile slot");
        return new File(new File(c.getFilesDir(),"private_voice_profiles"),"profile_"+(i+1)+".m4a");
    }
    static boolean has(Context c,int i){return file(c,i).isFile()&&file(c,i).length()>0;}
    static int count(Context c){int n=0;for(int i=0;i<3;i++)if(has(c,i))n++;return n;}
    static boolean ready(Context c){return count(c)==3;}
    static String name(Context c,int i){return c.getSharedPreferences(PREF,0)
        .getString("name_"+i,"Участник "+(i+1));}
    static String[] names(Context c){return new String[]{name(c,0),name(c,1),name(c,2)};}
    static String summary(Context c){return String.join(", ",names(c));}
    static boolean rememberedConsent(Context c){
        return ready(c)&&c.getSharedPreferences(PREF,0).getString("recording_consent_group_v1","").equals(summary(c))
            &&c.getSharedPreferences(PREF,0).getLong("recording_consent_at_v1",0)>0;
    }
    static void rememberConsent(Context c){
        if(ready(c))c.getSharedPreferences(PREF,0).edit().putString("recording_consent_group_v1",summary(c))
            .putLong("recording_consent_at_v1",System.currentTimeMillis()).commit();
    }
    static void clearConsent(Context c){
        c.getSharedPreferences(PREF,0).edit().remove("recording_consent_group_v1").remove("recording_consent_at_v1").commit();
    }
    static void clear(Context c){
        for(int i=0;i<3;i++)file(c,i).delete();
        c.getSharedPreferences(PREF,0).edit().clear().apply();
    }
    static void importSample(Context c,int slot,Uri uri)throws Exception{
        File dest=file(c,slot);
        if(!dest.getParentFile().isDirectory()&&!dest.getParentFile().mkdirs())
            throw new java.io.IOException("Нет папки для образцов");
        String title="Участник "+(slot+1);
        try(Cursor cursor=c.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},
                null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()){
                String raw=cursor.getString(0);
                if(raw!=null){
                    int dot=raw.lastIndexOf('.');
                    if(dot>0)raw=raw.substring(0,dot);
                    raw=raw.replaceAll("[\\p{Cntrl}\\[\\]]"," ").trim();
                    if(!raw.isEmpty())title=raw.substring(0,Math.min(60,raw.length()));
                }
            }
        }catch(RuntimeException ignored){}
        File tmp=new File(dest.getParentFile(),dest.getName()+".import");
        try{
            try(InputStream in=c.getContentResolver().openInputStream(uri);
                FileOutputStream out=new FileOutputStream(tmp)){
                if(in==null)throw new java.io.IOException("Файл недоступен");
                byte[] buf=new byte[65536];int n;long total=0;
                while((n=in.read(buf))!=-1){
                    total+=n;if(total>32L*1024*1024)throw new java.io.IOException("Образец больше 32 МБ");
                    out.write(buf,0,n);
                }
                out.getFD().sync();
            }
            double seconds=MagirSpeechDecoder.duration(tmp);
            if(seconds<10||seconds>300)throw new java.io.IOException("Нужна запись от 10 секунд до 5 минут");
            MagirSessions.replaceFile(tmp,dest);
            c.getSharedPreferences(PREF,0).edit().putString("name_"+slot,title)
                .remove("recording_consent_group_v1").remove("recording_consent_at_v1").commit();
        }finally{tmp.delete();}
    }
}
