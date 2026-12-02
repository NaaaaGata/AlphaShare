package com.alphashare;
import java.io.*;
import java.util.*;
/** Read a bounded JPEG preview from TIFF IFDs without reading a RAW file into memory. */
final class EmbeddedJpeg {
 private final RandomAccessFile f; private final long size; private boolean little; private long bestOffset,bestLength; private final Set<Long> seen=new HashSet<Long>();
 private EmbeddedJpeg(File file)throws IOException{f=new RandomAccessFile(file,"r");size=f.length();}
 static byte[] read(File file)throws IOException{EmbeddedJpeg r=new EmbeddedJpeg(file);try{return r.run();}finally{r.f.close();}}
 private int u16()throws IOException{int a=f.readUnsignedByte(),b=f.readUnsignedByte();return little?(a|b<<8):(a<<8|b);}
 private long u32()throws IOException{long a=u16(),b=u16();return little?(a|(b<<16)):((a<<16)|b);}
 private byte[] run()throws IOException {if(size<8)return null;int a=f.readUnsignedByte(),b=f.readUnsignedByte();if(a=='I'&&b=='I')little=true;else if(a=='M'&&b=='M')little=false;else return null;if(u16()!=42)return null;long first=u32();walk(first,0);if(bestLength<=0||bestLength>8*1024*1024)return null;byte[] result=new byte[(int)bestLength];f.seek(bestOffset);f.readFully(result);return result;}
 private void walk(long pos,int depth)throws IOException{if(depth>4||seen.size()>=32||pos<8||pos>size-2||!seen.add(pos))return;f.seek(pos);int count=u16();if(count>1024||pos+2L+count*12L+4>size)return;long jpegOff=0,jpegLen=0;ArrayList<Long> children=new ArrayList<Long>();for(int i=0;i<count;i++){f.seek(pos+2L+i*12L);int tag=u16(),type=u16();long num=u32(),value=u32();if(tag==0x201&&num==1)jpegOff=value;else if(tag==0x202&&num==1)jpegLen=value;else if(tag==0x14a&&type==4&&num>0&&num<=16){if(num==1)children.add(value);else if(value>=8&&value+4*num<=size){f.seek(value);for(int j=0;j<num;j++)children.add(u32());}}}if(jpegOff>0&&jpegLen>bestLength&&jpegLen<=8*1024*1024&&jpegOff<=size-jpegLen){f.seek(jpegOff);if(f.readUnsignedByte()==0xff&&f.readUnsignedByte()==0xd8){bestOffset=jpegOff;bestLength=jpegLen;}}f.seek(pos+2L+count*12L);long next=u32();if(next!=0)children.add(next);for(long child:children)walk(child,depth+1);}
}
