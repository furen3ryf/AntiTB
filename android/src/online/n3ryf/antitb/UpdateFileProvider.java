package online.n3ryf.antitb;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Exposes exactly one verified private APK, and accepts only read grants. */
public final class UpdateFileProvider extends ContentProvider {
    static final String MIME="application/vnd.android.package-archive";
    static File directory(Context context){return new File(context.getCacheDir(),"apk-updates");}
    static File file(Context context){return new File(directory(context),"release.apk");}
    static Uri uri(Context context){return Uri.parse("content://"+context.getPackageName()+".updates/release.apk");}
    private File checked(Uri requested) throws FileNotFoundException {
        if(getContext()==null||!uri(getContext()).equals(requested))throw new FileNotFoundException("Unknown update URI");
        File apk=file(getContext());
        if(!apk.isFile()||apk.length()<=0||apk.length()>UpdatePolicy.MAX_APK_BYTES)throw new FileNotFoundException("No verified update");
        return apk;
    }
    @Override public boolean onCreate(){return true;}
    @Override public String getType(Uri requested){return getContext()!=null&&uri(getContext()).equals(requested)?MIME:null;}
    @Override public ParcelFileDescriptor openFile(Uri requested,String mode) throws FileNotFoundException {
        if(!"r".equals(mode))throw new FileNotFoundException("Read-only update URI");
        return ParcelFileDescriptor.open(checked(requested),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri requested,String[] projection,String selection,String[] args,String sort){
        final File apk;try{apk=checked(requested);}catch(FileNotFoundException missing){return null;}
        String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor cursor=new MatrixCursor(columns,1);Object[] row=new Object[columns.length];
        for(int i=0;i<columns.length;i++){
            if(OpenableColumns.DISPLAY_NAME.equals(columns[i]))row[i]="AntiTB-update.apk";
            else if(OpenableColumns.SIZE.equals(columns[i]))row[i]=apk.length();
        }
        cursor.addRow(row);return cursor;
    }
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException("Read-only update URI");}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new UnsupportedOperationException("Read-only update URI");}
    @Override public int delete(Uri uri,String selection,String[] args){throw new UnsupportedOperationException("Read-only update URI");}
}
