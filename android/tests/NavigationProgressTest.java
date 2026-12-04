package online.n3ryf.antitb;
import java.util.Arrays;
final class NavigationProgressTest {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        NavigationProgress.Leg l=new NavigationProgress.Leg();l.kind="train";l.number="6001";l.from=l.fromShort="A";l.to=l.toShort="B";l.fromLat=55;l.fromLon=37;l.toLat=55.1;l.toLon=37;l.departure=100;
        NavigationProgress n=new NavigationProgress(Arrays.asList(l));
        check(n.step(55.1,37,20,500).isEmpty(),"did not board but warned of an exit");
        check(n.step(55,37,20,90).get(0).kind.equals("boarding"),"boarding missing");
        check(n.step(55.087,37,20,800).get(0).kind.equals("approach"),"approach missing");
        check(n.step(55.088,37,20,810).isEmpty(),"duplicate approach");
        check(n.step(55.1,37,1000,900).isEmpty()&&!n.complete(),"poor location advanced route");
        check(n.step(55.1,37,20,900).get(0).kind.equals("arrival")&&n.complete(),"arrival missing");
        System.out.println("Navigation progress tests passed.");
    }
}
