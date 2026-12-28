package org.telegram.tgnet;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.OpenableColumns;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.Utilities;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.Consumer;

/** Persist completed part IDs and hashes. Never join chunks from different document versions. */
final class WorkUploads {
    private static final int CHUNK=1024*1024;
    private final EnterpriseConnection session;
    private final ContentResolver resolver=ApplicationLoader.applicationContext.getContentResolver();
    private final SharedPreferences queue;
    private final String owner;

    WorkUploads(EnterpriseConnection session,long sessionId) {
        this.session=session;
        queue=ApplicationLoader.applicationContext.getSharedPreferences("work-uploads"+WorkVault.suffix(session.account),Context.MODE_PRIVATE);
        owner=Long.toHexString(sessionId)+":";
    }

    void resume() {
        for (String id:queue.getAll().keySet()) {
            if (id.startsWith(owner)) submit(id,0,ok->{});
            else queue.edit().remove(id).apply();
        }
    }

    private void release(Uri uri) {
        try { resolver.releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch(Exception ignored) {}
    }

    void clear() {
        for (String id:queue.getAll().keySet()) {
            if (!id.startsWith(owner)) continue;
            try { release(Uri.parse(new JSONObject(queue.getString(id,"")).getString("uri"))); }
            catch(Exception ignored) {}
            queue.edit().remove(id).apply();
        }
    }

    void enqueue(long peer,Uri uri,Consumer<Boolean> callback) {
        try {
            if (!"content".equals(uri.getScheme()) || queue.getAll().size()>=16) throw new IOException();
            long random=Utilities.random.nextLong();
            String id=owner+random;
            JSONObject state=new JSONObject().put("peer",peer).put("uri",uri.toString())
                .put("random",random).put("chunks",new JSONArray());
            try { resolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch(SecurityException transientGrant) { /* Some document providers only offer temporary grants. */ }
            save(id,state);
            submit(id,0,callback);
        } catch(Exception error) { callback.accept(false); }
    }

    private void save(String id,JSONObject state) throws IOException {
        if (!session.live() || !queue.edit().putString(id,state.toString()).commit()) throw new IOException();
    }

    private String upload(String name,byte[] bytes,boolean compose) throws Exception {
        if(!session.live()) throw new IllegalStateException();
        byte[] result=session.post("/v1/files?name="+Uri.encode(name)+(compose?"&compose=true":""),bytes);
        return new JSONObject(new String(result,"UTF-8")).getString("file_id");
    }

    private byte[] thumbnail(Uri uri) {
        try {
            BitmapFactory.Options opts=new BitmapFactory.Options();
            opts.inJustDecodeBounds=true;
            try(InputStream in=resolver.openInputStream(uri)){ BitmapFactory.decodeStream(in,null,opts); }
            if(opts.outWidth<=0 || opts.outHeight<=0 || Math.max(opts.outWidth,opts.outHeight)>32768) return null;
            opts.inJustDecodeBounds=false;
            opts.inSampleSize=1;
            while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>320) opts.inSampleSize*=2;
            Bitmap bitmap;
            try(InputStream in=resolver.openInputStream(uri)){ bitmap=BitmapFactory.decodeStream(in,null,opts); }
            if(bitmap==null) return null;
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            boolean ok=bitmap.compress(Bitmap.CompressFormat.JPEG,80,out);
            bitmap.recycle();
            if(ok && out.size()<=131072) return out.toByteArray();
        } catch(Exception ignored) {}
        return null;
    }

    private void prepare(String id,JSONObject state,Uri uri) throws Exception {
        String name="attachment";
        try(android.database.Cursor cursor=resolver.query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)) {
            if(cursor!=null && cursor.moveToFirst()) {
                if(!cursor.isNull(0)) name=cursor.getString(0);
                if(!cursor.isNull(1) && cursor.getLong(1)>128L*CHUNK) throw new IllegalArgumentException();
            }
        }
        if(name.trim().isEmpty() || name.getBytes("UTF-8").length>240) throw new IllegalArgumentException();
        JSONArray chunks=state.getJSONArray("chunks"),parts=new JSONArray();
        try(InputStream stream=resolver.openInputStream(uri)){
            byte[] buffer=new byte[CHUNK];
            for(int i=0;;i++) {
                int n=0,count;
                while(n<buffer.length && (count=stream.read(buffer,n,buffer.length-n))>0) n+=count;
                if(n==0) break;
                if(i>=128) throw new IllegalArgumentException();
                byte[] data=n==buffer.length?buffer:Arrays.copyOf(buffer,n);
                String hash=Utilities.bytesToHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
                if(i<chunks.length()) {
                    if(!hash.equals(chunks.getJSONObject(i).getString("hash"))) throw new IllegalArgumentException();
                } else {
                    chunks.put(new JSONObject().put("hash",hash).put("id",upload("part",data,false)));
                    save(id,state);
                }
                parts.put(chunks.getJSONObject(i).getString("id"));
            }
        }
        if(parts.length()==0 || chunks.length()!=parts.length()) throw new IllegalArgumentException();
        JSONObject manifest=new JSONObject().put("parts",parts);
        byte[] image=thumbnail(uri);
        if(image!=null) manifest.put("thumbnail",upload("preview.jpg",image,false));
        String file=upload(name,manifest.toString().getBytes("UTF-8"),true);
        state.put("file",file).put("body",(image==null?"📎 ":"🖼 ")+name);
        save(id,state);
    }

    private void submit(String id,int attempt,Consumer<Boolean> callback) {
        EnterpriseConnection.transfers.execute(()->{
            if(!session.live()) return;
            Uri uri=null;
            boolean success=false;
            try {
                JSONObject state=new JSONObject(queue.getString(id,""));
                uri=Uri.parse(state.getString("uri"));
                if(!state.has("file")) prepare(id,state,uri);
                JSONObject request=new JSONObject().put("op","send").put("peer",state.getLong("peer"))
                    .put("random_id",state.getLong("random")).put("file_id",state.getString("file"))
                    .put("body",state.getString("body"));
                session.sendFile(request);
                success=true;
            } catch(Exception error) {
                Throwable cause=error instanceof java.util.concurrent.ExecutionException?error.getCause():error;
                if(cause instanceof IOException && !(cause instanceof java.io.FileNotFoundException) && attempt<12) {
                    AndroidUtilities.runOnUIThread(()->submit(id,attempt+1,callback),Math.min(60000,1000<<Math.min(attempt,6)));
                    return;
                }
            }
            if(!session.live()) return;
            queue.edit().remove(id).commit();
            if(uri!=null) release(uri);
            boolean result=success;
            AndroidUtilities.runOnUIThread(()->{ if(session.live()) callback.accept(result); });
        });
    }
}
