package ru.chanti.slushaet;
import android.app.job.JobService;
import android.app.job.JobParameters;
/** Network-constrained fallback after process death or missed live sends. */
public final class MusicUploadJob extends JobService {
    private volatile JobParameters current;
    @Override public boolean onStartJob(JobParameters p){
        current=p;
        MusicOnline.runJob(this,()->new android.os.Handler(getMainLooper()).post(()->{if(current==p){current=null;jobFinished(p,false);}}));
        return true;
    }
    @Override public boolean onStopJob(JobParameters p){current=null;return true;}
}
