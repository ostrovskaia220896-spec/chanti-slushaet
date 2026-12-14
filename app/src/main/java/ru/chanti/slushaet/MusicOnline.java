package ru.chanti.slushaet;

import android.content.Context;
import android.content.SharedPreferences;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Optional private music-only transport. Server acceptance does not mean chat delivery. */
final class MusicOnline {
    static final String BASE="https://chanti-music-diary.ostrovskaia220896.workers.dev";
    private static final String PREF="music_online_v1";
    private static final int JOB=91301;
    private static final ScheduledExecutorService EXEC=Executors.newSingleThreadScheduledExecutor();
    private static final AtomicBoolean QUEUED=new AtomicBoolean();
    private static volatile long nextTry=0;
    private static int failures=0;
    private MusicOnline(){}
    interface Result{void done(boolean ok,String message);}
    private static SharedPreferences p(Context c){return c.getApplicationContext().getSharedPreferences(PREF,0);}
    static boolean enabled(Context c){return p(c).getBoolean("enabled",false)&&p(c).getString("token","").matches("[a-f0-9]{64}");}
    static String status(Context c){
        if(!enabled(c))return "Онлайн-канал выключен. История остаётся на телефоне.";
        int pending=0;try{pending=MusicEventOutbox.pendingSince(c,p(c).getLong("since",Long.MAX_VALUE));}catch(RuntimeException ignored){}
        return "Онлайн-канал · ожидают сервер: "+pending+"\n"+p(c).getString("status","Привязка выполнена")
            +"\nПриём сервером ≠ появление в музыкальном дневнике.";
    }
    static void pair(Context context,String code,Result cb){
        Context c=context.getApplicationContext();
        if(!code.matches("[a-fA-F0-9]{64}")){cb.done(false,"Нужен одноразовый код из 64 символов");return;}
        EXEC.execute(()->{
            try{
                SharedPreferences prefs=p(c);
                String token=prefs.getString("token","");
                if(!token.matches("[a-f0-9]{64}")){
                    byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);StringBuilder b=new StringBuilder();
                    for(byte x:bytes)b.append(String.format(Locale.US,"%02x",x&255));token=b.toString();
                    if(!prefs.edit().putString("token",token).commit())throw new java.io.IOException("Не сохранить привязку");
                }
                JSONObject result=post("/v1/pair",new JSONObject().put("code",code.toLowerCase(Locale.US)).put("token",token),null);
                if(!result.optBoolean("paired"))throw new java.io.IOException("Сервер не подтвердил привязку");
                if(!prefs.edit().putBoolean("enabled",true).putLong("since",System.currentTimeMillis())
                    .putString("status","Телефон привязан. Отправляются только новые события.").commit())throw new java.io.IOException("Не сохранить настройки");
                failures=0;nextTry=0;schedule(c);kick(c);cb.done(true,"Телефон привязан к музыкальному серверу");
            }catch(Exception e){cb.done(false,"Привязка не выполнена: "+safeError(e));}
        });
    }
    static void disable(Context c){
        p(c).edit().putBoolean("enabled",false).putString("status","Отключено пользователем").commit();
        JobScheduler js=c.getSystemService(JobScheduler.class);if(js!=null)js.cancel(JOB);
    }
    static void schedule(Context c){
        if(!enabled(c))return;
        try{
            JobScheduler js=c.getSystemService(JobScheduler.class);
            if(js!=null&&js.getPendingJob(JOB)==null)js.schedule(new JobInfo.Builder(JOB,new ComponentName(c,MusicUploadJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setPeriodic(15*60*1000L).build());
        }catch(RuntimeException ignored){}
    }
    static void kick(Context context){
        Context c=context.getApplicationContext();
        if(!enabled(c)||SystemClock.elapsedRealtime()<nextTry||!QUEUED.compareAndSet(false,true))return;
        EXEC.schedule(()->{try{flush(c);}finally{QUEUED.set(false);}},700,TimeUnit.MILLISECONDS);
    }
    static void runJob(Context context,Runnable done){
        Context c=context.getApplicationContext();
        EXEC.execute(()->{try{flush(c);}finally{done.run();}});
    }
    private static void flush(Context c){
        if(!enabled(c)||SystemClock.elapsedRealtime()<nextTry)return;
        SharedPreferences prefs=p(c);
        long since=prefs.getLong("since",Long.MAX_VALUE);
        String token=prefs.getString("token","");
        JSONArray events=null;
        try{
            for(int batch=0;batch<8&&enabled(c);batch++){
                events=MusicEventOutbox.pendingBatch(c,10,since);
                if(events.length()==0)break;
                JSONObject result=post("/v1/events",new JSONObject().put("events",events),token);
                JSONArray accepted=result.optJSONArray("accepted");
                if(accepted==null)throw new java.io.IOException("Нет подтверждения приёма");
                int count=0;
                for(int i=0;i<events.length();i++){
                    JSONObject event=events.getJSONObject(i);
                    for(int j=0;j<accepted.length();j++){
                        JSONObject ack=accepted.optJSONObject(j);if(ack==null)continue;
                        String id=event.getString("eventId");
                        if(id.equals(ack.optString("eventId"))&&event.getString("requestId").equals(ack.optString("requestId"))&&ack.optString("receipt").matches("[1-9][0-9]*")){
                            if(MusicEventOutbox.markBridgeAccepted(c,id,ack.getString("receipt")))count++;
                            break;
                        }
                    }
                }
                prefs.edit().putString("status","Сервер подтвердил приём: "+count+" событий · "+java.text.DateFormat.getTimeInstance().format(new java.util.Date())).apply();
                if(count!=events.length())throw new java.io.IOException("Не все события подтверждены");
            }
            failures=0;nextTry=0;
            if(enabled(c)&&MusicEventOutbox.pendingSince(c,since)>0)EXEC.schedule(()->kick(c),2,TimeUnit.SECONDS);
        }catch(Exception e){
            String message=safeError(e);
            if(events!=null)for(int i=0;i<events.length();i++){JSONObject item=events.optJSONObject(i);if(item!=null)try{MusicEventOutbox.markAttemptFailed(c,item.optString("eventId"),message);}catch(RuntimeException ignored){}}
            prefs.edit().putString("status","Нет подтверждения сервера: "+message+". События остаются на телефоне.").apply();
            failures=Math.min(6,failures+1);long delay=Math.min(300L,5L*(1L<<failures));
            nextTry=SystemClock.elapsedRealtime()+delay*1000L;
            EXEC.schedule(()->kick(c),delay+1,TimeUnit.SECONDS);
        }
    }
    private static JSONObject post(String path,JSONObject body,String token)throws Exception{
        HttpURLConnection conn=(HttpURLConnection)new URL(BASE+path).openConnection();
        conn.setConnectTimeout(12000);conn.setReadTimeout(15000);conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");conn.setDoOutput(true);conn.setRequestProperty("Content-Type","application/json");
        if(token!=null)conn.setRequestProperty("Authorization","Bearer "+token);
        byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);conn.setFixedLengthStreamingMode(bytes.length);
        try{
            try(java.io.OutputStream out=conn.getOutputStream()){out.write(bytes);}
            int code=conn.getResponseCode();
            if(code!=200)throw new java.io.IOException("HTTP "+code);
            try(InputStream in=conn.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[4096];int n;while((n=in.read(buffer))!=-1){if(out.size()+n>65536)throw new java.io.IOException("Большой ответ");out.write(buffer,0,n);}
                return new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
            }
        }finally{conn.disconnect();}
    }
    private static String safeError(Exception e){
        if(e instanceof java.net.UnknownHostException)return "адрес недоступен";
        if(e instanceof java.net.SocketTimeoutException)return "сервер не ответил вовремя";
        String m=e.getMessage();if(m!=null&&(m.startsWith("HTTP ")||m.startsWith("Нет подтверждения")||m.startsWith("Не все события")||m.startsWith("Сервер не подтвердил")))return m;
        return e.getClass().getSimpleName();
    }
}
