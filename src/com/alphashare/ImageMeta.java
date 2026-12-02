package com.alphashare;

import java.io.*;
import java.util.*;

/**
 * Minimal, bounded TIFF/Exif reader for JPEG and ARW files.
 * Reads the capture date and the offsets of the embedded JPEG images using a handful of
 * block reads (one per IFD) instead of the byte-by-byte access or full-file decoding.
 */
final class ImageMeta {
 static final long MAX_JPEG=8L*1024*1024;
 /** Capture date in local time (DateTimeOriginal, else DateTime), or -1. */
 long date=-1;
 /** Smallest and largest embedded JPEG (absolute file offsets). Length 0 means none. */
 long smallOffset,smallLength,largeOffset,largeLength;

 private RandomAccessFile f; private long size,base,limit; private boolean little; private int ifds;
 private long dateOriginal=-1,dateTime=-1; private final Set<Long> seen=new HashSet<Long>(); private final byte[] tmp=new byte[20];

 /** Never throws: unreadable or malformed files give an empty result. */
 static ImageMeta read(File file){
  ImageMeta m=new ImageMeta(); RandomAccessFile raf=null;
  try{raf=new RandomAccessFile(file,"r");m.f=raf;m.parse();}catch(IOException ignored){}catch(RuntimeException ignored){}
  finally{m.f=null;if(raf!=null)try{raf.close();}catch(IOException ignored){}}
  m.date=m.dateOriginal>0?m.dateOriginal:m.dateTime; return m;
 }

 /** Largest embedded JPEG (for ARW this is the camera's preview image), or null. */
 static byte[] largestJpeg(File file)throws IOException{ImageMeta m=read(file);return m.largeLength>0?slice(file,m.largeOffset,m.largeLength):null;}

 /** Reads a JPEG stored at the given position, or null if it is not a JPEG. */
 static byte[] slice(File file,long offset,long length)throws IOException{
  if(offset<0||length<4||length>MAX_JPEG)return null;
  RandomAccessFile raf=new RandomAccessFile(file,"r");
  try{if(offset+length>raf.length())return null;byte[] b=new byte[(int)length];raf.seek(offset);raf.readFully(b);return (b[0]&255)==0xFF&&(b[1]&255)==0xD8?b:null;}
  finally{raf.close();}
 }

 private void parse()throws IOException{
  size=f.length(); if(size<8)return; f.readFully(tmp,0,2); int a=tmp[0]&255,b=tmp[1]&255;
  if(a==0xFF&&b==0xD8)parseJpeg();
  else if((a=='I'&&b=='I')||(a=='M'&&b=='M')){base=0;limit=size;parseTiff();}
 }

 /** Finds the Exif APP1 segment, which cameras write directly after SOI. */
 private void parseJpeg()throws IOException{
  long pos=2;
  for(int n=0;n<32&&pos+4<=size;n++){
   f.seek(pos); f.readFully(tmp,0,4);
   if((tmp[0]&255)!=0xFF)return;
   int marker=tmp[1]&255;
   if(marker==0xFF){pos++;continue;}
   if(marker==0x01||(marker>=0xD0&&marker<=0xD8)){pos+=2;continue;}
   if(marker==0xDA||marker==0xD9)return;
   int len=((tmp[2]&255)<<8)|(tmp[3]&255); if(len<2)return;
   if(marker==0xE1&&len>=16){f.readFully(tmp,0,6);if(tmp[0]=='E'&&tmp[1]=='x'&&tmp[2]=='i'&&tmp[3]=='f'&&tmp[4]==0&&tmp[5]==0){base=pos+10;limit=Math.min(size,pos+2+len);parseTiff();return;}}
   pos+=2L+len;
  }
 }

 private void parseTiff()throws IOException{
  if(limit-base<8)return; f.seek(base); f.readFully(tmp,0,8);
  if(tmp[0]=='I'&&tmp[1]=='I')little=true; else if(tmp[0]=='M'&&tmp[1]=='M')little=false; else return;
  if(u16(tmp,2)!=42)return;
  walk(u32(tmp,4),0,false);
 }

 private void walk(long off,int depth,boolean exif)throws IOException{
  if(depth>4||ifds>=32||off<8||!seen.add(off))return;
  long pos=base+off; if(pos+2>limit)return; ifds++;
  f.seek(pos); f.readFully(tmp,0,2); int count=u16(tmp,0);
  if(count==0||count>1024||pos+2+count*12L>limit)return;
  boolean hasNext=pos+2+count*12L+4<=limit;
  byte[] e=new byte[count*12+(hasNext?4:0)]; f.readFully(e);
  long jpegOff=0,jpegLen=0; ArrayList<Long> children=new ArrayList<Long>(),exifs=new ArrayList<Long>();
  for(int i=0;i<count;i++){
   int p=i*12,tag=u16(e,p),type=u16(e,p+2); long num=u32(e,p+4),value=type==3?u16(e,p+8):u32(e,p+8);
   if(tag==0x201&&num==1)jpegOff=value;
   else if(tag==0x202&&num==1)jpegLen=value;
   else if(tag==0x8769&&num==1&&!exif)exifs.add(value);
   else if(tag==0x14a&&(type==4||type==13)&&num>0&&num<=16){
    if(num==1)children.add(value);
    else if(base+value+4*num<=limit){byte[] arr=new byte[(int)(4*num)];f.seek(base+value);f.readFully(arr);for(int j=0;j<num;j++)children.add(u32(arr,j*4));}
   }
   else if(tag==0x9003&&type==2&&num>=19&&dateOriginal<0)dateOriginal=readDate(value);
   else if(tag==0x132&&type==2&&num>=19&&dateTime<0)dateTime=readDate(value);
  }
  if(jpegOff>0&&jpegLen>=4&&jpegLen<=MAX_JPEG&&base+jpegOff+jpegLen<=limit){
   long abs=base+jpegOff; f.seek(abs); f.readFully(tmp,0,2);
   if((tmp[0]&255)==0xFF&&(tmp[1]&255)==0xD8){
    if(smallLength==0||jpegLen<smallLength){smallOffset=abs;smallLength=jpegLen;}
    if(jpegLen>largeLength){largeOffset=abs;largeLength=jpegLen;}
   }
  }
  if(hasNext&&!exif){long next=u32(e,count*12);if(next!=0)children.add(next);}
  for(long child:children)walk(child,depth+1,false);
  for(long x:exifs)walk(x,depth+1,true);
 }

 private long readDate(long off)throws IOException{
  long pos=base+off; if(off<8||pos+19>limit)return -1;
  long back=f.getFilePointer(); f.seek(pos); f.readFully(tmp,0,19); f.seek(back);
  return parseDate(tmp);
 }

 /** Parses "YYYY:MM:DD HH:MM:SS" in local time; -1 for invalid values such as all zeros. */
 static long parseDate(byte[] s){
  int[] v=new int[6]; int[] at={0,5,8,11,14,17};
  for(int i=0;i<6;i++){int n=i==0?4:2,x=0;for(int j=0;j<n;j++){int d=s[at[i]+j]-'0';if(d<0||d>9)return -1;x=x*10+d;}v[i]=x;}
  if(v[0]<1970||v[1]<1||v[1]>12||v[2]<1||v[2]>31||v[3]>23||v[4]>59||v[5]>60)return -1;
  Calendar c=new GregorianCalendar(); c.clear(); c.set(v[0],v[1]-1,v[2],v[3],v[4],v[5]); return c.getTimeInMillis();
 }

 private int u16(byte[] b,int p){int a=b[p]&255,c=b[p+1]&255;return little?(a|c<<8):(a<<8|c);}
 private long u32(byte[] b,int p){long a=u16(b,p),c=u16(b,p+2);return little?(a|(c<<16)):((a<<16)|c);}
}
