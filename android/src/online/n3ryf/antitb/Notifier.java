package online.n3ryf.antitb;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import org.json.*;

final class Notifier {
    static void channels(Context c){NotificationManager manager=c.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("nearby","Замечания рядом",NotificationManager.IMPORTANCE_HIGH));
        manager.createNotificationChannel(new NotificationChannel("announcements","Рассылки канала",NotificationManager.IMPORTANCE_DEFAULT));}
    static boolean allowed(Context c){return c.getSystemService(NotificationManager.class).areNotificationsEnabled();}
    static void schedule(Context c){
        JobScheduler scheduler=c.getSystemService(JobScheduler.class);
        if(scheduler.getPendingJob(3101)!=null)return;
        scheduler.schedule(new JobInfo.Builder(3101,new ComponentName(c,AnnouncementJob.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15*60*1000L).setPersisted(true).build());
    }
    static void show(Context c,String key,String channel,String title,String body,String station){
        if(!allowed(c))return;
        Intent intent=station==null?new Intent(Intent.ACTION_VIEW,Uri.parse(Api.CHANNEL)):new Intent(c,MainActivity.class).putExtra("station",station).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent click=PendingIntent.getActivity(c,key.hashCode(),intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification notification=new Notification.Builder(c,channel).setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(body)
            .setStyle(new Notification.BigTextStyle().bigText(body)).setContentIntent(click).setAutoCancel(true).setOnlyAlertOnce(true).build();
        try{c.getSystemService(NotificationManager.class).notify(key.hashCode(),notification);}catch(SecurityException ignored){}
    }
    static synchronized void announcements(Context c) throws Exception {
        if(Vault.token(c).isEmpty())return;
        long cursor=Vault.prefs(c).getLong("announcement_cursor",0);
        JSONObject feed=Api.nativeCall(c,"GET","/api/android/events?after="+cursor,null);
        JSONArray list=feed.getJSONArray("announcements");
        for(int i=0;i<list.length();i++){JSONObject a=list.getJSONObject(i);show(c,"announcement-"+a.getLong("id"),"announcements",a.getString("title"),a.getString("body"),null);cursor=Math.max(cursor,a.getLong("id"));}
        cursor=Math.max(cursor,feed.optLong("cursor",cursor));Vault.prefs(c).edit().putLong("announcement_cursor",cursor).apply();
    }
    static void nearby(Context c,JSONArray items) throws Exception {
        for(int i=0;i<items.length();i++){
            JSONObject item=items.getJSONObject(i);String id=String.valueOf(item.get("id"));String pref="nearby-"+id;
            if(!allowed(c)||item.optDouble("expires",0)<=System.currentTimeMillis()/1000.0)continue;
            if(Vault.prefs(c).getBoolean(pref,false))continue;
            show(c,pref,"nearby","Первая помощь · рядом",item.getString("body"),item.getString("station_id"));
            Vault.prefs(c).edit().putBoolean(pref,true).apply();
        }
    }
}
