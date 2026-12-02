package com.alphashare;
import java.util.*;

/** Simulates the Sony Wi-Fi / Wi-Fi Direct services with a virtual clock. */
public class DirectStarterTest {
 static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}

 public static class FakeConfig {
  final int id; final String ssid,key; FakeConfig(int id,String ssid,String key){this.id=id;this.ssid=ssid;this.key=key;}
  public int getNetworkId(){return id;} public String getSsid(){return "\""+ssid+"\"";} public String getPreSharedKey(){return "\""+key+"\"";}
 }

 /** Fake camera: Wi-Fi takes wifiDelay to turn on; Direct requests made before Wi-Fi is on are ignored (cold boot). */
 static class World implements DirectStarter.Platform {
  long now=0; final TreeMap<Long,List<Runnable>> timers=new TreeMap<Long,List<Runnable>>();
  int wifi=1,airplane=0; long wifiDelay=4000; boolean wifiStuck,unstickOnOff; final Fake direct=new Fake(this);
  String ssid,key,failure; int progress;
  public long now(){return now;}
  public int wifiState(){return wifi;}
  public int airplaneMode(){return airplane;}
  public boolean setWifiEnabled(boolean on){if(wifiStuck&&unstickOnOff&&!on){wifiStuck=false;wifi=1;return true;}if(wifiStuck)return true;if(on&&wifi!=3){wifi=2;at(wifiDelay,new Runnable(){public void run(){wifi=3;}});}return true;}
  public void post(Runnable r,long d){at(d,r);}
  public void progress(){progress++;}
  public void ready(String s,String k){ssid=s;key=k;}
  public void failed(String m){failure=m;}
  public String tr(String j,String e){return e;}
  void at(long delay,Runnable r){long t=now+Math.max(0,delay);List<Runnable> l=timers.get(t);if(l==null)timers.put(t,l=new ArrayList<Runnable>());l.add(r);}
  /** Runs timers until the starter finishes or the limit is reached. */
  void run(DirectStarter s,long limit){while(!timers.isEmpty()&&now<=limit&&!s.finished()){Map.Entry<Long,List<Runnable>> e=timers.pollFirstEntry();now=e.getKey();for(Runnable r:e.getValue())r.run();}}
 }

 public static final class Fake {
  final World w; DirectStarter starter; int state=1; boolean enabled; final List<FakeConfig> configs=new ArrayList<FakeConfig>(Arrays.asList(new FakeConfig(7,"DIRECT-ab:ILCE-7","secret123")));
  int failGroups=0,goCalls=0,enableCalls=0,removeCalls=0; boolean neverEnable,sendExtra=true,needsWifi=true; long enableDelay=2000,groupDelay=3000;
  Fake(World w){this.w=w;}
  public boolean isDirectEnabled(){return enabled;}
  public int getDirectState(){return state;}
  public boolean setDirectEnabled(boolean on){
   enableCalls++;
   if(on){if((needsWifi&&w.wifi!=3)||neverEnable)return true; enabled=true; state=3; w.at(enableDelay,new Runnable(){public void run(){state=4;if(starter!=null)starter.kick();}});}
   else{enabled=false;state=0;w.at(500,new Runnable(){public void run(){state=1;}});}
   return true;
  }
  public List<FakeConfig> getConfigurations(){return configs;}
  public Object getCurrentConfiguration(){return null;}
  public boolean removeGroup(){removeCalls++;return true;}
  public boolean startGo(final int id){
   goCalls++; if(state!=4)return false;
   final boolean fail=failGroups>0; if(fail)failGroups--;
   w.at(groupDelay,new Runnable(){public void run(){
    if(starter==null)return;
    if(fail)starter.onGroupFailed(1000);
    else{FakeConfig c=id==DirectStarter.TEMPORARY_GO?new FakeConfig(-1,"DIRECT-tmp:ILCE-7","tmpkey99"):null;for(FakeConfig x:configs)if(x.id==id)c=x;starter.onGroupCreated(sendExtra?c:null);}
   }});
   return true;
  }
 }

 static DirectStarter starter(World w){DirectStarter s=new DirectStarter(w.direct,w);w.direct.starter=s;s.start();return s;}

 public static void main(String[] args){
  // Cold boot: Wi-Fi is off and slow; Direct is only requested once Wi-Fi is on.
  World w=new World(); DirectStarter s=starter(w); w.run(s,300000);
  check("DIRECT-ab:ILCE-7".equals(w.ssid)&&"secret123".equals(w.key),"cold boot ready: "+w.failure+"\n"+s.lastLines(16));
  check(w.direct.goCalls==1&&w.now<20000,"cold boot single attempt, "+w.now+" ms");

  // Observed on the camera: WifiManager stays "disabling" (0) while Wi-Fi Direct works on its own.
  // The previous version waited for Wi-Fi state 3 and failed with "Wi-Fi did not turn on (state 0)".
  w=new World(); w.wifi=0; w.wifiStuck=true; w.direct.needsWifi=false; s=starter(w); w.run(s,300000);
  check("DIRECT-ab:ILCE-7".equals(w.ssid)&&w.now<10000,"Wi-Fi state stuck at 0: "+w.failure+"\n"+s.lastLines(16));

  // The old sequence (enable Direct immediately while Wi-Fi is still starting) would never reach state 4 here:
  World old=new World(); old.setWifiEnabled(true); old.direct.setDirectEnabled(true); old.now=60000; check(old.direct.state==1,"fake ignores early Direct request");

  // First group creation fails: Direct is restarted and the second attempt succeeds.
  w=new World(); w.direct.failGroups=1; s=starter(w); w.run(s,300000);
  check("DIRECT-ab:ILCE-7".equals(w.ssid)&&w.direct.goCalls==2,"retry after failure: "+w.failure+"\n"+s.lastLines(16));
  check(s.lastLines(16).contains("Restarting Wi-Fi Direct"),"retry restarts Direct");

  // Two failures with the saved configuration: a temporary group is used, credentials come from the broadcast.
  w=new World(); w.direct.failGroups=2; s=starter(w); w.run(s,300000);
  check("DIRECT-tmp:ILCE-7".equals(w.ssid)&&w.direct.goCalls==3,"temporary group fallback: "+w.failure);

  // Direct left on by a previous session: reset instead of refusing to start.
  w=new World(); w.wifi=3; w.direct.enabled=true; w.direct.state=4; s=starter(w); w.run(s,300000);
  check("DIRECT-ab:ILCE-7".equals(w.ssid)&&w.direct.removeCalls>=1,"leftover Direct reset: "+w.failure+"\n"+s.lastLines(16));

  // No saved configuration: temporary group.
  w=new World(); w.direct.configs.clear(); s=starter(w); w.run(s,300000);
  check("DIRECT-tmp:ILCE-7".equals(w.ssid),"no configuration: "+w.failure);

  // Group created but the broadcast has no configuration: fall back to the chosen configuration.
  w=new World(); w.direct.sendExtra=false; s=starter(w); w.run(s,300000);
  check("DIRECT-ab:ILCE-7".equals(w.ssid),"credentials from chosen configuration: "+w.failure);

  // Direct never turns on: a clear failure with the log, after re-requesting once.
  w=new World(); w.direct.neverEnable=true; s=starter(w); w.run(s,300000);
  check(w.ssid==null&&w.failure!=null&&w.failure.contains("did not turn on")&&s.lastLines(16).contains("Requesting Wi-Fi Direct again"),"direct timeout: "+w.failure);
  check(w.now<=DirectStarter.DIRECT_TIMEOUT+5000,"direct timeout bounded: "+w.now);

  // Wi-Fi stuck "disabling" until it is turned off once: recovered by the off/on cycle.
  w=new World(); w.wifi=0; w.wifiStuck=true; w.unstickOnOff=true; s=starter(w); w.run(s,300000);
  check("DIRECT-ab:ILCE-7".equals(w.ssid)&&s.lastLines(16).contains("off and on again"),"Wi-Fi off/on recovery: "+w.failure+"\n"+s.lastLines(16));

  // Airplane mode on: logged at start and named in the failure message.
  w=new World(); w.airplane=1; w.wifi=0; w.wifiStuck=true; s=starter(w); w.run(s,300000);
  check(w.failure!=null&&w.failure.contains("Airplane mode is on")&&s.log.get(0).contains("airplane mode 1"),"airplane hint: "+w.failure);

  // Every group attempt fails: bounded, ends with a failure.
  w=new World(); w.direct.failGroups=99; s=starter(w); w.run(s,600000);
  check(w.failure!=null&&w.direct.goCalls==3&&s.finished(),"all attempts fail: "+w.direct.goCalls);

  // Stopping cancels pending work.
  w=new World(); s=starter(w); w.now=1000; s.stop(); w.run(s,300000); check(w.ssid==null&&w.failure==null,"stop cancels");

  System.out.println("PASS Wi-Fi Direct start: cold boot, retry, temporary group, leftover state, missing credentials, timeouts, stop");
 }
}
