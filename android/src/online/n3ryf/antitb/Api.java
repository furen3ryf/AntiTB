package online.n3ryf.antitb;

import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;

final class Api {
    static final String VERSION="1.0.1";
    static final String BASE="https://zcp.n3ryf.online";
    static final String CHANNEL="https://t.me/gdezcp";
    static final class Failure extends Exception {
        final int status;final String code;
        Failure(int status,String code,String message){super(message);this.status=status;this.code=code;}
    }
    static JSONObject request(String method,String path,JSONObject body,String bearer,String cookie,String csrf) throws Exception {
        if(!path.startsWith("/api/"))throw new IllegalArgumentException("API path required");
        HttpURLConnection connection=(HttpURLConnection)new URL(BASE+path).openConnection();
        connection.setRequestMethod(method);connection.setConnectTimeout(15000);connection.setReadTimeout(25000);connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept","application/json");connection.setRequestProperty("User-Agent","AntiTB-Android/"+VERSION);
        if(bearer!=null&&!bearer.isEmpty())connection.setRequestProperty("Authorization","Bearer "+bearer);
        if(cookie!=null&&!cookie.isEmpty())connection.setRequestProperty("Cookie",cookie);
        if(csrf!=null){connection.setRequestProperty("X-CSRF-Token",csrf);connection.setRequestProperty("Origin",BASE);}
        if(body!=null){connection.setDoOutput(true);connection.setRequestProperty("Content-Type","application/json; charset=utf-8");try(OutputStream out=connection.getOutputStream()){out.write(body.toString().getBytes("UTF-8"));}}
        int status=connection.getResponseCode();InputStream stream=status>=400?connection.getErrorStream():connection.getInputStream();
        ByteArrayOutputStream output=new ByteArrayOutputStream();if(stream!=null)try(InputStream in=stream){byte[] buffer=new byte[4096];int n;while((n=in.read(buffer))!=-1){if(output.size()+n>1024*1024)throw new IOException("Response too large");output.write(buffer,0,n);}}
        connection.disconnect();JSONObject value=new JSONObject(new String(output.toByteArray(),"UTF-8"));
        if(status<200||status>=300)throw new Failure(status,value.optString("code"),value.optString("error","Ошибка сервера"));return value;
    }
    static JSONObject nativeCall(android.content.Context c,String method,String path,JSONObject body) throws Exception {
        String token=Vault.token(c);if(token.isEmpty())throw new Failure(401,"unauthorized","Сначала войдите через бота");return request(method,path,body,token,null,null);
    }
}
