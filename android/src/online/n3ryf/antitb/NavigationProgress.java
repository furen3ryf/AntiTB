package online.n3ryf.antitb;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Location-driven guidance. No Android or network dependency. */
final class NavigationProgress {
    static final class Leg {
        String kind,number,from,to,fromShort,toShort;double fromLat,fromLon,toLat,toLon,departure;int minutes;
        String from(boolean shortNames){return shortNames?fromShort:from;}
        String to(boolean shortNames){return shortNames?toShort:to;}
    }
    static final class Event {final String kind,text;Event(String kind,String text){this.kind=kind;this.text=text;}}
    final List<Leg> legs;final Set<String> spoken=new HashSet<>();int index;boolean boarded,shortNames=true;
    NavigationProgress(List<Leg> legs){this.legs=legs;}
    boolean complete(){return index>=legs.size();}
    private void emit(List<Event> result,String kind,String text){if(spoken.add(kind+"_"+index))result.add(new Event(kind,text));}
    static double distance(double lat,double lon,double lat2,double lon2){double a=Math.toRadians(lat2-lat),b=Math.toRadians(lon2-lon);double h=Math.sin(a/2)*Math.sin(a/2)+Math.cos(Math.toRadians(lat))*Math.cos(Math.toRadians(lat2))*Math.sin(b/2)*Math.sin(b/2);return 6371000*2*Math.atan2(Math.sqrt(h),Math.sqrt(Math.max(0,1-h)));}
    List<Event> step(double lat,double lon,double accuracy,double now){
        List<Event> result=new ArrayList<>();if(complete()||!Double.isFinite(accuracy)||accuracy<=0||accuracy>300||!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)return result;
        Leg l=legs.get(index);double from=distance(lat,lon,l.fromLat,l.fromLon),to=distance(lat,lon,l.toLat,l.toLon);
        if("walk".equals(l.kind)){
            Leg ride=index+1<legs.size()?legs.get(index+1):null;
            emit(result,"transfer","Перейдите со станции "+l.from(shortNames)+" на станцию "+l.to(shortNames)+". Примерно "+l.minutes+" минут пешком."+(ride==null?"":" Затем электричка номер "+ride.number+", в направлении "+ride.to(shortNames)+". Ожидание примерно "+Math.max(0,(int)Math.ceil((ride.departure-now)/60))+" минут."));
            if(to<=250){index++;boarded=false;}
        }else{
            if(from<=600){boarded=true;emit(result,"boarding","На станции "+l.from(shortNames)+" электричка номер "+l.number+", в направлении "+l.to(shortNames)+". "+(l.departure>now?"Отправление через "+(int)Math.ceil((l.departure-now)/60)+" минут.":"Проверьте отправление поезда на табло."));}
            if(boarded&&from>Math.min(400,distance(l.fromLat,l.fromLon,l.toLat,l.toLon)*.4)&&now>=l.departure-60){
                if(to<=1800)emit(result,"approach","Скоро ваша станция "+l.to(shortNames)+". Подготовьтесь к выходу.");
                if(to<=Math.max(150,Math.min(350,accuracy+100))){emit(result,"arrival","Ваша станция "+l.to(shortNames)+"."+(index==legs.size()-1?" Поездка завершена.":""));index++;boarded=false;
                    if(!complete()&&"train".equals(legs.get(index).kind)){Leg ride=legs.get(index);result.add(new Event("transfer","Пересадка на этой станции. Электричка номер "+ride.number+", в направлении "+ride.to(shortNames)+". Ожидание примерно "+Math.max(0,(int)Math.ceil((ride.departure-now)/60))+" минут."));}
                }
            }
        }
        return result;
    }
}
