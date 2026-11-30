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
    private final String key;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final long start=SystemClock.elapsedRealtime();
    private final long wall=System.currentTimeMillis();
    private volatile boolean closed=false;
    private volatile int maxTemp=-1;
    private volatile long coolingMs=0;
    private volatile long audioMs=0;
    private volatile long computeMs=0;
    private volatile int completed=0;
    private final Runnable tick=new Runnable(){
        public void run(){if(closed)return; sample(); handler.postDelayed(this,10000);}
    };
    ProcessingTelemetry(Context c, SharedPreferences p, String session){
        context=c.getApplicationContext();prefs=p;key="telemetry_for_"+session;
        sample();save("В работе");handler.postDelayed(tick,10000);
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
    void awaitCool(Consumer<String> status)throws InterruptedException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedException();
        sample();
        if(!hot(temperature(context),thermal(context)))return;
        long began=SystemClock.elapsedRealtime();
        try{
            while(!cooled(temperature(context),thermal(context))){
                sample();status.accept("Охлаждение · "+current(context)+" · продолжу автоматически");
                Thread.sleep(15000);
            }
        }finally{coolingMs+=SystemClock.elapsedRealtime()-began;}
    }
    void part(long audio,long work){audioMs+=audio;computeMs+=work;completed++;sample();save("В работе");}
    private static String duration(long ms){
        long sec=Math.max(0,ms/1000);
        return String.format(Locale.US,"%d:%02d:%02d",sec/3600,(sec/60)%60,sec%60);
    }
    void save(String state){
        DateFormat fmt=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT);
        String s=state+" · начало "+fmt.format(new Date(wall))+
            ("В работе".equals(state)?"":" · окончание "+fmt.format(new Date()))+
            "\nЧасти за запуск: "+completed+" · аудио "+duration(audioMs)+
            " · обработка "+duration(computeMs)+" · всего "+duration(SystemClock.elapsedRealtime()-start)+
            " · охлаждение "+duration(coolingMs)+" · макс. аккумулятора "+tempLabel(maxTemp);
        if(computeMs>0&&audioMs>0)s+=String.format(Locale.US," · скорость %.2fx реального времени",(double)audioMs/computeMs);
        prefs.edit().putString(key,s).apply();
    }
    @Override public void close(){closed=true;handler.removeCallbacks(tick);sample();}
}
