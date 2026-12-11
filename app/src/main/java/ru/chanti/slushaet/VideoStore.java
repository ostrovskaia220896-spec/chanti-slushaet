package ru.chanti.slushaet;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.DateFormat;
import java.util.Date;

/** Records only media metadata from selected video players; never video frames or audio. */
final class VideoStore {
    private static SharedPreferences p(Context ctx){
        return ctx.getApplicationContext().getSharedPreferences("video_observation_v05",Context.MODE_PRIVATE);
    }
    static boolean isVideo(String pkg){
        if(pkg==null)return false;
        return pkg.equals("com.vk.vkvideo")||pkg.equals("com.google.android.youtube")
            ||pkg.startsWith("ru.kinopoisk")||pkg.startsWith("ru.yandex.kinopoisk")
            ||pkg.equals("ru.ivi.client")||pkg.equals("ru.ivi")
            ||pkg.equals("com.ivi.ru")||pkg.contains("ivi.client");
    }
    static String sourceName(String pkg){
        if(pkg==null)return "Видео";
        if(pkg.equals("com.vk.vkvideo"))return "VK Видео";
        if(pkg.contains("youtube"))return "YouTube";
        if(pkg.contains("kinopoisk"))return "Кинопоиск";
        if(pkg.contains("ivi"))return "Иви";
        return "Видео";
    }

    // Titles from old notifications cannot identify a new media session reliably.
    static void onMediaNotification(Context ctx,String pkg,Notification n){}
    private static final java.util.Map<Object,Observed> live=new java.util.HashMap<>();
    private static final java.util.Set<Object> seen=new java.util.HashSet<>();
    private static long lastScan=0;
    private static final class Observed {
        final String app,title;final boolean playing;
        Observed(String app,String title,boolean playing){this.app=app;this.title=title;this.playing=playing;}
    }
    static synchronized void reset(){live.clear();seen.clear();lastScan=0;}
    static synchronized void beginScan(){seen.clear();}
    static synchronized void endScan(){
        live.keySet().retainAll(seen);
        lastScan=android.os.SystemClock.elapsedRealtime();
    }
    static boolean shouldLog(boolean observedPlaying,boolean wasPlaying,boolean playing,boolean titleChanged){
        // A paused session on first discovery is NOT a viewing event.
        return playing?(!observedPlaying||!wasPlaying||titleChanged):
            observedPlaying&&wasPlaying&&!titleChanged;
    }
    static synchronized void observed(Context ctx,Object token,String pkg,String title,boolean playing){
        if(!isVideo(pkg)||token==null)return;
        seen.add(token);
        String app=sourceName(pkg);
        String value=title==null?"":title.trim();
        if(value.isEmpty()||value.equalsIgnoreCase("Unknown")||value.equalsIgnoreCase(app))
            value="Название не опубликовано медиаплеером";
        Observed before=live.get(token);
        boolean changed=before!=null&&!before.title.equals(value);
        if(shouldLog(before!=null,before!=null&&before.playing,playing,changed))
            log(ctx,app,value,playing);
        if(playing||(before!=null&&!changed))live.put(token,new Observed(app,value,playing));
        else live.remove(token);
    }
    private static void log(Context ctx,String name,String title,boolean playing){
        SharedPreferences s=p(ctx);
        try{
            JSONObject e=new JSONObject();
            e.put("at",System.currentTimeMillis());e.put("schema",2);
            e.put("app",name);e.put("title",title);e.put("playing",playing);
            JSONArray before=new JSONArray(s.getString("log","[]"));
            JSONArray out=new JSONArray();out.put(e);
            for(int i=0;i<before.length()&&i<199;i++)out.put(before.get(i));
            s.edit().putString("log",out.toString()).apply();
        }catch(Exception ignored){}
    }
    static synchronized String current(Context ctx){
        if(lastScan==0||android.os.SystemClock.elapsedRealtime()-lastScan>20000)
            return "Активное видео не обнаружено";
        for(Observed o:live.values())if(o.playing)return o.app+": "+o.title+" · играет";
        return "Видео сейчас не воспроизводится";
    }
    static boolean inWindow(long at,long from,long to){return from>0&&at>=from&&at<=to;}
    static synchronized String report(Context ctx,long from,long to){
        JSONArray list;
        try{list=new JSONArray(p(ctx).getString("log","[]"));}catch(Exception e){return "";}
        StringBuilder text=new StringBuilder();
        DateFormat f=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT);
        for(int i=list.length()-1;i>=0;i--){
            JSONObject e=list.optJSONObject(i);if(e==null||!inWindow(e.optLong("at"),from,to))continue;
            // Old RC10 entries may describe stale paused sessions; keep them in storage,
            // but never repeat them in a new export.
            if(e.optInt("schema",0)!=2)continue;
            text.append(f.format(new Date(e.optLong("at")))).append(" ")
                .append(e.optBoolean("playing")?"▶ ":"⏸ ")
                .append(e.optString("app")).append(": ").append(e.optString("title")).append("\n");
        }
        return text.length()==0?"":"\nВидео за выбранный период (метаданные плеера):\n"+text;
    }
    private VideoStore(){}
}
