package ru.chanti.slushaet;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.Consumer;

/** Samples battery temperature, not CPU temperature. Pause only at safe native-call boundaries. */
final class ProcessingTelemetry implements AutoCloseable {
    private final Context context;
    private final SharedPreferences prefs;
    private final String key,totalKey;
    private final ProcessingTotals previous;
    private java.io.File diagnosticFile;
    private long lastDiagnostic;
    private int lastTemp=-999,lastThermal=-999,lastPlug=-999,lastBattery=-999;
    private boolean lastScreen,lastCooling;
    private volatile String diagnosticStage="setup";
    private volatile int diagnosticThreads=0;
    private String lastStage="";
    private int lastThreads=-1;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final long start=SystemClock.elapsedRealtime();
    private final long wall=System.currentTimeMillis();
    private volatile boolean closed=false;
    private volatile int maxTemp=-1;
    private volatile long coolingMs=0;
    private volatile long coolingSince=0;
    private volatile long audioMs=0;
    private volatile long computeMs=0;
    private volatile int completed=0;
    private final Runnable tick=new Runnable(){
        public void run(){if(closed)return; sample(); writeDiagnostic(false); saveRunning(); if(!closed)handler.postDelayed(this,10000);}
    };
    ProcessingTelemetry(Context c, SharedPreferences p, String session){
        this(c,p,session,false);
    }
    ProcessingTelemetry(Context c, SharedPreferences p, String session,boolean newPass){
        context=c.getApplicationContext();prefs=p;key="telemetry_for_"+session;
        totalKey="telemetry_totals_v1_"+session;
        previous=newPass?ProcessingTotals.empty():readTotals(p,totalKey);
        sample();save("В работе");handler.postDelayed(tick,10000);
    }
    private static ProcessingTotals readTotals(SharedPreferences p,String prefix){
        return new ProcessingTotals(p.getInt(prefix+"_runs",0),p.getInt(prefix+"_parts",0),
            p.getLong(prefix+"_audio",0),p.getLong(prefix+"_compute",0),
            p.getLong(prefix+"_elapsed",0),p.getLong(prefix+"_cooling",0),p.getInt(prefix+"_max",-1));
    }
    synchronized void diagnostics(java.io.File dir,String filename){
        diagnosticFile=new java.io.File(dir,filename);
        writeDiagnostic(true);
    }
    void diagnosticStage(String stage,int threads){diagnosticStage=stage;diagnosticThreads=threads;}
    private synchronized void writeDiagnostic(boolean force){
        if(diagnosticFile==null)return;
        long now=SystemClock.elapsedRealtime();
        try{
            Intent b=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int temp=b==null?-1:b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,-1);
            int plug=b==null?-1:b.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1);
            int battery=b==null?-1:b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1);
            int th=thermal(context);
            PowerManager pm=(PowerManager)context.getSystemService(Context.POWER_SERVICE);
            boolean screen=pm!=null&&pm.isInteractive(),cooling=coolingSince!=0;
            if(!force&&now-lastDiagnostic<60000&&Math.abs(temp-lastTemp)<10&&th==lastThermal&&plug==lastPlug&&battery==lastBattery&&screen==lastScreen&&cooling==lastCooling&&diagnosticStage.equals(lastStage)&&diagnosticThreads==lastThreads)return;
            // Bound diagnostics to 2 MB; no audio, text or personal identifiers.
            if(diagnosticFile.length()>2_000_000L)return;
            try(java.io.FileWriter w=new java.io.FileWriter(diagnosticFile,true)){
                if(diagnosticFile.length()==0)w.write("epoch_ms,run_elapsed_ms,battery_tenths_c,android_thermal,plugged,battery_level,screen_on,cooling,stage,threads\\n");
                w.write(System.currentTimeMillis()+","+(now-start)+","+temp+","+th+","+plug+","+battery+","+screen+","+cooling+","+diagnosticStage.replaceAll("[^a-zA-Z0-9_ -]","_")+","+diagnosticThreads+"\\n");
            }
            lastDiagnostic=now;lastTemp=temp;lastThermal=th;lastPlug=plug;lastBattery=battery;lastScreen=screen;lastCooling=cooling;lastStage=diagnosticStage;lastThreads=diagnosticThreads;
        }catch(Exception ignored){}
    }
    static int temperature(Context c){
        try{
            Intent i=c.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if(i!=null){int t=i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,-1000);
                if(t>=0&&t<=1000)return t;}
        }catch(RuntimeException ignored){}
        return -1;
    }
    static int thermal(Context c){
        if(Build.VERSION.SDK_INT>=29){
            try{PowerManager p=(PowerManager)c.getSystemService(Context.POWER_SERVICE);
                if(p!=null)return p.getCurrentThermalStatus();}
            catch(RuntimeException ignored){}
        }return -1;
    }
    static String tempLabel(int t){return t<0?"нет данных":String.format(Locale.US,"%.1f °C",t/10.0);}
    static String current(Context c){return "Аккумулятор: "+tempLabel(temperature(c))+
        (thermal(c)>=PowerManager.THERMAL_STATUS_SEVERE?" · Android сообщает сильный нагрев":"");}
    private synchronized void sample(){int t=temperature(context);if(t>maxTemp)maxTemp=t;}
    static boolean hot(int t,int status){return t>=420||status>=PowerManager.THERMAL_STATUS_SEVERE;}
    static boolean cooled(int t,int status){return (t<0||t<=390)&&status<PowerManager.THERMAL_STATUS_SEVERE;}
    // The preference is a maximum; reduce CPU contention before reaching the existing hard limit.
    static int recommendedThreads(int configured,int batteryTenths,int systemThermal){
        int max=Math.max(2,Math.min(6,configured));
        if(batteryTenths>=400||systemThermal>=PowerManager.THERMAL_STATUS_MODERATE)
            return Math.min(max,2);
        if(batteryTenths>=380||systemThermal>=PowerManager.THERMAL_STATUS_LIGHT)
            return Math.min(max,4);
        return max;
    }
    static int speakerThreads(int ceiling,int current,int batteryTenths,int systemThermal){
        if(ceiling<2||batteryTenths>=390||systemThermal>=PowerManager.THERMAL_STATUS_MODERATE)return 1;
        if(current==1&&(batteryTenths<0||batteryTenths>375||systemThermal>=PowerManager.THERMAL_STATUS_LIGHT))return 1;
        return 2;
    }
    synchronized long coolingElapsed(){
        return coolingMs+(coolingSince==0?0:Math.max(0,SystemClock.elapsedRealtime()-coolingSince));
    }
    private synchronized void startCooling(long now){coolingSince=now;}
    private synchronized void endCooling(){
        if(coolingSince!=0){coolingMs+=Math.max(0,SystemClock.elapsedRealtime()-coolingSince);coolingSince=0;}
    }
    private synchronized void saveRunning(){if(!closed)save("В работе");}
    void awaitCool(Consumer<String> status)throws InterruptedException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedException();
        sample();
        if(!hot(temperature(context),thermal(context)))return;
        startCooling(SystemClock.elapsedRealtime());
        writeDiagnostic(true);
        try{
            while(!cooled(temperature(context),thermal(context))){
                sample();saveRunning();status.accept("Охлаждение · "+current(context)+" · продолжу автоматически");
                Thread.sleep(15000);
            }
        }finally{endCooling();writeDiagnostic(true);saveRunning();}
    }
    synchronized void part(long audio,long work){audioMs+=audio;computeMs+=Math.max(0,work);completed++;sample();saveRunning();}
    private static String duration(long ms){
        long sec=Math.max(0,ms/1000);
        return String.format(Locale.US,"%d:%02d:%02d",sec/3600,(sec/60)%60,sec%60);
    }
    synchronized void save(String state){
        DateFormat fmt=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT);
        String s=state+" · начало "+fmt.format(new Date(wall))+
            ("В работе".equals(state)?"":" · окончание "+fmt.format(new Date()))+
            "\nЧасти за запуск: "+completed+" · аудио "+duration(audioMs)+
            " · обработка "+duration(computeMs)+" · всего "+duration(SystemClock.elapsedRealtime()-start)+
            " · охлаждение "+duration(coolingElapsed())+" · макс. аккумулятора "+tempLabel(maxTemp);
        if(computeMs>0&&audioMs>0)s+=String.format(Locale.US," · скорость %.2fx реального времени",(double)audioMs/computeMs);
        ProcessingTotals total=previous.plus(new ProcessingTotals(1,completed,audioMs,computeMs,
            SystemClock.elapsedRealtime()-start,coolingElapsed(),maxTemp));
        String all="Накоплено с RC10: "+total.runs+" запусков · "+total.parts+" обработок частей"
            +" · аудио "+duration(total.audio)+" · обработка "+duration(total.compute)
            +" · всего "+duration(total.elapsed)+" · охлаждение "+duration(total.cooling)
            +" · макс. аккумулятора "+tempLabel(total.maxTemp);
        if(total.elapsed>0&&total.audio>0)all+=String.format(Locale.US," · общая скорость %.2fx",(double)total.audio/total.elapsed);
        prefs.edit().putString(key,s+"\n"+all)
            .putInt(totalKey+"_runs",total.runs).putInt(totalKey+"_parts",total.parts)
            .putLong(totalKey+"_audio",total.audio).putLong(totalKey+"_compute",total.compute)
            .putLong(totalKey+"_elapsed",total.elapsed).putLong(totalKey+"_cooling",total.cooling)
            .putInt(totalKey+"_max",total.maxTemp).apply();
    }
    @Override public synchronized void close(){closed=true;handler.removeCallbacks(tick);sample();writeDiagnostic(true);}
}
