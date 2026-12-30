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
  protected void onDestroy(){stopSearch();stopServer();if(client!=null)client.close();super.onDestroy();}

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

  class Bridge{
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
      new Thread(()->{
        JSONArray a=new JSONArray();
        PackageManager pm=getPackageManager();
        for(android.content.pm.ApplicationInfo i:pm.getInstalledApplications(0))
          try{
            a.put(new JSONObject().put("n",String.valueOf(i.loadLabel(pm))).put("pkg",i.packageName)
              .put("sys",(i.flags&android.content.pm.ApplicationInfo.FLAG_SYSTEM)!=0).put("s",new File(i.sourceDir).length()));
          }catch(JSONException ignored){}
        js("window.onApps&&onApps("+a+")");
      }).start();
    }
    @JavascriptInterface public void uninstall(String pkg){
      start(new Intent(Intent.ACTION_DELETE,Uri.fromParts("package",pkg,null)));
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
    /** abre o instalador do próprio Android */
    @JavascriptInterface public void install(String p){
      Uri u=new Uri.Builder().scheme("content").authority("com.ficheiros.app.files").path(p).build();
      Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(u,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      start(Intent.createChooser(i,"Instalar com"));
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
      return "["+(s.getTotalBytes()-s.getAvailableBytes())+","+s.getTotalBytes()+"]";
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
