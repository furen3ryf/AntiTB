package online.n3ryf.antitb;
import android.app.job.*;
public final class AnnouncementJob extends JobService {
    @Override public boolean onStartJob(final JobParameters params){new Thread(()->{try{Notifier.channels(this);Notifier.announcements(this);}catch(Api.Failure e){if(e.status==401||e.status==403)getSystemService(JobScheduler.class).cancel(3101);}catch(Exception ignored){}finally{jobFinished(params,false);}},"antitb-announcements").start();return true;}
    @Override public boolean onStopJob(JobParameters params){return true;}
}
