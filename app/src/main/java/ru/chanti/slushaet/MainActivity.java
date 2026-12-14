package ru.chanti.slushaet;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Two independent entrypoints: music diary (current chat) and Magir audio (another chat). */
public final class MainActivity extends Activity {
    private static final int BG=Color.rgb(18,17,28),CARD=Color.rgb(36,32,50);
    private static final int WHITE=Color.rgb(245,240,251),SUB=Color.rgb(193,183,209);
    private static final int ACCENT=Color.rgb(190,157,255);
    private static final int MIC_REQUEST=1801,ZIP_REQUEST=1802,TEXT_REQUEST=1803,MODEL_IMPORT_REQUEST=1804,
        ZIP_IMPORT_REQUEST=1805,TXT_IMPORT_REQUEST=1806,DIARIZED_TEXT_REQUEST=1807,VOICE_PROFILE_REQUEST=1810,DIARY_EXPORT_REQUEST=1814;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private TextView musicTitle,musicArtist,musicStatus,listenerStatus,videoStatus;
    private TextView magirState,asrState,selectedState,diarizationState,voiceProfileState;
    private boolean profileImporting=false;
    private TextView speedState,thermalState,voiceTimingState,allProcessingState;
    private Button speedMode,voiceSpeedMode,consentMode,autoVoiceMode,modelMode;
    private TextView consentState;
    private Button listen,record,transcribe,diarize,zip,txt,speakerTxt,chooser;
    private File pendingExportSession;
    private File pendingTextImportSession;
    private boolean pendingListen=false;
    private final Runnable refresh=new Runnable(){
        @Override public void run(){update();handler.postDelayed(this,1300);}
    };

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        TrackStore.recoverOutbox(this);
        MagirSessions.recover(this);
        MagirRecorderService.reconcile(this);
        MagirWhisperService.reconcile(this);
        MagirDiarizationService.reconcile(this);
        draw();
    }
    @Override protected void onResume(){
        super.onResume();
        MusicOnline.schedule(this);MusicOnline.kick(this);
        if(pendingListen&&hasListener()){
            pendingListen=false;
            startMusic();
        }
        if(TrackStore.active(this)&&hasListener())MusicMonitorService.ensure(this);
        MediaScan.read(this);
        handler.removeCallbacks(refresh);handler.post(refresh);
        // Recovery is deliberately limited to a visible user-opened Activity.
        MagirRecovery.resumeForeground(this,recording()?recordPrefs().getString("last_session",""):"");
    }
    @Override protected void onPause(){
        handler.removeCallbacks(refresh);super.onPause();
    }
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+0.5f);}
    private LinearLayout.LayoutParams space(int top){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.setMargins(0,dp(top),0,0);return p;
    }
    private TextView text(String s,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);
        if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        return v;
    }
    private LinearLayout card(LinearLayout root){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18),dp(18),dp(18),dp(18));
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(CARD);bg.setCornerRadius(dp(19));box.setBackground(bg);
        root.addView(box,space(16));return box;
    }
    private Button button(String label,boolean primary,android.view.View.OnClickListener listener){
        Button btn=new Button(this);btn.setText(label);btn.setAllCaps(false);btn.setTextSize(15);
        btn.setTextColor(primary?BG:WHITE);
        btn.setBackgroundTintList(ColorStateList.valueOf(primary?ACCENT:Color.rgb(78,68,101)));
        btn.setOnClickListener(listener);return btn;
    }
    private void draw(){
        ScrollView sc=new ScrollView(this);sc.setBackgroundColor(BG);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18),dp(24),dp(18),dp(35));
        sc.addView(root);setContentView(sc);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        root.addView(text("🎧 Чанти слушает",26,WHITE,true));
        root.addView(text("Музыка — в «Музыкальный дневник opener». «Магир» — отдельно.",15,SUB,false),space(8));

        LinearLayout music=card(root);
        music.addView(text("🎶 МУЗЫКА",19,WHITE,true));
        music.addView(text("Нажми одну кнопку и возвращайся в Яндекс Музыку.",14,SUB,false),space(8));
        listen=button("▶ Чанти, слушаем!",true,v->toggleMusic());
        music.addView(listen,space(12));
        listenerStatus=text("",12,SUB,false);music.addView(listenerStatus,space(8));
        musicTitle=text("",22,ACCENT,true);music.addView(musicTitle,space(18));
        musicArtist=text("",16,WHITE,false);music.addView(musicArtist,space(4));
        musicStatus=text("",13,SUB,false);music.addView(musicStatus,space(7));
        music.addView(button("🌐 Подключение музыкального дневника",false,v->showMusicOnline()),space(12));
        music.addView(button("📋 Скопировать последний сеанс для нашего чата",false,v->copyDiary()),space(8));
        music.addView(button("📄 Сохранить всю музыкальную историю TXT",false,v->saveMusicHistory()),space(8));
        music.addView(text("Онлайн-режим передаёт только новые музыкальные события после привязки. Старый журнал, аудио Магира и видео не отправляются. Доставка в чат проверяется отдельно.",12,SUB,false),space(9));

        LinearLayout video=card(root);
        video.addView(text("📺 ВИДЕО · проверка медиаданных",18,WHITE,true));
        video.addView(text("YouTube, Кинопоиск, Иви, VK Видео — если плеер публикует название. " +
            "Само видео приложение не видит.",13,SUB,false),space(7));
        videoStatus=text("",14,ACCENT,false);video.addView(videoStatus,space(10));

        LinearLayout magir=card(root);
        magir.addView(text("🎙 МИРЫ МАГИРА",19,WHITE,true));
        magir.addView(text("Пять минут на фрагмент. Запись и расшифровка независимы; " +
            "можно ставить несколько сессий в очередь.",13,SUB,false),space(7));
        record=button("🎙 Начать запись «Магира»",true,v->toggleRecording());
        magir.addView(record,space(12));
        consentState=text("",12,SUB,false);magir.addView(consentState,space(4));
        consentMode=button("Согласие постоянного состава",false,v->chooseRecordingConsent());
        magir.addView(consentMode,space(6));
        magirState=text("",13,SUB,false);magir.addView(magirState,space(8));
        chooser=button("📂 Выбрать запись",false,v->chooseSession());
        allProcessingState=text("",13,ACCENT,false);magir.addView(allProcessingState,space(12));
        magir.addView(chooser,space(12));
        selectedState=text("",13,ACCENT,false);magir.addView(selectedState,space(6));
        magir.addView(button("⬇ Импортировать старый ZIP",false,v->pickSessionZip()),space(8));
        magir.addView(button("📄 Добавить старую расшифровку TXT",false,
            v->pickSessionTranscript()),space(8));
        transcribe=button("📝 Точная расшифровка Whisper (русский)",false,
            v->startTranscriptionWithConsent());
        magir.addView(transcribe,space(13));
        speedMode=button("⚡ Скорость Whisper",false,v->chooseSpeedMode());
        magir.addView(speedMode,space(8));
        modelMode=button("Модель Whisper",false,v->chooseWhisperModel());
        magir.addView(modelMode,space(8));
        speedState=text("",12,SUB,false);magir.addView(speedState,space(6));
        thermalState=text("",12,SUB,false);magir.addView(thermalState,space(6));
        voiceTimingState=text("",12,SUB,false);magir.addView(voiceTimingState,space(6));
        magir.addView(button("⚙ Не удалось скачать модель? Исправить",false,
            v->showModelRecovery()),space(8));
        asrState=text("",13,SUB,false);magir.addView(asrState,space(7));
        magir.addView(button("👥 Три постоянных голоса Магира",false,v->showVoiceProfiles()),space(12));
        voiceProfileState=text("",13,SUB,false);magir.addView(voiceProfileState,space(6));
        voiceSpeedMode=button("Нагрузка разделения голосов",false,v->chooseVoiceSpeedMode());
        magir.addView(voiceSpeedMode,space(8));
        autoVoiceMode=button("Автоматически различать голоса",false,v->{
            MagirAutoVoices.enabled(this,!MagirAutoVoices.enabled(this));update();
        });
        magir.addView(autoVoiceMode,space(8));
        diarize=button("👥 Различить голоса",false,v->startDiarizationWithConsent());
        magir.addView(diarize,space(12));
        diarizationState=text("",13,SUB,false);magir.addView(diarizationState,space(7));
        txt=button("📄 Сохранить расшифровку TXT",false,v->saveTranscript());
        magir.addView(txt,space(13));
        speakerTxt=button("👥 Сохранить расшифровку с голосами",false,v->saveDiarizedTranscript());
        magir.addView(speakerTxt,space(8));
        zip=button("🗂 Сохранить аудио + текст ZIP",false,v->saveSessionArchive());
        magir.addView(zip,space(8));
        magir.addView(text("В другой чат «Магира» можно загрузить TXT или ZIP после экспорта. " +
            "Запись не отправляется автоматически.",12,SUB,false),space(8));
        root.addView(text("Разрешение на уведомления Android широкое — наш код читает " +
            "только медиасессии поддерживаемых приложений. Запись требует микрофон; " +
            "загрузка модели речи — Интернет только по твоему согласию. " +
            "Модель Whisper Small ~488 МБ, распознавание может занять много времени.",
            12,SUB,false),space(19));
    }

    private boolean hasListener(){
        NotificationManager n=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        return n!=null&&n.isNotificationListenerAccessGranted(
            new ComponentName(this,MusicListenerService.class));
    }
    private void startMusic(){
        MediaScan.resetSources();TrackStore.start(this);
        MusicMonitorService.ensure(this);MediaScan.read(this);
    }
    private void toggleMusic(){
        if(TrackStore.active(this)){TrackStore.stop(this);VideoStore.reset();stopService(new Intent(this,MusicMonitorService.class));update();return;}
        if(hasListener()){
            startMusic();update();return;
        }
        new AlertDialog.Builder(this)
            .setTitle("Разрешение Android")
            .setMessage("Для автоматического получения событий MediaSession Android требует " +
                "широкий доступ к уведомлениям, включая сообщения других приложений. " +
                "Наш код отбирает только медиаданные Яндекс Музыки и выбранных " +
                "видеоплееров и не пересылает уведомления. " +
                "Разрешай доступ, только если согласна с таким разрешением.")
            .setPositiveButton("Открыть настройки",(d,w)->{
                pendingListen=true;startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            }).setNegativeButton("Отмена",null).show();
    }
    private void showMusicOnline(){
        if(MusicOnline.enabled(this)){
            new AlertDialog.Builder(this).setTitle("Музыкальный сервер")
                .setMessage(MusicOnline.status(this))
                .setPositiveButton("Повторить отправку",(d,w)->MusicOnline.kick(this))
                .setNeutralButton("Отключить",(d,w)->{MusicOnline.disable(this);update();})
                .setNegativeButton("Закрыть",null).show();return;
        }
        android.widget.EditText code=new android.widget.EditText(this);
        code.setSingleLine(true);code.setHint("Одноразовый код");
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle("Привязка музыкального дневника")
            .setMessage("Разрешить отправку названий песен, исполнителей, времени, длительности и рейтингов из плеера на отдельный личный сервер? Только новые события; ранее сохранённая история и аудио не отправляются.")
            .setView(code).setPositiveButton("Подключить",(d,w)->{
                Toast.makeText(this,"Проверяю привязку",Toast.LENGTH_SHORT).show();
                MusicOnline.pair(this,code.getText().toString().trim(),(ok,msg)->runOnUiThread(()->{
                    Toast.makeText(this,msg,Toast.LENGTH_LONG).show();update();
                }));
            }).setNegativeButton("Отмена",null).show();
    }
    private void copyDiary(){
        String msg="Чанти, это мой музыкальный дневник. Музыка обсуждается В ЭТОМ чате. " +
            "Быстрое переключение не равно дизлайку. Не выдумывай слова песен.\n\n" +
            TrackStore.report(this);
        if(msg.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>200000){
            Toast.makeText(this,"Большой журнал — сохраняю историю в TXT вместо буфера обмена",Toast.LENGTH_LONG).show();
            saveMusicHistory();return;
        }
        ClipboardManager cb=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if(cb!=null)cb.setPrimaryClip(ClipData.newPlainText("Дневник для Чанти",msg));
        new AlertDialog.Builder(this).setTitle("Скопировано ❤️")
            .setMessage("Вставь текст в этот разговор ChatGPT. Автоматическая доставка " +
                "именно сюда пока не поддерживается.")
            .setPositiveButton("Открыть ChatGPT",(d,w)->openChat())
            .setNegativeButton("Закрыть",null).show();
    }
    private void saveMusicHistory(){
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain").putExtra(Intent.EXTRA_TITLE,"Chanti_music_history.txt");
        startActivityForResult(i,DIARY_EXPORT_REQUEST);
    }
    private void openChat(){
        Intent i=getPackageManager().getLaunchIntentForPackage("com.openai.chatgpt");
        if(i!=null)startActivity(i);
        else startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com")));
    }

    private android.content.SharedPreferences recordPrefs(){
        return getSharedPreferences(MagirRecorderService.PREF,MODE_PRIVATE);
    }
    private boolean recording(){
        return MagirRecorderService.isRecording();
    }
    private File sessionDir(){return MagirSessions.selected(this);}
    private File[] parts(){return MagirSessions.audio(sessionDir());}
    private void chooseSession(){
        File[] all=MagirSessions.all(this);
        if(all.length==0){
            new AlertDialog.Builder(this).setTitle("Пока нет записей")
                .setMessage("Запиши новую игру либо импортируй старый ZIP.")
                .setPositiveButton("Хорошо",null).show();
            return;
        }
        String[] labels=new String[all.length];
        for(int j=0;j<all.length;j++)labels[j]=MagirSessions.label(all[j]);
        new AlertDialog.Builder(this).setTitle("Выбери запись «Магира»")
            .setItems(labels,(dialog,which)->{
                MagirSessions.setSelected(this,all[which]);
                update();
            }).setNegativeButton("Отмена",null).show();
    }
    private void pickSessionZip(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/zip");
        startActivityForResult(i,ZIP_IMPORT_REQUEST);
    }
    private void pickSessionTranscript(){
        File dir=sessionDir();
        if(dir==null){Toast.makeText(this,"Сначала выбери запись",Toast.LENGTH_LONG).show();return;}
        pendingTextImportSession=dir;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/plain");
        startActivityForResult(i,TXT_IMPORT_REQUEST);
    }
    private void importZip(Uri uri){
        selectedState.setText("Импортирую архив…");
        new Thread(()->{
            try{
                File done=MagirSessions.importZip(this,uri,message->
                    runOnUiThread(()->selectedState.setText(message)));
                runOnUiThread(()->{
                    Toast.makeText(this,"Готово! Восстановлено: "+MagirSessions.label(done),
                        Toast.LENGTH_LONG).show();
                    update();
                });
            }catch(Exception e){
                runOnUiThread(()->new AlertDialog.Builder(this).setTitle("Ошибка импорта ZIP")
                    .setMessage(e.getMessage()).setPositiveButton("Понятно",null).show());
            }
        },"Magir-zip-import").start();
    }
    private void importTxt(Uri uri,File dir){
        if(dir==null)return;
        new Thread(()->{
            try{
                MagirSessions.importText(this,uri,dir);
                runOnUiThread(()->{Toast.makeText(this,"Текст добавлен к выбранной записи",
                    Toast.LENGTH_LONG).show();update();});
            }catch(Exception e){
                runOnUiThread(()->new AlertDialog.Builder(this).setTitle("Ошибка импорта TXT")
                    .setMessage(e.getMessage()).setPositiveButton("Понятно",null).show());
            }
        },"Magir-text-import").start();
    }

    private void toggleRecording(){
        if(recording()){
            Intent stop=new Intent(this,MagirRecorderService.class).setAction(MagirRecorderService.STOP);
            startService(stop);
            handler.postDelayed(this::update,800);
            return;
        }
        if(VoiceProfileStore.rememberedConsent(this)){requestRecording();return;}
        new AlertDialog.Builder(this).setTitle("Запись игроков")
            .setMessage("Перед записью убедись, что все участники согласились. " +
                "Будет включён микрофон. Каждые пять минут — новый отдельный файл, " +
                "чтобы не потерять целую игру при сбое.")
            .setPositiveButton("Начать",(d,w)->requestRecording())
            .setNegativeButton("Отмена",null).show();
    }
    private void requestRecording(){
        if(Build.VERSION.SDK_INT>=23
            &&checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC_REQUEST);
        else startRecording();
    }
    private void chooseRecordingConsent(){
        if(recording()){Toast.makeText(this,"Сначала останови запись",Toast.LENGTH_SHORT).show();return;}
        if(VoiceProfileStore.rememberedConsent(this)){
            new AlertDialog.Builder(this).setTitle("Согласие постоянного состава")
                .setMessage("Для "+VoiceProfileStore.summary(this)+" включён запуск без повторного окна. Если кто-то отозвал согласие или появился новый участник, сбрось настройку и не записывай без их согласия.")
                .setPositiveButton("Сбросить согласие",(d,w)->{VoiceProfileStore.clearConsent(this);update();})
                .setNegativeButton("Закрыть",null).show();
            return;
        }
        if(!VoiceProfileStore.ready(this)){
            Toast.makeText(this,"Сначала добавь три образца постоянных участников",Toast.LENGTH_LONG).show();return;
        }
        new AlertDialog.Builder(this).setTitle("Запомнить согласие трёх участников")
            .setMessage("Состав: "+VoiceProfileStore.summary(this)+". Включай только если каждый добровольно согласен на запись будущих игр. Начало записи останется ручным. При смене состава или отзыве согласия сбрось эту настройку.")
            .setPositiveButton("Все трое согласны",(d,w)->{VoiceProfileStore.rememberConsent(this);update();})
            .setNegativeButton("Отмена",null).show();
    }
    @Override public void onRequestPermissionsResult(int request,String[] perm,int[] grant){
        super.onRequestPermissionsResult(request,perm,grant);
        if(request==MIC_REQUEST&&grant.length>0&&grant[0]==PackageManager.PERMISSION_GRANTED)
            startRecording();
    }
    private void startRecording(){
        try{
            Intent i=new Intent(this,MagirRecorderService.class).setAction(MagirRecorderService.START);
            if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);
            handler.postDelayed(this::update,900);
        }catch(Exception e){
            Toast.makeText(this,"Запись не началась: "+e.getMessage(),Toast.LENGTH_LONG).show();
        }
    }

    private void startTranscriptionWithConsent(){
        File chosen=sessionDir();
        if(recording() && chosen!=null && chosen.getAbsolutePath().equals(
            recordPrefs().getString("last_session",""))){
            Toast.makeText(this,"Эта сессия ещё записывается. Выбери другую или останови запись.",
                Toast.LENGTH_LONG).show();return;
        }
        if(parts().length==0){
            Toast.makeText(this,"Нет завершённых фрагментов записи",Toast.LENGTH_LONG).show();return;
        }
        if(MagirSessions.fullyTranscribed(chosen)&&MagirSessions.fullyTimed(chosen)){
            Toast.makeText(this,"Эта запись уже полностью расшифрована и размечена по времени",Toast.LENGTH_LONG).show();return;
        }
        if(MagirWhisperService.isQueuedOrRunning(this,chosen.getName())){
            Toast.makeText(this,"Эта запись уже в очереди или обрабатывается",Toast.LENGTH_LONG).show();return;
        }
        if(WhisperModelInstaller.selectedInstalled(this)){launchTranscriber();return;}
        new AlertDialog.Builder(this).setTitle("Точная русская расшифровка Whisper")
            .setMessage("Загрузить проверенную модель Whisper "+WhisperModelInstaller.selectedName(this)+" с Hugging Face? " +
                "Скачивание один раз и только по твоему согласию. Затем весь звук обрабатывается на телефоне. " +
                "Понадобится достаточно памяти, свободного места и времени. " +
                "Модель не различает игроков и может ошибаться в магических именах.")
            .setPositiveButton("Скачать и расшифровать",(d,w)->launchTranscriber())
            .setNegativeButton("Отмена",null).show();
    }
    private void chooseWhisperModel(){
        if(MagirWhisperService.isBusy(this)||MagirDiarizationService.isBusy(this)){
            Toast.makeText(this,"Модель можно сменить после завершения обработки",Toast.LENGTH_SHORT).show();return;
        }
        new AlertDialog.Builder(this).setTitle("Модель Whisper")
            .setMessage("Обычная Small остаётся на телефоне. Компактная Q5 (190 МБ) может работать быстрее, но точность и скорость ещё проверяем. Загрузка только с согласия, звук не отправляется в сеть.")
            .setPositiveButton("Компактная Q5",(d,w)->{
                WhisperModelInstaller.selectFast(this,true);update();
            })
            .setNeutralButton("Обычная Small",(d,w)->{
                WhisperModelInstaller.selectFast(this,false);update();
            })
            .setNegativeButton("Отмена",null).show();
    }
    private void chooseSpeedMode(){
        int current=getSharedPreferences("magir_performance",MODE_PRIVATE).getInt("whisper_threads",6);
        new AlertDialog.Builder(this).setTitle("Максимум потоков Whisper (авто)")
            .setSingleChoiceItems(new String[]{"До 4 потоков — экономный режим","До 6 потоков — максимум"},current==4?0:1,(d,which)->{
                getSharedPreferences("magir_performance",MODE_PRIVATE).edit()
                    .putInt("whisper_threads",which==0?4:6).apply();
                d.dismiss();update();
                Toast.makeText(this,"Применится при следующем запуске расшифровки",Toast.LENGTH_LONG).show();
            }).setNegativeButton("Закрыть",null).show();
    }
    private void chooseVoiceSpeedMode(){
        if(MagirDiarizationService.isBusy(this)){
            Toast.makeText(this,"Настройка доступна после окончания определения голосов",Toast.LENGTH_SHORT).show();return;
        }
        int current=getSharedPreferences("magir_performance",MODE_PRIVATE).getInt("speaker_threads",1);
        new AlertDialog.Builder(this).setTitle("Нагрузка разделения голосов")
            .setSingleChoiceItems(new String[]{"1 поток — экономичный (проверяем)","2 потока — прежний режим"},current==2?1:0,(d,w)->{
                getSharedPreferences("magir_performance",MODE_PRIVATE).edit().putInt("speaker_threads",w==0?1:2).apply();
                d.dismiss();update();
            }).setNegativeButton("Закрыть",null).show();
    }
    private void showVoiceProfiles(){
        if(profileImporting||MagirDiarizationService.isBusy(this)){
            Toast.makeText(this,"Дождись завершения текущей операции",Toast.LENGTH_SHORT).show();return;
        }
        String[] items=new String[4];
        for(int i=0;i<3;i++)items[i]=VoiceProfileStore.name(this,i)+
            (VoiceProfileStore.has(this,i)?" — заменить образец":" — добавить образец");
        items[3]="Удалить все образцы";
        new AlertDialog.Builder(this).setTitle("Три постоянных участника")
            .setMessage("Добавь по одному отдельному аудиофайлу каждого участника с его согласия. "+
                "Имя берётся из названия файла. Образцы остаются в приватной папке телефона "+
                "и используются автоматически для всех игр.")
            .setPositiveButton("Настроить",(d,w)->new AlertDialog.Builder(this)
                .setTitle("Образцы голосов").setItems(items,(dd,slot)->{
                    if(slot==3){
                        new AlertDialog.Builder(this).setTitle("Удалить образцы?")
                            .setMessage("Записи игр и расшифровки останутся.")
                            .setPositiveButton("Удалить",(a,b)->{VoiceProfileStore.clear(this);update();})
                            .setNegativeButton("Отмена",null).show();return;
                    }
                    Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("audio/*");
                    startActivityForResult(pick,VOICE_PROFILE_REQUEST+slot);
                }).show())
            .setNegativeButton("Закрыть",null).show();
    }
    private void importVoiceProfile(int slot,Uri uri){
        if(profileImporting||MagirDiarizationService.isBusy(this))return;
        profileImporting=true;update();
        new Thread(()->{
            String message;
            try{VoiceProfileStore.importSample(this,slot,uri);message="Образец сохранён";}
            catch(Exception e){message="Не удалось импортировать: "+e.getMessage();}
            final String result=message;
            handler.post(()->{profileImporting=false;update();
                Toast.makeText(this,result,Toast.LENGTH_LONG).show();});
        },"VoiceProfileImport").start();
    }
    private void startDiarizationWithConsent(){
        File chosen=sessionDir();
        if(chosen==null||MagirSessions.audio(chosen).length==0){
            Toast.makeText(this,"Сначала выбери запись «Магира»",Toast.LENGTH_LONG).show();return;
        }
        if(recording()&&chosen.getAbsolutePath().equals(recordPrefs().getString("last_session",""))){
            Toast.makeText(this,"Сначала останови запись",Toast.LENGTH_LONG).show();return;
        }
        if(!MagirSessions.fullyTranscribed(chosen)){
            new AlertDialog.Builder(this).setTitle("Сначала нужна расшифровка")
                .setMessage("Сначала полностью расшифруй эту запись Whisper. Затем можно будет разметить голоса.")
                .setPositiveButton("Запустить Whisper",(d,w)->startTranscriptionWithConsent())
                .setNegativeButton("Отмена",null).show();
            return;
        }
        if(!MagirSessions.fullyTimed(chosen)){
            new AlertDialog.Builder(this).setTitle("Нужны временные отметки")
                .setMessage("Эта запись была расшифрована старой версией без точных границ реплик. " +
                    "Я создам недостающие временные отметки повторным проходом Whisper, не заменяя уже сохранённый текст.")
                .setPositiveButton("Подготовить отметки",(d,w)->startTranscriptionWithConsent())
                .setNegativeButton("Отмена",null).show();
            return;
        }
        if(MagirDiarizationService.isBusy(this)){
            Toast.makeText(this,"Уже идёт разделение голосов в другой записи",Toast.LENGTH_LONG).show();return;
        }
        if(profileImporting){Toast.makeText(this,"Дождись импорта образца",Toast.LENGTH_SHORT).show();return;}
        if(!VoiceProfileStore.ready(this)){
            showVoiceProfiles();return;
        }
        if(SpeakerModelInstaller.INSTANCE.installed(this)){
            launchDiarization();return;
        }
        new AlertDialog.Builder(this).setTitle("Скачать модели для голосов")
            .setMessage("Нужно один раз скачать две модели общим размером около 31 МиБ. " +
                "После этого разделение выполняется полностью на телефоне: аудиозаписи никуда не отправляются. " +
                "Три локальных образца используются автоматически. Голосовые признаки вычисляются в памяти. " +
                "Спорные реплики будут отмечены как неопределённые.")
            .setPositiveButton("Скачать и различить",(d,w)->launchDiarization())
            .setNegativeButton("Отмена",null).show();
    }
    private void launchDiarization(){
        try{
            File chosen=sessionDir();
            if(chosen==null)throw new IllegalStateException("Не выбрана запись");
            Intent i=new Intent(this,MagirDiarizationService.class).setAction(MagirDiarizationService.START);
            i.putExtra(MagirDiarizationService.EXTRA_SESSION,chosen.getName());
            if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);
            handler.postDelayed(this::update,1000);
        }catch(Exception error){
            Toast.makeText(this,"Не удалось запустить разделение голосов: "+error.getMessage(),
                Toast.LENGTH_LONG).show();
        }
    }
    private void saveDiarizedTranscript(){
        File dir=sessionDir();
        File transcript=dir==null?null:new File(dir,"transcript_diarized_ru.txt");
        if(transcript==null||!transcript.isFile()||transcript.length()==0){
            Toast.makeText(this,"Сначала выполни разделение голосов",Toast.LENGTH_LONG).show();return;
        }
        pendingExportSession=dir;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE,dir.getName()+"_transcript_speakers.txt");
        startActivityForResult(i,DIARIZED_TEXT_REQUEST);
    }

    private void showModelRecovery(){
        new AlertDialog.Builder(this)
            .setTitle("Не удалось скачать Whisper?")
            .setMessage("Можно повторить загрузку позже либо скачать ggml-small.bin " +
                "в браузере и выбрать его здесь. Приложение проверит размер и SHA-256. " +
                "Поддельная модель установлена не будет.")
            .setPositiveButton("Выбрать файл",(d,w)->pickModel())
            .setNeutralButton("Скачать в браузере",(d,w)->openModelInBrowser())
            .setNegativeButton("Отмена",null).show();
    }
    private void pickModel(){
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.setType("*/*");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        try{startActivityForResult(pick,MODEL_IMPORT_REQUEST);}
        catch(Exception e){Toast.makeText(this,"Не открыть выбор файла",Toast.LENGTH_LONG).show();}
    }
    private void openModelInBrowser(){
        try{startActivity(new Intent(Intent.ACTION_VIEW,
            Uri.parse(WhisperModelInstaller.PUBLIC_MODEL_URL)));}
        catch(Exception e){Toast.makeText(this,"Не удалось открыть браузер",Toast.LENGTH_LONG).show();}
    }
    private void importSelectedModel(Uri uri){
        final android.content.SharedPreferences prefs =
            getSharedPreferences(MagirWhisperService.PREF,MODE_PRIVATE);
        prefs.edit().putString("status","Импортирую модель Whisper…").apply();
        new Thread(()->{
            try{
                WhisperModelInstaller.importFromUri(this,uri,
                    message->prefs.edit().putString("status",message).apply());
                runOnUiThread(()->{
                    Toast.makeText(this,"Модель проверена! Запускаю расшифровку.",
                        Toast.LENGTH_LONG).show();
                    WhisperModelInstaller.selectFast(this,false);launchTranscriber();
                });
            }catch(Exception error){
                String message=WhisperModelInstaller.readable(error);
                prefs.edit().putString("status","Ошибка модели: "+message).apply();
                runOnUiThread(()->new AlertDialog.Builder(this)
                    .setTitle("Не удалось установить модель")
                    .setMessage(message).setPositiveButton("Понятно",null).show());
            }
        },"Whisper-model-import").start();
    }

    private void launchTranscriber(){
        try{
            File chosen=sessionDir();
            if(chosen==null)throw new IllegalStateException("Не выбрана запись");
            Intent i=new Intent(this,MagirWhisperService.class).setAction(MagirWhisperService.START);
            i.putExtra(MagirWhisperService.EXTRA_SESSION,chosen.getName());
            if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);
            handler.postDelayed(this::update,1000);
        }catch(Exception e){
            Toast.makeText(this,"Не удалось запустить распознавание",Toast.LENGTH_LONG).show();
        }
    }

    private void saveSessionArchive(){
        File chosen=sessionDir();
        if(recording() && chosen!=null && chosen.getAbsolutePath().equals(
            recordPrefs().getString("last_session",""))){
            Toast.makeText(this,"Эта запись ещё идёт. Экспортируй её после остановки.",
                Toast.LENGTH_LONG).show();return;
        }
        if(parts().length==0&&MagirSessions.pendingAudioCount(chosen)==0){
            Toast.makeText(this,"В этой записи пока нет аудиофрагментов",Toast.LENGTH_LONG).show();return;
        }
        pendingExportSession=sessionDir();
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
            .putExtra(Intent.EXTRA_TITLE,sessionDir().getName()+".zip");
        startActivityForResult(i,ZIP_REQUEST);
    }
    private void saveTranscript(){
        File dir=sessionDir();
        if(MagirSessions.transcript(dir)==null){
            Toast.makeText(this,"Сначала запусти расшифровку",Toast.LENGTH_LONG).show();return;
        }
        pendingExportSession=dir;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE,dir.getName()+"_transcript.txt");
        startActivityForResult(i,TEXT_REQUEST);
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null){
            if(req==ZIP_REQUEST)pendingExportSession=null;
            if(req==TEXT_REQUEST||req==DIARIZED_TEXT_REQUEST)pendingExportSession=null;
            if(req==TXT_IMPORT_REQUEST)pendingTextImportSession=null;
            return;
        }
        if(req==DIARY_EXPORT_REQUEST){
            final Uri location=data.getData();
            new Thread(()->{
                try(OutputStream out=getContentResolver().openOutputStream(location)){
                    if(out==null)throw new java.io.IOException("Файл недоступен");
                    out.write(TrackStore.report(this,false).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    out.flush();
                    handler.post(()->Toast.makeText(this,"История сохранена",Toast.LENGTH_LONG).show());
                }catch(Exception ex){handler.post(()->Toast.makeText(this,"Ошибка экспорта: "+ex.getMessage(),Toast.LENGTH_LONG).show());}
            },"DiaryExport").start();return;
        }
        if(req>=VOICE_PROFILE_REQUEST&&req<VOICE_PROFILE_REQUEST+3){
            importVoiceProfile(req-VOICE_PROFILE_REQUEST,data.getData());return;
        }
        if(req==MODEL_IMPORT_REQUEST){
            importSelectedModel(data.getData());return;
        }
        if(req==ZIP_IMPORT_REQUEST){
            importZip(data.getData());return;
        }
        if(req==TXT_IMPORT_REQUEST){
            File target=pendingTextImportSession;
            pendingTextImportSession=null;
            importTxt(data.getData(),target);return;
        }
        if(req!=ZIP_REQUEST&&req!=TEXT_REQUEST&&req!=DIARIZED_TEXT_REQUEST)return;
        Uri location=data.getData();
        File dir=pendingExportSession;
        pendingExportSession=null;
        if(dir==null)return;
        boolean zipMode=req==ZIP_REQUEST;
        boolean diarizedMode=req==DIARIZED_TEXT_REQUEST;
        Toast.makeText(this,"Сохраняю файл…",Toast.LENGTH_SHORT).show();
        new Thread(()->{
            try(OutputStream out=getContentResolver().openOutputStream(location)){
                if(out==null)throw new IllegalStateException("Не открыть выбранный файл");
                if(!zipMode){
                    File transcript=diarizedMode?new File(dir,"transcript_diarized_ru.txt"):
                        MagirSessions.transcript(dir);
                    if(transcript==null||!transcript.isFile())throw new IllegalStateException("TXT не найден");
                    copy(transcript,out);
                }else{
                    try(ZipOutputStream z=new ZipOutputStream(out)){
                        File[] all=dir.listFiles((p,name)->MagirFileRules.isCompleteAudio(name)
                                ||MagirFileRules.isPendingAudio(name)
                                ||MagirFileRules.isPartTranscript(name)
                                ||MagirFileRules.isTimedSegments(name)
                                ||MagirFileRules.isSpeakerTurns(name)
                                ||MagirFileRules.isDiarizedTranscript(name)
                                ||MagirFileRules.isThermalLog(name)
                                ||name.equals("transcript_whisper_ru.txt")
                                ||name.equals("transcript_imported_ru.txt"));
                        if(all==null||all.length==0)throw new IllegalStateException("Нет файлов");
                        Arrays.sort(all,Comparator.comparing(File::getName));
                        for(File f:all){
                            if(!f.isFile())continue;
                            z.putNextEntry(new ZipEntry(f.getName()));
                            copy(f,z);
                            z.closeEntry();
                        }
                        z.finish();
                    }
                }
                runOnUiThread(()->Toast.makeText(this,"Готово! Файл можно отправить в чат «Магира».",
                    Toast.LENGTH_LONG).show());
            }catch(Exception e){
                runOnUiThread(()->Toast.makeText(this,"Ошибка сохранения: "+e.getMessage(),
                    Toast.LENGTH_LONG).show());
            }
        },"Magir-export").start();
    }
    private static void copy(File src,OutputStream dst)throws Exception{
        try(FileInputStream in=new FileInputStream(src)){
            byte[] bytes=new byte[65536];int read;
            while((read=in.read(bytes))!=-1)dst.write(bytes,0,read);
        }
    }
    private void update(){
        if(listen==null)return;
        MagirRecorderService.reconcile(this);
        MagirWhisperService.reconcile(this);
        MagirDiarizationService.reconcile(this);
        TrackStore.Snapshot song=TrackStore.snapshot(this);
        listen.setText(song.active?"■ Завершить прослушивание":"▶ Чанти, слушаем!");
        listenerStatus.setText(hasListener()?"✓ Доступ к медиасессиям включён":
            "Для автоматического режима нужно однократное разрешение Android");
        musicTitle.setText(song.title.isEmpty()?(song.active?"Жду музыку…":"Сейчас не слушаем"):song.title);
        musicArtist.setText(song.artist);
        String playbackStatus=song.active?(!song.fresh?
            "⚠ Нет свежих данных плеера · последнее название не подтверждено":
            song.playing?"● Сейчас играет · "+Math.round(song.heardMs/1000.0)+" с":
            "○ На паузе или жду плеер"):
            "Музыкальная сессия выключена";
        String outboxError=TrackStore.outboxError(this);
        String queueStatus=outboxError.isEmpty()?
            "Локальная очередь: "+TrackStore.outboxPending(this)+" событий":
            "Локальная очередь: ошибка сохранения ("+outboxError+")";
        musicStatus.setText(playbackStatus+"\n"+queueStatus+"\n"+MusicOnline.status(this));
        videoStatus.setText(song.active?VideoStore.current(this):"Наблюдение выключено");

        boolean r=recording();
        record.setText(r?"■ Остановить запись «Магира»":"🎙 Начать запись «Магира»");
        boolean consent=VoiceProfileStore.rememberedConsent(this);
        consentState.setText(consent?"Постоянный состав: "+VoiceProfileStore.summary(this)+". Начинай только при действующем согласии всех.":"Перед началом — подтверждение согласия участников.");
        consentMode.setText(consent?"Сбросить согласие постоянного состава":"Запомнить согласие постоянного состава");
        consentMode.setEnabled(!r);
        autoVoiceMode.setText(MagirAutoVoices.enabled(this)?"✓ Голоса автоматически после Whisper":"○ Голоса вручную после Whisper");
        voiceSpeedMode.setText("⚡ Голоса: "+(getSharedPreferences("magir_performance",MODE_PRIVATE).getInt("speaker_threads",1)==2?"2 потока":"1 поток (экономично)"));
        int finished=recordPrefs().getInt("chunks_completed",0);
        String lastError=recordPrefs().getString("last_error","");
        long started=recordPrefs().getLong("started_at",0);
        magirState.setText(r?
            "● Записываю · готовых фрагментов: "+finished+
             " · "+Math.max(0,(System.currentTimeMillis()-started)/60000)+" мин":
            !lastError.isEmpty()?lastError:
            "Запись выключена · выбери нужную сессию ниже");
        allProcessingState.setText(MagirWhisperService.queueSummary(this));
        modelMode.setText("Модель Whisper: "+WhisperModelInstaller.selectedName(this));
        File selectedForStatus=sessionDir();
        String asrText=getSharedPreferences(MagirWhisperService.PREF,MODE_PRIVATE)
            .getString(selectedForStatus==null?"status":
                "status_for_"+selectedForStatus.getName(),"Ещё не расшифровывали эту запись");
        asrState.setText(MagirSessions.fullyTranscribed(selectedForStatus)&&MagirSessions.fullyTimed(selectedForStatus)?"Расшифровка и временные отметки сохранены.":asrText);
        File dir=sessionDir();
        speedMode.setText("⚡ Whisper: до "+getSharedPreferences("magir_performance",MODE_PRIVATE)
            .getInt("whisper_threads",6)+" потоков (авто)");
        speedState.setText(dir==null?"":getSharedPreferences(MagirWhisperService.PREF,MODE_PRIVATE)
            .getString("speed_for_"+dir.getName(),"Замеры появятся после обработки нового фрагмента."));
        thermalState.setText(ProcessingTelemetry.current(this)+" · автоматическое охлаждение между фрагментами · Whisper"+
            (dir==null?"":"\n"+getSharedPreferences(MagirWhisperService.PREF,MODE_PRIVATE)
                .getString("telemetry_for_"+dir.getName(),"")));
        voiceTimingState.setText(dir==null?"":"Разделение голосов\n"+getSharedPreferences(MagirDiarizationService.PREF,MODE_PRIVATE)
            .getString("telemetry_for_"+dir.getName(),"Замеры появятся после запуска."));
        boolean has=MagirSessions.audio(dir).length>0;
        chooser.setText("📂 Выбрать запись ("+MagirSessions.all(this).length+")");
        selectedState.setText(dir==null?"Записей пока нет":MagirSessions.label(dir));
        boolean currentRecording=recording()&&dir!=null&&dir.getAbsolutePath().equals(
            recordPrefs().getString("last_session",""));
        boolean queued=dir!=null&&MagirWhisperService.isQueuedOrRunning(this,dir.getName());
        boolean done=MagirSessions.fullyTranscribed(dir);
        boolean timed=MagirSessions.fullyTimed(dir);
        boolean busy=MagirWhisperService.isBusy(this);
        transcribe.setText(queued?"✓ В очереди / обрабатывается":
            currentRecording?"⏸ Сначала заверши эту запись":
            done&&timed?"✓ Все фрагменты расшифрованы":
            done?"🕒 Подготовить временные отметки Whisper":
            busy?"＋ Добавить в очередь":"📝 Расшифровка Whisper (русский)");
        transcribe.setEnabled(has&&(!done||!timed)&&!queued&&!currentRecording);
        boolean diarBusy=MagirDiarizationService.isBusy(this);
        String diarStatus=getSharedPreferences(MagirDiarizationService.PREF,MODE_PRIVATE)
            .getString(dir==null?"status":"status_for_"+dir.getName(),"Голоса ещё не определялись");
        diarizationState.setText(diarStatus);
        File diarized=dir==null?null:new File(dir,"transcript_diarized_ru.txt");
        diarize.setText(diarBusy?"⏳ Различаю голоса…":
            diarized!=null&&diarized.isFile()?"↻ Повторить разделение голосов":"👥 Различить голоса");
        voiceProfileState.setText(profileImporting?"Импорт образца…":
            "Образцы: "+VoiceProfileStore.count(this)+"/3 · "+VoiceProfileStore.summary(this));
        diarize.setEnabled(has&&done&&timed&&!currentRecording&&!diarBusy&&!busy&&!profileImporting);
        speakerTxt.setEnabled(diarized!=null&&diarized.isFile()&&diarized.length()>0);
        zip.setEnabled((has||MagirSessions.pendingAudioCount(dir)>0)&&!currentRecording);
        txt.setEnabled(MagirSessions.transcript(dir)!=null);
    }
}
