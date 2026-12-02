package com.alphashare;

import java.io.*;
import java.util.*;

/** Selection entries. The server receives only these files, never a client path. */
final class Media {
 static final int PHOTO=0,RAW=1,VIDEO=2;
 static final String CACHE_HEADER="AlphaShare-scan-1";
 /** Folders where Sony cameras store media. Other PRIVATE folders (thumbnails, databases) are skipped. */
 static final String[][] ROOTS={{"DCIM"},{"MP_ROOT"},{"PRIVATE","AVCHD","BDMV","STREAM"},{"PRIVATE","M4ROOT","CLIP"}};

 final File file; final long date,length,modified; final int kind;
 private long thumbOffset; private int thumbLength; // thumbLength -1: not read yet, 0: none
 boolean selected; String label;

 Media(File f,long d){this(f,d,f.length(),f.lastModified(),0,-1);}
 Media(File f,long d,long len,long mod,long tOff,int tLen){file=f;date=d;length=len;modified=mod;kind=kind(f.getName());thumbOffset=tOff;thumbLength=tLen;}

 static int kind(String n){
  n=n.toLowerCase(Locale.US);
  if(n.endsWith(".jpg")||n.endsWith(".jpeg"))return PHOTO;
  if(n.endsWith(".arw"))return RAW;
  if(n.endsWith(".mp4")||n.endsWith(".mts")||n.endsWith(".m2ts")||n.endsWith(".mov"))return VIDEO;
  return -1;
 }
 static boolean supported(String n){return kind(n)>=0;}

 /** Small JPEG thumbnail stored in the file (Exif IFD1, ARW thumbnail) or a video's .THM sidecar, or null. */
 synchronized byte[] thumbnailJpeg(){
  try{
   if(kind==VIDEO)return sidecar();
   if(thumbLength<0){ImageMeta m=ImageMeta.read(file);thumbOffset=m.smallOffset;thumbLength=(int)Math.min(m.smallLength,Integer.MAX_VALUE);}
   if(thumbLength>0&&thumbLength<=1024*1024)return ImageMeta.slice(file,thumbOffset,thumbLength);
  }catch(IOException ignored){}
  return null;
 }

 private byte[] sidecar()throws IOException{
  String name=file.getName(); int dot=name.lastIndexOf('.'); if(dot<=0)return null; String stem=name.substring(0,dot);
  for(String ext:new String[]{".THM",".thm"}){File t=new File(file.getParentFile(),stem+ext);long len=t.length();if(len>0&&len<=512*1024&&t.isFile())return ImageMeta.slice(t,0,len);}
  return null;
 }

 interface Progress{void found(int count);}

 static List<Media> scan(File root)throws IOException{return scan(root,null,null);}

 /**
  * Lists supported files, newest first. Exif data is read only for files that are new or changed
  * since the previous scan; everything else comes from the cache file (path, size, mtime as key).
  */
 static List<Media> scan(File root,File cacheFile,Progress progress)throws IOException{
  Scan s=new Scan(root.getCanonicalFile(),loadCache(cacheFile),progress);
  for(String[] r:ROOTS){File d=s.base;for(String p:r)d=new File(d,p);s.walk(d,0);}
  Collections.sort(s.out,new Comparator<Media>(){public int compare(Media a,Media b){return a.date==b.date?b.file.getName().compareToIgnoreCase(a.file.getName()):(a.date>b.date?-1:1);}});
  if(cacheFile!=null&&(s.misses>0||s.cache.size()!=s.out.size()))saveCache(cacheFile,s.out);
  if(progress!=null)progress.found(s.out.size());
  return s.out;
 }

 static final class Scan{
  final File base; final String basePath; final Map<String,long[]> cache; final Progress progress;
  final ArrayList<Media> out=new ArrayList<Media>(); final Set<String> seen=new HashSet<String>(); int misses;
  Scan(File b,Map<String,long[]> c,Progress p){base=b;basePath=b.getPath();cache=c;progress=p;}

  void walk(File dir,int depth)throws IOException{
   if(depth>8)return;
   File canonical=dir.getCanonicalFile(); String path=canonical.getPath();
   if(!path.startsWith(basePath+File.separator)||!seen.add(path))return;
   String[] names=canonical.list(); if(names==null)return;
   for(String name:names){
    if(name.length()==0||name.charAt(0)=='.')continue; // also skips macOS "._" files
    File f=new File(canonical,name); int kind=kind(name);
    if(kind<0){if(name.indexOf('.')<0||f.isDirectory())walk(f,depth+1);continue;}
    long len=f.length(),mod=f.lastModified(); long[] c=cache.get(f.getPath()); Media m;
    if(c!=null&&c[0]==len&&c[1]==mod)m=new Media(f,c[2],len,mod,c[3],(int)c[4]);
    else{
     if(!f.isFile())continue;
     misses++; long date=mod,tOff=0; int tLen=0;
     if(kind!=VIDEO){ImageMeta im=ImageMeta.read(f);if(im.date>0)date=im.date;tOff=im.smallOffset;tLen=(int)Math.min(im.smallLength,Integer.MAX_VALUE);}
     m=new Media(f,date,len,mod,tOff,tLen);
    }
    out.add(m);
    if(progress!=null&&out.size()%20==0)progress.found(out.size());
   }
  }
 }

 static Map<String,long[]> loadCache(File cf){
  HashMap<String,long[]> m=new HashMap<String,long[]>(); if(cf==null||!cf.isFile())return m;
  BufferedReader r=null;
  try{
   r=new BufferedReader(new InputStreamReader(new FileInputStream(cf),"UTF-8"),16384);
   if(!CACHE_HEADER.equals(r.readLine()))return m;
   String line; String[] p=new String[6];
   while((line=r.readLine())!=null){
    if(split(line,p)!=6)continue;
    long[] v=new long[5]; for(int i=0;i<5;i++)v[i]=Long.parseLong(p[i+1]);
    m.put(p[0],v);
   }
  }catch(Exception e){m.clear();}
  finally{if(r!=null)try{r.close();}catch(IOException ignored){}}
  return m;
 }

 /** Splits on tabs without regular expressions (String.split is slow on old Android). */
 static int split(String line,String[] out){
  int n=0,start=0;
  for(int i=0;i<=line.length();i++)if(i==line.length()||line.charAt(i)=='\t'){if(n==out.length)return -1;out[n++]=line.substring(start,i);start=i+1;}
  return n;
 }

 static void saveCache(File cf,List<Media> list){
  File tmp=new File(cf.getPath()+".tmp");
  try{
   Writer w=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp),"UTF-8"),16384);
   try{
    w.write(CACHE_HEADER); w.write('\n');
    for(Media m:list){
     String p=m.file.getPath(); if(p.indexOf('\t')>=0||p.indexOf('\n')>=0||p.indexOf('\r')>=0)continue;
     w.write(p+"\t"+m.length+"\t"+m.modified+"\t"+m.date+"\t"+m.thumbOffset+"\t"+m.thumbLength+"\n");
    }
   }finally{w.close();}
   if(!tmp.renameTo(cf)){cf.delete();if(!tmp.renameTo(cf))tmp.delete();}
  }catch(IOException e){tmp.delete();}
 }
}
