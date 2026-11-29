package online.n3ryf.antitb;

import android.app.Activity;
import android.location.*;
import android.os.*;
import java.util.ArrayList;

final class GeoController implements LocationListener {
    interface Result {void success(Location location);void failure(String message);}
    private final Activity activity;private final LocationManager manager;private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayList<Result> waiting=new ArrayList<>();private Location best;private boolean active=false;
    private final Runnable timeout=()->{if(best!=null)complete(best,null);else complete(null,"Не удалось получить точную геопозицию. Проверьте GPS и повторите.");};
    GeoController(Activity activity){this.activity=activity;manager=(LocationManager)activity.getSystemService(Activity.LOCATION_SERVICE);}
    void request(Result result){
        waiting.add(result);if(active)return;active=true;best=null;boolean started=false;
        for(String provider:new String[]{LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER})try{
            if(manager.isProviderEnabled(provider)){manager.requestLocationUpdates(provider,0,0,this,Looper.getMainLooper());started=true;Location last=manager.getLastKnownLocation(provider);if(valid(last)&&(best==null||last.getAccuracy()<best.getAccuracy()))best=last;}
        }catch(SecurityException ignored){}catch(IllegalArgumentException ignored){}
        if(!started){complete(null,"Геолокация выключена. Включите точное местоположение в настройках Android.");return;}
        handler.postDelayed(timeout,20000);
    }
    private boolean valid(Location location){return location!=null&&location.hasAccuracy()&&location.getAccuracy()>0&&location.getAccuracy()<=5000&&System.currentTimeMillis()-location.getTime()<120000&&System.currentTimeMillis()-location.getTime()>-30000;}
    @Override public void onLocationChanged(Location location){if(!active||!valid(location))return;if(best==null||location.getAccuracy()<best.getAccuracy()||location.getTime()-best.getTime()>30000)best=location;if(best.getAccuracy()<=100)complete(best,null);}
    private void complete(Location location,String error){
        active=false;handler.removeCallbacks(timeout);try{manager.removeUpdates(this);}catch(Exception ignored){}
        ArrayList<Result> callbacks=new ArrayList<>(waiting);waiting.clear();for(Result result:callbacks)if(location!=null)result.success(location);else result.failure(error);
    }
    void cancel(){if(active)complete(null,"Получение геопозиции остановлено: приложение скрыто.");}
    @Override public void onProviderEnabled(String provider){}
    @Override public void onProviderDisabled(String provider){}
    @Override public void onStatusChanged(String provider,int status,Bundle extras){}
}
