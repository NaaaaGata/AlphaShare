package com.alphashare;
import java.io.*;import java.nio.*;import java.util.*;
public class MediaTest {
 static void ok(boolean x,String m){if(!x)throw new AssertionError(m);}

 static byte[] fakeJpeg(int size,int fill){byte[] b=new byte[size];Arrays.fill(b,(byte)fill);b[0]=(byte)0xFF;b[1]=(byte)0xD8;b[size-2]=(byte)0xFF;b[size-1]=(byte)0xD9;return b;}
 static void entry(ByteBuffer b,int tag,int type,int count,int value){b.putShort((short)tag);b.putShort((short)type);b.putInt(count);b.putInt(value);}
 static byte[] ascii(String s)throws Exception{byte[] a=s.getBytes("US-ASCII");return Arrays.copyOf(a,20);}

 /** TIFF with IFD0 (DateTime, large JPEG, Exif pointer) -> IFD1 (small JPEG), and an Exif IFD (DateTimeOriginal). */
 static byte[] tiff(ByteOrder order,String dateTime,String dateOriginal,byte[] large,byte[] small)throws Exception{
  ByteBuffer b=ByteBuffer.allocate(1024+large.length+small.length).order(order);
  int ifd0=8,ifd1=ifd0+2+4*12+4,exif=ifd1+2+2*12+4,data=exif+2+12+4,dDT=data,dDO=data+20,dLarge=data+40,dSmall=dLarge+large.length;
  b.put((byte)(order==ByteOrder.LITTLE_ENDIAN?'I':'M'));b.put((byte)(order==ByteOrder.LITTLE_ENDIAN?'I':'M'));b.putShort((short)42);b.putInt(ifd0);
  b.position(ifd0);b.putShort((short)4);entry(b,0x132,2,20,dDT);entry(b,0x201,4,1,dLarge);entry(b,0x202,4,1,large.length);entry(b,0x8769,4,1,exif);b.putInt(ifd1);
  b.putShort((short)2);entry(b,0x201,4,1,dSmall);entry(b,0x202,4,1,small.length);b.putInt(0);
  b.putShort((short)1);entry(b,0x9003,2,20,dDO);b.putInt(0);
  b.position(dDT);b.put(ascii(dateTime));b.position(dDO);b.put(ascii(dateOriginal));b.position(dLarge);b.put(large);b.put(small);
  return Arrays.copyOf(b.array(),dSmall+small.length);
 }

 /** JPEG with an Exif APP1 segment (big-endian TIFF inside, as many cameras write) followed by image data. */
 static byte[] exifJpeg(String dateOriginal,byte[] thumb)throws Exception{
  byte[] t=tiff(ByteOrder.BIG_ENDIAN,"2001:01:01 00:00:00",dateOriginal,new byte[0],thumb);
  ByteArrayOutputStream o=new ByteArrayOutputStream();
  o.write(new byte[]{(byte)0xFF,(byte)0xD8,(byte)0xFF,(byte)0xE1});int len=2+6+t.length;o.write(len>>8);o.write(len&255);o.write("Exif\0\0".getBytes("US-ASCII"));o.write(t);
  o.write(new byte[]{(byte)0xFF,(byte)0xDB,0,4,1,2});o.write(new byte[]{(byte)0xFF,(byte)0xDA,0,2});o.write(new byte[500]);o.write(new byte[]{(byte)0xFF,(byte)0xD9});
  return o.toByteArray();
 }

 static void write(File f,byte[] b)throws Exception{f.getParentFile().mkdirs();FileOutputStream o=new FileOutputStream(f);o.write(b);o.close();}
 static long local(int y,int mo,int d,int h,int mi,int s){Calendar c=new GregorianCalendar();c.clear();c.set(y,mo-1,d,h,mi,s);return c.getTimeInMillis();}
 static void delete(File f){File[] all=f.listFiles();if(all!=null)for(File c:all)delete(c);f.delete();}

 public static void main(String[] args)throws Exception{
  File root=new File(System.getProperty("java.io.tmpdir"),"as-media-"+System.nanoTime()),dcim=new File(root,"DCIM/100MSDCF");
  try{
   // ARW: largest embedded JPEG for previews, smallest for thumbnails, DateTimeOriginal preferred over DateTime.
   byte[] large=fakeJpeg(3000,1),small=fakeJpeg(200,2);
   File arw=new File(dcim,"DSC00002.ARW"); write(arw,tiff(ByteOrder.LITTLE_ENDIAN,"2020:01:01 00:00:00","2024:05:06 07:08:09",large,small));
   ok(Arrays.equals(ImageMeta.largestJpeg(arw),large),"ARW largest JPEG");
   ImageMeta am=ImageMeta.read(arw); ok(am.date==local(2024,5,6,7,8,9),"ARW DateTimeOriginal");
   ok(Arrays.equals(new Media(arw,0).thumbnailJpeg(),small),"ARW small thumbnail");

   // JPEG: Exif thumbnail (IFD1) and date from the APP1 segment, big-endian.
   byte[] thumb=fakeJpeg(150,3); File jpg=new File(dcim,"DSC00001.JPG"); write(jpg,exifJpeg("2024:05:06 07:08:00",thumb));
   ImageMeta jm=ImageMeta.read(jpg); ok(jm.date==local(2024,5,6,7,8,0),"JPEG DateTimeOriginal");
   ok(Arrays.equals(new Media(jpg,0).thumbnailJpeg(),thumb),"JPEG Exif thumbnail");

   // Malformed input never throws and gives no data.
   File junk=new File(dcim,"junk.JPG"); write(junk,new byte[]{(byte)0xFF,(byte)0xD8,(byte)0xFF,(byte)0xE1,(byte)0xFF,(byte)0xFF,1,2,3});
   ImageMeta bad=ImageMeta.read(junk); ok(bad.date==-1&&bad.smallLength==0,"malformed JPEG");
   ok(ImageMeta.parseDate("0000:00:00 00:00:00".getBytes("US-ASCII"))==-1,"zero date rejected");

   // Video with .THM sidecar.
   byte[] thm=fakeJpeg(120,4); File mp4=new File(root,"MP_ROOT/100ANV01/MAH00001.MP4"); write(mp4,new byte[]{0,0,0,1}); write(new File(mp4.getParentFile(),"MAH00001.THM"),thm);
   ok(Arrays.equals(new Media(mp4,0).thumbnailJpeg(),thm),"video sidecar thumbnail");
   File mts=new File(root,"PRIVATE/AVCHD/BDMV/STREAM/00000.MTS"); write(mts,new byte[]{1});
   // Files that must not be listed: XAVC S thumbnails, macOS metadata, unsupported types.
   write(new File(root,"PRIVATE/M4ROOT/THMBNL/C0001T01.JPG"),fakeJpeg(10,5)); write(new File(dcim,"._DSC00001.JPG"),new byte[]{1}); write(new File(dcim,"notes.txt"),new byte[]{1});
   junk.delete();
   mp4.setLastModified(local(2024,5,7,0,0,0)); mts.setLastModified(local(2024,5,1,0,0,0));

   File cache=new File(root,"cache.txt");
   List<Media> files=Media.scan(root,cache,null);
   StringBuilder names=new StringBuilder(); for(Media m:files)names.append(m.file.getName()).append(',');
   ok(names.toString().equals("MAH00001.MP4,DSC00002.ARW,DSC00001.JPG,00000.MTS,"),"scan filter and date order: "+names);
   ok(cache.isFile(),"cache written");

   // Second scan: unchanged files (same size and mtime) are taken from the cache without reading Exif.
   long mod=jpg.lastModified(); write(jpg,exifJpeg("2030:01:01 00:00:00",thumb)); jpg.setLastModified(mod);
   files=Media.scan(root,cache,null); ok(files.get(2).file.getName().equals("DSC00001.JPG")&&files.get(2).date==local(2024,5,6,7,8,0),"cache hit");
   ok(Arrays.equals(files.get(2).thumbnailJpeg(),thumb),"cached thumbnail offset");
   // Changed mtime: Exif is read again.
   jpg.setLastModified(mod+2000); files=Media.scan(root,cache,null); ok(files.get(0).file.getName().equals("DSC00001.JPG")&&files.get(0).date==local(2030,1,1,0,0,0),"cache miss after change");
   // Corrupt cache is ignored.
   write(cache,"garbage\n1\t2".getBytes("UTF-8")); ok(Media.scan(root,cache,null).size()==4,"corrupt cache ignored");

   // Original behaviour: files without Exif fall back to mtime, newest first.
   File a=new File(root,"DCIM/old.ARW"),b=new File(root,"DCIM/new.JPG"); write(a,new byte[]{1}); write(b,new byte[]{1}); a.setLastModified(1000000000); b.setLastModified(2000000000);
   files=Media.scan(new File(root,"DCIM").getParentFile()); ok(files.get(files.size()-1).file.getName().equals("old.ARW")&&files.get(files.size()-2).file.getName().equals("new.JPG"),"mtime fallback order");
   System.out.println("PASS Exif date/thumbnail (JPEG, ARW), malformed input, video sidecar, scan folders and order, scan cache");
  }finally{delete(root);}
 }
}
