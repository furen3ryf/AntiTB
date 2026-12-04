package online.n3ryf.antitb;

import android.Manifest;
import android.app.*;
import android.app.job.JobScheduler;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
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
    private static java.lang.ref.WeakReference<MainActivity> navigationHost=new java.lang.ref.WeakReference<>(null);
    static void navigationChanged(){MainActivity activity=navigationHost.get();if(activity!=null)activity.runOnUiThread(activity::notifyState);}
    private JSONObject pendingNavigation;
    private ConnectivityManager connectivity;private ConnectivityManager.NetworkCallback connectivityCallback;private volatile boolean reconnectPending=false;
    private WebView web;private FrameLayout root;private LinearLayout offline;private GeoController geo;private AppUpdater updater;
    private final Handler handler=new Handler(Looper.getMainLooper());private final ExecutorService network=Executors.newFixedThreadPool(2);
    private final UpdatePolicy.Gate loginGate=new UpdatePolicy.Gate();
    private boolean foreground=false,panicked=false,enrolling=false,dialogOpen=false,openSampled=false,syncingConsent=false;
    private String pendingReport=null,pendingStation=null;private ValueCallback<Uri[]> chooser;
    private static final int GPS_PERMISSION=101,NOTIFICATION_PERMISSION=102,FILE_PICKER=201;
    private final Runnable geoTick=new Runnable(){@Override public void run(){if(!foreground||panicked)return;automaticLocation("interval");handler.postDelayed(this,15*60*1000L);}};
    private final Runnable eventsTick=new Runnable(){@Override public void run(){if(!foreground||panicked)return;network.execute(()->{try{Notifier.announcements(MainActivity.this);}catch(Exception ignored){}});handler.postDelayed(this,30000);}};

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);navigationHost=new java.lang.ref.WeakReference<>(this);getWindow().setStatusBarColor(Color.rgb(12,17,24));getWindow().setNavigationBarColor(Color.rgb(12,17,24));
        root=new FrameLayout(this);root.setBackgroundColor(Color.rgb(12,17,24));setContentView(root);
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((view,insets)->{view.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        geo=new GeoController(this);Notifier.channels(this);web=new WebView(this);root.addView(web,new FrameLayout.LayoutParams(-1,-1));
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);settings.setCacheMode(WebSettings.LOAD_DEFAULT);settings.setAllowFileAccess(false);settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);settings.setMediaPlaybackRequiresUserGesture(true);settings.setSupportMultipleWindows(false);
        settings.setUserAgentString(settings.getUserAgentString()+" AntiTBAndroid/"+BuildConfig.VERSION_NAME);CookieManager.getInstance().setAcceptCookie(true);CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
        web.addJavascriptInterface(new Bridge(),"AndroidApp");
        updater=new AppUpdater(this,new AppUpdater.Host(){public boolean mayInstall(){return foreground&&!panicked&&trusted();}public void changed(){notifyState();}});
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return navigate(request.getUrl());}
            @Override public void onPageFinished(WebView view,String url){if(trusted()){if(offline!=null)offline.setVisibility(View.GONE);focusStation();notifyState();updater.resume();}}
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
        acceptIntent(getIntent());bootstrapAndLoad();
        connectivity=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        reconnectPending=connectivity.getActiveNetwork()==null;
        connectivityCallback=new ConnectivityManager.NetworkCallback(){
            @Override public void onLost(Network network){reconnectPending=true;}
            @Override public void onAvailable(Network network){if(reconnectPending)handler.post(()->{if(!panicked&&foreground){reconnectPending=false;bootstrapAndLoad();}});}
        };
        connectivity.registerDefaultNetworkCallback(connectivityCallback);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,()->handleBack());
        handler.postDelayed(()->{if(foreground&&!Vault.prefs(this).getBoolean("geo_prompt_seen",false))askLocation();else askNotifications();},700);
    }
    private boolean trusted(){return web!=null&&UpdatePolicy.trustedOrigin(web.getUrl());}
    private boolean navigate(Uri uri){if(uri!=null&&UpdatePolicy.trustedOrigin(uri.toString()))return false;
        if(uri==null)return true;
        if("https".equals(uri.getScheme())||"tg".equals(uri.getScheme()))try{startActivity(new Intent(Intent.ACTION_VIEW,uri));}catch(ActivityNotFoundException ignored){}return true;}
    private void loadHome(){if(!panicked&&web!=null)web.loadUrl(Api.BASE+"/?app=1"+(pendingStation==null?"":"#station="+pendingStation));}
    private void bootstrapAndLoad(){
        loginGate.cancel();enrolling=false;
        loadHome();
        final String token=Vault.token(this);if(token.isEmpty())return;
        final long ticket=loginGate.begin();
        network.execute(()->{
            String session=null;boolean invalid=false;
            try{session=Api.bootstrapSession(token,CookieManager.getInstance().getCookie(Api.BASE));}
            catch(Api.Failure failure){invalid=failure.status==401||failure.status==403;}
            catch(Exception unavailable){}
            final String cookie=session;final boolean revoked=invalid;
            runOnUiThread(()->{
                if(panicked||web==null||!loginGate.current(ticket))return;
                if(!token.equals(Vault.token(this))){if(loginGate.complete(ticket))loadHome();return;}
                if(revoked){updater.cancel();Vault.clear(this);CookieManager.getInstance().setCookie(Api.BASE,"__Host-gdetb_device=; Path=/; Secure; HttpOnly; Max-Age=0",ignored->{if(loginGate.complete(ticket)&&!panicked){CookieManager.getInstance().flush();loadHome();}});return;}
                if(cookie==null){loginGate.complete(ticket);return;}
                CookieManager.getInstance().setCookie(Api.BASE,cookie,accepted->{if(loginGate.complete(ticket)&&!panicked){CookieManager.getInstance().flush();loadHome();}});
            });
        });
    }
    private void acceptIntent(Intent intent){String station=intent.getStringExtra("station");if(station!=null&&station.matches("[A-Za-z0-9_-]{1,80}"))pendingStation=station;}
    private void focusStation(){if(pendingStation!=null){web.evaluateJavascript("window.__antiTBFocusStation&&window.__antiTBFocusStation("+JSONObject.quote(pendingStation)+")",null);}}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);acceptIntent(intent);focusStation();}
    @Override protected void onResume(){super.onResume();foreground=true;openSampled=false;if(reconnectPending&&connectivity!=null&&connectivity.getActiveNetwork()!=null){reconnectPending=false;bootstrapAndLoad();}if(web!=null){web.onResume();web.resumeTimers();}if(updater!=null){updater.resume();updater.check();}notifyState();handler.removeCallbacks(geoTick);handler.postDelayed(geoTick,15*60*1000L);handler.removeCallbacks(eventsTick);handler.post(eventsTick);refreshNative();if(pendingNavigation!=null&&!syncingConsent&&consent()&&precise()){JSONObject request=pendingNavigation;pendingNavigation=null;handler.postDelayed(()->confirmNavigationStart(request),400);}}
    private void refreshNative(){
        final String token=Vault.token(this);if(panicked||syncingConsent||token.isEmpty())return;
        network.execute(()->{try{
            JSONObject result=Api.request("POST","/api/android/active",new JSONObject(),token,null,null);
            runOnUiThread(()->{if(panicked||syncingConsent||!token.equals(Vault.token(this)))return;if(!result.optBoolean("geo_enabled",false))Vault.prefs(this).edit().putBoolean("geo_consent",false).apply();notifyState();automaticLocation("open");});
        }catch(Api.Failure failure){if(failure.status==401||failure.status==403)runOnUiThread(()->{if(!panicked&&token.equals(Vault.token(this)))logoutNative();});}catch(Exception ignored){}});
    }
    @Override protected void onPause(){foreground=false;if(updater!=null)updater.paused();handler.removeCallbacks(geoTick);handler.removeCallbacks(eventsTick);geo.cancel();if(web!=null){web.onPause();web.pauseTimers();CookieManager.getInstance().flush();}super.onPause();}
    @Override protected void onDestroy(){if(connectivity!=null&&connectivityCallback!=null)try{connectivity.unregisterNetworkCallback(connectivityCallback);}catch(Exception ignored){}boolean preserveUpdate=!panicked&&!isFinishing();foreground=false;panicked=true;loginGate.cancel();enrolling=false;if(updater!=null)updater.destroy(preserveUpdate);handler.removeCallbacksAndMessages(null);geo.cancel();if(chooser!=null)chooser.onReceiveValue(null);if(web!=null){web.removeJavascriptInterface("AndroidApp");web.destroy();web=null;}network.shutdown();super.onDestroy();}
    private boolean precise(){return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;}
    private boolean consent(){return Vault.prefs(this).getBoolean("geo_consent",false);}
    private void beginNavigation(String raw){
        if(!foreground||panicked||!trusted()||dialogOpen)return;
        if(NavigationService.isBusy()){notifyState();return;}
        try{
            if(raw==null||raw.length()>4096)throw new JSONException("Invalid navigation request");JSONObject payload=new JSONObject(raw);
            if(!payload.getString("plan_id").matches("[a-f0-9]{32}")||!"navigation-location-v1".equals(payload.getString("consent_version")))throw new JSONException("Invalid navigation identity");
            if(Vault.token(this).isEmpty()){NavigationService.reportError("Войдите в приложение заново.");return;}
            if(!Notifier.allowed(this)){NavigationService.reportError("Для сопровождения включите уведомления приложения.");return;}
            if(!consent()||!precise()){pendingNavigation=payload;askLocation();return;}
            confirmNavigationStart(payload);
        }catch(Exception invalid){NavigationService.reportError("Не удалось начать поездку. Постройте маршрут заново.");}
    }
    private void confirmNavigationStart(JSONObject payload){
        if(panicked||!trusted())return;if(!foreground){pendingNavigation=payload;return;}if(dialogOpen)return;
        dialogOpen=true;new AlertDialog.Builder(this).setTitle("Сопровождение поездки")
            .setMessage("После запуска сопровождение продолжится в фоне. Примерно раз в 30 секунд приложение получает точную геопозицию для голосовых подсказок и сохраняет её на сервере; администраторы тоже видят эти точки. В уведомлении будет кнопка остановки. Русский голос должен быть установлен на устройстве.")
            .setPositiveButton("Начать в фоне",(d,w)->{dialogOpen=false;if(!foreground||panicked)return;try{Intent service=new Intent(this,NavigationService.class).putExtra("request",payload.toString());startForegroundService(service);}catch(Exception denied){NavigationService.reportError("Android не разрешил фоновое сопровождение. Проверьте настройки приложения.");}})
            .setNeutralButton("Настройки работы в фоне",(d,w)->{dialogOpen=false;startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));})
            .setNegativeButton("Отмена",(d,w)->dialogOpen=false).setOnCancelListener(d->dialogOpen=false).show();
    }
    private void askLocation(){
        if(!foreground||dialogOpen||panicked)return;dialogOpen=true;
        new AlertDialog.Builder(this).setTitle("Включить геолокацию?")
            .setMessage("Геолокация нужна для уведомлений о том, кто рядом: при открытии, отправке замечания и каждые 15 минут, пока приложение открыто. Администратор тоже может её увидеть. Отключение уведомлений не отключает геолокацию; остановить её можно в профиле.")
            .setPositiveButton("Включить",(d,w)->{dialogOpen=false;syncingConsent=true;Vault.prefs(this).edit().putBoolean("geo_prompt_seen",true).putBoolean("geo_consent",true).apply();if(!precise())requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},GPS_PERMISSION);else authorizedLocation();})
            .setNegativeButton("Позже",(d,w)->{dialogOpen=false;pendingNavigation=null;Vault.prefs(this).edit().putBoolean("geo_prompt_seen",true).putBoolean("geo_consent",false).apply();failPending("Для отправки замечания включите точную геолокацию в профиле.");askNotifications();})
            .setOnCancelListener(d->{dialogOpen=false;pendingNavigation=null;failPending("Разрешение геолокации отменено.");}).show();
    }
    private void authorizedLocation(){
        syncConsent(true,()->{if(pendingReport!=null)reportLocation(pendingReport);else automaticLocation("open");notifyState();if(pendingNavigation!=null){JSONObject request=pendingNavigation;pendingNavigation=null;handler.postDelayed(()->confirmNavigationStart(request),300);}else askNotifications();});
    }
    private void syncConsent(boolean enabled,Runnable complete){
        syncingConsent=true;if(Vault.token(this).isEmpty()){syncingConsent=false;complete.run();return;}
        network.execute(()->{try{JSONObject data=new JSONObject().put("enabled",enabled).put("consent_version","android-location-v1");Api.nativeCall(this,"POST","/api/android/consent",data);runOnUiThread(()->{syncingConsent=false;complete.run();});}catch(Exception e){runOnUiThread(()->{syncingConsent=false;failPending("Не удалось включить геолокацию. Проверьте соединение.");notifyState();});}});
    }
    private void askNotifications(){
        if(!foreground||dialogOpen||panicked||Build.VERSION.SDK_INT<33||Vault.prefs(this).getBoolean("notifications_asked",false))return;
        Vault.prefs(this).edit().putBoolean("notifications_asked",true).apply();dialogOpen=true;
        new AlertDialog.Builder(this).setTitle("Уведомления Первая помощь").setMessage("Разрешить сообщения о замечаниях рядом и рассылки канала? Геолокация управляется отдельно.")
            .setPositiveButton("Разрешить",(d,w)->{dialogOpen=false;requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFICATION_PERMISSION);})
            .setNegativeButton("Позже",(d,w)->{dialogOpen=false;}).setOnCancelListener(d->dialogOpen=false).show();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){super.onRequestPermissionsResult(code,permissions,results);if(code==GPS_PERMISSION){if(precise())authorizedLocation();else{syncingConsent=false;pendingNavigation=null;Vault.prefs(this).edit().putBoolean("geo_consent",false).apply();failPending("Нужна точная геолокация. Разрешите её в настройках Первая помощь.");notifyState();askNotifications();}}}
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
    private void notifyState(){if(!panicked&&trusted())web.evaluateJavascript("window.__antiTBStateChanged&&window.__antiTBStateChanged()",null);}
    private void authenticated(){
        if(enrolling||panicked)return;final long ticket=loginGate.begin();if(ticket==0)return;enrolling=true;
        network.execute(()->{try{
            String cookie=CookieManager.getInstance().getCookie(Api.BASE);JSONObject me=Api.request("GET","/api/me",null,null,cookie,null);JSONObject user=me.getJSONObject("user");long uid=user.getLong("id");
            if(!loginGate.current(ticket))return;
            long before=Vault.prefs(this).getLong("user_id",0);
            if(before!=0&&before!=uid&&!loginGate.commit(ticket,()->{Vault.clear(this);Vault.prefs(this).edit().putBoolean("geo_consent",false).apply();runOnUiThread(()->updater.cancel());}))return;
            String bearer=Vault.token(this);boolean registered=!bearer.isEmpty()&&before==uid;
            if(registered)try{
                JSONObject active=Api.request("POST","/api/android/active",new JSONObject(),bearer,null,null);
                if(!loginGate.commit(ticket,()->{if(!active.optBoolean("geo_enabled",false))Vault.prefs(this).edit().putBoolean("geo_consent",false).apply();}))return;
            }catch(Api.Failure failure){if(failure.status==401)registered=false;else throw failure;}
            if(registered&&!me.optString("source").equals("android")){
                String session=Api.bootstrapSession(bearer,cookie);
                if(!loginGate.commit(ticket,()->CookieManager.getInstance().setCookie(Api.BASE,session)))return;
            }
            if(!registered){
                String installation=Vault.prefs(this).getString("installation","");if(installation.isEmpty())installation=UUID.randomUUID().toString();
                JSONObject enrollment=Api.request("POST","/api/android/enroll",new JSONObject().put("installation_id",installation).put("version",BuildConfig.VERSION_NAME),null,cookie,me.getString("csrf"));
                final String enrolledInstallation=installation,issued=enrollment.getString("token");
                if(!loginGate.commit(ticket,()->{Vault.save(this,issued);Vault.prefs(this).edit().putString("installation",enrolledInstallation).putLong("user_id",uid).apply();}))return;
                if(!loginGate.current(ticket))return;
                boolean enabled=consent()&&precise();Api.request("POST","/api/android/consent",new JSONObject().put("enabled",enabled).put("consent_version","android-location-v1"),issued,null,null);
            }
            if(!loginGate.commit(ticket,()->{Notifier.schedule(this);CookieManager.getInstance().flush();}))return;
            runOnUiThread(()->{if(!loginGate.complete(ticket))return;enrolling=false;if(panicked||web==null)return;web.evaluateJavascript("window.__antiTBAuthenticated&&window.__antiTBAuthenticated()",null);notifyState();focusStation();automaticLocation("open");});
        }catch(Exception e){runOnUiThread(()->{if(!loginGate.complete(ticket))return;enrolling=false;if(!panicked&&web!=null)web.evaluateJavascript("window.__antiTBAuthFailed&&window.__antiTBAuthFailed("+JSONObject.quote("Не удалось подключить приложение. Проверьте интернет и обновите страницу.")+")",null);});}});
    }
    private void logoutNative(){pendingNavigation=null;NavigationService.stop(this);loginGate.cancel();enrolling=false;if(updater!=null)updater.cancel();String token=Vault.token(this);geo.cancel();getSystemService(JobScheduler.class).cancelAll();Vault.clear(this);network.execute(()->{try{Api.request("POST","/api/android/logout",new JSONObject(),token,null,null);}catch(Exception ignored){}});notifyState();}
    private void panic(){
        if(panicked)return;pendingNavigation=null;NavigationService.stop(this);panicked=true;foreground=false;loginGate.cancel();enrolling=false;if(updater!=null)updater.cancel();handler.removeCallbacksAndMessages(null);geo.cancel();
        String token=Vault.token(this);getSystemService(JobScheduler.class).cancelAll();getSystemService(NotificationManager.class).cancelAll();Vault.clear(this);
        network.execute(()->{try{Api.request("POST","/api/android/logout",new JSONObject(),token,null,null);}catch(Exception ignored){}});
        web.stopLoading();web.clearCache(true);web.clearHistory();web.clearFormData();WebStorage.getInstance().deleteAllData();
        CookieManager.getInstance().removeAllCookies(value->{CookieManager.getInstance().flush();try{startActivity(new Intent(Intent.ACTION_UNINSTALL_PACKAGE,Uri.parse("package:"+getPackageName())));}catch(ActivityNotFoundException e){startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}finish();});
    }
    private void showOffline(){if(offline==null){offline=new LinearLayout(this);offline.setOrientation(LinearLayout.VERTICAL);offline.setGravity(Gravity.CENTER);offline.setPadding(32,32,32,32);offline.setBackgroundColor(Color.rgb(12,17,24));TextView text=new TextView(this);text.setText("Первая помощь\n\nНет соединения с сервером.\nПроверьте интернет и повторите.");text.setTextSize(18);text.setGravity(Gravity.CENTER);text.setTextColor(Color.WHITE);offline.addView(text);Button retry=new Button(this);retry.setText("Повторить");retry.setOnClickListener(v->{offline.setVisibility(View.GONE);bootstrapAndLoad();});offline.addView(retry);Button emergency=new Button(this);emergency.setText("РЕЖИМ ПАНИКИ");emergency.setTextColor(Color.WHITE);emergency.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(215,40,62)));emergency.setOnClickListener(v->panic());offline.addView(emergency);TextView warning=new TextView(this);warning.setText("Экстренно очистит вход и откроет системное удаление приложения. Подтвердите удаление в Android.");warning.setTextColor(Color.rgb(255,143,155));warning.setTextSize(14);warning.setGravity(Gravity.CENTER);offline.addView(warning);root.addView(offline,new FrameLayout.LayoutParams(-1,-1));}offline.setVisibility(View.VISIBLE);}
    private void handleBack(){if(panicked)return;if(trusted())web.evaluateJavascript("window.__antiTBBack?window.__antiTBBack():false",value->{if(!"true".equals(value)){if(web.canGoBack())web.goBack();else finish();}});else if(web.canGoBack())web.goBack();else finish();}
    @Override public void onBackPressed(){handleBack();}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(updater!=null&&updater.activityResult(request,result))return;if(request==FILE_PICKER&&chooser!=null){chooser.onReceiveValue(result==RESULT_OK&&data!=null&&data.getData()!=null?new Uri[]{data.getData()}:null);chooser=null;}}

    final class Bridge {
        @JavascriptInterface public String getState(){try{return new JSONObject().put("android",true).put("version",BuildConfig.VERSION_NAME).put("version_code",BuildConfig.VERSION_CODE).put("installation_id",Vault.prefs(MainActivity.this).getString("installation",""))
            .put("location_enabled",consent()).put("precise",precise()).put("notifications_enabled",Notifier.allowed(MainActivity.this)).put("navigation_supported",true).put("navigation",NavigationService.state()).put("update",updater.state()).toString();}catch(Exception e){return "{}";}}
        @JavascriptInterface public void startNavigation(String payload){runOnUiThread(()->beginNavigation(payload));}
        @JavascriptInterface public void stopNavigation(){runOnUiThread(()->{if(trusted()){pendingNavigation=null;NavigationService.stop(MainActivity.this);}});}
        @JavascriptInterface public void updateNavigationOptions(String value){if(value==null||value.length()>4096)return;runOnUiThread(()->{if(trusted())NavigationService.updateOptions(value);});}
        @JavascriptInterface public void openDownloadPage(){runOnUiThread(()->{if(trusted())try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(Api.BASE+"/download.html")));}catch(ActivityNotFoundException ignored){}});}
        @JavascriptInterface public void installUpdate(){runOnUiThread(()->{if(!panicked&&foreground&&trusted())updater.install();});}
        @JavascriptInterface public void onAuthenticated(){runOnUiThread(()->{if(trusted())authenticated();});}
        @JavascriptInterface public void requestLocation(String id){if(id==null||!id.matches("[A-Za-z0-9_-]{8,80}"))return;runOnUiThread(()->{if(trusted())reportLocation(id);});}
        @JavascriptInterface public void configureLocation(){runOnUiThread(()->{if(!trusted())return;if(consent())new AlertDialog.Builder(MainActivity.this).setTitle("Геолокация включена").setMessage("Обычные уведомления используют геолокацию при открытом приложении. Начатая поездка может продолжать сопровождение в фоне. Здесь можно остановить всю передачу.").setPositiveButton("Остановить",(d,w)->{Vault.prefs(MainActivity.this).edit().putBoolean("geo_consent",false).apply();geo.cancel();NavigationService.stop(MainActivity.this);pendingNavigation=null;syncConsent(false,()->notifyState());}).setNegativeButton("Назад",null).show();else askLocation();});}
        @JavascriptInterface public void stopLocation(){runOnUiThread(()->{if(!trusted())return;Vault.prefs(MainActivity.this).edit().putBoolean("geo_consent",false).apply();geo.cancel();NavigationService.stop(MainActivity.this);pendingNavigation=null;syncConsent(false,()->notifyState());});}
        @JavascriptInterface public void notificationSettings(){runOnUiThread(()->{if(trusted())startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));});}
        @JavascriptInterface public void copyText(String text){if(text==null||text.length()>4096)return;runOnUiThread(()->{if(trusted())((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Первая помощь",text));});}
        @JavascriptInterface public void panic(){runOnUiThread(()->{if(trusted())MainActivity.this.panic();});}
        @JavascriptInterface public void logout(){runOnUiThread(()->{if(trusted())logoutNative();});}
    }
}
