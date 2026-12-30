package com.ficheiros.app;
import java.io.*;
import java.net.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Descoberta de dispositivos na mesma rede (UDP). */
class Rede {
  static final int PORT=6253;
  static final String ASK="FICHEIROS?",ANSWER="FICHEIROS!";

  /** identifica este telemóvel, para nunca se encontrar a si próprio */
  static String id=java.util.UUID.randomUUID().toString();

  static void send(DatagramSocket s,String text,SocketAddress to)throws IOException{
    byte[] b=text.getBytes(UTF_8);s.send(new DatagramPacket(b,b.length,to));
  }
  static String text(DatagramPacket p){return new String(p.getData(),0,p.getLength(),UTF_8);}

  /** Responde a quem procura, enquanto o serviço estiver ligado. */
  static class Announcer {
    final DatagramSocket s;
    volatile String name;
    Announcer(String first,int ftpPort)throws IOException{
      name=first;
      s=new DatagramSocket(null);s.setReuseAddress(true);s.bind(new InetSocketAddress(PORT));
      new Thread(()->{
        byte[] b=new byte[512];
        while(!s.isClosed())try{
          DatagramPacket p=new DatagramPacket(b,b.length);s.receive(p);
          if(text(p).equals(ASK))send(s,ANSWER+"\t"+ftpPort+"\t"+name+"\t"+id,p.getSocketAddress());
        }catch(IOException ignored){}
      }).start();
    }
    void stop(){s.close();}
  }

  interface Listener{void found(List<String[]> peers);}

  /** Procura até stop(). Cada dispositivo: {nome, endereço, porta}. */
  static class Finder {
    final DatagramSocket s;
    Finder(Listener l)throws IOException{
      s=new DatagramSocket();s.setBroadcast(true);s.setSoTimeout(300);
      new Thread(()->{
        Map<String,String[]> peers=new LinkedHashMap<>();
        Map<String,Long> seen=new HashMap<>();
        byte[] b=new byte[512];long next=0;String last=null;
        while(!s.isClosed()){
          long now=System.currentTimeMillis();
          if(now>=next){
            next=now+1500;
            for(InetAddress a:targets())try{send(s,ASK,new InetSocketAddress(a,PORT));}catch(IOException ignored){}
          }
          try{
            DatagramPacket p=new DatagramPacket(b,b.length);s.receive(p);
            String[] x=text(p).split("\t",4);
            if(x.length==4&&x[0].equals(ANSWER)&&!x[3].equals(id)){
              String host=p.getAddress().getHostAddress();
              peers.put(host,new String[]{x[2],host,x[1]});seen.put(host,System.currentTimeMillis());
            }
          }catch(IOException ignored){}
          for(Iterator<String> i=peers.keySet().iterator();i.hasNext();)
            if(System.currentTimeMillis()-seen.get(i.next())>5000)i.remove();
          StringBuilder k=new StringBuilder();
          for(String[] x:peers.values())k.append(String.join("\t",x)).append('\n');
          if(!s.isClosed()&&!k.toString().equals(last)){last=k.toString();l.found(new ArrayList<>(peers.values()));}
        }
      }).start();
    }
    void stop(){s.close();}
  }

  static List<InetAddress> targets(){
    List<InetAddress> out=new ArrayList<>();
    try{
      out.add(InetAddress.getByName("255.255.255.255"));
      for(NetworkInterface n:Collections.list(NetworkInterface.getNetworkInterfaces()))
        for(InterfaceAddress a:n.getInterfaceAddresses())
          if(a.getBroadcast()!=null)out.add(a.getBroadcast());
    }catch(IOException ignored){}
    return out;
  }
}
