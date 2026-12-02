package com.alphashare;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.ExifInterface;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.zip.*;

/** Read-only capability server. Only numeric IDs in the immutable selection are accepted. */
final class ShareServer {
 final List<Media> files; final String token; volatile long deadline; volatile boolean running; ServerSocket listener;
 final Set<Socket> clients=Collections.synchronizedSet(new HashSet<Socket>());
 ShareServer(List<Media> chosen) { files=Collections.unmodifiableList(new ArrayList<Media>(chosen)); byte[] b=new byte[24]; new SecureRandom().nextBytes(b); StringBuilder s=new StringBuilder(); for(byte x:b)s.append(String.format(Locale.US,"%02x",x&255)); token=s.toString(); extend(); }
 synchronized void extend(){deadline=Math.max(deadline,SystemClock.elapsedRealtime())+300000L;}
 boolean valid(){return running&&SystemClock.elapsedRealtime()<deadline;}
 void start() throws IOException {listener=new ServerSocket(8080); running=true; new Thread(new Runnable(){public void run(){ while(running) try {Socket c=listener.accept(); synchronized(clients){if(clients.size()>=4){c.close();continue;} clients.add(c);} new Thread(new Client(c)).start();}catch(IOException e){if(running)stop();}}},"accept").start();}
 void stop(){running=false; try{if(listener!=null)listener.close();}catch(IOException ignored){} synchronized(clients){for(Socket s:clients)try{s.close();}catch(IOException ignored){} clients.clear();}}
 final class Client implements Runnable {final Socket s; Client(Socket s){this.s=s;} public void run(){try{s.setSoTimeout(12000);serve(s);}catch(Exception ignored){}finally{clients.remove(s);try{s.close();}catch(Exception ignored){}}}}
 static String line(InputStream in,int limit)throws IOException {ByteArrayOutputStream b=new ByteArrayOutputStream(); int c; while((c=in.read())!=-1&&c!='\n'){if(b.size()>=limit)throw new IOException("header too long"); if(c!='\r')b.write(c);} return b.toString("ISO-8859-1");}
 static String esc(String x){return x.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");}
 static void text(OutputStream o,String x)throws IOException{o.write(x.getBytes("UTF-8"));}
 static void headers(OutputStream o,String status,String type,long length,String extra)throws IOException {text(o,"HTTP/1.1 "+status+"\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'; img-src 'self'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'\r\nContent-Type: "+type+"\r\n"+(length>=0?"Content-Length: "+length+"\r\n":"")+extra+"\r\n");}
 static void error(OutputStream o,String status)throws IOException {byte[] b=status.getBytes("UTF-8");headers(o,status,"text/plain; charset=utf-8",b.length,"");o.write(b);}
 void serve(Socket s)throws IOException {
  InputStream in=s.getInputStream(); OutputStream out=s.getOutputStream(); String first=line(in,4096); String[] parts=first.split(" "); if(parts.length!=3){error(out,"400 Bad Request");return;}
  String range=null; int size=0; while(true){String h=line(in,4096); size+=h.length(); if(size>16384)throw new IOException("headers too long");if(h.length()==0)break; if(h.toLowerCase(Locale.US).startsWith("range:"))range=h.substring(6).trim();}
  if(!"GET".equals(parts[0])){error(out,"405 Method Not Allowed");return;} if(!valid()){error(out,"410 Gone");return;} String prefix="/"+token+"/"; String path=parts[1]; if(!path.startsWith(prefix)||path.indexOf('?')>=0||path.indexOf('%')>=0){error(out,"404 Not Found");return;} String route=path.substring(prefix.length());
  if(route.length()==0){page(out);return;} if(route.equals("all.zip")){zip(out);return;}
  String[] p=route.split("/"); if(p.length!=2||!(p[0].equals("file")||p[0].equals("preview")||p[0].equals("thumb"))||!p[1].matches("[0-9]{1,8}")){error(out,"404 Not Found");return;}
  int id;try{id=Integer.parseInt(p[1]);}catch(NumberFormatException e){error(out,"404 Not Found");return;} if(id<0||id>=files.size()){error(out,"404 Not Found");return;}
  File f=files.get(id).file; if(!f.isFile()){error(out,"404 Not Found");return;} if(!p[0].equals("file")){preview(out,f,p[0].equals("thumb"));return;} download(out,f,range);
 }
 void page(OutputStream out)throws IOException {
  StringBuilder h=new StringBuilder("<!doctype html><html lang='ja'><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>Alpha Share</title><style>body{font:16px system-ui,sans-serif;margin:0;background:#111;color:#eee}main{max-width:850px;margin:auto;padding:20px}a{color:#9cd2ff}header{display:flex;justify-content:space-between;align-items:center}.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(155px,1fr));gap:16px}.card{background:#252525;border-radius:10px;padding:10px;overflow-wrap:anywhere}.card img{width:100%;height:150px;object-fit:contain;background:#111}.button{display:inline-block;background:#eee;color:#111;padding:10px;border-radius:7px;text-decoration:none}small{color:#bbb}</style><main><header><h1>Alpha Share</h1><a class='button' href='all.zip'>ZIP ↓</a></header><p>写真を受け取る / Receive files</p><div class='grid'>");
  for(int i=0;i<files.size();i++){File f=files.get(i).file; h.append("<div class='card'><a href='preview/").append(i).append("'><img loading='lazy' src='thumb/").append(i).append("' alt='Preview'></a><p>").append(esc(f.getName())).append("</p><small>").append(f.length()/1024).append(" KB</small><p><a href='file/").append(i).append("'>オリジナルを保存 / Download</a></p></div>");}
  h.append("</div><p><small>端末間の直接転送 / Direct transfer</small></p></main></html>");byte[] b=h.toString().getBytes("UTF-8");headers(out,"200 OK","text/html; charset=utf-8",b.length,"");out.write(b);
 }
 void preview(OutputStream out,File f,boolean thumb)throws IOException {
  byte[] data=null;String n=f.getName().toLowerCase(Locale.US); if(n.endsWith(".arw")){try{data=EmbeddedJpeg.read(f);}catch(Exception ignored){}} 
  if(data==null&&(n.endsWith(".jpg")||n.endsWith(".jpeg"))){try{BitmapFactory.Options op=new BitmapFactory.Options();op.inJustDecodeBounds=true;BitmapFactory.decodeFile(f.getPath(),op);op.inJustDecodeBounds=false;int max=thumb?320:1280;op.inSampleSize=1;while(op.outWidth/op.inSampleSize>max*2||op.outHeight/op.inSampleSize>max*2)op.inSampleSize*=2;Bitmap b=BitmapFactory.decodeFile(f.getPath(),op);if(b!=null){ByteArrayOutputStream tmp=new ByteArrayOutputStream();b.compress(Bitmap.CompressFormat.JPEG,75,tmp);b.recycle();data=tmp.toByteArray();}}catch(OutOfMemoryError ignored){}}
  if(data==null&&(n.endsWith(".mp4")||n.endsWith(".mov")||n.endsWith(".mts")||n.endsWith(".m2ts"))){try{Bitmap b=android.media.ThumbnailUtils.createVideoThumbnail(f.getPath(),android.provider.MediaStore.Video.Thumbnails.MINI_KIND);if(b!=null){ByteArrayOutputStream tmp=new ByteArrayOutputStream();b.compress(Bitmap.CompressFormat.JPEG,75,tmp);b.recycle();data=tmp.toByteArray();}}catch(Throwable ignored){}}
  if(data==null){error(out,"404 Not Found");return;}headers(out,"200 OK","image/jpeg",data.length,"");out.write(data);
 }
 void download(OutputStream out,File f,String range)throws IOException {
  long len=f.length(),start=0,end=len-1;boolean partial=false; if(range!=null){try{if(!range.matches("bytes=[0-9]+-[0-9]*"))throw new Exception();String[] a=range.substring(6).split("-",-1);start=Long.parseLong(a[0]);if(a[1].length()>0)end=Math.min(end,Long.parseLong(a[1]));if(start>end||start>=len)throw new Exception();partial=true;}catch(Exception e){headers(out,"416 Range Not Satisfiable","text/plain",0,"Content-Range: bytes */"+len+"\r\n");return;}}
  String n=f.getName().toLowerCase(Locale.US);String type=(n.endsWith(".jpg")||n.endsWith(".jpeg"))?"image/jpeg":"application/octet-stream";
  String safe=f.getName().replaceAll("[^A-Za-z0-9._-]","_");headers(out,partial?"206 Partial Content":"200 OK",type,end-start+1,"Accept-Ranges: bytes\r\nContent-Disposition: attachment; filename=\""+safe+"\"\r\n"+(partial?"Content-Range: bytes "+start+"-"+end+"/"+len+"\r\n":""));
  RandomAccessFile in=new RandomAccessFile(f,"r");try{in.seek(start);copy(in,out,end-start+1);}finally{in.close();}
 }
 void copy(RandomAccessFile in,OutputStream out,long remaining)throws IOException {byte[] b=new byte[32768];while(remaining>0&&valid()){int n=in.read(b,0,(int)Math.min(b.length,remaining));if(n<0)break;out.write(b,0,n);remaining-=n;}}
 void zip(OutputStream out)throws IOException {
  // The legacy Android ZIP implementation may not support ZIP64: fail before sending partial output.
  long sum=0;for(Media m:files){if(m.file.length()>=0xffffffffL||!m.file.isFile()){error(out,"413 Content Too Large");return;}sum+=m.file.length();} if(sum+(long)files.size()*1024L+65536L>=0xffffffffL||files.size()>=65535){error(out,"413 Content Too Large");return;}
  headers(out,"200 OK","application/zip",-1,"Content-Disposition: attachment; filename=\"AlphaShare.zip\"\r\n");ZipOutputStream z=new ZipOutputStream(out);z.setLevel(0);int i=0;for(Media m:files){if(!valid())throw new IOException("expired");String name=m.file.getName().replaceAll("[^A-Za-z0-9._-]","_");z.putNextEntry(new ZipEntry(String.format(Locale.US,"%04d_",++i)+name));RandomAccessFile f=new RandomAccessFile(m.file,"r");try{copy(f,z,f.length());}finally{f.close();}z.closeEntry();}z.finish();
 }
}
