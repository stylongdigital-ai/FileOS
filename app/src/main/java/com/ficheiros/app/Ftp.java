package com.ficheiros.app;
import java.io.*;
import java.net.*;
import java.text.SimpleDateFormat;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Servidor FTP só de leitura e cliente mínimo. */
class Ftp {
  static BufferedReader reader(Socket s)throws IOException{return new BufferedReader(new InputStreamReader(s.getInputStream(),UTF_8));}
  static void send(Socket s,String l)throws IOException{s.getOutputStream().write((l+"\r\n").getBytes(UTF_8));}
  static void copy(InputStream i,OutputStream o)throws IOException{byte[] b=new byte[65536];for(int n;(n=i.read(b))>0;)o.write(b,0,n);o.flush();}

  static class Server {
    final ServerSocket ss;final File root;final String pass;final boolean hidden;
    final Set<Socket> open=Collections.synchronizedSet(new HashSet<Socket>());
    Server(File root,String pass,boolean hidden)throws IOException{
      this.root=root.getCanonicalFile();this.pass=pass;this.hidden=hidden;
      ServerSocket s;try{s=new ServerSocket(6252);}catch(IOException e){s=new ServerSocket(0);}ss=s;
      new Thread(()->{try{while(true){Socket c=ss.accept();open.add(c);new Thread(()->serve(c)).start();}}catch(IOException ignored){}}).start();
    }
    void stop(){
      try{ss.close();}catch(IOException ignored){}
      synchronized(open){for(Socket s:open)try{s.close();}catch(IOException ignored){}}
    }
    File file(String cwd,String a)throws IOException{
      File f=new File(root,a.startsWith("/")?a:cwd+"/"+a).getCanonicalFile();
      String p=f.getPath(),r=root.getPath();
      if(!p.equals(r)&&!p.startsWith(r+"/"))throw new IOException("fora");
      if(!hidden&&p.substring(r.length()).contains("/."))throw new IOException("oculto");
      return f;
    }
    String virt(File f){String v=f.getPath().substring(root.getPath().length());return v.isEmpty()?"/":v;}
    void serve(Socket c){
      ServerSocket data=null;boolean ok=false;String cwd="/";int tries=0;
      try(Socket s=c){
        BufferedReader in=reader(s);send(s,"220 Ficheiros");
        for(String line;(line=in.readLine())!=null;){
          int i=line.indexOf(' ');
          String cmd=(i<0?line:line.substring(0,i)).toUpperCase(Locale.ROOT),a=i<0?"":line.substring(i+1);
          if(cmd.equals("USER"))send(s,"331 Senha");
          else if(cmd.equals("PASS")){
            ok=a.equals(pass);
            if(!ok)Thread.sleep(1500);
            send(s,ok?"230 OK":"530 Senha errada");
            if(!ok&&++tries>=3)break;
          }
          else if(cmd.equals("QUIT")){send(s,"221 Adeus");break;}
          else if(!ok)send(s,"530 Inicie sessão");
          else try{
            if(cmd.equals("SYST"))send(s,"215 UNIX Type: L8");
            else if(cmd.equals("FEAT"))send(s,"211-\r\n UTF8\r\n MLSD\r\n SIZE\r\n211 End");
            else if(cmd.equals("TYPE")||cmd.equals("OPTS")||cmd.equals("NOOP"))send(s,"200 OK");
            else if(cmd.equals("PWD"))send(s,"257 \""+cwd+"\"");
            else if(cmd.equals("CWD")||cmd.equals("CDUP")){
              File f=file(cwd,cmd.equals("CDUP")?"..":a);
              if(f.isDirectory()){cwd=virt(f);send(s,"250 OK");}else send(s,"550 Não existe");
            }
            else if(cmd.equals("SIZE"))send(s,"213 "+file(cwd,a).length());
            else if(cmd.equals("PASV")){
              if(data!=null)data.close();
              data=new ServerSocket(0,1,s.getLocalAddress());data.setSoTimeout(15000);
              int p=data.getLocalPort();
              send(s,"227 Entering Passive Mode ("+s.getLocalAddress().getHostAddress().replace('.',',')+","+p/256+","+p%256+")");
            }
            else if((cmd.equals("LIST")||cmd.equals("MLSD")||cmd.equals("RETR"))&&data!=null){
              File f=file(cwd,a.startsWith("-")?"":a);
              if(cmd.equals("RETR")?!f.isFile():!f.isDirectory()){send(s,"550 Não existe");continue;}
              send(s,"150 OK");
              try(Socket d=data.accept()){
                if(!d.getInetAddress().equals(s.getInetAddress()))throw new IOException("origem");
                open.add(d);
                OutputStream out=d.getOutputStream();
                if(cmd.equals("RETR"))try(InputStream src=new FileInputStream(f)){copy(src,out);}
                else{
                  File[] all=f.listFiles();
                  SimpleDateFormat df=new SimpleDateFormat("MMM dd yyyy",Locale.US);
                  if(all!=null)for(File x:all){
                    String n=x.getName();
                    if((!hidden&&n.startsWith("."))||n.contains("\n")||n.contains("\r"))continue;
                    boolean dir=x.isDirectory();
                    String[] kids=dir&&cmd.equals("MLSD")?x.list():null;
                    int count=0;
                    if(kids!=null)for(String k:kids)if(hidden||!k.startsWith("."))count++;
                    String l=cmd.equals("MLSD")?"type="+(dir?"dir":"file")+";size="+x.length()+";x.time="+x.lastModified()+(kids!=null?";x.count="+count:"")+"; "+n
                      :(dir?"d":"-")+"r--r--r-- 1 u g "+x.length()+" "+df.format(new Date(x.lastModified()))+" "+n;
                    out.write((l+"\r\n").getBytes(UTF_8));
                  }
                }
                open.remove(d);
              }
              data.close();data=null;send(s,"226 OK");
            }
            else send(s,"502 Não suportado");
          }catch(IOException e){send(s,"550 Falhou");}
        }
      }catch(Exception ignored){}
      finally{open.remove(c);try{if(data!=null)data.close();}catch(IOException ignored){}}
    }
  }

  static class Client implements Closeable {
    final Socket s;final BufferedReader in;final String host;
    Client(String url,String user,String pass)throws IOException{
      String[] h=url.trim().replaceFirst("(?i)^ftp://","").replaceAll("/.*$","").split(":");
      host=h[0];s=new Socket();
      s.connect(new InetSocketAddress(host,h.length>1?Integer.parseInt(h[1]):6252),8000);
      s.setSoTimeout(20000);in=reader(s);
      try{reply("220");cmd("USER "+user,"331");cmd("PASS "+pass,"230");cmd("TYPE I","200");}
      catch(IOException e){close();throw e;}
    }
    String reply(String want)throws IOException{
      String l=in.readLine();
      if(l==null||!l.startsWith(want))throw new IOException(l==null?"Ligação fechada":l.substring(Math.min(4,l.length())));
      return l;
    }
    String cmd(String c,String want)throws IOException{send(s,c);return reply(want);}
    Socket data(String c)throws IOException{
      String r=cmd("PASV","227");
      String[] n=r.substring(r.indexOf('(')+1,r.indexOf(')')).split(",");
      Socket d=new Socket();
      d.connect(new InetSocketAddress(host,Integer.parseInt(n[4])*256+Integer.parseInt(n[5])),8000);
      d.setSoTimeout(20000);cmd(c,"150");return d;
    }
    /** cada item: {tipo, tamanho, nome, data, nº de itens} */
    List<String[]> list(String path)throws IOException{
      List<String[]> out=new ArrayList<>();
      try(Socket d=data("MLSD "+path)){
        BufferedReader r=reader(d);
        for(String l;(l=r.readLine())!=null;){
          int i=l.indexOf("; ");if(i<0)continue;
          String n=l.substring(i+2);
          if(n.isEmpty()||n.equals(".")||n.equals("..")||n.contains("/"))continue;
          Map<String,String> f=new HashMap<>();
          for(String part:l.substring(0,i).split(";")){int e=part.indexOf('=');if(e>0)f.put(part.substring(0,e),part.substring(e+1));}
          out.add(new String[]{"dir".equals(f.get("type"))?"dir":"file",f.getOrDefault("size","0"),n,f.getOrDefault("x.time","0"),f.getOrDefault("x.count","")});
        }
      }
      reply("226");return out;
    }
    /** copia um ficheiro ou pasta para dentro de dir, sem substituir nada */
    void get(String path,boolean isDir,File dir)throws IOException{
      String n=path.substring(path.lastIndexOf('/')+1);
      int dot=isDir?-1:n.lastIndexOf('.');
      File to=new File(dir,n);
      for(int i=1;to.exists();i++)to=new File(dir,dot>0?n.substring(0,dot)+" ("+i+")"+n.substring(dot):n+" ("+i+")");
      if(isDir){
        if(!to.mkdirs())throw new IOException("Não foi possível criar a pasta");
        for(String[] x:list(path))get(path+"/"+x[2],x[0].equals("dir"),to);
        return;
      }
      dir.mkdirs();
      File part=new File(dir,to.getName()+".part");
      try{
        try(Socket d=data("RETR "+path);OutputStream o=new FileOutputStream(part)){copy(d.getInputStream(),o);}
        reply("226");
        if(!part.renameTo(to))throw new IOException("Não foi possível guardar");
      }finally{part.delete();}
    }
    public void close(){try{s.close();}catch(IOException ignored){}}
  }
}
