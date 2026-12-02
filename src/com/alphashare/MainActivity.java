package com.alphashare;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import io.nayuki.qrcodegen.QrCode;
import java.io.File;
import java.util.*;

public final class MainActivity extends Activity {
 // Logical actions. Keys are mapped once in dispatchKeyEvent so no widget can consume them first.
 static final int K_NONE=0,K_UP=1,K_DOWN=2,K_PAGE_UP=3,K_PAGE_DOWN=4,K_OK=5,K_FN=6,K_BACK=7,K_ALL=8;
 static final int SCREEN_LOADING=0,SCREEN_LIST=1,SCREEN_SESSION=2,SCREEN_MESSAGE=3;
 static final int COLOR_CURSOR=0xFFFF9500,COLOR_CURSOR_BG=0xFF2B2416,COLOR_CHECK=0xFF2ECC71,COLOR_SELECTED_BG=0xFF153F28,COLOR_DIM=0xFFA8A8A8;

 final Handler handler=new Handler();
 final boolean ja=Locale.getDefault().getLanguage().equals("ja");
 float density,scaledDensity; int rowHeight,thumbW,thumbH; int screen=SCREEN_LOADING; boolean destroyed;

 // List screen
 volatile List<Media> media=new ArrayList<Media>(); int cursor=0,selectedCount=0;
 ListView list; MediaAdapter adapter; TextView loadingText,countText,positionText,hint; Button sendButton;
 final LinkedHashMap<String,Bitmap> thumbCache=new LinkedHashMap<String,Bitmap>(64,0.75f,true){protected boolean removeEldestEntry(Map.Entry<String,Bitmap> e){return size()>60;}};
 final HashSet<String> thumbFailed=new HashSet<String>();
 final ThumbLoader loader=new ThumbLoader();
 final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG),bitmapPaint=new Paint(Paint.FILTER_BITMAP_FLAG); final RectF rf=new RectF(); final Rect dst=new Rect(); final Path checkPath=new Path();
 final java.text.SimpleDateFormat dateFormat=new java.text.SimpleDateFormat("yyyy/MM/dd HH:mm",Locale.getDefault());

 // Share session
 ImageView qr; ShareServer server; Object direct; DirectStarter starter; WifiManager wifi; WifiManager.WifiLock wifiLock; PowerManager.WakeLock wakeLock;
 String cachedQrPayload,shownQrPayload; Bitmap cachedQr; boolean oldWifi,receiverRegistered,showUrl,session,closing; String ssid="",password="",url="";

 String tr(String j,String e){return ja?j:e;}
 int dp(float v){return Math.round(v*density);}
 float sp(float v){return v*scaledDensity;}

 @Override public void onCreate(Bundle b){
  super.onCreate(b); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
  density=getResources().getDisplayMetrics().density; scaledDensity=getResources().getDisplayMetrics().scaledDensity;
  rowHeight=dp(72); thumbW=dp(88); thumbH=rowHeight-dp(8);
  showLoading(); loader.start();
  final File cache=new File(getFilesDir(),"scan-cache.txt");
  new Thread(new Runnable(){public void run(){
   try{
    final List<Media> found=Media.scan(Environment.getExternalStorageDirectory(),cache,new Media.Progress(){
     long last; public void found(final int n){long now=SystemClock.uptimeMillis();if(now-last<150)return;last=now;handler.post(new Runnable(){public void run(){if(screen==SCREEN_LOADING&&loadingText!=null)loadingText.setText(loadingMessage(n));}});}
    });
    handler.post(new Runnable(){public void run(){if(destroyed)return;media=found;cursor=0;showList();}});
   }catch(final Exception e){handler.post(new Runnable(){public void run(){if(!destroyed)showError(tr("カードを読み取れません: ","Cannot read card: ")+e.getMessage());}});}
  }},"scan").start();
 }

 String loadingMessage(int n){return tr("写真を読み込み中... ","Loading files... ")+(n>0?n+tr(" 件"," found"):"");}

 void showLoading(){screen=SCREEN_LOADING;loadingText=new TextView(this);loadingText.setText(loadingMessage(0));loadingText.setTextSize(24);loadingText.setGravity(Gravity.CENTER);loadingText.setBackgroundColor(Color.BLACK);setContentView(loadingText);}
 void showError(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();showList();}

 // ---- List screen ----

 void showList(){
  session=false; screen=SCREEN_LIST; selectedCount=0; for(Media m:media)if(m.selected)selectedCount++;
  if(cursor>=media.size())cursor=Math.max(0,media.size()-1);
  LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Color.BLACK); root.setPadding(dp(8),dp(4),dp(8),dp(4));
  LinearLayout top=new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
  countText=new TextView(this); countText.setTextSize(22); countText.setTypeface(Typeface.DEFAULT_BOLD); top.addView(countText,new LinearLayout.LayoutParams(0,-2,1));
  positionText=new TextView(this); positionText.setTextSize(16); positionText.setTextColor(COLOR_DIM); top.addView(positionText);
  root.addView(top);
  list=new ListView(this); list.setFocusable(false); list.setItemsCanFocus(false); list.setSelector(new ColorDrawable(0)); list.setCacheColorHint(Color.BLACK); list.setDivider(new ColorDrawable(0xFF2A2A2A)); list.setDividerHeight(1); list.setVerticalFadingEdgeEnabled(false);
  adapter=new MediaAdapter(); list.setAdapter(adapter);
  list.setOnItemClickListener(new AdapterView.OnItemClickListener(){public void onItemClick(AdapterView<?> p,View v,int pos,long id){setCursor(pos);toggle();}});
  list.setOnScrollListener(new AbsListView.OnScrollListener(){public void onScroll(AbsListView v,int first,int count,int total){loader.setVisible(first,first+count-1);requestVisibleThumbs();} public void onScrollStateChanged(AbsListView v,int state){}});
  root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
  LinearLayout bottom=new LinearLayout(this); bottom.setGravity(Gravity.CENTER_VERTICAL);
  hint=new TextView(this); hint.setTextSize(13); hint.setTextColor(COLOR_DIM);
  hint.setText(tr("上下・ホイール: 移動  左右: ページ送り  中央: 選択/解除\nC1・AEL: 全選択/全解除  Fn: 送信  MENU: 終了","Up/Down/Wheel: move  Left/Right: page  Center: select\nC1/AEL: select all/none  Fn: send  MENU: exit"));
  bottom.addView(hint,new LinearLayout.LayoutParams(0,-2,1));
  sendButton=new Button(this); sendButton.setFocusable(false); sendButton.setOnClickListener(new View.OnClickListener(){public void onClick(View v){startShare();}}); bottom.addView(sendButton);
  root.addView(bottom);
  setContentView(root);
  if(cursor>0)list.setSelectionFromTop(cursor,rowHeight/2);
  updateHeader();
 }

 void updateHeader(){
  if(countText==null)return;
  countText.setText(selectedCount>0?tr(selectedCount+" 件選択中",selectedCount+" selected"):tr("未選択","Nothing selected"));
  countText.setTextColor(selectedCount>0?COLOR_CHECK:Color.WHITE);
  positionText.setText(media.isEmpty()?tr("対応ファイルなし","No supported files"):(cursor+1)+" / "+media.size());
  sendButton.setText(tr("送信 ("+selectedCount+")  [Fn]","Send ("+selectedCount+")  [Fn]")); sendButton.setEnabled(selectedCount>0);
 }

 void setCursor(int pos){
  if(media.isEmpty())return; pos=Math.max(0,Math.min(media.size()-1,pos)); if(pos==cursor)return;
  int old=cursor; cursor=pos; invalidatePosition(old); invalidatePosition(pos); ensureVisible(pos); updateHeader();
 }

 void invalidatePosition(int pos){if(list==null)return;int i=pos-list.getFirstVisiblePosition();if(i>=0&&i<list.getChildCount())list.getChildAt(i).invalidate();}

 /** Scrolls only as far as needed to keep the cursor row fully visible. */
 void ensureVisible(int pos){
  int n=list.getChildCount(); if(n==0||list.getHeight()==0){list.setSelection(pos);return;}
  int top=list.getPaddingTop(),bottom=list.getHeight()-list.getPaddingBottom(),i=pos-list.getFirstVisiblePosition();
  if(i<0||(i<n&&list.getChildAt(i).getTop()<top))list.setSelectionFromTop(pos,top);
  else if(i>=n||list.getChildAt(i).getBottom()>bottom)list.setSelectionFromTop(pos,Math.max(top,bottom-rowHeight));
 }

 int pageSize(){return Math.max(1,list==null?1:list.getChildCount()-1);}

 void toggle(){
  if(media.isEmpty())return; Media m=media.get(cursor); m.selected=!m.selected; selectedCount+=m.selected?1:-1;
  invalidatePosition(cursor); updateHeader();
 }

 void toggleAll(){
  boolean select=selectedCount<media.size(); for(Media m:media)m.selected=select; selectedCount=select?media.size():0;
  if(list!=null)for(int i=0;i<list.getChildCount();i++)list.getChildAt(i).invalidate();
  updateHeader();
 }

 final class MediaAdapter extends BaseAdapter {
  public int getCount(){return media.size();}
  public Object getItem(int pos){return media.get(pos);}
  public long getItemId(int pos){return pos;}
  @Override public boolean hasStableIds(){return true;}
  public View getView(int pos,View recycled,ViewGroup parent){RowView v=recycled instanceof RowView?(RowView)recycled:new RowView();v.bind(pos);return v;}
 }

 /** One list row drawn directly on a Canvas: no layout inflation, no font-dependent symbols. */
 final class RowView extends View {
  int pos=-1; Bitmap thumb;
  RowView(){super(MainActivity.this);setLayoutParams(new AbsListView.LayoutParams(-1,rowHeight));}
  void bind(int p){
   pos=p; String path=media.get(p).file.getPath(); thumb=thumbCache.get(path);
   if(thumb==null&&!thumbFailed.contains(path))loader.request(p);
   invalidate();
  }
  @Override protected void onMeasure(int w,int h){setMeasuredDimension(MeasureSpec.getSize(w),rowHeight);}
  @Override protected void onDraw(Canvas c){drawRow(c,this);}
 }

 void drawRow(Canvas c,RowView v){
  List<Media> items=media; if(v.pos<0||v.pos>=items.size())return;
  Media m=items.get(v.pos); boolean current=v.pos==cursor; int w=v.getWidth(),h=v.getHeight();
  if(m.selected)c.drawColor(COLOR_SELECTED_BG); else if(current)c.drawColor(COLOR_CURSOR_BG);
  // Checkbox
  int x=dp(8),box=dp(30),by=(h-box)/2; rf.set(x,by,x+box,by+box);
  if(m.selected){
   paint.setStyle(Paint.Style.FILL); paint.setColor(COLOR_CHECK); c.drawRoundRect(rf,dp(5),dp(5),paint);
   paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(4)); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND); paint.setColor(Color.WHITE);
   checkPath.reset(); checkPath.moveTo(x+box*0.23f,by+box*0.52f); checkPath.lineTo(x+box*0.43f,by+box*0.72f); checkPath.lineTo(x+box*0.78f,by+box*0.30f); c.drawPath(checkPath,paint);
  }else{
   paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2)); paint.setColor(0xFF8A8A8A); rf.inset(dp(1),dp(1)); c.drawRoundRect(rf,dp(5),dp(5),paint);
  }
  x+=box+dp(10);
  // Thumbnail
  int ty=(h-thumbH)/2; paint.setStyle(Paint.Style.FILL); paint.setColor(0xFF1E1E1E); dst.set(x,ty,x+thumbW,ty+thumbH); c.drawRect(dst,paint);
  if(v.thumb!=null){
   int bw=v.thumb.getWidth(),bh=v.thumb.getHeight(); float s=Math.min(thumbW/(float)bw,thumbH/(float)bh); int dw=Math.round(bw*s),dh=Math.round(bh*s);
   dst.set(x+(thumbW-dw)/2,ty+(thumbH-dh)/2,x+(thumbW-dw)/2+dw,ty+(thumbH-dh)/2+dh); c.drawBitmap(v.thumb,null,dst,bitmapPaint);
  }else{
   paint.setColor(0xFF6A6A6A); paint.setTextSize(sp(13)); paint.setTextAlign(Paint.Align.CENTER); c.drawText(kindName(m),x+thumbW/2f,ty+thumbH/2f+sp(5),paint); paint.setTextAlign(Paint.Align.LEFT);
  }
  if(m.selected){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(3));paint.setColor(COLOR_CHECK);rf.set(x,ty,x+thumbW,ty+thumbH);c.drawRect(rf,paint);}
  x+=thumbW+dp(12);
  // Text
  paint.setStyle(Paint.Style.FILL); paint.setColor(Color.WHITE); paint.setTextSize(sp(19)); c.drawText(m.file.getName(),x,h/2f-dp(4),paint);
  paint.setColor(COLOR_DIM); paint.setTextSize(sp(15)); c.drawText(label(m),x,h/2f+sp(19),paint);
  // Cursor frame
  if(current){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(3));paint.setColor(COLOR_CURSOR);float in=dp(3)/2f;rf.set(in,in,w-in,h-in);c.drawRect(rf,paint);}
 }

 String kindName(Media m){return m.kind==Media.RAW?"RAW":m.kind==Media.VIDEO?tr("動画","MOVIE"):"JPEG";}
 String label(Media m){if(m.label==null){long kb=m.length/1024;m.label=dateFormat.format(new Date(m.date))+"   "+kindName(m)+"   "+(kb>=1024?String.format(Locale.US,"%.1f MB",kb/1024f):kb+" KB");}return m.label;}

 // ---- Thumbnails: decoded on one background thread, newest request first, off-screen requests dropped ----

 final class ThumbLoader extends Thread {
  final ArrayList<Integer> queue=new ArrayList<Integer>(); volatile int first=0,last=12,current=-1; boolean quit;
  ThumbLoader(){super("thumbs");setDaemon(true);}
  void setVisible(int f,int l){first=f;last=l;}
  void request(int pos){if(pos==current)return;synchronized(queue){Integer p=pos;queue.remove(p);queue.add(p);queue.notify();}}
  void quit(){synchronized(queue){quit=true;queue.clear();queue.notify();}}
  @Override public void run(){
   android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
   while(true){
    int pos;
    synchronized(queue){while(queue.isEmpty()&&!quit)try{queue.wait();}catch(InterruptedException e){return;} if(quit)return; pos=queue.remove(queue.size()-1);}
    List<Media> items=media; if(pos<first-2||pos>last+2||pos>=items.size())continue;
    final Media m=items.get(pos); current=pos; final Bitmap b=decodeThumb(m); current=-1;
    handler.post(new Runnable(){public void run(){thumbReady(m,b);}});
   }
  }
 }

 Bitmap decodeThumb(Media m){
  Bitmap b=decodeThumbRaw(m); if(b==null)return null;
  // Keep cached bitmaps small: at most twice the drawn size.
  int maxW=thumbW*2,maxH=thumbH*2,w=b.getWidth(),h=b.getHeight(); if(w<=maxW&&h<=maxH)return b;
  float s=Math.min(maxW/(float)w,maxH/(float)h);
  try{Bitmap scaled=Bitmap.createScaledBitmap(b,Math.max(1,Math.round(w*s)),Math.max(1,Math.round(h*s)),true);if(scaled!=b)b.recycle();return scaled;}catch(Throwable t){return b;}
 }

 Bitmap decodeThumbRaw(Media m){
  int maxW=thumbW*2,maxH=thumbH*2;
  try{
   byte[] small=m.thumbnailJpeg();
   if(small!=null){Bitmap b=Thumbs.decode(small,maxW,maxH);if(b!=null)return b;}
   if(m.kind==Media.RAW){byte[] big=ImageMeta.largestJpeg(m.file);return big==null?null:Thumbs.decode(big,maxW,maxH);}
   if(m.kind==Media.PHOTO)return Thumbs.decodeFile(m.file.getPath(),maxW,maxH);
   synchronized(Thumbs.HEAVY_DECODE){return android.media.ThumbnailUtils.createVideoThumbnail(m.file.getPath(),android.provider.MediaStore.Video.Thumbnails.MICRO_KIND);}
  }catch(Throwable ignored){return null;}
 }

 /** Re-requests rows still waiting for a thumbnail (requests for rows that were off-screen are dropped). */
 void requestVisibleThumbs(){
  if(list==null)return;
  for(int i=0;i<list.getChildCount();i++){View ch=list.getChildAt(i);if(ch instanceof RowView){RowView r=(RowView)ch;if(r.thumb==null&&r.pos>=0&&r.pos<media.size()&&!thumbFailed.contains(media.get(r.pos).file.getPath()))loader.request(r.pos);}}
 }

 void thumbReady(Media m,Bitmap b){
  if(destroyed)return; String path=m.file.getPath();
  if(b==null){thumbFailed.add(path);return;}
  thumbCache.put(path,b); if(screen!=SCREEN_LIST||list==null)return;
  List<Media> items=media;
  for(int i=0;i<list.getChildCount();i++){View ch=list.getChildAt(i);if(ch instanceof RowView){RowView r=(RowView)ch;if(r.pos>=0&&r.pos<items.size()&&items.get(r.pos)==m){r.thumb=b;r.invalidate();}}}
 }

 // ---- Keys ----

 static int mapKey(KeyEvent e){
  switch(e.getScanCode()){
   case 103: case 523: case 526: case 529: case 634: return K_UP;      // up, counter-clockwise on control wheel / dials 1-3
   case 108: case 522: case 525: case 528: case 635: return K_DOWN;    // down, clockwise
   case 105: return K_PAGE_UP;
   case 106: return K_PAGE_DOWN;
   case 232: return K_OK;
   case 520: return K_FN;
   case 514: case 229: case 595: case 513: return K_BACK;              // MENU, SK1, delete, SK2
   case 532: case 622: case 623: case 659: return K_ALL;               // AEL, C1, C2, C3
  }
  switch(e.getKeyCode()){
   case KeyEvent.KEYCODE_DPAD_UP: return K_UP;
   case KeyEvent.KEYCODE_DPAD_DOWN: return K_DOWN;
   case KeyEvent.KEYCODE_DPAD_LEFT: return K_PAGE_UP;
   case KeyEvent.KEYCODE_DPAD_RIGHT: return K_PAGE_DOWN;
   case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: return K_OK;
   case KeyEvent.KEYCODE_BACK: return K_BACK;
  }
  return K_NONE;
 }

 @Override public boolean dispatchKeyEvent(KeyEvent e){
  int k=mapKey(e); if(k==K_NONE)return super.dispatchKeyEvent(e);
  if(e.getAction()==KeyEvent.ACTION_DOWN)onAction(k,e.getRepeatCount());
  return true;
 }

 void onAction(int k,int repeat){
  boolean first=repeat==0;
  if(screen==SCREEN_SESSION&&session){
   if(k==K_OK&&first){showUrl=!showUrl;showSession();}
   else if(k==K_FN&&first){if(server!=null)server.extend();updateSession();}
   else if(k==K_BACK&&first){stopShare();showList();}
   return;
  }
  if(screen==SCREEN_LIST){
   switch(k){
    case K_UP: setCursor(cursor-1); break;
    case K_DOWN: setCursor(cursor+1); break;
    case K_PAGE_UP: setCursor(cursor-pageSize()); break;
    case K_PAGE_DOWN: setCursor(cursor+pageSize()); break;
    case K_OK: if(first)toggle(); break;
    case K_ALL: if(first)toggleAll(); break;
    case K_FN: if(first)startShare(); break;
    case K_BACK: if(first)finish(); break;
   }
   return;
  }
  if(screen==SCREEN_MESSAGE){if((k==K_OK||k==K_BACK)&&first)showList();return;}
  if(k==K_BACK&&first)finish();
 }

 // ---- Share session ----

 void startShare(){
  ArrayList<Media> chosen=new ArrayList<Media>();for(Media m:media)if(m.selected)chosen.add(m);
  if(chosen.isEmpty()){Toast.makeText(this,tr("ファイルを選択してください","Select at least one file"),Toast.LENGTH_SHORT).show();return;}
  try{
   wifi=(WifiManager)getSystemService(Context.WIFI_SERVICE);direct=getSystemService("wifi-direct");if(wifi==null||direct==null)throw new Exception("Wi-Fi Direct unavailable");
   oldWifi=wifi.isWifiEnabled();
   server=new ShareServer(chosen);server.start();session=true;closing=false;showUrl=false;ssid="";password="";url="http://192.168.122.1:"+ShareServer.PORT+"/"+server.token+"/";
   wifiLock=wifi.createWifiLock(WifiManager.WIFI_MODE_FULL,"AlphaShare");wifiLock.acquire();
   wakeLock=((PowerManager)getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AlphaShare:transfer");wakeLock.acquire();
   IntentFilter f=new IntentFilter();f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);f.addAction("com.sony.wifi.direct.DIRECT_STATE_CHANGED_ACTION");f.addAction("com.sony.wifi.direct.GROUP_CREATE_SUCCESS_ACTION");f.addAction("com.sony.wifi.direct.GROUP_CREATE_FAILURE_ACTION");f.addAction("com.sony.wifi.direct.STA_CONNECTED_ACTION");
   registerReceiver(receiver,f);receiverRegistered=true;
   // As PMCADemo and Recipe Lab do before using Wi-Fi: tell Sony's connection manager which app is in front,
   // and hold off the camera's auto power-off while sharing.
   notifyAppInfo(); setAutoPowerOff(false);
   starter=new DirectStarter(direct,platform);
   showSession();
   starter.start();
   handler.post(ticker);
  }catch(Exception e){stopShare();showError(tr("開始できません: ","Could not start: ")+e.getMessage());}
 }

 final DirectStarter.Platform platform=new DirectStarter.Platform(){
  public long now(){return SystemClock.elapsedRealtime();}
  public int wifiState(){try{return wifi.getWifiState();}catch(Exception e){return -1;}}
  public int airplaneMode(){try{return android.provider.Settings.System.getInt(getContentResolver(),android.provider.Settings.System.AIRPLANE_MODE_ON,0);}catch(Exception e){return -1;}}
  public boolean setWifiEnabled(boolean on){try{return wifi.setWifiEnabled(on);}catch(Exception e){return false;}}
  public void post(Runnable r,long delayMs){handler.postDelayed(r,delayMs);}
  public void progress(){if(screen==SCREEN_SESSION)updateSession();}
  public void ready(String s,String key){if(!session)return;ssid=s;password=key;if(server!=null)server.restartTimer();showSession();}
  public void failed(String message){
   if(!session)return; String details=starter==null?"":starter.lastLines(16);
   stopShare(); showMessage(tr("Wi-Fiを開始できませんでした","Could not start Wi-Fi"),message+"\n\n"+details);
  }
  public String tr(String j,String e){return MainActivity.this.tr(j,e);}
 };

 final BroadcastReceiver receiver=new BroadcastReceiver(){public void onReceive(Context c,Intent i){
  if(!session||starter==null)return; String a=i.getAction();
  if(a.equals(WifiManager.WIFI_STATE_CHANGED_ACTION)||a.endsWith("DIRECT_STATE_CHANGED_ACTION"))starter.kick();
  else if(a.endsWith("GROUP_CREATE_SUCCESS_ACTION"))starter.onGroupCreated(i.getParcelableExtra("direct_config"));
  else if(a.endsWith("GROUP_CREATE_FAILURE_ACTION"))starter.onGroupFailed(i.getIntExtra("error_code",-1));
  else if(a.endsWith("STA_CONNECTED_ACTION")){showUrl=true;showSession();}
 }};

 /** Persistent message screen (a Toast disappears before it can be read or photographed). */
 void showMessage(String title,String body){
  screen=SCREEN_MESSAGE;
  LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(Color.BLACK);root.setPadding(dp(14),dp(8),dp(14),dp(8));
  TextView t=new TextView(this);t.setText(title);t.setTextSize(22);t.setTypeface(Typeface.DEFAULT_BOLD);t.setTextColor(0xFFFF6B5B);root.addView(t);
  ScrollView sv=new ScrollView(this);sv.setFocusable(false);TextView b=new TextView(this);b.setText(body);b.setTextSize(14);b.setTextColor(Color.WHITE);sv.addView(b);root.addView(sv,new LinearLayout.LayoutParams(-1,0,1));
  TextView h=new TextView(this);h.setText(tr("中央ボタン / MENU: 一覧に戻る","Center / MENU: back to the list"));h.setTextSize(14);h.setTextColor(COLOR_DIM);root.addView(h);
  setContentView(root);
 }

 String wifiEscape(String x){return x.replace("\\","\\\\").replace(";","\\;").replace(",","\\,").replace(":","\\:").replace("\"","\\\"");}

 /** Renders the QR at an integer scale that fits the panel, so it is shown 1:1 without blurry scaling. */
 Bitmap makeQr(String data){
  QrCode q=QrCode.encodeText(data,QrCode.Ecc.MEDIUM); int border=4,modules=q.size+border*2,scale=Math.max(2,(dp(230)-dp(10))/modules),n=modules*scale;
  int[] px=new int[n*n]; Arrays.fill(px,Color.WHITE);
  for(int y=0;y<q.size;y++)for(int x=0;x<q.size;x++)if(q.getModule(x,y)){int x0=(x+border)*scale,y0=(y+border)*scale;for(int yy=y0;yy<y0+scale;yy++)Arrays.fill(px,yy*n+x0,yy*n+x0+scale,Color.BLACK);}
  return Bitmap.createBitmap(px,n,n,Bitmap.Config.ARGB_8888);
 }

 void showSession(){
  if(!session)return; screen=SCREEN_SESSION; shownQrPayload=null;
  LinearLayout root=new LinearLayout(this);root.setBackgroundColor(Color.BLACK);root.setPadding(dp(10),dp(5),dp(10),dp(5));root.setOrientation(LinearLayout.HORIZONTAL);
  qr=new ImageView(this);qr.setBackgroundColor(Color.WHITE);qr.setScaleType(ImageView.ScaleType.CENTER);root.addView(qr,new LinearLayout.LayoutParams(dp(230),-1));
  LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(12),0,0,0);root.addView(panel,new LinearLayout.LayoutParams(0,-1,1));
  hint=new TextView(this);hint.setTextSize(15);panel.addView(hint,new LinearLayout.LayoutParams(-1,0,1));
  Button swap=new Button(this);swap.setFocusable(false);swap.setText(tr("QR切替 [中央]","Switch QR [Center]"));swap.setOnClickListener(new View.OnClickListener(){public void onClick(View v){showUrl=!showUrl;showSession();}});panel.addView(swap);
  Button extend=new Button(this);extend.setFocusable(false);extend.setText(tr("5分延長 [Fn]","Extend 5 minutes [Fn]"));extend.setOnClickListener(new View.OnClickListener(){public void onClick(View v){if(server!=null)server.extend();updateSession();}});panel.addView(extend);
  Button end=new Button(this);end.setFocusable(false);end.setText(tr("共有終了 [MENU]","End sharing [MENU]"));end.setOnClickListener(new View.OnClickListener(){public void onClick(View v){stopShare();showList();}});panel.addView(end);
  setContentView(root);updateSession();
 }

 void updateSession(){
  if(!session||server==null||hint==null)return;
  long secs=Math.max(0,(server.deadline-SystemClock.elapsedRealtime()+999)/1000);
  String info=showUrl?tr("② スマホで読み取り、ページを開く","② Scan to open the download page"):tr("① スマホでWi-Fiに接続","① Connect phone to Wi-Fi");
  if(ssid.length()==0){hint.setText(tr("Wi-Fiを準備中...","Starting Wi-Fi...")+"\n\n"+(starter==null?"":starter.lastLines(6)));return;}
  hint.setText(info+"\nSSID: "+ssid+"\n"+tr("パスワード: ","Password: ")+password+"\n"+(showUrl?url:" ")+"\n"+tr("残り ","Time left: ")+(secs/60)+":"+String.format(Locale.US,"%02d",secs%60));
  try{
   String payload=showUrl?url:(ssid.length()>0?"WIFI:T:WPA;S:"+wifiEscape(ssid)+";P:"+wifiEscape(password)+";;":null);
   if(payload!=null&&!payload.equals(shownQrPayload)){if(!payload.equals(cachedQrPayload)){cachedQr=makeQr(payload);cachedQrPayload=payload;}qr.setImageBitmap(cachedQr);shownQrPayload=payload;}
  }catch(Exception e){hint.append("\nQR error");}
 }

 final Runnable ticker=new Runnable(){public void run(){if(!session)return;if(SystemClock.elapsedRealtime()-lastApo>60000)setAutoPowerOff(false);if(server==null||!server.valid()){stopShare();showList();Toast.makeText(MainActivity.this,tr("共有期限が終了しました","Sharing expired"),Toast.LENGTH_LONG).show();return;}updateSession();handler.postDelayed(this,1000);}};

 void stopShare(){
  if(closing)return;closing=true;boolean wasSession=session;session=false;handler.removeCallbacks(ticker);if(starter!=null){starter.stop();starter=null;}
  if(server!=null){server.stop();server=null;}
  if(receiverRegistered){try{unregisterReceiver(receiver);}catch(Exception ignored){}receiverRegistered=false;}
  if(wasSession&&direct!=null){try{DirectStarter.call(direct,"removeGroup",DirectStarter.NO);}catch(Exception ignored){}try{DirectStarter.call(direct,"setDirectEnabled",new Class<?>[]{boolean.class},Boolean.FALSE);}catch(Exception ignored){}}
  if(wasSession)setAutoPowerOff(true);
  cachedQr=null;cachedQrPayload=null;shownQrPayload=null;
  if(wakeLock!=null){try{if(wakeLock.isHeld())wakeLock.release();}catch(Exception ignored){}wakeLock=null;}
  if(wifiLock!=null){try{if(wifiLock.isHeld())wifiLock.release();}catch(Exception ignored){}wifiLock=null;}
  if(wasSession&&wifi!=null&&!oldWifi)try{wifi.setWifiEnabled(false);}catch(Exception ignored){}
  closing=false;
 }

 @Override protected void onResume(){super.onResume();notifyAppInfo();}
 @Override protected void onPause(){super.onPause();if(session){stopShare();showList();}}

 /** Sony camera framework: which activity is in front (sent by PMCADemo's BaseActivity on every resume). */
 void notifyAppInfo(){
  try{Intent i=new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");i.putExtra("package_name",getComponentName().getPackageName());i.putExtra("class_name",getComponentName().getClassName());sendBroadcast(i);}catch(Exception ignored){}
 }

 long lastApo;
 /** Sony camera framework: auto power-off off while sharing ("APO/NO"), back to normal afterwards. */
 void setAutoPowerOff(boolean enable){
  try{Intent i=new Intent("com.android.server.DAConnectionManagerService.apo");i.putExtra("apo_info",enable?"APO/NORMAL":"APO/NO");sendBroadcast(i);}catch(Exception ignored){}
  lastApo=SystemClock.elapsedRealtime();
 }
 @Override protected void onDestroy(){destroyed=true;loader.quit();stopShare();super.onDestroy();}
}
