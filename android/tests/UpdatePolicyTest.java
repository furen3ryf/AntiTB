package online.n3ryf.antitb;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

/** Host-JDK tests of the exact policy used by the native updater; no Android mocks. */
public final class UpdatePolicyTest {
    private static int assertions;
    private static final String HASH="ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String DEADLINE="2026-12-04T00:00:00+03:00";
    private interface Checked { void run() throws Exception; }
    private static void check(boolean value,String message){assertions++;if(!value)throw new AssertionError(message);}
    private static void rejects(Checked task,String message) throws Exception {
        assertions++;try{task.run();}catch(IllegalArgumentException|IOException expected){return;}throw new AssertionError(message);
    }
    private static UpdatePolicy.Release release(){return new UpdatePolicy.Release("1.1.0",3,"https://ozxyr.cc/downloads/AntiTB-1.1.0.apk",HASH,3,DEADLINE);}
    public static void main(String[] args) throws Exception {
        // Removing origin validation would let an external page invoke the privileged bridge.
        check(UpdatePolicy.trustedOrigin("https://ozxyr.cc/map#station=17"),"new HTTPS origin is trusted");
        check(UpdatePolicy.trustedOrigin("https://ozxyr.cc:443/"),"standard explicit HTTPS port is trusted");
        for(String url:new String[]{null,"","https://zcp.n3ryf.online/","http://ozxyr.cc/","https://ozxyr.cc.evil/","https://ozxyr.cc@evil/","https://evil@ozxyr.cc/","https://ozxyr.cc:444/","https://ozxyr.cc./","file:///ozxyr.cc","https://ozxyr.cc\\@evil/"})
            check(!UpdatePolicy.trustedOrigin(url),"untrusted origin rejected: "+url);

        // A manifest may identify only the canonical versioned download on the new host.
        check(release().newerThan(2),"code 3 updates historical code 2");
        check(!release().newerThan(3),"installed version is not offered again");
        check(!release().newerThan(4),"manifest cannot offer a downgrade");
        for(String url:new String[]{"http://ozxyr.cc/downloads/AntiTB-1.1.0.apk","https://evil/downloads/AntiTB-1.1.0.apk","https://ozxyr.cc/downloads/AntiTB.apk","https://ozxyr.cc/downloads/AntiTB-1.0.0.apk","https://ozxyr.cc/downloads/../AntiTB-1.1.0.apk","https://ozxyr.cc/downloads/%41ntiTB-1.1.0.apk","https://ozxyr.cc/downloads/AntiTB-1.1.0.apk?url=https://evil","https://ozxyr.cc/downloads/AntiTB-1.1.0.apk#x","https://evil@ozxyr.cc/downloads/AntiTB-1.1.0.apk"})
            rejects(()->new UpdatePolicy.Release("1.1.0",3,url,HASH,3,DEADLINE),"unsafe APK URL accepted: "+url);
        for(String version:new String[]{"../evil","1.1","01.1.0","1.1.0-beta","1.1.0.apk","1.1.0/"})
            rejects(()->new UpdatePolicy.Release(version,3,"https://ozxyr.cc/downloads/AntiTB-"+version+".apk",HASH,3,DEADLINE),"unsafe version accepted");
        for(long size:new long[]{-1,0,33554433L,Long.MAX_VALUE})
            rejects(()->new UpdatePolicy.Release("1.1.0",3,"https://ozxyr.cc/downloads/AntiTB-1.1.0.apk",HASH,size,DEADLINE),"APK size bound not enforced");
        for(String hash:new String[]{"",HASH.substring(1),HASH+"0",HASH.replace('a','g')})
            rejects(()->new UpdatePolicy.Release("1.1.0",3,"https://ozxyr.cc/downloads/AntiTB-1.1.0.apk",hash,3,DEADLINE),"invalid SHA-256 accepted");
        for(long code:new long[]{0,-1,2147483648L})
            rejects(()->new UpdatePolicy.Release("1.1.0",code,"https://ozxyr.cc/downloads/AntiTB-1.1.0.apk",HASH,3,DEADLINE),"invalid version code accepted");
        rejects(()->new UpdatePolicy.Release("1.1.0",3,"https://ozxyr.cc/downloads/AntiTB-1.1.0.apk",HASH,3,"2026-12-04"),"ambiguous cutoff accepted");

        // A missing hash/size/cancellation branch must fail before an installer can see the bytes.
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        UpdatePolicy.copyVerified(new ByteArrayInputStream(new byte[]{97,98,99}),out,release(),()->false);
        check(Arrays.equals(new byte[]{97,98,99},out.toByteArray()),"verified APK bytes preserved");
        rejects(()->UpdatePolicy.copyVerified(new ByteArrayInputStream(new byte[]{97,98}),new ByteArrayOutputStream(),release(),()->false),"truncated download accepted");
        rejects(()->UpdatePolicy.copyVerified(new ByteArrayInputStream(new byte[]{97,98,100}),new ByteArrayOutputStream(),release(),()->false),"changed bytes accepted");
        ByteArrayOutputStream oversized=new ByteArrayOutputStream();
        rejects(()->UpdatePolicy.copyVerified(new ByteArrayInputStream(new byte[]{97,98,99,100}),oversized,release(),()->false),"oversized stream accepted");
        check(oversized.size()<=3,"unbounded bytes were written");
        ByteArrayOutputStream canceled=new ByteArrayOutputStream();
        rejects(()->UpdatePolicy.copyVerified(new ByteArrayInputStream(new byte[]{97,98,99}),canceled,release(),()->true),"cancelled download accepted");
        check(canceled.size()==0,"download continued after cancel");

        // Wrong packages, signer sets or manifest identities must never reach Android's installer.
        byte[][] signer={{1,2,3}};
        UpdatePolicy.verifyArchive(release(),2,"online.n3ryf.antitb","online.n3ryf.antitb",3,"1.1.0",signer,new byte[][]{{1,2,3}});
        rejects(()->UpdatePolicy.verifyArchive(release(),3,"online.n3ryf.antitb","online.n3ryf.antitb",3,"1.1.0",signer,signer),"same-version APK accepted");
        rejects(()->UpdatePolicy.verifyArchive(release(),4,"online.n3ryf.antitb","online.n3ryf.antitb",3,"1.1.0",signer,signer),"downgrade APK accepted");
        rejects(()->UpdatePolicy.verifyArchive(release(),2,"online.n3ryf.antitb","other.package",3,"1.1.0",signer,signer),"different package accepted");
        rejects(()->UpdatePolicy.verifyArchive(release(),2,"online.n3ryf.antitb","online.n3ryf.antitb",4,"1.1.0",signer,signer),"manifest code mismatch accepted");
        rejects(()->UpdatePolicy.verifyArchive(release(),2,"online.n3ryf.antitb","online.n3ryf.antitb",3,"1.1.1",signer,signer),"manifest name mismatch accepted");
        for(byte[][] wrong:new byte[][][]{null,new byte[0][],{{9,8,7}},{{1,2,3},{9,8,7}},{{1,2,3},{1,2,3}}})
            rejects(()->UpdatePolicy.verifyArchive(release(),2,"online.n3ryf.antitb","online.n3ryf.antitb",3,"1.1.0",signer,wrong),"untrusted signer set accepted");
        UpdatePolicy.verifyArchive(release(),2,"online.n3ryf.antitb","online.n3ryf.antitb",3,"1.1.0",new byte[][]{{1},{2}},new byte[][]{{2},{1}});

        // A second click cannot race a download; callbacks canceled by logout cannot win later.
        UpdatePolicy.Gate gate=new UpdatePolicy.Gate();long first=gate.begin();
        check(first!=0&&gate.current(first),"first update did not start");
        check(gate.begin()==0,"duplicate update started");
        gate.cancel();check(!gate.current(first),"logout did not invalidate operation");
        long second=gate.begin();check(second!=0&&second!=first,"new attempt reused stale operation");
        check(!gate.complete(first)&&gate.current(second),"stale callback ended newer operation");
        check(gate.complete(second)&&gate.begin()!=0,"completed update blocks retry");
        // Settings continuation expires and cannot survive installing another build.
        check(UpdatePolicy.permissionContinuationAllowed(1000,1001,3,3),"valid Settings return lost authorization");
        check(UpdatePolicy.permissionContinuationAllowed(1000,1801000,3,3),"continuation expires too early");
        check(!UpdatePolicy.permissionContinuationAllowed(1000,1801001,3,3),"expired Settings authorization reused");
        check(!UpdatePolicy.permissionContinuationAllowed(1000,999,3,3),"clock rollback reused authorization");
        check(!UpdatePolicy.permissionContinuationAllowed(1000,1001,3,2),"different installed version reused authorization");
        check(!UpdatePolicy.permissionContinuationAllowed(0,1001,3,3),"missing authorization resumed an install");
        // A logout serialized against a token/job commit must leave no restored credentials.
        UpdatePolicy.Gate auth=new UpdatePolicy.Gate();StringBuilder effects=new StringBuilder();long authTicket=auth.begin();
        check(auth.commit(authTicket,()->effects.append("saved")),"current auth commit did not run");
        auth.cancel();effects.setLength(0);
        check(!auth.commit(authTicket,()->effects.append("saved")),"stale enrollment response committed after logout");
        check(effects.length()==0,"logout was undone by a late token/job commit");
        long fresh=auth.begin();check(auth.commit(fresh,()->effects.append("new"))&&effects.toString().equals("new"),"new login was blocked after logout");
        System.out.println("UpdatePolicy: "+assertions+" assertions passed");
    }
}
