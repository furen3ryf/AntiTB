package online.n3ryf.antitb;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

final class UpdatePolicy {
    static final String ORIGIN="https://ozxyr.cc";
    static final long MAX_APK_BYTES=32L*1024*1024;
    interface Cancellation { boolean canceled(); }
    interface Commit { void run() throws Exception; }
    static boolean permissionContinuationAllowed(long started,long now,long installed,long savedInstalled){
        return started>0&&now>=started&&now-started<=30*60*1000L&&installed>0&&installed==savedInstalled;
    }
    private UpdatePolicy(){}
    static boolean trustedOrigin(String value){
        try{
            URI uri=new URI(value);
            return "https".equals(uri.getScheme())&&"ozxyr.cc".equals(uri.getHost())&&uri.getRawUserInfo()==null
                &&(uri.getPort()==-1||uri.getPort()==443);
        }catch(Exception invalid){return false;}
    }
    static final class Release {
        final String version,url,sha256,mandatoryAfter;final long versionCode,size;
        Release(String version,long versionCode,String url,String sha256,long size,String mandatoryAfter){
            if(version==null||!version.matches("(?:0|[1-9][0-9]{0,8})\\.(?:0|[1-9][0-9]{0,8})\\.(?:0|[1-9][0-9]{0,8})"))throw new IllegalArgumentException("Invalid release version");
            if(versionCode<=0||versionCode>Integer.MAX_VALUE)throw new IllegalArgumentException("Invalid release code");
            if(size<=0||size>MAX_APK_BYTES)throw new IllegalArgumentException("Invalid APK size");
            if(sha256==null||!sha256.matches("[a-fA-F0-9]{64}"))throw new IllegalArgumentException("Invalid SHA-256");
            try{
                URI uri=new URI(url);
                if(!trustedOrigin(url)||!uri.getRawPath().equals("/downloads/AntiTB-"+version+".apk")||uri.getRawQuery()!=null||uri.getRawFragment()!=null)
                    throw new IllegalArgumentException("Invalid APK URL");
                OffsetDateTime.parse(mandatoryAfter);
            }catch(Exception invalid){throw new IllegalArgumentException("Invalid release URL or cutoff",invalid);}
            this.version=version;this.versionCode=versionCode;this.url=url;this.sha256=sha256.toLowerCase(Locale.ROOT);this.size=size;this.mandatoryAfter=mandatoryAfter;
        }
        boolean newerThan(long installed){return versionCode>installed;}
    }
    static void copyVerified(InputStream in,OutputStream out,Release release,Cancellation cancellation) throws IOException {
        final MessageDigest digest;
        try{digest=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new IOException(impossible);}
        long total=0;byte[] buffer=new byte[16384];
        while(true){
            if(cancellation.canceled()||Thread.currentThread().isInterrupted())throw new IOException("Update canceled");
            int n=in.read(buffer);if(n<0)break;if(n==0)continue;
            if(n>release.size-total||n>MAX_APK_BYTES-total)throw new IOException("APK exceeds declared size");
            digest.update(buffer,0,n);out.write(buffer,0,n);total+=n;
        }
        if(cancellation.canceled()||Thread.currentThread().isInterrupted())throw new IOException("Update canceled");
        if(total!=release.size)throw new IOException("Incomplete APK");
        if(!hex(digest.digest()).equals(release.sha256))throw new IOException("APK hash mismatch");
        out.flush();
    }
    static void verifyArchive(Release release,long installed,String expectedPackage,String actualPackage,long code,String version,byte[][] installedSigners,byte[][] archiveSigners){
        if(!release.newerThan(installed)||code!=release.versionCode||code<=installed)throw new IllegalArgumentException("APK version mismatch or downgrade");
        if(expectedPackage==null||!expectedPackage.equals(actualPackage)||!release.version.equals(version))throw new IllegalArgumentException("APK identity mismatch");
        if(!signers(installedSigners).equals(signers(archiveSigners)))throw new IllegalArgumentException("APK signer mismatch");
    }
    private static Set<String> signers(byte[][] signatures){
        if(signatures==null||signatures.length==0)throw new IllegalArgumentException("Missing signing identity");
        Set<String> result=new TreeSet<>();
        for(byte[] certificate:signatures){
            if(certificate==null||certificate.length==0||!result.add(hex(certificate)))throw new IllegalArgumentException("Invalid signing identity");
        }
        return result;
    }
    private static String hex(byte[] bytes){char[] digits="0123456789abcdef".toCharArray(),result=new char[bytes.length*2];for(int i=0;i<bytes.length;i++){int b=bytes[i]&255;result[i*2]=digits[b>>>4];result[i*2+1]=digits[b&15];}return new String(result);}
    static final class Gate {
        private long sequence,active;
        synchronized long begin(){if(active!=0)return 0;active=++sequence;return active;}
        synchronized boolean current(long id){return id!=0&&active==id;}
        synchronized void cancel(){active=0;sequence++;}
        synchronized boolean complete(long id){if(!current(id))return false;active=0;return true;}
        synchronized boolean commit(long id,Commit action) throws Exception {if(!current(id))return false;action.run();return true;}
    }
}
