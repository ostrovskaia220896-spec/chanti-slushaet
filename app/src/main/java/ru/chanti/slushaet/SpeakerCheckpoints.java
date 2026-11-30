package ru.chanti.slushaet;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONObject;

final class SpeakerCheckpoints {
    private final File folder;
    SpeakerCheckpoints(Context c,File dir,File[] parts)throws Exception{
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        md.update("rc7-fixed-profiles-v1".getBytes(StandardCharsets.UTF_8));
        for(int i=0;i<3;i++){
            md.update(VoiceProfileStore.name(c,i).getBytes(StandardCharsets.UTF_8));
            try(FileInputStream in=new FileInputStream(VoiceProfileStore.file(c,i))){
                byte[] buffer=new byte[65536];int n;
                while((n=in.read(buffer))!=-1)md.update(buffer,0,n);
            }
            md.update((byte)0);
        }
        for(File p:parts)md.update((p.getName()+":"+p.length()+":"+p.lastModified()+"\n").getBytes(StandardCharsets.UTF_8));
        StringBuilder hash=new StringBuilder();
        for(byte value:md.digest())hash.append(String.format(java.util.Locale.US,"%02x",value&255));
        folder=new File(dir,".speaker-checkpoints-"+hash);
        if(!folder.isDirectory()&&!folder.mkdirs())throw new java.io.IOException("Нет папки контрольных точек");
    }
    File file(File part){return new File(folder,MagirFileRules.speakerTurnsForAudio(part.getName()));}
    static boolean valid(File f,long offset){
        try{
            if(!f.isFile()||f.length()==0)return false;
            JSONObject o=new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));
            return o.optInt("schema")==1&&o.optLong("offsetMs",-1)==offset&&o.optJSONArray("turns")!=null;
        }catch(Exception e){return false;}
    }
    void clear(){File[] files=folder.listFiles();if(files!=null)for(File f:files)f.delete();folder.delete();}
}
