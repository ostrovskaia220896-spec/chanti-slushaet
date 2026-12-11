package ru.chanti.slushaet;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import java.io.File;
import java.util.List;

/** Separate, offline speaker diarization pass. It never modifies Whisper's original transcript. */
public final class MagirDiarizationService extends Service {
    static final String START="ru.chanti.slushaet.DIARIZATION_START";
    static final String STOP="ru.chanti.slushaet.DIARIZATION_STOP";
    static final String PREF="magir_diarization_status_v10";
    static final String EXTRA_SESSION="session_name";
    private static final int ID=109;
    private static volatile boolean processRunning=false;
    private volatile boolean running=false;
    private volatile boolean timedOut=false;
    private String runningSession="";
    private Thread worker;
    private PowerManager.WakeLock wake;
    private final Handler main=new Handler(Looper.getMainLooper());

    @Override public void onCreate(){
        super.onCreate();
        NotificationManager n=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        if(n!=null&&Build.VERSION.SDK_INT>=26)
            n.createNotificationChannel(new NotificationChannel("magir_diarization",
                "Разделение голосов Магира",NotificationManager.IMPORTANCE_LOW));
    }
    private SharedPreferences p(){return getSharedPreferences(PREF,MODE_PRIVATE);}
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(PREF,MODE_PRIVATE);}
    static boolean isBusy(Context c){
        reconcile(c);
        return processRunning||prefs(c).getBoolean("running",false);
    }
    static void reconcile(Context c){
        SharedPreferences s=prefs(c);
        if(s.getBoolean("running",false)&&!processRunning){
            String stale=s.getString("active_session","");
            SharedPreferences.Editor edit=s.edit().putBoolean("running",false).remove("active_session");
            if(!stale.isEmpty()){
                String old=s.getString("telemetry_for_"+stale,"");
                if(old.startsWith("В работе"))edit.putString("telemetry_for_"+stale,
                    "Прервано системой"+old.substring("В работе".length()));
                String phase=s.getString("diagnostic_phase","не определён");
                String reason=previousExit(c,s);
                boolean recover=MagirRecovery.request(s,stale,userRequestedExit(reason));
                edit.putString("status_for_"+stale,
                    "Разделение голосов прервано. Этап: "+phase+
                    ". Причина Android: "+reason+
                    ". Исходная расшифровка сохранена."
                    +(recover?" Продолжу при открытии приложения.":" Можно продолжить вручную."));
            }
            edit.apply();
        }
    }
    static boolean userRequestedExit(String reason){
        return "остановка по запросу пользователя".equals(reason);
    }
    static String previousExit(Context c,SharedPreferences s){
        if(Build.VERSION.SDK_INT<30)return "недоступна";
        int pid=s.getInt("diagnostic_pid",0);
        long started=s.getLong("diagnostic_started",0);
        if(pid<=0||started<=0)return "нет сведений";
        try{
            ActivityManager manager=(ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);
            if(manager==null)return "нет сведений";
            for(ApplicationExitInfo exit:manager.getHistoricalProcessExitReasons(c.getPackageName(),pid,4)){
                if(exit.getTimestamp()<started)continue;
                switch(exit.getReason()){
                    case ApplicationExitInfo.REASON_CRASH:return "ошибка Java (CRASH)";
                    case ApplicationExitInfo.REASON_CRASH_NATIVE:return "сбой нативной библиотеки (CRASH_NATIVE), сигнал/статус "+exit.getStatus();
                    case ApplicationExitInfo.REASON_LOW_MEMORY:return "нехватка памяти";
                    case ApplicationExitInfo.REASON_ANR:return "приложение не отвечало";
                    case ApplicationExitInfo.REASON_USER_REQUESTED:return "остановка по запросу пользователя";
                    default:return "код "+exit.getReason()+"; статус "+exit.getStatus();
                }
            }
        }catch(RuntimeException ignored){}
        return "нет сведений";
    }
    private void stage(String message){
        // Persist before entering native code, where a fatal signal bypasses Java catches.
        p().edit().putString("diagnostic_phase",message).commit();
        status(message);
    }
    private Notification notice(String message){
        PendingIntent open=PendingIntent.getActivity(this,0,
            new Intent(this,MainActivity.class),
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,3,
            new Intent(this,MagirDiarizationService.class).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"magir_diarization")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("Чанти — разделение голосов")
            .setContentText(message).setOngoing(true).setContentIntent(open)
            .addAction(android.R.drawable.ic_media_pause,"Остановить",stop).build();
    }
    private void foreground(String message){
        if(Build.VERSION.SDK_INT>=29)
            startForeground(ID,notice(message),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(ID,notice(message));
    }
    private void status(String message){
        if(timedOut)return;
        p().edit().putString("status",message)
            .putString("status_for_"+runningSession,message).apply();
        NotificationManager n=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        if(n!=null)n.notify(ID,notice(message));
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&STOP.equals(intent.getAction())){
            MagirRecovery.stopped(p());
            if(worker!=null)worker.interrupt();
            else{stopForeground(true);stopSelf();}
            return START_NOT_STICKY;
        }
        if(intent==null||!START.equals(intent.getAction()))return START_NOT_STICKY;
        reconcile(this);
        String name=intent.getStringExtra(EXTRA_SESSION);
        File session=MagirSessions.find(this,name);
        if(session==null){
            p().edit().putString("status","Запись не найдена").apply();
            stopSelf(startId);return START_NOT_STICKY;
        }
        if(processRunning&&!running){
            p().edit().putString("status_for_"+name,"Предыдущий запуск ещё завершает нативную обработку.").apply();
            stopSelf(startId);return START_NOT_STICKY;
        }
        if(running){
            p().edit().putString("status_for_"+name,
                "Уже обрабатывается другая запись. Дождись её завершения.").apply();
            return START_NOT_STICKY;
        }
        if(!MagirSessions.fullyTranscribed(session)){
            p().edit().putString("status_for_"+name,
                "Сначала полностью расшифруй все фрагменты Whisper.").apply();
            stopSelf(startId);return START_NOT_STICKY;
        }
        if(!MagirSessions.fullyTimed(session)){
            p().edit().putString("status_for_"+name,
                "Сначала обнови временные отметки Whisper для этой записи.").apply();
            stopSelf(startId);return START_NOT_STICKY;
        }
        if(MagirWhisperService.isBusy(this)){
            p().edit().putString("status_for_"+name,"Сначала заверши обработку Whisper — одновременные вычисления перегревают телефон.").apply();
            stopSelf(startId);return START_NOT_STICKY;
        }
        try{
            foreground("Готовлю модели разделения голосов…");
            running=true;processRunning=true;runningSession=name;
            boolean automatic=intent.getBooleanExtra(MagirRecovery.AUTO,false);
            boolean newPass=!automatic&&p().getString("telemetry_for_"+name,"").startsWith("Готово");
            MagirRecovery.started(p(),name,automatic);
            p().edit().putBoolean("running",true).putString("active_session",name)
                .putString("status_for_"+name,"Готовлю модели разделения голосов…")
                .putInt("diagnostic_pid",android.os.Process.myPid())
                .putLong("diagnostic_started",System.currentTimeMillis())
                .putString("diagnostic_phase","запуск службы").commit();
            acquireWakeLock();
            worker=new Thread(()->run(session,newPass),"Magir-Diarization-"+name);
            worker.start();
        }catch(Exception error){
            running=false;processRunning=false;
            p().edit().putBoolean("running",false).remove("active_session").apply();
            p().edit().putString("status_for_"+name,"Не удалось запустить: "+error.getMessage()).apply();
            releaseWakeLock();stopForeground(true);stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void run(File dir,boolean newPass){
        try{process(this,dir,newPass,this::status,this::stage,()->timedOut);}
        finally{main.post(this::finish);}
    }
    /** Run the same speaker worker inside the already-running Whisper foreground service.
     * Caller closes Whisper's native model first; never start a second foreground service. */
    static void runEmbedded(Context context,File dir,java.util.function.Consumer<String> notify,
                            java.util.function.BooleanSupplier aborted,java.util.function.BooleanSupplier timedOut){
        if(aborted.getAsBoolean()||Thread.currentThread().isInterrupted())return;
        SharedPreferences p=prefs(context);
        String name=dir.getName();
        processRunning=true;
        MagirRecovery.started(p,name,false);
        p.edit().putBoolean("running",true).putString("active_session",name)
            .putInt("diagnostic_pid",android.os.Process.myPid())
            .putLong("diagnostic_started",System.currentTimeMillis())
            .putString("diagnostic_phase","автоматический переход от Whisper").commit();
        java.util.function.Consumer<String> status=message->{
            if(aborted.getAsBoolean())return;
            p.edit().putString("status",message).putString("status_for_"+name,message).apply();
            notify.accept(message);
        };
        java.util.function.Consumer<String> stage=message->{
            p.edit().putString("diagnostic_phase",message).commit();
            status.accept(message);
        };
        try{
            if(!aborted.getAsBoolean())process(context,dir,false,status,stage,timedOut);
        }finally{
            if(!timedOut.getAsBoolean())MagirRecovery.finished(p);
            if(aborted.getAsBoolean()&&!timedOut.getAsBoolean()){
                String message="Разделение остановлено пользователем. Контрольные точки сохранены.";
                p.edit().putString("status",message).putString("status_for_"+name,message).commit();
            }
            p.edit().putBoolean("running",false).remove("active_session").commit();
            processRunning=false;
        }
    }
    private static void process(Context context,File dir,boolean newPass,java.util.function.Consumer<String> status,java.util.function.Consumer<String> stage,java.util.function.BooleanSupplier timedOut){
        File[] parts=MagirSessions.audio(dir);
        File[] temporary=new File[parts.length];
        File[] finalFiles=new File[parts.length];
        ProcessingTelemetry telemetry=new ProcessingTelemetry(context,prefs(context),dir.getName(),newPass);
        telemetry.diagnostics(dir,"thermal_voices.csv");
        String result="Прервано";
        try{
            telemetry.awaitCool(status);
            stage.accept("Проверка и загрузка моделей голосов");
            final long[] lastProgress={0L};
            SpeakerModelInstaller.Models models=SpeakerModelInstaller.INSTANCE.install(
                context,(model,downloaded,total)->{
                    long now=System.currentTimeMillis();
                    if(now-lastProgress[0]>1200||downloaded==total){
                        lastProgress[0]=now;
                        status.accept("Скачиваю модели голосов: "+(downloaded/1024/1024)+
                            " из "+(total/1024/1024)+" МиБ");
                    }
                    return kotlin.Unit.INSTANCE;
                });
            if(!VoiceProfileStore.ready(context))throw new IllegalStateException("Добавь три образца голосов");
            String[] profileNames=VoiceProfileStore.names(context);
            SpeakerCheckpoints checkpoints=new SpeakerCheckpoints(context,dir,parts);
            telemetry.awaitCool(status);
            int preferred=context.getSharedPreferences("magir_performance",Context.MODE_PRIVATE).getInt("speaker_threads",1);
            int threads=ProcessingTelemetry.speakerThreads(preferred,2,ProcessingTelemetry.temperature(context),ProcessingTelemetry.thermal(context));
            telemetry.diagnosticStage("voice_setup",threads);
            prefs(context).edit().putInt("speaker_threads_for_"+dir.getName(),threads).apply();
            stage.accept("Инициализация моделей Sherpa · "+threads+" поток(а)");
            try(MagirSpeakerDiarizationPipeline pipeline=
                    new MagirSpeakerDiarizationPipeline(models.getSegmentation(),
                        models.getEmbedding(),threads,0.5f,0.5f,0.06f,()->{
                            try{telemetry.awaitCool(status);}
                            catch(InterruptedException stopped){
                                Thread.currentThread().interrupt();
                                throw new java.util.concurrent.CancellationException("Остановлено");
                            }
                            return kotlin.Unit.INSTANCE;
                        })){
                stage.accept("Подготавливаю три постоянных голоса");
                File[] refs=new File[3];
                try{
                    for(int i=0;i<3;i++)refs[i]=MagirWavConverter.convert(VoiceProfileStore.file(context,i),context.getCacheDir());
                    pipeline.configureProfiles(refs);
                }finally{for(File ref:refs)if(ref!=null)ref.delete();}
                double offset=0;
                for(int i=0;i<parts.length;i++){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    File part=parts[i];
                    double length=MagirSpeechDecoder.duration(part);
                    if(length<=0)throw new IllegalStateException("Не читается "+part.getName());
                    final int partNumber=i+1;
                    long offsetMs=Math.round(offset*1000.0);
                    String name=MagirFileRules.speakerTurnsForAudio(part.getName());
                    temporary[i]=checkpoints.file(part);
                    finalFiles[i]=new File(dir,name);
                    if(SpeakerCheckpoints.valid(temporary[i],offsetMs)){
                        offset+=length;
                        status.accept("Контрольная точка: "+partNumber+" из "+parts.length+" уже сохранена");
                        continue;
                    }
                    telemetry.awaitCool(status);
                    long partStart=android.os.SystemClock.elapsedRealtime();
                    final long coolingBefore=telemetry.coolingElapsed();
                    int nextThreads=ProcessingTelemetry.speakerThreads(preferred,threads,ProcessingTelemetry.temperature(context),ProcessingTelemetry.thermal(context));
                    if(nextThreads!=threads){pipeline.setThreads(nextThreads);threads=nextThreads;}
                    prefs(context).edit().putInt("speaker_threads_for_"+dir.getName(),threads).apply();
                    telemetry.diagnosticStage("voice_part_"+partNumber,threads);
                    stage.accept("Часть "+partNumber+" из "+parts.length+": преобразование аудио");
                    File wav=MagirWavConverter.convert(part,context.getCacheDir());
                    try{
                        List<DetectedSpeakerTurn> turns=pipeline.processPart(wav,phase->{
                            // Native stages may take minutes. Cool at every
                            // safe boundary; an interrupt must escape the callback.
                            try{telemetry.awaitCool(status);}
                            catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new java.util.concurrent.CancellationException("Остановлено");}
                            stage.accept("Часть "+partNumber+" из "+parts.length+": "+phase);
                            return kotlin.Unit.INSTANCE;
                        });
                        if(Thread.currentThread().isInterrupted()||timedOut.getAsBoolean())throw new InterruptedException();
                        stage.accept("Часть "+partNumber+" из "+parts.length+": сохранение разметки");
                        File pending=new File(temporary[i].getParentFile(),name+".tmp");
                        MagirDiarizationFiles.writeSidecar(pending,offsetMs,turns);
                        MagirSessions.replaceFile(pending,temporary[i]);
                        telemetry.part(Math.round(length*1000),Math.max(0,android.os.SystemClock.elapsedRealtime()-partStart-(telemetry.coolingElapsed()-coolingBefore)));
                    }finally{if(wav.exists())wav.delete();}
                    offset+=length;
                    status.accept("Голоса обработаны: "+(i+1)+" из "+parts.length+
                        " · "+ProcessingTelemetry.current(context));
                }
            }
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            stage.accept("Сборка итогового текста с голосами");
            File transcriptTemp=new File(dir,"transcript_diarized_ru.build");
            int suspiciousWhisperSegments=MagirDiarizationFiles.buildTranscript(dir,parts,temporary,transcriptTemp,profileNames);
            for(int i=0;i<temporary.length;i++){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                File publish=new File(dir,finalFiles[i].getName()+".publish");
                java.nio.file.Files.copy(temporary[i].toPath(),publish.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                MagirSessions.replaceFile(publish,finalFiles[i]);
            }
            MagirSessions.replaceFile(transcriptTemp,
                new File(dir,"transcript_diarized_ru.txt"));
            checkpoints.clear();
            result="Готово";
            status.accept("Готово! Создана отдельная расшифровка с голосами. Найдено "+
                readSpeakerCount(temporary.length,finalFiles)+" голосов."+
                (suspiciousWhisperSegments>0?" · проверить повторяющийся текст: "+suspiciousWhisperSegments+" фрагм.":""));
        }catch(InterruptedException|java.util.concurrent.CancellationException stopped){
            result="Остановлено";
            status.accept("Разделение остановлено. Готовые контрольные точки сохранены; можно продолжить.");
        }catch(LinkageError error){
            result="Ошибка";
            status.accept("Ошибка подключения нативной библиотеки: "+error.getClass().getSimpleName()+": "+error.getMessage());
        }catch(OutOfMemoryError error){
            result="Ошибка";
            status.accept("Не хватает памяти для разделения голосов. Исходный текст сохранён.");
        }catch(Exception error){
            result="Ошибка";
            status.accept("Ошибка разделения голосов: "+error.getClass().getSimpleName()+": "+error.getMessage());
        }finally{
            telemetry.close();telemetry.save(timedOut.getAsBoolean()?"Остановлено: лимит фоновой службы Android":result);
        }
    }
    private static int readSpeakerCount(int count,File[] files){
        java.util.HashSet<String> ids=new java.util.HashSet<>();
        for(File file:files){
            if(file==null||!file.isFile())continue;
            try{
                org.json.JSONArray turns=new org.json.JSONObject(
                    new String(java.nio.file.Files.readAllBytes(file.toPath()),"UTF-8"))
                    .optJSONArray("turns");
                if(turns==null)continue;
                for(int i=0;i<turns.length();i++){
                    String id=turns.optJSONObject(i).optString("speakerId","unknown");
                    if(id.startsWith("speaker_")||id.startsWith("profile_"))ids.add(id);
                }
            }catch(Exception ignored){}
        }
        return ids.size();
    }
    private void finish(){
        if(!timedOut)MagirRecovery.finished(p());
        running=false;processRunning=false;worker=null;
        p().edit().putBoolean("running",false).remove("active_session").apply();
        releaseWakeLock();stopForeground(true);stopSelf();
    }
    private void acquireWakeLock(){
        PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
        if(pm!=null){
            wake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Chanti:SpeakerDiarization");
            wake.setReferenceCounted(false);wake.acquire(6L*60*60*1000);
        }
    }
    private void releaseWakeLock(){
        if(wake!=null&&wake.isHeld())wake.release();
        wake=null;
    }
    @Override public void onTimeout(int startId,int fgsType){
        timedOut=true;
        boolean resume=MagirRecovery.request(p(),runningSession,false);
        String message="Достигнут лимит фоновой обработки Android. Контрольные точки сохранены."
            +(resume?" Продолжу при открытии приложения.":" Можно продолжить вручную.");
        p().edit().putString("status",message).putString("status_for_"+runningSession,message).commit();
        if(worker!=null)worker.interrupt();
        releaseWakeLock();stopForeground(true);stopSelf();
    }
    @Override public void onDestroy(){
        if(worker!=null&&running)worker.interrupt();
        releaseWakeLock();if(worker==null||!worker.isAlive())processRunning=false;
        stopForeground(true);super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
