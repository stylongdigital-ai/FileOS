package com.ficheiros.app;
import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.webkit.*;
import java.io.*;
import org.json.*;

public class MainActivity extends Activity {
  WebView web;
  final android.util.LruCache<String,byte[]> thumbs=new android.util.LruCache<String,byte[]>(8*1024*1024){
    protected int sizeOf(String k,byte[] v){return v.length;}
  };
  volatile boolean hidden;
  final File root=Environment.getExternalStorageDirectory();

  protected void onCreate(Bundle b){
    super.onCreate(b);
    web=new WebView(this);
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setDomStorageEnabled(true);
    web.getSettings().setAllowFileAccess(true);
    web.getSettings().setMediaPlaybackRequiresUserGesture(false);
    web.addJavascriptInterface(new Bridge(),"Android");
    web.setWebViewClient(new WebViewClient(){
      public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
      public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
        Uri u=r.getUrl();
        if(!"thumb.local".equals(u.getHost()))return null;
        String pkg=u.getQueryParameter("app");
        if(pkg!=null)return appIcon(pkg);
        String p=u.getQueryParameter("p");
        String key=p+new File(p).lastModified();
        byte[] saved=thumbs.get(key);
        if(saved!=null)return new WebResourceResponse("image/jpeg",null,new ByteArrayInputStream(saved));
        BitmapFactory.Options o=new BitmapFactory.Options();
        o.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(p,o);
        o.inSampleSize=Math.max(1,Math.min(o.outWidth,o.outHeight)/120);
        o.inJustDecodeBounds=false;
        Bitmap m=Files.mime(p).startsWith("video/")?android.media.ThumbnailUtils.createVideoThumbnail(p,android.provider.MediaStore.Video.Thumbnails.MINI_KIND):BitmapFactory.decodeFile(p,o);
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        if(m!=null)m.compress(Bitmap.CompressFormat.JPEG,80,out);
        byte[] data=out.toByteArray();
        if(data.length>0)thumbs.put(key,data);
        return new WebResourceResponse("image/jpeg",null,new ByteArrayInputStream(data));
      }
    });
    android.content.IntentFilter pkgs=new android.content.IntentFilter(PKG_ACTION);
    if(Build.VERSION.SDK_INT>=33)registerReceiver(pkgResult,pkgs,0x4);/* não exportado */
    else registerReceiver(pkgResult,pkgs);
    setContentView(web);
    web.loadUrl("file:///android_asset/index.html");
    if(b==null&&!new Bridge().perm())new Bridge().ask();
  }

  WebResourceResponse appIcon(String pkg){
    byte[] data=thumbs.get("app:"+pkg);
    if(data==null){
      ByteArrayOutputStream out=new ByteArrayOutputStream();
      try{
        android.graphics.drawable.Drawable d=getPackageManager().getApplicationIcon(pkg);
        Bitmap m=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888);
        d.setBounds(0,0,96,96);d.draw(new Canvas(m));
        m.compress(Bitmap.CompressFormat.PNG,100,out);
      }catch(PackageManager.NameNotFoundException ignored){}
      data=out.toByteArray();
      if(data.length>0)thumbs.put("app:"+pkg,data);
    }
    return new WebResourceResponse("image/png",null,new ByteArrayInputStream(data));
  }

  final java.util.concurrent.ExecutorService unzip=java.util.concurrent.Executors.newSingleThreadExecutor();

  static void openWith(Activity a,String p){
    Uri u=new Uri.Builder().scheme("content").authority("com.ficheiros.app.files").path(p).build();
    Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(u,Files.mime(p)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    a.startActivity(Intent.createChooser(i,"Abrir com"));
  }

  void start(Intent i){
    runOnUiThread(()->{
      try{startActivity(i);}
      catch(Exception e){js("tell('Não há aplicação para isto neste telemóvel.')");}
    });
  }

  /** copia o APK instalado para a pasta Backup; apps em várias partes ficam num .apks */
  File backupApp(String pkg)throws Exception{
    PackageManager pm=getPackageManager();
    android.content.pm.ApplicationInfo info=pm.getApplicationInfo(pkg,0);
    String version=pm.getPackageInfo(pkg,0).versionName;
    String name=(info.loadLabel(pm)+(version==null?"":" "+version)).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_").trim();
    File dir=new File(root,"Backup");
    if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("sem acesso à pasta Backup");
    String[] parts=info.splitSourceDirs;
    boolean split=parts!=null&&parts.length>0;
    File part=new File(dir,name+".tmp"),out=Extrair.livre(new File(dir,name+(split?".apks":".apk")));
    try{
      if(split){
        try(java.util.zip.ZipOutputStream z=new java.util.zip.ZipOutputStream(new FileOutputStream(part))){
          java.util.List<String> all=new java.util.ArrayList<>(java.util.Arrays.asList(parts));
          all.add(0,info.sourceDir);
          for(String p:all){z.putNextEntry(new java.util.zip.ZipEntry(new File(p).getName()));copy(new File(p),z);z.closeEntry();}
        }
      }else try(OutputStream o=new FileOutputStream(part)){copy(new File(info.sourceDir),o);}
      if(!part.renameTo(out))throw new IOException("não foi possível guardar o ficheiro");
    }finally{part.delete();}
    return out;
  }
  static void copy(File f,OutputStream o)throws IOException{
    try(InputStream in=new FileInputStream(f)){
      byte[] b=new byte[65536];
      for(int n;(n=in.read(b))>0;)o.write(b,0,n);
    }
  }

  public void onBackPressed(){
    web.evaluateJavascript("window.closeViewer?closeViewer():false",r->{if(!"true".equals(r))finish();});
  }

  protected void onPause(){
    super.onPause();
    stopSearch();
  }

  protected void onResume(){
    super.onResume();
    web.evaluateJavascript("window.onResumeApp&&onResumeApp()",null);
  }
  public void onRequestPermissionsResult(int c,String[] p,int[] r){onResume();}

  boolean inside(File f){
    try{return f.getCanonicalPath().startsWith(root.getCanonicalPath()+"/");}
    catch(IOException e){return false;}
  }

  JSONObject info(File f){
    JSONObject o=new JSONObject();
    try{
      o.put("n",f.getName()).put("p",f.getAbsolutePath()).put("s",f.length()).put("t",f.lastModified());
      if(f.isDirectory()){String[] c=f.list();o.put("dir",1).put("c",c==null?0:c.length);}
    }catch(JSONException ignored){}
    return o;
  }

  void walk(File d,JSONArray out){
    File[] all=d.listFiles();
    if(all==null)return;
    for(File f:all){
      if((!hidden&&f.getName().startsWith("."))||out.length()>=20000)continue;
      if(f.isDirectory()){if(!(d.getName().equals("Android")&&(f.getName().equals("data")||f.getName().equals("obb"))))walk(f,out);}
      else out.put(info(f));
    }
  }

  Ftp.Server server;
  Ftp.Client client;
  Rede.Announcer announcer;
  Rede.Finder finder;
  android.net.wifi.WifiManager.MulticastLock lock;
  volatile int attempt;
  final java.util.concurrent.ExecutorService net=java.util.concurrent.Executors.newSingleThreadExecutor();

  String ip(){
    String other=null;
    try{
      for(java.net.NetworkInterface n:java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces()))
        for(java.net.InetAddress a:java.util.Collections.list(n.getInetAddresses()))
          if(a instanceof java.net.Inet4Address&&a.isSiteLocalAddress()){
            if(n.getName().matches("(wlan|swlan|ap|softap).*"))return a.getHostAddress();
            if(!n.getName().matches("(rmnet|ccmni|tun).*"))other=a.getHostAddress();
          }
    }catch(java.net.SocketException ignored){}
    return other;
  }
  void js(String code){runOnUiThread(()->web.evaluateJavascript(code,null));}
  void remote(String path){
    JSONObject o=new JSONObject();
    try{
      JSONArray a=new JSONArray();
      for(String[] x:client.list(path.isEmpty()?"/":path)){
        JSONObject f=new JSONObject().put("dir",x[0].equals("dir")).put("s",Long.parseLong(x[1])).put("n",x[2]).put("t",Long.parseLong(x[3]));
        if(!x[4].isEmpty())f.put("c",Integer.parseInt(x[4]));
        a.put(f);
      }
      o.put("path",path).put("items",a);
    }catch(Exception e){try{o.put("err",String.valueOf(e.getMessage()));}catch(JSONException ignored){}}
    js("onRemote("+o+")");
  }
  protected void onDestroy(){unregisterReceiver(pkgResult);stopSearch();stopServer();if(client!=null)client.close();super.onDestroy();}

  /** sem isto alguns telemóveis ignoram os pedidos de procura */
  synchronized void multicast(){
    boolean need=announcer!=null||finder!=null;
    if(lock==null){
      lock=((android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE)).createMulticastLock("rede");
      lock.setReferenceCounted(false);
    }
    if(need)lock.acquire();else if(lock.isHeld())lock.release();
  }
  synchronized void stopSearch(){
    if(finder!=null){finder.stop();finder=null;multicast();}
  }
  synchronized void stopServer(){
    if(announcer!=null){announcer.stop();announcer=null;multicast();}
    if(server!=null){server.stop();server=null;}
  }

  final java.util.concurrent.ExecutorService appsWorker=java.util.concurrent.Executors.newSingleThreadExecutor();
  final java.util.concurrent.atomic.AtomicBoolean appsQueued=new java.util.concurrent.atomic.AtomicBoolean();
  /* ler o nome de cada app é lento: guarda-se até a app ser atualizada */
  final java.util.Map<String,String> labels=new java.util.concurrent.ConcurrentHashMap<>();
  String label(PackageManager pm,android.content.pm.ApplicationInfo i){
    String n=labels.get(i.sourceDir);
    if(n==null){n=String.valueOf(i.loadLabel(pm));labels.put(i.sourceDir,n);}
    return n;
  }

  /** capacidade de fábrica (128, 256 GB...), e não só a partição dos dados */
  long capacity(long data){
    long total=data;
    if(Build.VERSION.SDK_INT>=26)try{
      android.app.usage.StorageStatsManager m=(android.app.usage.StorageStatsManager)getSystemService(STORAGE_STATS_SERVICE);
      total=Math.max(data,m.getTotalBytes(android.os.storage.StorageManager.UUID_DEFAULT));
    }catch(Exception ignored){}
    for(long gb=8;gb<=4096;gb*=2)if(total<=gb*1000000000L)return gb*1000000000L;
    return total;
  }

  boolean wipe(File f,java.util.List<String> gone){
    if(!inside(f))return false;
    File[] all=f.listFiles();
    boolean ok=true;
    if(all!=null)for(File x:all)ok&=wipe(x,gone);
    boolean file=f.isFile();
    if(!f.delete()&&f.exists())return false;
    if(file)gone.add(f.getAbsolutePath());
    return ok;
  }

  final java.util.ArrayDeque<String> toRemove=new java.util.ArrayDeque<>();
  static final String PKG_ACTION="com.ficheiros.app.PKG";
  int piCode;

  /* resposta do Android ao instalar ou apagar uma app */
  final android.content.BroadcastReceiver pkgResult=new android.content.BroadcastReceiver(){
    public void onReceive(android.content.Context c,Intent i){
      int status=i.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS,android.content.pm.PackageInstaller.STATUS_FAILURE);
      boolean removing=i.getBooleanExtra("removing",false);
      if(status==android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION){
        Intent ask=(Intent)i.getParcelableExtra(Intent.EXTRA_INTENT);
        js("tell('Confirme no ecrã do Android.')");
        if(ask!=null)start(ask);
        return;
      }
      if(status==android.content.pm.PackageInstaller.STATUS_SUCCESS){
        js("tell("+JSONObject.quote(removing?"App apagada.":"App instalada.")+")");
        js("window.onResumeApp&&onResumeApp()");
        if(removing)uninstallNext();
        return;
      }
      toRemove.clear();
      if(status==android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED){js("tell('Cancelado.')");return;}
      String why=i.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE);
      js("tell("+JSONObject.quote((removing?"Não foi possível apagar: ":"Não foi possível instalar: ")+why)+")");
      String pkg=i.getStringExtra("pkg");
      if(removing&&pkg!=null)start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",pkg,null)));
    }
  };
  android.content.IntentSender sender(boolean removing,String pkg){
    Intent i=new Intent(PKG_ACTION).setPackage(getPackageName()).putExtra("removing",removing).putExtra("pkg",pkg);
    int flags=android.app.PendingIntent.FLAG_UPDATE_CURRENT|(Build.VERSION.SDK_INT>=31?0x02000000:0);
    return android.app.PendingIntent.getBroadcast(this,++piCode,i,flags).getIntentSender();
  }
  void uninstallNext(){
    String pkg=toRemove.poll();
    if(pkg==null)return;
    try{getPackageManager().getPackageInstaller().uninstall(pkg,sender(true,pkg));}
    catch(Exception e){toRemove.clear();js("tell("+JSONObject.quote("Não foi possível apagar: "+e.getMessage())+")");}
  }
  /** instala um .apk, ou um .apks com várias partes (os backups) */
  void installFile(File f){
    android.content.pm.PackageInstaller pi=getPackageManager().getPackageInstaller();
    int id=-1;
    try{
      id=pi.createSession(new android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL));
      try(android.content.pm.PackageInstaller.Session s=pi.openSession(id)){
        if(f.getName().toLowerCase().endsWith(".apks")){
          try(java.util.zip.ZipFile z=new java.util.zip.ZipFile(f)){
            int n=0;
            for(java.util.zip.ZipEntry e:java.util.Collections.list(z.entries()))
              if(e.getName().endsWith(".apk"))try(InputStream in=z.getInputStream(e)){feed(s,(n++)+".apk",in,e.getSize());}
            if(n==0)throw new IOException("não há APK dentro do ficheiro");
          }
        }else try(InputStream in=new FileInputStream(f)){feed(s,"base.apk",in,f.length());}
        s.commit(sender(false,null));
      }
    }catch(Exception e){
      if(id>=0)try{pi.abandonSession(id);}catch(Exception ignored){}
      js("tell("+JSONObject.quote("Não foi possível instalar: "+e.getMessage())+")");
    }
  }
  static void feed(android.content.pm.PackageInstaller.Session s,String name,InputStream in,long size)throws IOException{
    try(OutputStream o=s.openWrite(name,0,size)){
      byte[] b=new byte[65536];
      for(int n;(n=in.read(b))>0;)o.write(b,0,n);
      s.fsync(o);
    }
  }

  static void collect(File f,java.util.List<String> out){
    File[] all=f.listFiles();
    if(all!=null)for(File x:all)collect(x,out);else if(f.isFile())out.add(f.getAbsolutePath());
  }
  void rescan(java.util.List<String> paths){
    if(!paths.isEmpty())android.media.MediaScannerConnection.scanFile(getApplicationContext(),paths.toArray(new String[0]),null,null);
  }
  void changed(String msg,JSONArray gone){js("onChanged("+JSONObject.quote(msg)+","+gone+")");}

  static void copyTree(File from,File to,java.util.List<String> made)throws IOException{
    if(from.isDirectory()){
      if(!to.isDirectory()&&!to.mkdirs())throw new IOException("sem espaço ou sem acesso");
      File[] all=from.listFiles();
      if(all==null)throw new IOException("sem acesso");
      for(File x:all)copyTree(x,new File(to,x.getName()),made);
    }else{
      try(OutputStream o=new FileOutputStream(to)){copy(from,o);}
      catch(IOException e){to.delete();throw e;}
      made.add(to.getAbsolutePath());
    }
  }
  static void zipTree(java.util.zip.ZipOutputStream z,File f,String name,File skip)throws IOException{
    if(f.equals(skip))return;
    if(f.isDirectory()){
      File[] all=f.listFiles();
      if(all==null)throw new IOException("sem acesso");
      if(all.length==0){z.putNextEntry(new java.util.zip.ZipEntry(name+"/"));z.closeEntry();}
      for(File x:all)zipTree(z,x,name+"/"+x.getName(),skip);
    }else{z.putNextEntry(new java.util.zip.ZipEntry(name));copy(f,z);z.closeEntry();}
  }
  static void measure(File f,long[] t){
    File[] all=f.listFiles();
    if(all==null){t[0]+=f.length();return;}
    for(File x:all){if(x.isDirectory())t[2]++;else t[1]++;measure(x,t);}
  }
  static String hash(File f)throws Exception{
    java.security.MessageDigest d=java.security.MessageDigest.getInstance("SHA-256");
    try(InputStream in=new FileInputStream(f)){
      byte[] b=new byte[65536];
      for(int n;(n=in.read(b))>0;)d.update(b,0,n);
    }
    return new java.math.BigInteger(1,d.digest()).toString(16);
  }
  void bySize(File d,java.util.Map<Long,java.util.List<File>> out){
    File[] all=d.listFiles();
    if(all==null)return;
    for(File f:all){
      if(!hidden&&f.getName().startsWith("."))continue;
      if(f.isDirectory()){if(!f.equals(new File(root,"Android")))bySize(f,out);}
      else if(f.length()>4096)out.computeIfAbsent(f.length(),k->new java.util.ArrayList<>()).add(f);
    }
  }

  class Bridge{
    @JavascriptInterface public void copyMany(String json,String target){
      unzip.execute(()->{
        File dir=target.isEmpty()?root:new File(target);
        java.util.List<String> made=new java.util.ArrayList<>();
        int failed=0;
        try{
          JSONArray a=new JSONArray(json);
          for(int i=0;i<a.length();i++){
            File f=new File(a.getString(i));
            String d=dir.getAbsolutePath()+"/";
            if(!inside(f)||!(dir.equals(root)||inside(dir))||d.startsWith(f.getAbsolutePath()+"/")){failed++;continue;}
            try{copyTree(f,Extrair.livre(new File(dir,f.getName())),made);}catch(IOException e){failed++;}
          }
        }catch(JSONException e){failed++;}
        rescan(made);
        changed(failed>0?"Não foi possível copiar "+failed+".":"Copiado.",new JSONArray());
      });
    }
    @JavascriptInterface public void zipMany(String json){
      unzip.execute(()->{
        File part=null;
        try{
          JSONArray a=new JSONArray(json);
          File first=new File(a.getString(0)),dir=first.getParentFile();
          if(!inside(first))throw new IOException("fora do armazenamento");
          File out=Extrair.livre(new File(dir,(a.length()==1?first.getName():"Arquivo")+".zip"));
          part=new File(dir,out.getName()+".tmp");
          try(java.util.zip.ZipOutputStream z=new java.util.zip.ZipOutputStream(new FileOutputStream(part))){
            for(int i=0;i<a.length();i++){
              File f=new File(a.getString(i));
              if(inside(f))zipTree(z,f,f.getName(),part);
            }
          }
          if(!part.renameTo(out))throw new IOException("não foi possível guardar");
          rescan(java.util.Collections.singletonList(out.getAbsolutePath()));
          changed("Criado "+out.getName(),new JSONArray());
        }catch(Exception e){
          if(part!=null)part.delete();
          changed("Não foi possível comprimir: "+e.getMessage(),new JSONArray());
        }
      });
    }
    @JavascriptInterface public void details(String path){
      new Thread(()->{
        File f=new File(path);
        long[] t=new long[3];
        measure(f,t);
        JSONObject o=info(f);
        try{o.put("s",t[0]).put("files",t[1]).put("dirs",t[2]);}catch(JSONException ignored){}
        js("onDetails("+o+")");
      }).start();
    }
    /** grupos de ficheiros com o mesmo conteúdo, o mais antigo primeiro */
    @JavascriptInterface public void duplicates(){
      new Thread(()->{
        java.util.Map<Long,java.util.List<File>> sizes=new java.util.TreeMap<>(java.util.Collections.reverseOrder());
        bySize(root,sizes);
        JSONArray groups=new JSONArray();
        for(java.util.List<File> same:sizes.values()){
          if(same.size()<2)continue;
          java.util.Map<String,java.util.List<File>> byHash=new java.util.HashMap<>();
          for(File f:same)try{byHash.computeIfAbsent(hash(f),k->new java.util.ArrayList<>()).add(f);}catch(Exception ignored){}
          for(java.util.List<File> g:byHash.values()){
            if(g.size()<2)continue;
            g.sort((x,y)->Long.compare(x.lastModified(),y.lastModified()));
            JSONArray a=new JSONArray();
            for(File f:g)a.put(info(f));
            groups.put(a);
          }
          if(groups.length()>=200)break;
        }
        js("onDups("+groups+")");
      }).start();
    }
    @JavascriptInterface public void readText(String path){
      new Thread(()->{
        JSONObject r=new JSONObject();
        try{
          r.put("p",path);
          File f=new File(path);
          try{
            if(f.length()>1000000)throw new IOException("ficheiro grande");
            ByteArrayOutputStream o=new ByteArrayOutputStream();
            copy(f,o);
            r.put("text",java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(o.toByteArray())).toString());
          }catch(IOException e){r.put("err","Não dá para editar este ficheiro aqui.");}
        }catch(JSONException ignored){}
        js("onText("+r+")");
      }).start();
    }
    /** grava primeiro numa cópia, para não estragar o original se falhar */
    @JavascriptInterface public boolean saveText(String path,String text){
      File f=new File(path),part=new File(path+".tmp");
      if(!inside(f)||part.exists())return false;
      try(OutputStream o=new FileOutputStream(part)){o.write(text.getBytes("UTF-8"));}
      catch(IOException e){part.delete();return false;}
      if(part.renameTo(f))return true;
      part.delete();
      return false;
    }
    @JavascriptInterface public String ftpStart(boolean random,boolean showHidden,String name){
      String host=ip();
      if(host==null||!perm())return "null";
      android.content.SharedPreferences pr=getSharedPreferences("ftp",0);
      String fresh=String.valueOf(100000+new java.security.SecureRandom().nextInt(900000));
      String pass=random?fresh:pr.getString("pass",fresh);
      if(!random)pr.edit().putString("pass",pass).apply();
      try{
        stopServer();
        server=new Ftp.Server(root,pass,showHidden);
        try{announcer=new Rede.Announcer(name,server.ss.getLocalPort());multicast();}
        catch(IOException ignored){}
        runOnUiThread(()->getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        return new JSONObject().put("url","ftp://"+host+":"+server.ss.getLocalPort()).put("user","pc").put("pass",pass).toString();
      }catch(Exception e){return "null";}
    }
    @JavascriptInterface public void setName(String name){
      Rede.Announcer a=announcer;
      if(a!=null)a.name=name;
    }
    @JavascriptInterface public void ftpStop(){
      stopServer();
      runOnUiThread(()->getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
    }
    @JavascriptInterface public void findStart(){
      stopSearch();
      try{
        finder=new Rede.Finder(peers->{
          JSONArray a=new JSONArray();
          String own=ip();
          for(String[] x:peers)if(!x[1].equals(own))
            try{a.put(new JSONObject().put("name",x[0]).put("url","ftp://"+x[1]+":"+x[2]));}catch(JSONException ignored){}
          js("window.onPeers&&onPeers("+a+")");
        });
        multicast();
      }catch(IOException ignored){}
    }
    @JavascriptInterface public void findStop(){stopSearch();}
    @JavascriptInterface public void ftpConnect(String url,String pass){
      final int id=++attempt;
      net.execute(()->{
        if(id!=attempt)return;
        try{
          if(client!=null){client.close();client=null;}
          Ftp.Client c=new Ftp.Client(url,"pc",pass);
          if(id!=attempt){c.close();return;}
          client=c;remote("");
        }catch(Exception e){if(id==attempt)js("onRemote({err:"+JSONObject.quote(String.valueOf(e.getMessage()))+"})");}
      });
    }
    @JavascriptInterface public void ftpClose(){
      attempt++;
      net.execute(()->{if(client!=null){client.close();client=null;}});
    }
    @JavascriptInterface public void ftpList(String path){net.execute(()->remote(path));}
    @JavascriptInterface public void ftpGet(String path,boolean dir){
      net.execute(()->{
        String msg="Copiado para Downloads";
        try{client.get(path,dir,new File(root,"Download"));scan();}
        catch(Exception e){msg="Não foi possível copiar: "+e.getMessage();}
        js("tell("+JSONObject.quote(msg)+")");
      });
    }
    @JavascriptInterface public void apps(){
      /* no máximo um pedido em espera */
      if(!appsQueued.compareAndSet(false,true))return;
      appsWorker.execute(()->{
        appsQueued.set(false);
        JSONArray a=new JSONArray();
        PackageManager pm=getPackageManager();
        android.app.usage.StorageStatsManager stats=Build.VERSION.SDK_INT>=26&&usage()?(android.app.usage.StorageStatsManager)getSystemService(STORAGE_STATS_SERVICE):null;
        for(android.content.pm.ApplicationInfo i:pm.getInstalledApplications(0))
          try{
            JSONObject o=new JSONObject().put("n",label(pm,i)).put("pkg",i.packageName)
              .put("sys",(i.flags&android.content.pm.ApplicationInfo.FLAG_SYSTEM)!=0).put("s",new File(i.sourceDir).length());
            /* "u": app + dados + cache, só com o acesso à utilização */
            if(stats!=null)try{
              android.app.usage.StorageStats x=stats.queryStatsForPackage(i.storageUuid,i.packageName,android.os.Process.myUserHandle());
              o.put("u",x.getAppBytes()+x.getDataBytes());
            }catch(Exception ignored){}
            a.put(o);
          }catch(JSONException ignored){}
        js("window.onApps&&onApps("+a+")");
      });
    }
    /** apaga de vez, pastas incluídas */
    @JavascriptInterface public void delMany(String json){
      unzip.execute(()->{
        JSONArray done=new JSONArray();
        int failed=0;
        java.util.List<String> gone=new java.util.ArrayList<>();
        try{
          JSONArray a=new JSONArray(json);
          for(int i=0;i<a.length();i++){
            String p=a.getString(i);
            if(wipe(new File(p),gone))done.put(p);else failed++;
          }
        }catch(JSONException e){failed++;}
        /* tira-os também da galeria e de outras apps */
        if(!gone.isEmpty())android.media.MediaScannerConnection.scanFile(getApplicationContext(),gone.toArray(new String[0]),null,null);
        js("onDeleted("+done+","+failed+")");
      });
    }
    /** o Android confirma cada desinstalação: uma de cada vez */
    @JavascriptInterface public void uninstallMany(String json){
      runOnUiThread(()->{
        toRemove.clear();
        try{
          JSONArray a=new JSONArray(json);
          for(int i=0;i<a.length();i++)toRemove.add(a.getString(i));
        }catch(JSONException ignored){}
        uninstallNext();
      });
    }
    @JavascriptInterface public void rename(String path,String name){
      unzip.execute(()->{
        File f=new File(path),to=new File(f.getParentFile(),name);
        if(!inside(f)||name.isEmpty()||name.contains("/")||name.equals(".")||name.equals("..")){changed("Nome inválido.",new JSONArray());return;}
        if(to.exists()&&!name.equalsIgnoreCase(f.getName())){changed("Já existe um ficheiro com esse nome.",new JSONArray());return;}
        java.util.List<String> touched=new java.util.ArrayList<>();
        collect(f,touched);
        if(!f.renameTo(to)){changed("Não foi possível alterar o nome.",new JSONArray());return;}
        collect(to,touched);
        rescan(touched);
        changed("Nome alterado.",new JSONArray().put(path));
      });
    }
    @JavascriptInterface public void move(String json,String target){
      unzip.execute(()->{
        File dir=target.isEmpty()?root:new File(target);
        JSONArray gone=new JSONArray();
        java.util.List<String> touched=new java.util.ArrayList<>();
        int failed=0;
        try{
          JSONArray a=new JSONArray(json);
          for(int i=0;i<a.length();i++){
            File f=new File(a.getString(i));
            if(dir.equals(f.getParentFile()))continue;
            String d=dir.getAbsolutePath()+"/";
            if(!inside(f)||!(dir.equals(root)||inside(dir))||d.startsWith(f.getAbsolutePath()+"/")){failed++;continue;}
            File to=Extrair.livre(new File(dir,f.getName()));
            collect(f,touched);
            if(f.renameTo(to)){collect(to,touched);gone.put(f.getAbsolutePath());}else failed++;
          }
        }catch(Exception e){failed++;}
        rescan(touched);
        changed(failed>0?"Não foi possível mover "+failed+".":"Movido.",gone);
      });
    }
    /** cria a pasta do álbum e devolve o caminho ("" se falhar) */
    @JavascriptInterface public String album(boolean video,String name){
      File d=new File(new File(root,video?"Movies":"Pictures"),name);
      if(!inside(d)||(!d.isDirectory()&&!d.mkdirs()))return "";
      return d.getAbsolutePath();
    }
    @JavascriptInterface public void zipList(String path){
      unzip.execute(()->{
        JSONObject r=new JSONObject();
        try{
          r.put("path",path);
          try(java.util.zip.ZipFile z=new java.util.zip.ZipFile(path)){
            JSONArray a=new JSONArray();
            java.util.Enumeration<? extends java.util.zip.ZipEntry> all=z.entries();
            while(all.hasMoreElements()&&a.length()<20000){
              java.util.zip.ZipEntry e=all.nextElement();
              a.put(new JSONObject().put("n",e.getName()).put("s",Math.max(0,e.getSize())));
            }
            r.put("items",a);
          }catch(Exception e){r.put("err",String.valueOf(e.getMessage()));}
        }catch(JSONException ignored){}
        js("onZip("+r+")");
      });
    }
    /** tira um ficheiro do zip para a cache e abre-o */
    @JavascriptInterface public void zipOpen(String path,String entry){
      unzip.execute(()->{
        try(java.util.zip.ZipFile z=new java.util.zip.ZipFile(path)){
          File dir=new File(getCacheDir(),"zip");
          dir.mkdirs();
          File out=new File(dir,new File(entry).getName());
          try(InputStream in=z.getInputStream(z.getEntry(entry));OutputStream o=new FileOutputStream(out)){
            byte[] b=new byte[65536];
            for(int n;(n=in.read(b))>0;)o.write(b,0,n);
          }
          runOnUiThread(()->openWith(MainActivity.this,out.getAbsolutePath()));
        }catch(Exception e){js("tell('Não foi possível abrir. Extraia primeiro.')");}
      });
    }
    @JavascriptInterface public boolean usage(){
      if(Build.VERSION.SDK_INT<26)return false;
      android.app.AppOpsManager m=(android.app.AppOpsManager)getSystemService(APP_OPS_SERVICE);
      return m.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,android.os.Process.myUid(),getPackageName())==android.app.AppOpsManager.MODE_ALLOWED;
    }
    @JavascriptInterface public void askUsage(){
      start(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
    }
    @JavascriptInterface public void uninstall(String pkg){
      runOnUiThread(()->{toRemove.clear();toRemove.add(pkg);uninstallNext();});
    }
    @JavascriptInterface public void backup(String pkg){
      unzip.execute(()->{
        String msg;
        try{
          if(!perm())throw new IOException("permita primeiro o acesso aos ficheiros");
          msg="Guardado em Backup: "+backupApp(pkg).getName();
          scan();
        }catch(Exception e){msg="Não foi possível fazer o backup: "+e.getMessage();}
        js("tell("+JSONObject.quote(msg)+")");
      });
    }
    @JavascriptInterface public void install(String p){
      if(Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){
        start(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())));
        js("tell('Permita instalar apps e toque outra vez no ficheiro.')");
        return;
      }
      js("tell('A preparar a instalação…',true)");
      unzip.execute(()->installFile(new File(p)));
    }
    @JavascriptInterface public boolean openApp(String pkg){
      Intent i=getPackageManager().getLaunchIntentForPackage(pkg);
      if(i==null)return false;
      runOnUiThread(()->startActivity(i));
      return true;
    }
    @JavascriptInterface public void appInfo(String pkg){
      runOnUiThread(()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",pkg,null))));
    }
    /** mode: "aqui", "pasta" (com o nome do ficheiro) ou "em" (dentro de target) */
    @JavascriptInterface public void extract(String path,String mode,String target,String password){
      unzip.execute(()->{
        JSONObject r=new JSONObject();
        File src=new File(path),made=null;
        try{
          try{
            File dir=mode.equals("em")?(target.isEmpty()?root:new File(target)):src.getParentFile();
            if(mode.equals("pasta")){
              dir=Extrair.livre(new File(dir,Extrair.base(src.getName())));
              if(!dir.mkdir())throw new IOException("Não foi possível criar a pasta");
              made=dir;
            }
            if(!dir.equals(root)&&!inside(dir))throw new IOException("Pasta fora do armazenamento");
            Extrair.extrair(src,dir,password.isEmpty()?null:password,pc->js("onExtractProgress("+pc+")"));
            r.put("ok",dir.equals(root)?"Armazenamento interno":dir.getName());
          }catch(Extrair.PrecisaSenha e){
            r.put("password",true).put("path",path).put("mode",mode).put("target",target).put("wrong",!password.isEmpty());
          }catch(Throwable e){r.put("err",String.valueOf(e.getMessage()));}
          if(made!=null&&!r.has("ok"))made.delete();
        }catch(JSONException ignored){}
        js("onExtract("+r+")");
        scan();
      });
    }
    @JavascriptInterface public boolean perm(){
      if(Build.VERSION.SDK_INT>=30)return Environment.isExternalStorageManager();
      return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED;
    }
    @JavascriptInterface public void ask(){
      if(Build.VERSION.SDK_INT>=30)startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+getPackageName())));
      else requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},1);
    }
    @JavascriptInterface public void bar(boolean dark){
      runOnUiThread(()->{
        getWindow().setStatusBarColor(dark?0xFF000000:0xFFF2F2F7);
        getWindow().getDecorView().setSystemUiVisibility(dark?0:android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
      });
    }
    @JavascriptInterface public void setHidden(boolean h){
      if(h!=hidden){hidden=h;scan();}
    }
    @JavascriptInterface public void scan(){
      new Thread(()->{
        JSONArray a=new JSONArray();
        walk(root,a);
        runOnUiThread(()->web.evaluateJavascript("onScan("+a+")",null));
      }).start();
    }
    @JavascriptInterface public String list(String p){
      JSONArray a=new JSONArray();
      File[] all=(p.isEmpty()?root:new File(p)).listFiles();
      if(all!=null){
        java.util.Arrays.sort(all,(x,y)->x.isDirectory()!=y.isDirectory()?(x.isDirectory()?-1:1):x.getName().compareToIgnoreCase(y.getName()));
        for(File f:all)if(hidden||!f.getName().startsWith("."))a.put(info(f));
      }
      return a.toString();
    }
    @JavascriptInterface public String storage(){
      StatFs s=new StatFs(root.getPath());
      long total=capacity(s.getTotalBytes());
      return "["+(total-s.getAvailableBytes())+","+total+"]";
    }
    @JavascriptInterface public boolean mkdir(String p,String n){
      File f=new File(p.isEmpty()?root:new File(p),n);
      return inside(f)&&f.mkdir();
    }
    @JavascriptInterface public boolean del(String p){
      File f=new File(p);
      return inside(f)&&f.delete();
    }
    @JavascriptInterface public void share(String p){
      Uri u=new Uri.Builder().scheme("content").authority("com.ficheiros.app.files").path(p).build();
      Intent i=new Intent(Intent.ACTION_SEND).setType(Files.mime(p)).putExtra(Intent.EXTRA_STREAM,u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      i.setClipData(android.content.ClipData.newRawUri("",u));
      runOnUiThread(()->startActivity(Intent.createChooser(i,"Partilhar")));
    }
    @JavascriptInterface public void video(String p){
      runOnUiThread(()->startActivity(new Intent(MainActivity.this,PlayerActivity.class).putExtra("path",p)));
    }
    @JavascriptInterface public void open(String p){
      Uri u=new Uri.Builder().scheme("content").authority("com.ficheiros.app.files").path(p).build();
      Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(u,Files.mime(p)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      start(Intent.createChooser(i,"Abrir com"));
    }
  }
}
