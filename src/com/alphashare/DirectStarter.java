package com.alphashare;

import java.util.*;

/**
 * Starts a Sony Wi-Fi Direct group one step at a time:
 * reset a leftover Direct state, request Wi-Fi and Direct, wait for Direct, let it settle, create the group,
 * and retry (Direct reset, temporary group) when creation fails. Every step is logged so a failure
 * on the camera can be diagnosed from the screen.
 *
 * The Sony DirectManager is used through reflection; all calls happen on the UI thread.
 */
final class DirectStarter {
 static final int WIFI_ENABLING=2,WIFI_ENABLED=3;          // android.net.wifi.WifiManager
 static final int DIRECT_DISABLED=1,DIRECT_ENABLED=4;      // com.sony.wifi.direct.DirectManager
 static final int TEMPORARY_GO=-1;
 static final long POLL=300,DISABLE_TIMEOUT=10000,REQUEST_INTERVAL=8000,DIRECT_TIMEOUT=45000,SETTLE=1500,GO_TIMEOUT=25000;
 static final int MAX_REQUESTS=4;

 interface Platform {
  long now();
  int wifiState();
  /** Settings.System.AIRPLANE_MODE_ON: 1 on, 0 off, -1 unknown. */
  int airplaneMode();
  boolean setWifiEnabled(boolean on);
  /** Runs r on the UI thread after the delay. */
  void post(Runnable r,long delayMs);
  void progress();
  void ready(String ssid,String password);
  void failed(String message);
  String tr(String ja,String en);
 }

 static final int IDLE=0,RESET=1,DIRECT=3,SETTLE_STEP=4,GO=5,DONE=6,FAILED=7,STOPPED=8;

 final Object direct; final Platform p; final ArrayList<String> log=new ArrayList<String>();
 int step=IDLE; long started,stepStart,lastRequest,wifiCycleAt; int generation,requests,lastWifiState=Integer.MIN_VALUE;
 /** Group attempts: {networkId, 1 if Wi-Fi Direct is restarted first}. */
 final ArrayList<int[]> plan=new ArrayList<int[]>(); int attempt; Object chosen; int lastDirectState=Integer.MIN_VALUE;

 DirectStarter(Object direct,Platform p){this.direct=direct;this.p=p;started=p.now();}

 static final Class<?>[] NO=new Class<?>[0];
 static Object call(Object obj,String name,Class<?>[] types,Object... args)throws Exception{return obj.getClass().getMethod(name,types).invoke(obj,args);}
 static String unquote(String s){if(s==null)return "";if(s.length()>1&&s.startsWith("\"")&&s.endsWith("\""))return s.substring(1,s.length()-1);return s;}

 int directState(){try{return ((Integer)call(direct,"getDirectState",NO)).intValue();}catch(Exception e){return -99;}}
 boolean directEnabled(){try{return ((Boolean)call(direct,"isDirectEnabled",NO)).booleanValue();}catch(Exception e){return false;}}
 boolean setDirect(boolean on){try{Object r=call(direct,"setDirectEnabled",new Class<?>[]{boolean.class},on);return !(r instanceof Boolean)||((Boolean)r).booleanValue();}catch(Exception e){log("setDirectEnabled: "+e);return false;}}
 void removeGroup(){try{call(direct,"removeGroup",NO);}catch(Exception ignored){}}

 boolean finished(){return step==DONE||step==FAILED||step==STOPPED;}

 void start(){
  started=p.now();
  int configs=-1; try{List<?> l=(List<?>)call(direct,"getConfigurations",NO);configs=l==null?0:l.size();}catch(Exception ignored){}
  log(p.tr("開始: Wi-Fi状態 ","Start: Wi-Fi state ")+p.wifiState()+p.tr(", Direct状態 ",", Direct state ")+directState()+p.tr(", 機内モード ",", airplane mode ")+p.airplaneMode()+p.tr(", 保存済み設定 ",", saved configurations ")+configs);
  if(directEnabled()){
   // A previous session (or a power-off while sharing) left Direct on: restart it cleanly.
   log(p.tr("前回のWi-Fi Directが残っているためリセット","Leftover Wi-Fi Direct: resetting"));
   removeGroup(); setDirect(false); enter(RESET);
  }else enterDirect();
 }

 void stop(){step=STOPPED;generation++;}

 /** Called for Wi-Fi / Direct state broadcasts: re-check right away instead of waiting for the next poll. */
 void kick(){if(!finished()&&step!=IDLE)tick();}

 void enter(int s){step=s;stepStart=p.now();p.progress();schedule(0);}
 void schedule(long delay){final int g=++generation;p.post(new Runnable(){public void run(){if(g==generation)tick();}},delay);}

 /**
  * Requests Wi-Fi and then Wi-Fi Direct right away, in the same order as Sony's sample (PMCADemo).
  * WifiManager's own state is only logged, never waited for: on the camera it can stay
  * "disabling" (0) or "disabled" (1) while Wi-Fi Direct works.
  */
 void enterDirect(){requests=0;wifiCycleAt=0;lastDirectState=Integer.MIN_VALUE;lastWifiState=Integer.MIN_VALUE;requestRadio(false);enter(DIRECT);}

 void requestRadio(boolean again){
  int w=p.wifiState();
  log((again?p.tr("Wi-Fi Directのオンを再要求","Requesting Wi-Fi Direct again"):p.tr("Wi-Fi Directをオンにします","Turning Wi-Fi Direct on"))+p.tr(" (Wi-Fi状態 "," (Wi-Fi state ")+w+")");
  if(w!=WIFI_ENABLED&&w!=WIFI_ENABLING&&!p.setWifiEnabled(true))log(p.tr("Wi-Fiのオン要求が拒否されました","Wi-Fi enable was refused"));
  if(!setDirect(true))log(p.tr("Wi-Fi Directのオン要求が拒否されました","Wi-Fi Direct enable was refused"));
  lastRequest=p.now(); requests++;
 }

 void tick(){
  if(finished()||step==IDLE)return;
  long t=p.now()-stepStart;
  switch(step){
   case RESET:{
    int s=directState();
    if(s==DIRECT_DISABLED||t>DISABLE_TIMEOUT){log(p.tr("Wi-Fi Directをリセットしました (状態 ","Wi-Fi Direct reset (state ")+s+")");enterDirect();return;}
    break;
   }
   case DIRECT:{
    int d=directState(),w=p.wifiState();
    if(d!=lastDirectState||w!=lastWifiState){lastDirectState=d;lastWifiState=w;if(d!=DIRECT_ENABLED)log(p.tr("Wi-Fi Direct状態 ","Wi-Fi Direct state ")+d+p.tr(", Wi-Fi状態 ",", Wi-Fi state ")+w);}
    if(d==DIRECT_ENABLED){log(p.tr("Wi-Fi Directがオンになりました","Wi-Fi Direct is on"));enter(SETTLE_STEP);return;}
    if(t>DIRECT_TIMEOUT){fail(p.tr("Wi-Fi Directがオンになりません (Direct状態 ","Wi-Fi Direct did not turn on (Direct state ")+d+p.tr(", Wi-Fi状態 ",", Wi-Fi state ")+w+")");return;}
    if(wifiCycleAt>0&&p.now()>=wifiCycleAt){wifiCycleAt=0;requestRadio(true);break;}
    if(wifiCycleAt==0&&p.now()-lastRequest>=REQUEST_INTERVAL&&requests<MAX_REQUESTS){
     if(requests==2&&w!=WIFI_ENABLED&&w!=WIFI_ENABLING){
      // Wi-Fi seems stuck: turn it off, then on again two seconds later.
      log(p.tr("Wi-Fiをオフにしてからオンにし直します (Wi-Fi状態 ","Turning Wi-Fi off and on again (Wi-Fi state ")+w+")");
      p.setWifiEnabled(false); wifiCycleAt=p.now()+2000; lastRequest=p.now();
     }else requestRadio(true);
    }
    break;
   }
   case SETTLE_STEP:
    if(t>=SETTLE){startAttempt();return;}
    break;
   case GO:
    if(t>GO_TIMEOUT){log(p.tr("接続の作成がタイムアウト","Group creation timed out"));groupFailed(-2);return;}
    break;
  }
  schedule(step==SETTLE_STEP?Math.max(1,SETTLE-t):POLL);
 }

 void startAttempt(){
  if(plan.isEmpty()){
   List<?> configs=null; try{configs=(List<?>)call(direct,"getConfigurations",NO);}catch(Exception e){log("getConfigurations: "+e);}
   int last=TEMPORARY_GO;
   if(configs!=null&&!configs.isEmpty()){try{last=((Integer)call(configs.get(configs.size()-1),"getNetworkId",NO)).intValue();}catch(Exception e){log("getNetworkId: "+e);}}
   log(p.tr("保存済みの設定: ","Saved configurations: ")+(configs==null?0:configs.size()));
   if(last!=TEMPORARY_GO){plan.add(new int[]{last,0});plan.add(new int[]{last,1});plan.add(new int[]{TEMPORARY_GO,0});}
   else{plan.add(new int[]{TEMPORARY_GO,0});plan.add(new int[]{TEMPORARY_GO,1});}
  }
  if(attempt>=plan.size()){fail(p.tr("Wi-Fi接続を作成できませんでした","Could not create the Wi-Fi group"));return;}
  int[] a=plan.get(attempt);
  if(a[1]==1){a[1]=0;log(p.tr("Wi-Fi Directを再起動して再試行","Restarting Wi-Fi Direct to retry"));removeGroup();setDirect(false);enter(RESET);return;}
  attempt++;
  chosen=null;
  if(a[0]!=TEMPORARY_GO){try{for(Object c:(List<?>)call(direct,"getConfigurations",NO))if(((Integer)call(c,"getNetworkId",NO)).intValue()==a[0])chosen=c;}catch(Exception ignored){}}
  log(p.tr("接続を作成 (試行 ","Creating group (attempt ")+attempt+"/"+plan.size()+(a[0]==TEMPORARY_GO?p.tr("、一時設定)",", temporary)"):", id "+a[0]+p.tr(")",")")));
  enter(GO);
  boolean ok;
  try{Object r=call(direct,"startGo",new Class<?>[]{int.class},a[0]);ok=!(r instanceof Boolean)||((Boolean)r).booleanValue();}catch(Exception e){log("startGo: "+e);ok=false;}
  if(!ok){log(p.tr("startGoが拒否されました","startGo was refused"));groupFailed(-1);}
 }

 void onGroupFailed(int code){if(step==GO)groupFailed(code);}

 void groupFailed(int code){
  log(p.tr("接続の作成に失敗 (コード ","Group creation failed (code ")+code+")");
  removeGroup();
  if(attempt>=plan.size()){fail(p.tr("Wi-Fi接続を作成できませんでした","Could not create the Wi-Fi group"));return;}
  enter(SETTLE_STEP);
 }

 void onGroupCreated(Object extra){
  if(step!=GO){log(p.tr("遅れて届いた接続完了を無視","Ignoring a late group notification"));return;}
  Object current=null; try{current=call(direct,"getCurrentConfiguration",NO);}catch(Exception ignored){}
  for(Object c:new Object[]{extra,current,chosen}){
   if(c==null)continue;
   try{
    String ssid=unquote(String.valueOf(call(c,"getSsid",NO))),key=unquote(String.valueOf(call(c,"getPreSharedKey",NO)));
    if(ssid.length()>0&&key.length()>0&&!ssid.equals("null")&&!key.equals("null")){step=DONE;generation++;log(p.tr("接続を作成しました: ","Group ready: ")+ssid);p.ready(ssid,key);return;}
   }catch(Exception ignored){}
  }
  log(p.tr("SSIDまたはパスワードを取得できません","SSID or password unavailable"));
  groupFailed(-3);
 }

 void fail(String message){
  step=FAILED;generation++;log(message);
  if(p.airplaneMode()==1)message+="\n"+p.tr("機内モードがオンです。オフにしてから再試行してください。","Airplane mode is on: turn it off and try again.");
  p.failed(message);
 }

 void log(String msg){
  long ms=p.now()-started;
  log.add(String.format(Locale.US,"%5.1fs ",ms/1000f)+msg);
  while(log.size()>16)log.remove(0);
  p.progress();
 }

 String lastLines(int n){StringBuilder b=new StringBuilder();for(int i=Math.max(0,log.size()-n);i<log.size();i++){if(b.length()>0)b.append('\n');b.append(log.get(i));}return b.toString();}
}
