package com.alphashare;

import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.zip.*;

/** Read-only capability server. Only numeric IDs in the immutable selection are accepted. */
final class ShareServer {
 static final int PORT=8080;
 /** Connections served at once. Further connections wait in the listen backlog instead of being dropped. */
 static final int MAX_CONNECTIONS=8;
 static final int FIRST_REQUEST_TIMEOUT=12000,IDLE_TIMEOUT=5000,MAX_REQUESTS_PER_CONNECTION=200;

 final List<Media> files; final String token; volatile long deadline; volatile boolean running; ServerSocket listener;
 final Set<Socket> clients=Collections.synchronizedSet(new HashSet<Socket>());
 final Semaphore slots=new Semaphore(MAX_CONNECTIONS);

 ShareServer(List<Media> chosen) { files=Collections.unmodifiableList(new ArrayList<Media>(chosen)); byte[] b=new byte[24]; new SecureRandom().nextBytes(b); StringBuilder s=new StringBuilder(); for(byte x:b)s.append(String.format(Locale.US,"%02x",x&255)); token=s.toString(); extend(); }
 synchronized void extend(){deadline=Math.max(deadline,SystemClock.elapsedRealtime())+300000L;}
 /** Starts the 5 minutes again, e.g. once Wi-Fi is ready (preparation time does not count). */
 synchronized void restartTimer(){deadline=SystemClock.elapsedRealtime()+300000L;}
 boolean valid(){return running&&SystemClock.elapsedRealtime()<deadline;}

 void start() throws IOException {
  // The previous session's listener can take a moment to be released after close(): retry briefly.
  ServerSocket l=null; for(int attempt=0;l==null;attempt++){
   ServerSocket t=new ServerSocket();
   try{t.setReuseAddress(true);t.bind(new InetSocketAddress(PORT),50);l=t;}
   catch(BindException e){try{t.close();}catch(IOException ignored){} if(attempt>=10)throw e; try{Thread.sleep(100);}catch(InterruptedException ie){throw e;}}
  }
  listener=l; running=true;
  new Thread(new Runnable(){public void run(){acceptLoop();}},"accept").start();
 }

 void acceptLoop(){
  while(running){
   try{slots.acquire();}catch(InterruptedException e){return;}
   Socket c;
   try{c=listener.accept();}catch(IOException e){slots.release();if(running)stop();return;}
   if(!running){close(c);slots.release();return;}
   clients.add(c);
   try{new Thread(new Client(c),"client").start();}catch(Throwable t){clients.remove(c);close(c);slots.release();}
  }
 }

 void stop(){running=false; try{if(listener!=null)listener.close();}catch(IOException ignored){} synchronized(clients){for(Socket s:clients)close(s); clients.clear();}}
 static void close(Socket s){try{s.close();}catch(IOException ignored){}}

 final class Client implements Runnable {
  final Socket s; Client(Socket s){this.s=s;}
  public void run(){try{s.setTcpNoDelay(true);handle(s);}catch(Exception ignored){}finally{clients.remove(s);close(s);slots.release();}}
 }

 /** Serves requests on one connection, keeping it open between requests when the client allows it. */
 void handle(Socket s)throws IOException{
  InputStream in=new BufferedInputStream(s.getInputStream(),4096); OutputStream out=new BufferedOutputStream(s.getOutputStream(),16384);
  for(int n=0;n<MAX_REQUESTS_PER_CONNECTION&&running;n++){
   s.setSoTimeout(n==0?FIRST_REQUEST_TIMEOUT:IDLE_TIMEOUT);
   boolean keep=serve(in,out); out.flush();
   if(!keep)break;
  }
 }

 /** Returns null at end of stream before any byte. */
 static String line(InputStream in,int limit)throws IOException {ByteArrayOutputStream b=new ByteArrayOutputStream(); int c; boolean any=false; while((c=in.read())!=-1){any=true; if(c=='\n')break; if(b.size()>=limit)throw new IOException("header too long"); if(c!='\r')b.write(c);} return any?b.toString("ISO-8859-1"):null;}
 static String esc(String x){return x.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");}
 static void text(OutputStream o,String x)throws IOException{o.write(x.getBytes("UTF-8"));}
 static void headers(OutputStream o,String status,String type,long length,String extra,boolean keep,boolean cacheable)throws IOException {text(o,"HTTP/1.1 "+status+"\r\n"+(keep?"Connection: keep-alive\r\nKeep-Alive: timeout="+(IDLE_TIMEOUT/1000)+"\r\n":"Connection: close\r\n")+"Cache-Control: "+(cacheable?"private, max-age=600":"no-store")+"\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'; img-src 'self'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'\r\nContent-Type: "+type+"\r\n"+(length>=0?"Content-Length: "+length+"\r\n":"")+extra+"\r\n");}
 static void error(OutputStream o,String status,boolean keep)throws IOException {byte[] b=status.getBytes("UTF-8");headers(o,status,"text/plain; charset=utf-8",b.length,"",keep,false);o.write(b);}

 /** Handles one request. Returns whether the connection may be reused. */
 boolean serve(InputStream in,OutputStream out)throws IOException {
  String first=line(in,4096); if(first==null)return false;
  String[] parts=first.split(" "); if(parts.length!=3){error(out,"400 Bad Request",false);return false;}
  String range=null; boolean keep="HTTP/1.1".equals(parts[2]); int size=0;
  while(true){String h=line(in,4096); if(h==null){keep=false;break;} size+=h.length(); if(size>16384)throw new IOException("headers too long"); if(h.length()==0)break; String lower=h.toLowerCase(Locale.US); if(lower.startsWith("range:"))range=h.substring(6).trim(); else if(lower.startsWith("connection:")&&lower.indexOf("close")>=0)keep=false;}
  if(!"GET".equals(parts[0])){error(out,"405 Method Not Allowed",false);return false;} if(!valid()){error(out,"410 Gone",false);return false;}
  String prefix="/"+token+"/"; String path=parts[1]; if(!path.startsWith(prefix)||path.indexOf('?')>=0||path.indexOf('%')>=0){error(out,"404 Not Found",keep);return keep;} String route=path.substring(prefix.length());
  if(route.length()==0){page(out,keep);return keep;} if(route.equals("all.zip")){zip(out);return false;}
  String[] p=route.split("/"); if(p.length!=2||!(p[0].equals("file")||p[0].equals("preview")||p[0].equals("thumb"))||!p[1].matches("[0-9]{1,8}")){error(out,"404 Not Found",keep);return keep;}
  int id;try{id=Integer.parseInt(p[1]);}catch(NumberFormatException e){error(out,"404 Not Found",keep);return keep;} if(id<0||id>=files.size()){error(out,"404 Not Found",keep);return keep;}
  Media m=files.get(id); if(!m.file.isFile()){error(out,"404 Not Found",keep);return keep;}
  if(!p[0].equals("file")){preview(out,m,p[0].equals("thumb"),keep);return keep;}
  return download(out,m.file,range,keep)&&keep;
 }

 void page(OutputStream out,boolean keep)throws IOException {
  StringBuilder h=new StringBuilder("<!doctype html><html lang='ja'><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>Alpha Share</title><style>body{font:16px system-ui,sans-serif;margin:0;background:#111;color:#eee}main{max-width:850px;margin:auto;padding:20px}a{color:#9cd2ff}header{display:flex;justify-content:space-between;align-items:center}.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(155px,1fr));gap:16px}.card{background:#252525;border-radius:10px;padding:10px;overflow-wrap:anywhere}.card img{width:100%;height:150px;object-fit:contain;background:#111}.button{display:inline-block;background:#eee;color:#111;padding:10px;border-radius:7px;text-decoration:none}small{color:#bbb}</style><main><header><h1>Alpha Share</h1><a class='button' href='all.zip'>ZIP ↓</a></header><p>写真を受け取る / Receive files</p><div class='grid'>");
  for(int i=0;i<files.size();i++){File f=files.get(i).file; h.append("<div class='card'><a href='preview/").append(i).append("'><img loading='lazy' decoding='async' src='thumb/").append(i).append("' alt='Preview'></a><p>").append(esc(f.getName())).append("</p><small>").append(f.length()/1024).append(" KB</small><p><a href='file/").append(i).append("'>オリジナルを保存 / Download</a></p></div>");}
  h.append("</div><p><small>端末間の直接転送 / Direct transfer</small></p></main></html>");byte[] b=h.toString().getBytes("UTF-8");headers(out,"200 OK","text/html; charset=utf-8",b.length,"",keep,false);out.write(b);
 }

 /**
  * Thumbnails use the small JPEG already stored in the file, sent without decoding.
  * Previews use the ARW preview image, or a downscaled decode for JPEG and video.
  */
 void preview(OutputStream out,Media m,boolean thumb,boolean keep)throws IOException {
  File f=m.file; byte[] data=thumb?m.thumbnailJpeg():null;
  if(data==null&&m.kind==Media.RAW){try{data=ImageMeta.largestJpeg(f);}catch(Exception ignored){}}
  if(data==null&&m.kind==Media.PHOTO){try{int max=thumb?320:1280;data=Thumbs.jpeg(Thumbs.decodeFile(f.getPath(),max,max));}catch(OutOfMemoryError ignored){}}
  if(data==null&&m.kind==Media.VIDEO){try{synchronized(Thumbs.HEAVY_DECODE){data=Thumbs.jpeg(android.media.ThumbnailUtils.createVideoThumbnail(f.getPath(),android.provider.MediaStore.Video.Thumbnails.MINI_KIND));}}catch(Throwable ignored){}}
  if(data==null){error(out,"404 Not Found",keep);return;}headers(out,"200 OK","image/jpeg",data.length,"",keep,true);out.write(data);
 }

 /** Returns false if the response was cut short (expiry), so the connection must not be reused. */
 boolean download(OutputStream out,File f,String range,boolean keep)throws IOException {
  long len=f.length(),start=0,end=len-1;boolean partial=false; if(range!=null){try{if(!range.matches("bytes=[0-9]+-[0-9]*"))throw new Exception();String[] a=range.substring(6).split("-",-1);start=Long.parseLong(a[0]);if(a[1].length()>0)end=Math.min(end,Long.parseLong(a[1]));if(start>end||start>=len)throw new Exception();partial=true;}catch(Exception e){headers(out,"416 Range Not Satisfiable","text/plain",0,"Content-Range: bytes */"+len+"\r\n",keep,false);return true;}}
  String n=f.getName().toLowerCase(Locale.US);String type=(n.endsWith(".jpg")||n.endsWith(".jpeg"))?"image/jpeg":"application/octet-stream";
  String safe=f.getName().replaceAll("[^A-Za-z0-9._-]","_");headers(out,partial?"206 Partial Content":"200 OK",type,end-start+1,"Accept-Ranges: bytes\r\nContent-Disposition: attachment; filename=\""+safe+"\"\r\n"+(partial?"Content-Range: bytes "+start+"-"+end+"/"+len+"\r\n":""),keep,false);
  RandomAccessFile in=new RandomAccessFile(f,"r");try{in.seek(start);return copy(in,out,end-start+1);}finally{in.close();}
 }
 boolean copy(RandomAccessFile in,OutputStream out,long remaining)throws IOException {byte[] b=new byte[32768];while(remaining>0&&valid()){int n=in.read(b,0,(int)Math.min(b.length,remaining));if(n<0)break;out.write(b,0,n);remaining-=n;}return remaining==0;}
 void zip(OutputStream out)throws IOException {
  // The legacy Android ZIP implementation may not support ZIP64: fail before sending partial output.
  long sum=0;for(Media m:files){if(m.file.length()>=0xffffffffL||!m.file.isFile()){error(out,"413 Content Too Large",false);return;}sum+=m.file.length();} if(sum+(long)files.size()*1024L+65536L>=0xffffffffL||files.size()>=65535){error(out,"413 Content Too Large",false);return;}
  headers(out,"200 OK","application/zip",-1,"Content-Disposition: attachment; filename=\"AlphaShare.zip\"\r\n",false,false);ZipOutputStream z=new ZipOutputStream(out);z.setLevel(0);int i=0;for(Media m:files){if(!valid())throw new IOException("expired");String name=m.file.getName().replaceAll("[^A-Za-z0-9._-]","_");z.putNextEntry(new ZipEntry(String.format(Locale.US,"%04d_",++i)+name));RandomAccessFile f=new RandomAccessFile(m.file,"r");try{if(!copy(f,z,f.length()))throw new IOException("expired");}finally{f.close();}z.closeEntry();}z.finish();
 }
}
