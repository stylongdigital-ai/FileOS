package com.ficheiros.app;
import java.io.*;
import java.util.*;
import net.sf.sevenzipjbinding.*;
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream;

/** Extrai ficheiros comprimidos com o 7-Zip. Nunca substitui ficheiros que já existem. */
class Extrair {
  static class PrecisaSenha extends IOException {}
  interface Progresso{void passo(int percentagem);}

  /** nome sem a extensão, usado para sugerir a pasta */
  static String base(String n){
    String b=n.replaceFirst("(?i)(\\.tar)?\\.[a-z0-9]{1,5}$","").replaceFirst("(?i)\\.(part\\d+|7z|zip)$","");
    return b.isEmpty()?n+"_extraido":b;
  }
  static File livre(File f){
    if(!f.exists())return f;
    String n=f.getName();int dot=f.isDirectory()?-1:n.lastIndexOf('.');
    File to=f;
    for(int i=1;to.exists();i++)to=new File(f.getParentFile(),dot>0?n.substring(0,dot)+" ("+i+")"+n.substring(dot):n+" ("+i+")");
    return to;
  }
  /** caminho dentro de dir; recusa nomes que tentem sair da pasta */
  static File destino(File dir,String caminho)throws IOException{
    File f=dir;
    for(String parte:caminho.replace('\\','/').split("/")){
      if(parte.isEmpty()||parte.equals("."))continue;
      if(parte.equals(".."))throw new IOException("Nome inseguro dentro do ficheiro: "+caminho);
      f=new File(f,parte);
    }
    if(f.equals(dir)||!f.getCanonicalPath().startsWith(dir.getCanonicalPath()+File.separator))
      throw new IOException("Nome inseguro dentro do ficheiro: "+caminho);
    return f;
  }

  static void extrair(File origem,File dir,String senha,Progresso p)throws IOException{
    List<File> criados=new ArrayList<>();
    boolean ok=false;
    try{
      um(origem,dir,senha,p,criados);
      /* .tar.gz, .tar.xz, …: abre também o .tar que ficou lá dentro */
      if(origem.getName().matches("(?i).*\\.(tar\\.(gz|bz2|xz|z)|tgz|tbz2?|txz)")
          &&criados.size()==1&&criados.get(0).getName().toLowerCase(Locale.ROOT).contains(".tar")){
        File tar=criados.remove(0);
        try{um(tar,dir,senha,p,criados);}finally{tar.delete();}
      }
      ok=true;
    }finally{
      if(!ok)for(int i=criados.size()-1;i>=0;i--)criados.get(i).delete();
    }
  }

  /** abre o arquivo e, se for em várias partes, as partes seguintes */
  static class Abrir implements IArchiveOpenCallback,IArchiveOpenVolumeCallback,ICryptoGetTextPassword{
    final File origem;final String senha;String atual;boolean pediu;
    final List<RandomAccessFile> abertos=new ArrayList<>();
    Abrir(File origem,String senha){this.origem=origem;this.senha=senha;atual=origem.getName();}
    IInStream stream(File f)throws IOException{
      RandomAccessFile r=new RandomAccessFile(f,"r");abertos.add(r);return new RandomAccessFileInStream(r);
    }
    public Object getProperty(PropID id){return id==PropID.NAME?atual:null;}
    public IInStream getStream(String nome){
      File f=new File(origem.getParentFile(),new File(nome).getName());
      if(!f.isFile())return null;
      try{atual=f.getName();return stream(f);}catch(IOException e){return null;}
    }
    public void setTotal(Long ficheiros,Long bytes){}
    public void setCompleted(Long ficheiros,Long bytes){}
    public String cryptoGetTextPassword(){pediu=true;return senha==null?"":senha;}
    void fechar(){for(RandomAccessFile r:abertos)try{r.close();}catch(IOException ignored){}}
  }

  static void um(File origem,File dir,String senha,Progresso p,List<File> criados)throws IOException{
    Abrir abrir=new Abrir(origem,senha);
    IInArchive arquivo=null;
    try{
      try{arquivo=SevenZip.openInArchive(null,abrir.stream(origem),abrir);}
      catch(SevenZipException e){
        if(abrir.pediu)throw new PrecisaSenha();
        throw new IOException("Formato não reconhecido ou ficheiro danificado");
      }
      Saida saida=new Saida(arquivo,origem,dir,abrir,p,criados);
      try{arquivo.extract(null,false,saida);}
      catch(SevenZipException e){
        if(saida.erro==null)saida.erro=saida.cifrado||abrir.pediu?new PrecisaSenha():new IOException("Ficheiro danificado ou não suportado");
      }finally{saida.fechar();}
      if(saida.erro!=null)throw saida.erro;
    }finally{
      if(arquivo!=null)try{arquivo.close();}catch(SevenZipException ignored){}
      abrir.fechar();
    }
  }

  static class Saida implements IArchiveExtractCallback,ICryptoGetTextPassword{
    final IInArchive arquivo;final File origem,dir;final Abrir abrir;final Progresso p;final List<File> criados;
    IOException erro;boolean cifrado;OutputStream out;long total;int visto=-1;
    Saida(IInArchive arquivo,File origem,File dir,Abrir abrir,Progresso p,List<File> criados){
      this.arquivo=arquivo;this.origem=origem;this.dir=dir;this.abrir=abrir;this.p=p;this.criados=criados;
    }
    void pasta(File f)throws IOException{
      if(f.isDirectory())return;
      if(f.getParentFile()!=null)pasta(f.getParentFile());
      if(!f.mkdir())throw new IOException("Não foi possível criar a pasta "+f.getName());
      criados.add(f);
    }
    public ISequentialOutStream getStream(int i,ExtractAskMode modo)throws SevenZipException{
      fechar();
      if(erro!=null)throw new SevenZipException(erro.getMessage());
      if(modo!=ExtractAskMode.EXTRACT)return null;
      try{
        cifrado=Boolean.TRUE.equals(arquivo.getProperty(i,PropID.ENCRYPTED));
        String caminho=(String)arquivo.getProperty(i,PropID.PATH);
        if(caminho==null||caminho.isEmpty()){
          /* gz, bz2 e xz podem não guardar o nome */
          String n=origem.getName();
          caminho=n.matches("(?i).*\\.(tgz|tbz2?|txz)")?n.substring(0,n.lastIndexOf('.'))+".tar":n.replaceFirst("\\.[^.]+$","");
          if(caminho.equals(n))caminho=n+"_extraido";
        }
        File f=destino(dir,caminho);
        if(Boolean.TRUE.equals(arquivo.getProperty(i,PropID.IS_FOLDER))){pasta(f);return null;}
        pasta(f.getParentFile());
        f=livre(f);
        out=new FileOutputStream(f);criados.add(f);
      }catch(IOException e){erro=e;throw new SevenZipException(e.getMessage());}
      return dados->{
        try{out.write(dados);}catch(IOException e){erro=new IOException("Sem espaço ou sem permissão para escrever");throw new SevenZipException(e.getMessage());}
        return dados.length;
      };
    }
    public void prepareOperation(ExtractAskMode modo){}
    public void setOperationResult(ExtractOperationResult r)throws SevenZipException{
      fechar();
      if(r!=ExtractOperationResult.OK&&erro==null){
        erro=cifrado||abrir.pediu?new PrecisaSenha():new IOException("Ficheiro danificado ou método não suportado");
        throw new SevenZipException("falhou");
      }
    }
    public String cryptoGetTextPassword(){return abrir.cryptoGetTextPassword();}
    public void setTotal(long t){total=t;}
    public void setCompleted(long c){
      int pc=total>0?(int)(c*100/total):0;
      if(pc>=visto+5){visto=pc;p.passo(Math.min(pc,100));}
    }
    void fechar(){if(out!=null){try{out.close();}catch(IOException e){if(erro==null)erro=e;}out=null;}}
  }
}
