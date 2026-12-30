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
  /* algumas aplicações pedem outras colunas: responder a todas as que pedirem */
  public Cursor query(Uri u,String[] p,String s,String[] a,String o){
    File f=new File(u.getPath());
    String[] cols=p!=null?p:new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
    Object[] row=new Object[cols.length];
    for(int i=0;i<cols.length;i++)
      row[i]=OpenableColumns.DISPLAY_NAME.equals(cols[i])?f.getName():
        OpenableColumns.SIZE.equals(cols[i])?(Object)f.length():
        "mime_type".equals(cols[i])?mime(f.getName()):null;
    MatrixCursor c=new MatrixCursor(cols);
    c.addRow(row);
    return c;
  }
  public Uri insert(Uri u,ContentValues v){return null;}
  public int delete(Uri u,String s,String[] a){return 0;}
  public int update(Uri u,ContentValues v,String s,String[] a){return 0;}
}
