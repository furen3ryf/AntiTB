package online.n3ryf.antitb;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.*;
import android.os.*;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import org.json.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Started only by the visible activity after a user's navigation confirmation. */
public final class NavigationService extends Service implements LocationListener {
    private static final String CHANNEL="first_aid_navigation",STOP="online.n3ryf.antitb.STOP_NAVIGATION";
    private static final int NOTICE=31001;
    private static volatile NavigationService current;
    private static volatile String lastError="";
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ExecutorService network=Executors.newSingleThreadExecutor();
    private LocationManager manager;private TextToSpeech speech;private boolean voiceReady,uploading,optionsEdited;private volatile boolean ended,active,starting;private long lastSample,expires;
    private String token="",session="",message="Подключаем сопровождение поездки…";private JSONObject plan,options=new JSONObject();private NavigationProgress progress;
    private NavigationProgress.Event pendingSpeech;private long pendingSpeechAt;
    static JSONObject state(){
        JSONObject value=new JSONObject();NavigationService service=current;
        try{value.put("active",service!=null&&service.active).put("starting",service!=null&&service.starting).put("error",lastError);
            if(service!=null&&service.active)value.put("session_id",service.session).put("plan",service.plan).put("message",service.message);
        }catch(JSONException ignored){}return value;
    }
    static void stop(Context context){context.stopService(new Intent(context,NavigationService.class));}
    static boolean isBusy(){NavigationService service=current;return service!=null&&(service.active||service.starting);}
    static void updateOptions(String json){NavigationService s=current;if(s==null)return;try{JSONObject value=new JSONObject(json);s.handler.post(()->{s.options=value;s.optionsEdited=true;if(s.progress!=null)s.progress.shortNames=value.optBoolean("short_names",true);if(!value.optBoolean("voice",true)){s.pendingSpeech=null;if(s.speech!=null)s.speech.stop();}});}catch(Exception ignored){}}
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onCreate(){
        super.onCreate();current=this;lastError="";manager=getSystemService(LocationManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Сопровождение поездки",NotificationManager.IMPORTANCE_LOW));
        speech=new TextToSpeech(this,status->{if(status!=TextToSpeech.SUCCESS){message="Русский голос недоступен. Следите за текстом уведомлений.";changed();return;}handler.post(()->{if(ended)return;int language=speech.setLanguage(new Locale("ru","RU"));voiceReady=language>=TextToSpeech.LANG_AVAILABLE;if(voiceReady&&speech.getVoices()!=null)for(Voice voice:speech.getVoices())if("ru".equals(voice.getLocale().getLanguage())&&!voice.isNetworkConnectionRequired()){speech.setVoice(voice);break;}speech.setSpeechRate(.95f);if(voiceReady&&pendingSpeech!=null&&System.currentTimeMillis()-pendingSpeechAt<60000){NavigationProgress.Event event=pendingSpeech;pendingSpeech=null;speak(event);}if(!voiceReady){message="Русский голос не установлен. Следите за текстом уведомлений.";changed();}});});
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&STOP.equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        if(active||starting)return START_NOT_STICKY;
        if(intent==null||ended){stopSelf();return START_NOT_STICKY;}
        token=Vault.token(this);
        if(token.isEmpty()||!Vault.prefs(this).getBoolean("geo_consent",false)||checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED||!Notifier.allowed(this)){fail("Для сопровождения включите точную геолокацию и уведомления.");return START_NOT_STICKY;}
        try{
            starting=true;
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTICE,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);else startForeground(NOTICE,notification());
            changed();
            JSONObject payload=new JSONObject(intent.getStringExtra("request"));if(payload.optJSONObject("options")!=null)options=payload.getJSONObject("options");
            network.execute(()->{try{JSONObject result=Api.request("POST","/api/android/navigation/start",payload,token,null,null);handler.post(()->{
                if(ended){closeRemote(result.optString("session_id"));return;}
                try{session=result.getString("session_id");plan=result.getJSONObject("plan");if(!optionsEdited)options=result.getJSONObject("options");progress=parsePlan(plan);progress.shortNames=options.optBoolean("short_names",true);expires=Math.min(System.currentTimeMillis()+86400000L,(long)(plan.getDouble("arrival")*1000)+7200000L);active=true;starting=false;message="Сопровождение включено. Геопозиции доступны администраторам.";requestLocations();handler.post(guard);changed();}catch(Exception invalid){fail("Не удалось прочитать маршрут. Постройте поездку заново.");}
            });}catch(Api.Failure error){handler.post(()->fail(error.getMessage()));}catch(Exception error){handler.post(()->fail("Не удалось начать поездку. Проверьте соединение и повторите."));}});
        }catch(Exception invalid){fail("Android не разрешил фоновое сопровождение. Откройте приложение и начните поездку заново.");}
        return START_NOT_STICKY;
    }
    private NavigationProgress parsePlan(JSONObject data) throws Exception {
        JSONArray raw=data.getJSONArray("legs");if(raw.length()<1||raw.length()>8)throw new JSONException("Invalid legs");List<NavigationProgress.Leg> legs=new ArrayList<>();
        for(int i=0;i<raw.length();i++){JSONObject row=raw.getJSONObject(i),from=row.getJSONObject("from_station"),to=row.getJSONObject("to_station");NavigationProgress.Leg l=new NavigationProgress.Leg();l.kind=row.getString("kind");l.number=row.optString("number");l.from=from.getString("name");l.to=to.getString("name");l.fromShort=from.optString("short_name",l.from);l.toShort=to.optString("short_name",l.to);l.fromLat=from.getJSONArray("coords").getDouble(0);l.fromLon=from.getJSONArray("coords").getDouble(1);l.toLat=to.getJSONArray("coords").getDouble(0);l.toLon=to.getJSONArray("coords").getDouble(1);l.departure=row.getDouble("departure");l.minutes=row.optInt("minutes");legs.add(l);}
        return new NavigationProgress(legs);
    }
    static void reportError(String message){lastError=message;MainActivity.navigationChanged();}
    private void requestLocations(){
        boolean found=false;for(String provider:new String[]{LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER})try{if(manager.isProviderEnabled(provider)){manager.requestLocationUpdates(provider,30000,0,this,Looper.getMainLooper());found=true;}}catch(Exception ignored){}
        if(!found)fail("Геолокация выключена. Включите её и начните сопровождение снова.");
    }
    private final Runnable guard=new Runnable(){@Override public void run(){if(ended)return;if(!token.equals(Vault.token(NavigationService.this))||!Vault.prefs(NavigationService.this).getBoolean("geo_consent",false)||!Notifier.allowed(NavigationService.this)||System.currentTimeMillis()>expires){stopSelf();return;}handler.postDelayed(this,30000);}};
    @Override public void onLocationChanged(Location location){
        if(ended||!active||location==null||!location.hasAccuracy()||location.getAccuracy()<=0||location.getAccuracy()>5000||Math.abs(System.currentTimeMillis()-location.getTime())>120000)return;
        if(!token.equals(Vault.token(this))){stopSelf();return;}
        List<NavigationProgress.Event> events=progress.step(location.getLatitude(),location.getLongitude(),location.getAccuracy(),System.currentTimeMillis()/1000.);
        for(NavigationProgress.Event event:events){message=event.text;speak(event);}
        if(!events.isEmpty())changed();
        if(!uploading&&System.currentTimeMillis()-lastSample>=25000){lastSample=System.currentTimeMillis();uploading=true;
            try{JSONObject position=new JSONObject().put("latitude",location.getLatitude()).put("longitude",location.getLongitude()).put("accuracy",location.getAccuracy()).put("timestamp",location.getTime());JSONObject payload=new JSONObject().put("session_id",session).put("progress_index",progress.index).put("position",position).put("client_key","nav_"+UUID.randomUUID().toString().replace("-",""));
                network.execute(()->{try{JSONObject result=Api.request("POST","/api/android/navigation/location",payload,token,null,null);handler.post(()->{if(ended)return;if(result.optBoolean("needs_replan")){fail(result.optString("warning","Постройте новый маршрут."));return;}if(result.has("plan"))try{JSONObject updated=result.getJSONObject("plan");NavigationProgress next=parsePlan(updated);next.index=progress.index;next.boarded=progress.boarded;next.spoken.addAll(progress.spoken);next.shortNames=options.optBoolean("short_names",true);plan=updated;progress=next;changed();}catch(Exception ignored){fail("Расписание поездки изменилось. Постройте маршрут заново.");}});}catch(Api.Failure failure){if(failure.status==401||failure.status==403||failure.status==409)handler.post(()->fail(failure.getMessage()));}catch(Exception ignored){}finally{handler.post(()->uploading=false);}});
            }catch(Exception invalid){uploading=false;}
        }
        if(progress.complete()){message="Поездка завершена";changed();handler.postDelayed(this::stopSelf,12000);}
    }
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,31002,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,31003,new Intent(this,NavigationService.class).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle("Навигатор · Первая помощь").setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message+"\nГеопозиции поездки доступны администраторам.")).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).addAction(new Notification.Action.Builder(null,"Остановить",stop).build()).build();
    }
    private void speak(NavigationProgress.Event event){if(!options.optBoolean("voice",true)||!options.optBoolean(event.kind,true))return;if(!voiceReady){pendingSpeech=event;pendingSpeechAt=System.currentTimeMillis();return;}speech.speak(event.text,TextToSpeech.QUEUE_ADD,null,"nav_"+UUID.randomUUID());}
    private void changed(){if(!ended)getSystemService(NotificationManager.class).notify(NOTICE,notification());MainActivity.navigationChanged();}
    private void fail(String error){if(ended)return;starting=false;lastError=error;message=error;if(Notifier.allowed(this)){PendingIntent open=PendingIntent.getActivity(this,31004,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);getSystemService(NotificationManager.class).notify(31004,new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle("Навигатор: проверьте поездку").setContentText(error).setStyle(new Notification.BigTextStyle().bigText(error)).setAutoCancel(true).setContentIntent(open).build());}MainActivity.navigationChanged();stopSelf();}
    private void closeRemote(String id){if(id.isEmpty()||token.isEmpty())return;new Thread(()->{try{Api.request("POST","/api/android/navigation/stop",new JSONObject().put("session_id",id),token,null,null);}catch(Exception ignored){}},"navigation-stop").start();}
    @Override public void onDestroy(){ended=true;active=false;starting=false;handler.removeCallbacksAndMessages(null);try{manager.removeUpdates(this);}catch(Exception ignored){}if(speech!=null){speech.stop();speech.shutdown();}closeRemote(session);network.shutdown();if(current==this)current=null;stopForeground(STOP_FOREGROUND_REMOVE);MainActivity.navigationChanged();super.onDestroy();}
    @Override public void onProviderEnabled(String provider){}
    @Override public void onProviderDisabled(String provider){message="Геолокация выключена. Голосовые подсказки приостановлены.";changed();}
    @Override public void onStatusChanged(String provider,int status,Bundle extras){}
}
