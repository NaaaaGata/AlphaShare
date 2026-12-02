package com.alphashare;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.ByteArrayOutputStream;

/** Bitmap decoding shared by the camera list and the share server. */
final class Thumbs {
 /** Full-image decodes are memory hungry on the camera: allow only one at a time. */
 static final Object HEAVY_DECODE=new Object();

 /** Largest power of two that still keeps one side at least as large as requested. */
 static int sampleSize(int w,int h,int maxW,int maxH){int s=1;while(w/(s*2)>=maxW||h/(s*2)>=maxH)s*=2;return s;}

 static BitmapFactory.Options options(){BitmapFactory.Options o=new BitmapFactory.Options();o.inPreferredConfig=Bitmap.Config.RGB_565;return o;}

 static Bitmap decode(byte[] data,int maxW,int maxH){
  BitmapFactory.Options o=options(); o.inJustDecodeBounds=true; BitmapFactory.decodeByteArray(data,0,data.length,o);
  if(o.outWidth<=0||o.outHeight<=0)return null;
  o.inJustDecodeBounds=false; o.inSampleSize=sampleSize(o.outWidth,o.outHeight,maxW,maxH);
  return BitmapFactory.decodeByteArray(data,0,data.length,o);
 }

 static Bitmap decodeFile(String path,int maxW,int maxH){
  BitmapFactory.Options o=options(); o.inJustDecodeBounds=true; BitmapFactory.decodeFile(path,o);
  if(o.outWidth<=0||o.outHeight<=0)return null;
  o.inJustDecodeBounds=false; o.inSampleSize=sampleSize(o.outWidth,o.outHeight,maxW,maxH);
  synchronized(HEAVY_DECODE){return BitmapFactory.decodeFile(path,o);}
 }

 static byte[] jpeg(Bitmap b){
  if(b==null)return null;
  try{ByteArrayOutputStream out=new ByteArrayOutputStream();return b.compress(Bitmap.CompressFormat.JPEG,80,out)?out.toByteArray():null;}
  finally{b.recycle();}
 }
}
