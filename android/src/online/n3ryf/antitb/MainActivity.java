package online.n3ryf.antitb;

import android.Manifest;
import android.app.*;
import android.app.job.JobScheduler;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private WebView web;private FrameLayout root;private LinearLayout offline;private GeoController geo;
    private final Handler handler=new Handler(Looper.getMainLooper());private final ExecutorService network=Executors.newFixedThreadPool(2);
    private boolean foreground=false,panicked=false,enrolling=false,dialogOpen=false,openSampled=false,syncingConsent=false;
    private String pendingReport=null,pendingStation=null;private ValueCallback<Uri[]> chooser;
    private static final int GPS_PERMISSION=101,NOTIFICATION_PERMISSION=102,FILE_PICKER=201;
    private final Runnable geoTick=new Runnable(){@Override public void run(){if(!foreground||panicked)return;automaticLocation("interval");handler.postDelayed(this,15*60*1000L);}};
    private final Runnable eventsTick=new Runnable(){@Override public void run(){if(!foreground||panicked)return;network.execute(()->{try{Notifier.announcements(MainActivity.this);}catch(Exception ignored){}});handler.postDelayed(this,30000);}};

    @Override public void onCreate(Bundle saved){
        setTheme(lightTheme()?R.style.AppThemeLight:R.style.AppTheme);super.onCreate(saved);
        root=new FrameLayout(this);root.setBackgroundColor(Color.rgb(12,17,24));setContentView(root);
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((view,insets)->{view.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        geo=new GeoController(this);Notifier.channels(this);web=new WebView(this);root.addView(web,new FrameLayout.LayoutParams(-1,-1));
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);settings.setMediaPlaybackRequiresUserGesture(true);settings.setSupportMultipleWindows(false);
        if(Build.VERSION.SDK_INT>=33)settings.setAlgorithmicDarkeningAllowed(false);else if(Build.VERSION.SDK_INT>=29)settings.setForceDark(WebSettings.FORCE_DARK_OFF);
        settings.setUserAgentString(settings.getUserAgentString()+" AntiTBAndroid/"+Api.VERSION);CookieManager.getInstance().setAcceptCookie(true);CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
        applyTheme(lightTheme()?"light":"dark",false);
        web.addJavascriptInterface(new Bridge(),"AndroidApp");
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return navigate(request.getUrl());}
            @Override public void onPageFinished(WebView view,String url){if(trusted()){if(offline!=null)offline.setVisibility(View.GONE);focusStation();}}
            @Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error){if(request.isForMainFrame())showOffline();}
            @Override public void onReceivedHttpError(WebView view,WebResourceRequest request,WebResourceResponse error){if(request.isForMainFrame()&&error.getStatusCode()>=500)showOffline();}
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onGeolocationPermissionsShowPrompt(String origin,GeolocationPermissions.Callback callback){callback.invoke(origin,false,false);}
            @Override public boolean onShowFileChooser(WebView view,ValueCallback<Uri[]> callback,FileChooserParams params){
                if(!trusted())return false;if(chooser!=null)chooser.onReceiveValue(null);chooser=callback;
                Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/jpeg","image/png","image/webp","video/mp4","video/quicktime"});
                try{startActivityForResult(intent,FILE_PICKER);}catch(ActivityNotFoundException e){chooser.onReceiveValue(null);chooser=null;}return true;
            }
        });
        acceptIntent(getIntent());web.loadUrl(Api.BASE+"/"+(pendingStation==null?"":"#station="+pendingStation));
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,()->handleBack());
        handler.postDelayed(()->{if(foreground&&!Vault.prefs(this).getBoolean("geo_prompt_seen",false))askLocation();else askNotifications();},700);
    }
    private boolean lightTheme(){return "light".equals(getSharedPreferences("antitb_appearance",MODE_PRIVATE).getString("theme","dark"));}
    private AlertDialog.Builder dialog(){return new AlertDialog.Builder(this,lightTheme()?R.style.AppDialogLight:R.style.AppDialogDark);}
    private void applyTheme(String value,boolean persist){
        if(!"light".equals(value)&&!"dark".equals(value))return;
        if(persist)getSharedPreferences("antitb_appearance",MODE_PRIVATE).edit().putString("theme",value).apply();
        boolean light="light".equals(value);int background=light?Color.rgb(244,246,249):Color.rgb(12,17,24);
        if(root!=null)root.setBackgroundColor(background);if(web!=null)web.setBackgroundColor(background);
        getWindow().setStatusBarColor(background);getWindow().setNavigationBarColor(background);
        if(Build.VERSION.SDK_INT>=29){getWindow().setNavigationBarContrastEnforced(false);getWindow().setStatusBarContrastEnforced(false);}
        if(Build.VERSION.SDK_INT>=30){WindowInsetsController bars=getWindow().getInsetsController();if(bars!=null){int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;bars.setSystemBarsAppearance(light?mask:0,mask);}}
        else{int mask=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;int flags=getWindow().getDecorView().getSystemUiVisibility();getWindow().getDecorView().setSystemUiVisibility(light?flags|mask:flags&~mask);}
        if(offline!=null){boolean visible=offline.getVisibility()==View.VISIBLE;root.removeView(offline);offline=null;if(visible)showOffline();}
    }
    private boolean trusted(){try{Uri uri=Uri.parse(web.getUrl());return "https".equals(uri.getScheme())&&"zcp.n3ryf.online".equals(uri.getHost())&&(uri.getPort()==-1||uri.getPort()==443);}catch(Exception e){return false;}}
    private boolean navigate(Uri uri){if("https".equals(uri.getScheme())&&"zcp.n3ryf.online".equals(uri.getHost())&&(uri.getPort()==-1||uri.getPort()==443))return false;
        if("https".equals(uri.getScheme())||"tg".equals(uri.getScheme()))try{startActivity(new Intent(Intent.ACTION_VIEW,uri));}catch(ActivityNotFoundException ignored){}return true;}
    private void acceptIntent(Intent intent){String station=intent.getStringExtra("station");if(station!=null&&station.matches("[A-Za-z0-9_-]{1,80}"))pendingStation=station;}
    private void focusStation(){if(pendingStation!=null){web.evaluateJavascript("window.__antiTBFocusStation&&window.__antiTBFocusStation("+JSONObject.quote(pendingStation)+")",null);}}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);acceptIntent(intent);focusStation();}
    @Override protected void onResume(){super.onResume();foreground=true;openSampled=false;if(web!=null){web.onResume();web.resumeTimers();}handler.removeCallbacks(geoTick);handler.postDelayed(geoTick,15*60*1000L);handler.removeCallbacks(eventsTick);handler.post(eventsTick);if(!panicked&&!syncingConsent&&!Vault.token(this).isEmpty())network.execute(()->{try{JSONObject r=Api.nativeCall(this,"POST","/api/android/active",new JSONObject());runOnUiThread(()->{if(panicked||syncingConsent)return;if(!r.optBoolean("geo_enabled",false))Vault.prefs(this).edit().putBoolean("geo_consent",false).apply();notifyState();automaticLocation("open");});}catch(Api.Failure e){if(e.status==401||e.status==403)runOnUiThread(()->logoutNative());}catch(Exception ignored){}});}
    @Override protected void onPause(){foreground=false;handler.removeCallbacks(geoTick);handler.removeCallbacks(eventsTick);geo.cancel();if(web!=null){web.onPause();web.pauseTimers();CookieManager.getInstance().flush();}super.onPause();}
    @Override protected void onDestroy(){foreground=false;panicked=true;handler.removeCallbacksAndMessages(null);geo.cancel();if(chooser!=null)chooser.onReceiveValue(null);if(web!=null){web.removeJavascriptInterface("AndroidApp");web.destroy();web=null;}network.shutdown();super.onDestroy();}
    private boolean precise(){return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;}
    private boolean consent(){return Vault.prefs(this).getBoolean("geo_consent",false);}
    private void askLocation(){
        if(!foreground||dialogOpen||panicked)return;dialogOpen=true;
        dialog().setTitle("Включить геолокацию?")
            .setMessage("Геолокация нужна для уведомлений о том, кто рядом: при открытии, отправке замечания и каждые 15 минут, пока приложение открыто. Администратор тоже может её увидеть. Отключение уведомлений не отключает геолокацию; остановить её можно в профиле.")
            .setPositiveButton("Включить",(d,w)->{dialogOpen=false;syncingConsent=true;Vault.prefs(this).edit().putBoolean("geo_prompt_seen",true).putBoolean("geo_consent",true).apply();if(!precise())requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},GPS_PERMISSION);else authorizedLocation();})
            .setNegativeButton("Позже",(d,w)->{dialogOpen=false;Vault.prefs(this).edit().putBoolean("geo_prompt_seen",true).putBoolean("geo_consent",false).apply();failPending("Для отправки замечания включите точную геолокацию в профиле.");askNotifications();})
            .setOnCancelListener(d->{dialogOpen=false;failPending("Разрешение геолокации отменено.");}).show();
    }
    private void authorizedLocation(){
        syncConsent(true,()->{if(pendingReport!=null)reportLocation(pendingReport);else automaticLocation("open");notifyState();askNotifications();});
    }
    private void syncConsent(boolean enabled,Runnable complete){
        syncingConsent=true;if(Vault.token(this).isEmpty()){syncingConsent=false;complete.run();return;}
        network.execute(()->{try{JSONObject data=new JSONObject().put("enabled",enabled).put("consent_version","android-location-v1");Api.nativeCall(this,"POST","/api/android/consent",data);runOnUiThread(()->{syncingConsent=false;complete.run();});}catch(Exception e){runOnUiThread(()->{syncingConsent=false;failPending("Не удалось включить геолокацию. Проверьте соединение.");notifyState();});}});
    }
    private void askNotifications(){
        if(!foreground||dialogOpen||panicked||Build.VERSION.SDK_INT<33||Vault.prefs(this).getBoolean("notifications_asked",false))return;
        Vault.prefs(this).edit().putBoolean("notifications_asked",true).apply();dialogOpen=true;
        dialog().setTitle("Уведомления АнтиТБ").setMessage("Разрешить сообщения о замечаниях рядом и рассылки канала? Геолокация управляется отдельно.")
            .setPositiveButton("Разрешить",(d,w)->{dialogOpen=false;requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFICATION_PERMISSION);})
            .setNegativeButton("Позже",(d,w)->{dialogOpen=false;}).setOnCancelListener(d->dialogOpen=false).show();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){super.onRequestPermissionsResult(code,permissions,results);if(code==GPS_PERMISSION){if(precise())authorizedLocation();else{syncingConsent=false;Vault.prefs(this).edit().putBoolean("geo_consent",false).apply();failPending("Нужна точная геолокация. Разрешите её в настройках АнтиТБ.");notifyState();askNotifications();}}}
    private JSONObject position(Location l,String key) throws JSONException{return new JSONObject().put("latitude",l.getLatitude()).put("longitude",l.getLongitude()).put("accuracy",l.getAccuracy()).put("timestamp",l.getTime()).put("client_key",key);}
    private void automaticLocation(String reason){
        if(!foreground||panicked||syncingConsent||!consent()||!precise()||Vault.token(this).isEmpty()||reason.equals("open")&&openSampled)return;
        if(reason.equals("open"))openSampled=true;
        geo.request(new GeoController.Result(){public void success(Location location){if(!foreground||panicked)return;network.execute(()->{try{String key=UUID.randomUUID().toString();JSONObject body=new JSONObject().put("location",position(location,key)).put("request_key",key).put("reason",reason);JSONObject result=Api.nativeCall(MainActivity.this,"POST","/api/android/location",body);Notifier.nearby(MainActivity.this,result.optJSONArray("nearby")==null?new JSONArray():result.getJSONArray("nearby"));}catch(Api.Failure e){if(e.code.equals("consent_required")){Vault.prefs(MainActivity.this).edit().putBoolean("geo_consent",false).apply();runOnUiThread(()->notifyState());}}catch(Exception ignored){}});}public void failure(String message){}});
    }
    private void failPending(String message){if(pendingReport!=null){String id=pendingReport;pendingReport=null;replyLocation(id,null,message);}}
    private void reportLocation(String id){
        if(!foreground||panicked){if(id.equals(pendingReport))pendingReport=null;replyLocation(id,null,"Вернитесь в приложение.");return;}pendingReport=id;
        if(!consent()){askLocation();return;}if(!precise()){syncingConsent=true;requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},GPS_PERMISSION);return;}
        pendingReport=null;geo.request(new GeoController.Result(){public void success(Location location){try{replyLocation(id,position(location,UUID.randomUUID().toString()),null);}catch(Exception e){replyLocation(id,null,"Не удалось получить геопозицию.");}}public void failure(String message){replyLocation(id,null,message);}});
    }
    private void replyLocation(String id,JSONObject location,String error){if(!panicked&&web!=null)web.evaluateJavascript("window.__antiTBLocationResult&&window.__antiTBLocationResult("+JSONObject.quote(id)+","+(location==null?"null":location.toString())+","+(error==null?"null":JSONObject.quote(error))+")",null);}
    private void notifyState(){if(!panicked&&web!=null)web.evaluateJavascript("window.__antiTBStateChanged&&window.__antiTBStateChanged()",null);}
    private void authenticated(){
        if(enrolling||panicked)return;enrolling=true;
        network.execute(()->{try{
            String cookie=CookieManager.getInstance().getCookie(Api.BASE);JSONObject me=Api.request("GET","/api/me",null,null,cookie,null);JSONObject user=me.getJSONObject("user");long uid=user.getLong("id");
            long before=Vault.prefs(this).getLong("user_id",0);if(before!=0&&before!=uid){Vault.clear(this);Vault.prefs(this).edit().putBoolean("geo_consent",false).apply();}
            boolean registered=!Vault.token(this).isEmpty()&&before==uid;
            if(registered)try{JSONObject active=Api.nativeCall(this,"POST","/api/android/active",new JSONObject());if(!active.optBoolean("geo_enabled",false))Vault.prefs(this).edit().putBoolean("geo_consent",false).apply();}catch(Exception e){registered=false;}
            if(!registered||!me.optString("source").equals("android")){
                String installation=Vault.prefs(this).getString("installation","");if(installation.isEmpty())installation=UUID.randomUUID().toString();
                JSONObject enrollment=Api.request("POST","/api/android/enroll",new JSONObject().put("installation_id",installation).put("version",Api.VERSION),null,cookie,me.getString("csrf"));
                Vault.save(this,enrollment.getString("token"));Vault.prefs(this).edit().putString("installation",installation).putLong("user_id",uid).apply();
                boolean enabled=consent()&&precise();Api.nativeCall(this,"POST","/api/android/consent",new JSONObject().put("enabled",enabled).put("consent_version","android-location-v1"));
            }
            Notifier.schedule(this);CookieManager.getInstance().flush();
            runOnUiThread(()->{enrolling=false;if(panicked)return;web.evaluateJavascript("window.__antiTBAuthenticated&&window.__antiTBAuthenticated()",null);notifyState();focusStation();automaticLocation("open");});
        }catch(Exception e){runOnUiThread(()->{enrolling=false;if(!panicked)web.evaluateJavascript("window.__antiTBAuthFailed&&window.__antiTBAuthFailed("+JSONObject.quote("Не удалось подключить приложение. Проверьте интернет и обновите страницу.")+")",null);});}});
    }
    private void logoutNative(){String token=Vault.token(this);geo.cancel();getSystemService(JobScheduler.class).cancelAll();Vault.clear(this);network.execute(()->{try{Api.request("POST","/api/android/logout",new JSONObject(),token,null,null);}catch(Exception ignored){}});notifyState();}
    private void panic(){
        if(panicked)return;panicked=true;foreground=false;handler.removeCallbacksAndMessages(null);geo.cancel();
        String token=Vault.token(this);getSystemService(JobScheduler.class).cancelAll();getSystemService(NotificationManager.class).cancelAll();Vault.clear(this);
        network.execute(()->{try{Api.request("POST","/api/android/logout",new JSONObject(),token,null,null);}catch(Exception ignored){}});
        web.stopLoading();web.clearCache(true);web.clearHistory();web.clearFormData();WebStorage.getInstance().deleteAllData();
        CookieManager.getInstance().removeAllCookies(value->{CookieManager.getInstance().flush();try{startActivity(new Intent(Intent.ACTION_UNINSTALL_PACKAGE,Uri.parse("package:"+getPackageName())));}catch(ActivityNotFoundException e){startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}finish();});
    }
    private void showOffline(){if(offline==null){Context themed=new android.view.ContextThemeWrapper(this,lightTheme()?R.style.AppThemeLight:R.style.AppTheme);offline=new LinearLayout(themed);offline.setOrientation(LinearLayout.VERTICAL);offline.setGravity(Gravity.CENTER);offline.setPadding(32,32,32,32);offline.setBackgroundColor(lightTheme()?Color.rgb(244,246,249):Color.rgb(12,17,24));TextView text=new TextView(themed);text.setText("АнтиТБ\n\nНет соединения с сервером.\nПроверьте интернет и повторите.");text.setTextSize(18);text.setGravity(Gravity.CENTER);text.setTextColor(lightTheme()?Color.rgb(28,42,59):Color.WHITE);offline.addView(text);Button retry=new Button(themed);retry.setText("Повторить");retry.setOnClickListener(v->{offline.setVisibility(View.GONE);web.loadUrl(Api.BASE+"/");});offline.addView(retry);Button emergency=new Button(themed);emergency.setText("РЕЖИМ ПАНИКИ");emergency.setTextColor(Color.WHITE);emergency.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(215,40,62)));emergency.setOnClickListener(v->panic());offline.addView(emergency);TextView warning=new TextView(themed);warning.setText("Экстренно очистит вход и откроет системное удаление приложения. Подтвердите удаление в Android.");warning.setTextColor(lightTheme()?Color.rgb(180,35,56):Color.rgb(255,143,155));warning.setTextSize(14);warning.setGravity(Gravity.CENTER);offline.addView(warning);root.addView(offline,new FrameLayout.LayoutParams(-1,-1));}offline.setVisibility(View.VISIBLE);}
    private void handleBack(){if(panicked)return;if(trusted())web.evaluateJavascript("window.__antiTBBack?window.__antiTBBack():false",value->{if(!"true".equals(value)){if(web.canGoBack())web.goBack();else finish();}});else if(web.canGoBack())web.goBack();else finish();}
    @Override public void onBackPressed(){handleBack();}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==FILE_PICKER&&chooser!=null){chooser.onReceiveValue(result==RESULT_OK&&data!=null&&data.getData()!=null?new Uri[]{data.getData()}:null);chooser=null;}}

    final class Bridge {
        @JavascriptInterface public String getState(){try{return new JSONObject().put("android",true).put("version",Api.VERSION).put("theme",lightTheme()?"light":"dark").put("installation_id",Vault.prefs(MainActivity.this).getString("installation",""))
            .put("location_enabled",consent()).put("precise",precise()).put("notifications_enabled",Notifier.allowed(MainActivity.this)).toString();}catch(Exception e){return "{}";}}
        @JavascriptInterface public void setTheme(String value){runOnUiThread(()->{if(trusted())applyTheme(value,true);});}
        @JavascriptInterface public void onAuthenticated(){runOnUiThread(()->{if(trusted())authenticated();});}
        @JavascriptInterface public void requestLocation(String id){if(id==null||!id.matches("[A-Za-z0-9_-]{8,80}"))return;runOnUiThread(()->{if(trusted())reportLocation(id);});}
        @JavascriptInterface public void configureLocation(){runOnUiThread(()->{if(!trusted())return;if(consent())dialog().setTitle("Геолокация включена").setMessage("Передача продолжается независимо от разрешения уведомлений, только пока приложение открыто.").setPositiveButton("Остановить",(d,w)->{Vault.prefs(MainActivity.this).edit().putBoolean("geo_consent",false).apply();geo.cancel();syncConsent(false,()->notifyState());}).setNegativeButton("Назад",null).show();else askLocation();});}
        @JavascriptInterface public void stopLocation(){runOnUiThread(()->{if(!trusted())return;Vault.prefs(MainActivity.this).edit().putBoolean("geo_consent",false).apply();geo.cancel();syncConsent(false,()->notifyState());});}
        @JavascriptInterface public void notificationSettings(){runOnUiThread(()->{if(trusted())startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));});}
        @JavascriptInterface public void copyText(String text){if(text==null||text.length()>4096)return;runOnUiThread(()->{if(trusted())((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("АнтиТБ",text));});}
        @JavascriptInterface public void panic(){runOnUiThread(()->{if(trusted())MainActivity.this.panic();});}
        @JavascriptInterface public void logout(){runOnUiThread(()->{if(trusted())logoutNative();});}
    }
}
