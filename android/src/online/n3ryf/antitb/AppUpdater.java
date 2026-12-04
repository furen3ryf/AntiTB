package online.n3ryf.antitb;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import org.json.JSONObject;
import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Downloads start only from the fixed, zero-argument bridge action. */
final class AppUpdater {
    interface Host { boolean mayInstall(); void changed(); }
    private static final int UNKNOWN_SOURCES=401,INSTALL_APK=402;
    private final Activity activity;
    private final Host host;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final UpdatePolicy.Gate gate=new UpdatePolicy.Gate();
    private volatile String status="idle",error="",availableVersion="";
    private volatile long availableCode;
    private volatile HttpsURLConnection connection;
    private Future<?> task;
    private boolean destroyed,waitingPermission,leftForSettings,installerOpen,installRequested,restoredPermission;
    private File prepared;
    private UpdatePolicy.Release pending;
    private long pendingTicket,lastCheck;

    AppUpdater(Activity activity,Host host){this.activity=activity;this.host=host;if(!restorePermission())cleanupFiles();}

    private SharedPreferences savedUpdate(){return activity.getSharedPreferences("antitb_update",Context.MODE_PRIVATE);}

    private boolean restorePermission(){
        String saved=savedUpdate().getString("permission","");if(saved.isEmpty())return false;
        try{
            JSONObject json=new JSONObject(saved);
            if(!UpdatePolicy.permissionContinuationAllowed(json.getLong("requested_at"),System.currentTimeMillis(),BuildConfig.VERSION_CODE,json.getLong("installed_code")))throw new IOException("Expired update permission continuation");
            UpdatePolicy.Release release=new UpdatePolicy.Release(json.getString("version"),json.getLong("version_code"),json.getString("apk_url"),json.getString("sha256"),json.getLong("size"),json.getString("mandatory_after"));
            File apk=UpdateFileProvider.file(activity);
            if(!release.newerThan(BuildConfig.VERSION_CODE)||!apk.isFile()||apk.length()!=release.size)throw new IOException("Staged update unavailable");
            pending=release;prepared=apk;pendingTicket=gate.begin();installRequested=true;restoredPermission=true;
            availableVersion=release.version;availableCode=release.versionCode;status="ready";return true;
        }catch(Exception invalid){savedUpdate().edit().clear().commit();status="error";error="Не удалось восстановить обновление. Нажмите обновление, чтобы скачать заново.";return false;}
    }

    private boolean savePermission() throws Exception {
        JSONObject json=new JSONObject().put("requested_at",System.currentTimeMillis()).put("installed_code",BuildConfig.VERSION_CODE)
            .put("version",pending.version).put("version_code",pending.versionCode).put("apk_url",pending.url)
            .put("sha256",pending.sha256).put("size",pending.size).put("mandatory_after",pending.mandatoryAfter);
        return savedUpdate().edit().putString("permission",json.toString()).commit();
    }

    JSONObject state() throws Exception {
        return new JSONObject().put("status",status).put("error",error)
            .put("version",availableVersion).put("version_code",availableCode);
    }

    void check(){
        long now=SystemClock.elapsedRealtime();
        if(destroyed||!("idle".equals(status)||"available".equals(status)||"up_to_date".equals(status))||(lastCheck!=0&&now-lastCheck<60000))return;
        long ticket=gate.begin();if(ticket==0)return;lastCheck=now;
        installRequested=false;
        phase("checking","");task=worker.submit(()->run(ticket,false));
    }

    void install(){
        if(destroyed||!host.mayInstall())return;
        if("checking".equals(status)){if(installRequested)return;cancel();}
        long ticket=gate.begin();if(ticket==0)return;
        installRequested=true;
        phase("checking","");task=worker.submit(()->run(ticket,true));
    }

    private void run(long ticket,boolean install){
        File temporary=null;
        try{
            UpdatePolicy.Release release=fetch(ticket);ensureCurrent(ticket);
            ui(ticket,()->{availableVersion=release.version;availableCode=release.versionCode;});
            if(!release.newerThan(BuildConfig.VERSION_CODE)){finish(ticket,"up_to_date","");return;}
            if(!install){finish(ticket,"available","");return;}
            ui(ticket,()->phase("downloading",""));
            File directory=UpdateFileProvider.directory(activity);
            if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("Private update cache unavailable");
            temporary=new File(directory,"download-"+ticket+".part");
            download(ticket,release,temporary);ensureCurrent(ticket);ui(ticket,()->phase("verifying",""));
            verifyArchive(temporary,release);ensureCurrent(ticket);
            final File ready=UpdateFileProvider.file(activity);
            synchronized(this){
                ensureCurrent(ticket);
                if(ready.exists()&&!ready.delete())throw new IOException("Cannot replace staged update");
                if(!temporary.renameTo(ready))throw new IOException("Cannot stage update");
            }
            ui(ticket,()->{prepared=ready;pending=release;pendingTicket=ticket;phase("ready","");resume();});
        }catch(Exception invalid){fail(ticket,"Не удалось проверить обновление. Проверьте соединение и повторите.");}
        finally{if(temporary!=null)temporary.delete();}
    }

    private UpdatePolicy.Release fetch(long ticket) throws Exception {
        HttpsURLConnection call=open(UpdatePolicy.ORIGIN+"/api/app-release",ticket);
        try{
            call.setRequestProperty("Accept","application/json");
            if(call.getResponseCode()!=200)throw new IOException("Release manifest request failed");
            if(call.getContentLengthLong()>16384)throw new IOException("Manifest too large");
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=call.getInputStream()){
                byte[] buffer=new byte[2048];int n;
                while((n=in.read(buffer))!=-1){ensureCurrent(ticket);if(bytes.size()+n>16384)throw new IOException("Manifest too large");bytes.write(buffer,0,n);}
            }
            JSONObject json=new JSONObject(new String(bytes.toByteArray(),"UTF-8"));
            return new UpdatePolicy.Release(text(json,"version"),integer(json,"version_code"),text(json,"apk_url"),
                text(json,"sha256"),integer(json,"size"),text(json,"mandatory_after"));
        }finally{close(call);}
    }

    private static String text(JSONObject value,String name) throws Exception {
        Object raw=value.get(name);if(!(raw instanceof String))throw new IOException("Invalid manifest field");return (String)raw;
    }
    private static long integer(JSONObject value,String name) throws Exception {
        Object raw=value.get(name);if(!(raw instanceof Integer)&&!(raw instanceof Long))throw new IOException("Invalid manifest integer");return ((Number)raw).longValue();
    }

    private HttpsURLConnection open(String url,long ticket) throws Exception {
        ensureCurrent(ticket);
        HttpsURLConnection call=(HttpsURLConnection)new URL(url).openConnection();
        call.setInstanceFollowRedirects(false);call.setUseCaches(false);
        call.setConnectTimeout(15000);call.setReadTimeout(25000);call.setRequestMethod("GET");
        call.setRequestProperty("User-Agent","AntiTB-Android/"+BuildConfig.VERSION_NAME);
        call.setRequestProperty("Accept-Encoding","identity");call.setRequestProperty("Cache-Control","no-cache");
        synchronized(this){try{ensureCurrent(ticket);}catch(Exception canceled){call.disconnect();throw canceled;}connection=call;}
        return call;
    }
    private void close(HttpsURLConnection call){synchronized(this){if(connection==call)connection=null;}call.disconnect();}

    private void download(long ticket,UpdatePolicy.Release release,File target) throws Exception {
        HttpsURLConnection call=open(release.url,ticket);
        try{
            // Redirects, partial responses and transformed payloads are never APK candidates.
            if(call.getResponseCode()!=200)throw new IOException("APK request failed or redirected");
            long length=call.getContentLengthLong();
            if(length!=-1&&length!=release.size)throw new IOException("APK length mismatch");
            String encoding=call.getContentEncoding();
            if(encoding!=null&&!"identity".equalsIgnoreCase(encoding))throw new IOException("Encoded APK response");
            ensureCurrent(ticket);
            try(InputStream in=call.getInputStream();FileOutputStream out=new FileOutputStream(target)){
                UpdatePolicy.copyVerified(in,out,release,()->!gate.current(ticket));out.getFD().sync();
            }
        }finally{close(call);}
    }

    private void verifyArchive(File apk,UpdatePolicy.Release release) throws Exception {
        PackageManager manager=activity.getPackageManager();
        int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        PackageInfo installed=manager.getPackageInfo(activity.getPackageName(),flags);
        PackageInfo candidate=manager.getPackageArchiveInfo(apk.getAbsolutePath(),flags);
        if(candidate==null)throw new IOException("Invalid APK archive");
        long current=Build.VERSION.SDK_INT>=28?installed.getLongVersionCode():installed.versionCode;
        long next=Build.VERSION.SDK_INT>=28?candidate.getLongVersionCode():candidate.versionCode;
        UpdatePolicy.verifyArchive(release,current,installed.packageName,candidate.packageName,next,candidate.versionName,signatures(installed),signatures(candidate));
    }
    private static byte[][] signatures(PackageInfo info) throws IOException {
        Signature[] values;
        if(Build.VERSION.SDK_INT>=28){if(info.signingInfo==null)throw new IOException("Missing APK signer");values=info.signingInfo.getApkContentsSigners();}
        else values=info.signatures;
        if(values==null||values.length==0)throw new IOException("Missing APK signer");
        byte[][] result=new byte[values.length][];
        for(int i=0;i<values.length;i++){if(values[i]==null)throw new IOException("Missing APK signer");result[i]=values[i].toByteArray();}
        return result;
    }

    void paused(){if(waitingPermission)leftForSettings=true;}

    void resume(){
        if(destroyed||!host.mayInstall())return;
        if(restoredPermission){restoredPermission=false;permissionResult();return;}
        if(waitingPermission){if(leftForSettings)permissionReturned();return;}
        if(!"ready".equals(status))return;
        if(prepared==null||installerOpen||!gate.current(pendingTicket))return;
        if(!activity.getPackageManager().canRequestPackageInstalls()){
            try{
                if(!savePermission())throw new IOException("Cannot save permission continuation");
                waitingPermission=true;leftForSettings=false;phase("permission","");
                activity.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+activity.getPackageName())),UNKNOWN_SOURCES);
            }
            catch(Exception unavailable){waitingPermission=false;fail(pendingTicket,"Не удалось открыть разрешение установки. Проверьте настройки Android.");}
        }else continueInstall();
    }

    private void permissionReturned(){
        if(!waitingPermission)return;waitingPermission=false;leftForSettings=false;
        permissionResult();
    }

    private void permissionResult(){
        if(!gate.current(pendingTicket))return;
        if(!activity.getPackageManager().canRequestPackageInstalls()){
            fail(pendingTicket,"Установка не разрешена. Нажмите обновление ещё раз, чтобы повторить.");return;
        }
        continueInstall();
    }

    private void continueInstall(){
        final long ticket=pendingTicket;final File apk=prepared;final UpdatePolicy.Release release=pending;
        phase("verifying","");
        task=worker.submit(()->{
            try{
                ensureCurrent(ticket);
                try(InputStream in=new FileInputStream(apk)){
                    UpdatePolicy.copyVerified(in,new OutputStream(){@Override public void write(int b){}@Override public void write(byte[] b,int off,int len){}},release,()->!gate.current(ticket));
                }
                verifyArchive(apk,release);ui(ticket,()->launchInstaller(ticket));
            }catch(Exception invalid){fail(ticket,"Файл обновления не прошёл проверку. Нажмите обновление, чтобы скачать заново.");}
        });
    }

    private void launchInstaller(long ticket){
        if(!host.mayInstall()){phase("ready","");return;}
        if(!activity.getPackageManager().canRequestPackageInstalls()){
            fail(ticket,"Android не разрешил установку обновления.");return;
        }
        savedUpdate().edit().clear().commit();
        Uri uri=UpdateFileProvider.uri(activity);
        Intent intent=new Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri,UpdateFileProvider.MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT,true);
        intent.setClipData(ClipData.newRawUri("AntiTB update",uri));
        installerOpen=true;phase("installing","");
        try{activity.startActivityForResult(intent,INSTALL_APK);}
        catch(Exception unavailable){installerOpen=false;fail(ticket,"Не удалось открыть установщик Android. Повторите обновление.");}
    }

    boolean activityResult(int request,int result){
        if(request==UNKNOWN_SOURCES){permissionReturned();return true;}
        if(request!=INSTALL_APK)return false;
        if(installerOpen){installerOpen=false;long ticket=pendingTicket;clearPrepared();cleanupFiles();finish(ticket,result==Activity.RESULT_OK?"installed":"canceled","");}
        return true;
    }

    private void ui(long ticket,Runnable action){activity.runOnUiThread(()->{if(!destroyed&&gate.current(ticket))action.run();});}
    private void ensureCurrent(long ticket) throws IOException {if(!gate.current(ticket)||Thread.currentThread().isInterrupted())throw new IOException("Update canceled");}
    private void phase(String next,String message){status=next;error=message;activity.runOnUiThread(()->{if(!destroyed)host.changed();});}
    private void finish(long ticket,String next,String message){ui(ticket,()->{if(gate.complete(ticket)){installRequested=false;phase(next,message);}});}
    private void fail(long ticket,String message){ui(ticket,()->{clearPrepared();cleanupFiles();if(gate.complete(ticket)){installRequested=false;phase("error",message);}});}

    private void clearPrepared(){
        waitingPermission=false;leftForSettings=false;installerOpen=false;restoredPermission=false;prepared=null;pending=null;pendingTicket=0;
        savedUpdate().edit().clear().commit();
        activity.revokeUriPermission(UpdateFileProvider.uri(activity),Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }
    private void cleanupFiles(){
        File directory=UpdateFileProvider.directory(activity);File[] files=directory.listFiles();if(files==null)return;
        for(File file:files)if(file.isFile()&&(file.getName().endsWith(".part")||file.getName().equals("release.apk")))file.delete();
    }
    synchronized void cancel(){
        gate.cancel();if(task!=null){task.cancel(true);task=null;}
        installRequested=false;
        HttpsURLConnection active=connection;connection=null;if(active!=null)active.disconnect();
        clearPrepared();cleanupFiles();phase("canceled","");
    }
    void destroy(boolean preservePermission){
        if(preservePermission&&(waitingPermission||restoredPermission||installerOpen)){
            destroyed=true;gate.cancel();if(task!=null)task.cancel(true);
            HttpsURLConnection active=connection;connection=null;if(active!=null)active.disconnect();
        }else{cancel();destroyed=true;}
        worker.shutdownNow();
    }
}
