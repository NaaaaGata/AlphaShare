package com.alphashare;
import java.io.*;import java.net.*;import java.util.*;import java.util.zip.*;
public class ServerTest {
 static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
 static byte[] readAll(Socket s)throws Exception{ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] buf=new byte[4096];int n;while((n=s.getInputStream().read(buf))!=-1)b.write(buf,0,n);s.close();return b.toByteArray();}
 static byte[] request(String req)throws Exception{Socket s=new Socket("127.0.0.1",8080);s.setSoTimeout(3000);s.getOutputStream().write(req.getBytes("ISO-8859-1"));return readAll(s);}
 static String get(String path)throws Exception{return new String(request("GET "+path+" HTTP/1.1\r\nHost: local\r\nConnection: close\r\n\r\n"),"ISO-8859-1");}

 /** Reads one response with Content-Length from a persistent connection. */
 static String[] response(InputStream in)throws Exception{
  StringBuilder head=new StringBuilder(); int c; while(!head.toString().endsWith("\r\n\r\n")){c=in.read();if(c<0)throw new EOFException();head.append((char)c);}
  int len=0; for(String h:head.toString().split("\r\n"))if(h.toLowerCase(Locale.US).startsWith("content-length:"))len=Integer.parseInt(h.substring(15).trim());
  byte[] body=new byte[len]; new DataInputStream(in).readFully(body); return new String[]{head.toString(),new String(body,"ISO-8859-1")};
 }

 public static void main(String[] args)throws Exception{
  File d=new File(System.getProperty("java.io.tmpdir"),"as-test-"+System.nanoTime());check(d.mkdir(),"mkdir");
  File a=new File(d,"selected.jpg"),b=new File(d,"secret.jpg"),c=new File(d,"exif.jpg");write(a,"selected-content".getBytes("UTF-8"));write(b,"secret-content".getBytes("UTF-8"));
  byte[] thumb=MediaTest.fakeJpeg(150,7); write(c,MediaTest.exifJpeg("2024:01:02 03:04:05",thumb));
  ShareServer server=new ShareServer(Arrays.asList(new Media(a,1),new Media(c,1)));server.start();
  try{
   String p="/"+server.token+"/";
   check(server.token.matches("[0-9a-f]{48}"),"token");check(get(p).contains("selected.jpg"),"page");check(!get(p).contains("secret.jpg"),"not in list");
   check(get(p+"file/0").endsWith("selected-content"),"file");check(get(p+"file/2").startsWith("HTTP/1.1 404"),"outside selection");
   check(get(p+"file/../secret.jpg").startsWith("HTTP/1.1 404"),"traversal");check(get(p+"file/%2e%2e").startsWith("HTTP/1.1 404"),"encoded traversal");check(get("/wrong/file/0").startsWith("HTTP/1.1 404"),"token");
   check(new String(request("POST "+p+" HTTP/1.1\r\n\r\n"),"ISO-8859-1").startsWith("HTTP/1.1 405"),"read only");
   String range=new String(request("GET "+p+"file/0 HTTP/1.1\r\nRange: bytes=0-7\r\nConnection: close\r\n\r\n"),"ISO-8859-1");check(range.startsWith("HTTP/1.1 206")&&range.endsWith("selected"),"range");
   check(new String(request("GET "+p+"file/0 HTTP/1.0\r\n\r\n"),"ISO-8859-1").endsWith("selected-content"),"HTTP/1.0 closes");

   // Thumbnail: the Exif thumbnail bytes are sent as they are, and may be cached by the browser.
   byte[] t=request("GET "+p+"thumb/1 HTTP/1.1\r\nConnection: close\r\n\r\n");int tb=index(t,new byte[]{13,10,13,10})+4;String th=new String(t,0,tb,"ISO-8859-1");
   check(th.startsWith("HTTP/1.1 200")&&th.contains("Cache-Control: private")&&Arrays.equals(Arrays.copyOfRange(t,tb,t.length),thumb),"exif thumbnail served without decoding");
   check(get(p).contains("Cache-Control: no-store"),"page not cached");

   // Keep-alive: several requests on one connection.
   Socket ka=new Socket("127.0.0.1",8080);ka.setSoTimeout(3000);OutputStream ko=ka.getOutputStream();InputStream ki=new BufferedInputStream(ka.getInputStream());
   for(int i=0;i<3;i++){ko.write(("GET "+p+"file/0 HTTP/1.1\r\nHost: local\r\n\r\n").getBytes("ISO-8859-1"));ko.flush();String[] r=response(ki);check(r[0].startsWith("HTTP/1.1 200")&&r[0].contains("Connection: keep-alive")&&r[1].equals("selected-content"),"keep-alive "+i);}
   ka.close();

   // More simultaneous connections than worker slots: all are answered (previously connections beyond 4 were dropped).
   Socket[] many=new Socket[ShareServer.MAX_CONNECTIONS+4];
   for(int i=0;i<many.length;i++){many[i]=new Socket("127.0.0.1",8080);many[i].setSoTimeout(5000);many[i].getOutputStream().write(("GET "+p+"file/0 HTTP/1.1\r\nConnection: close\r\n\r\n").getBytes("ISO-8859-1"));}
   for(int i=0;i<many.length;i++)check(new String(readAll(many[i]),"ISO-8859-1").endsWith("selected-content"),"concurrent connection "+i);

   byte[] z=request("GET "+p+"all.zip HTTP/1.1\r\n\r\n");int body=index(z,new byte[]{13,10,13,10})+4;ZipInputStream zin=new ZipInputStream(new ByteArrayInputStream(z,body,z.length-body));
   check(zin.getNextEntry().getName().equals("0001_selected.jpg"),"zip name");ByteArrayOutputStream content=new ByteArrayOutputStream();int ch;while((ch=zin.read())!=-1)content.write(ch);check(content.toString("UTF-8").equals("selected-content"),"zip content");
   check(zin.getNextEntry().getName().equals("0002_exif.jpg"),"zip second");check(zin.getNextEntry()==null,"zip selection");
   server.deadline=0;check(get(p).startsWith("HTTP/1.1 410"),"expiry");
   // Restarting right after a session (port reuse).
   server.stop();server=new ShareServer(Arrays.asList(new Media(a,1)));server.start();check(get("/"+server.token+"/file/0").endsWith("selected-content"),"restart on same port");
   System.out.println("PASS token, selection, traversal, HTTP method, range, thumbnail, keep-alive, concurrency, zip, expiry, restart");
  }finally{server.stop();a.delete();b.delete();c.delete();d.delete();}
 }
 static void write(File f,byte[] s)throws Exception{FileOutputStream o=new FileOutputStream(f);o.write(s);o.close();}static int index(byte[] a,byte[] b){outer:for(int i=0;i<=a.length-b.length;i++){for(int j=0;j<b.length;j++)if(a[i+j]!=b[j])continue outer;return i;}return -1;}
}
