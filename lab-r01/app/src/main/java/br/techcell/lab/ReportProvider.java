package br.techcell.lab;
public class ReportProvider extends android.content.ContentProvider {
 public boolean onCreate(){return true;}
 public String getType(android.net.Uri u){return "text/plain";}
 public android.os.ParcelFileDescriptor openFile(android.net.Uri u,String mode)throws java.io.FileNotFoundException{if(!"r".equals(mode)||!"/report.txt".equals(u.getPath()))throw new java.io.FileNotFoundException();return android.os.ParcelFileDescriptor.open(new java.io.File(getContext().getCacheDir(),"report.txt"),android.os.ParcelFileDescriptor.MODE_READ_ONLY);}
 public android.database.Cursor query(android.net.Uri u,String[] p,String s,String[] a,String sort){android.database.MatrixCursor c=new android.database.MatrixCursor(new String[]{"_display_name","_size"});c.addRow(new Object[]{"TECH_CELL_LAB_R04.txt",new java.io.File(getContext().getCacheDir(),"report.txt").length()});return c;}
 public android.net.Uri insert(android.net.Uri u,android.content.ContentValues v){throw new UnsupportedOperationException();}
 public int delete(android.net.Uri u,String s,String[] a){throw new UnsupportedOperationException();}
 public int update(android.net.Uri u,android.content.ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}