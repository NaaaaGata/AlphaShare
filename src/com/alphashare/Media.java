package com.alphashare;

import java.io.*;
import java.util.*;
import android.media.ExifInterface;

/** Immutable selection entries. The server receives only these files, never a client path. */
final class Media {
 final File file; final long date; boolean selected;
 Media(File f, long d) { file=f; date=d; }
 static boolean supported(String n) { n=n.toLowerCase(Locale.US); return n.endsWith(".jpg")||n.endsWith(".jpeg")||n.endsWith(".arw")||n.endsWith(".mp4")||n.endsWith(".mts")||n.endsWith(".m2ts")||n.endsWith(".mov"); }
 static List<Media> scan(File root) throws IOException {
  File base=root.getCanonicalFile(); ArrayList<Media> out=new ArrayList<Media>();
  for(String name:new String[]{"DCIM","MP_ROOT","PRIVATE"}) walk(base,new File(base,name),0,out,new HashSet<String>());
  Collections.sort(out,new Comparator<Media>() { public int compare(Media a,Media b) { return a.date==b.date?b.file.getName().compareToIgnoreCase(a.file.getName()):(a.date>b.date?-1:1); }}); return out;
 }
 static void walk(File base,File dir,int depth,List<Media> out,Set<String> seen) throws IOException {
  if(depth>12||!dir.exists()) return; File canonical=dir.getCanonicalFile(); String path=canonical.getPath();
  if(!path.startsWith(base.getPath()+File.separator)||!seen.add(path)) return;
  if(canonical.isDirectory()) { File[] all=canonical.listFiles(); if(all!=null) for(File f:all) walk(base,f,depth+1,out,seen); }
  else if(canonical.isFile()&&supported(canonical.getName())) { long date=canonical.lastModified(); try { ExifInterface e=new ExifInterface(path); String s=e.getAttribute(ExifInterface.TAG_DATETIME); if(s!=null) { java.text.SimpleDateFormat fmt=new java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss",Locale.US); fmt.setLenient(false); date=fmt.parse(s).getTime(); }} catch(Exception ignored){} out.add(new Media(canonical,date)); }
 }
}
