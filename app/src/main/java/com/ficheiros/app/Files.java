package com.ficheiros.app;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;

public class Files extends ContentProvider {
  static String mime(String n){
    String m=MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(n.lastIndexOf('.')+1).toLowerCase());
    return m==null?"*/*":m;
  }
  public boolean onCreate(){return true;}
  public String getType(Uri u){return mime(u.getPath());}
  public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
    return ParcelFileDescriptor.open(new File(u.getPath()),ParcelFileDescriptor.MODE_READ_ONLY);
  }
  public Cursor query(Uri u,String[] p,String s,String[] a,String o){
    File f=new File(u.getPath());
    MatrixCursor c=new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE});
    c.addRow(new Object[]{f.getName(),f.length()});
    return c;
  }
  public Uri insert(Uri u,ContentValues v){return null;}
  public int delete(Uri u,String s,String[] a){return 0;}
  public int update(Uri u,ContentValues v,String s,String[] a){return 0;}
}
