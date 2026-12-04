package online.n3ryf.antitb;

import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class Api {
    static final String BASE=UpdatePolicy.ORIGIN;
    static final String CHANNEL="https://t.me/gdezcp";
    static final class Failure extends Exception {
        final int status;final String code;
        Failure(int status,String code,String message){super(message);this.status=status;this.code=code;}
    }
    static JSONObject request(String method,String path,JSONObject body,String bearer,String cookie,String csrf) throws Exception {
        return request(method,path,body,bearer,cookie,csrf,null);
    }
    private static JSONObject request(String method,String path,JSONObject body,String bearer,String cookie,String csrf,List<String> responseCookies) throws Exception {
        if(!path.startsWith("/api/"))throw new IllegalArgumentException("API path required");
        HttpURLConnection connection=(HttpURLConnection)new URL(BASE+path).openConnection();
        try{
        connection.setRequestMethod(method);connection.setConnectTimeout(15000);connection.setReadTimeout(25000);connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept","application/json");connection.setRequestProperty("User-Agent","AntiTB-Android/"+BuildConfig.VERSION_NAME);
        if(bearer!=null&&!bearer.isEmpty())connection.setRequestProperty("Authorization","Bearer "+bearer);
        if(cookie!=null&&!cookie.isEmpty())connection.setRequestProperty("Cookie",cookie);
        if(csrf!=null){connection.setRequestProperty("X-CSRF-Token",csrf);connection.setRequestProperty("Origin",BASE);}
        if(body!=null){connection.setDoOutput(true);connection.setRequestProperty("Content-Type","application/json; charset=utf-8");try(OutputStream out=connection.getOutputStream()){out.write(body.toString().getBytes("UTF-8"));}}
        int status=connection.getResponseCode();InputStream stream=status>=400?connection.getErrorStream():connection.getInputStream();
        ByteArrayOutputStream output=new ByteArrayOutputStream();if(stream!=null)try(InputStream in=stream){byte[] buffer=new byte[4096];int n;while((n=in.read(buffer))!=-1){if(output.size()+n>1024*1024)throw new IOException("Response too large");output.write(buffer,0,n);}}
        JSONObject value=new JSONObject(new String(output.toByteArray(),"UTF-8"));
        if(status<200||status>=300)throw new Failure(status,value.optString("code"),value.optString("error","Ошибка сервера"));
        if(responseCookies!=null)for(Map.Entry<String,List<String>> header:connection.getHeaderFields().entrySet())
            if(header.getKey()!=null&&header.getKey().equalsIgnoreCase("Set-Cookie"))responseCookies.addAll(header.getValue());
        return value;
        }finally{connection.disconnect();}
    }
    static String bootstrapSession(String token,String cookie) throws Exception {
        if(token==null||token.isEmpty())throw new Failure(401,"unauthorized","Войдите в приложение.");
        List<String> cookies=new ArrayList<>();request("POST","/api/android/session",new JSONObject(),token,cookie,null,cookies);
        for(String value:cookies){
            if(value==null||value.length()>4096||value.indexOf('\r')!=-1||value.indexOf('\n')!=-1)continue;
            String[] parts=value.split(";");
            if(!parts[0].matches("__Host-gdetb_device=[A-Za-z0-9_-]{20,200}"))continue;
            boolean secure=false,httpOnly=false,path=false,domain=false;
            for(int i=1;i<parts.length;i++){
                String attribute=parts[i].trim().toLowerCase(Locale.ROOT);
                if(attribute.equals("secure"))secure=true;else if(attribute.equals("httponly"))httpOnly=true;
                else if(attribute.equals("path=/"))path=true;else if(attribute.startsWith("domain="))domain=true;
            }
            if(secure&&httpOnly&&path&&!domain)return value;
        }
        throw new IOException("Native session cookie missing");
    }
    static JSONObject nativeCall(android.content.Context c,String method,String path,JSONObject body) throws Exception {
        String token=Vault.token(c);if(token.isEmpty())throw new Failure(401,"unauthorized","Сначала войдите через бота");return request(method,path,body,token,null,null);
    }
}
