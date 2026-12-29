package org.telegram.messenger;

import android.content.Context;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import org.json.JSONObject;

/** Public SDK options only. Do not register this installation with arbitrary work servers. */
public final class WorkPush {
    public static synchronized void initialize(Context context,JSONObject settings) throws Exception {
        if (!"org.openprojectx.messenger".equals(context.getPackageName())) return;
        android.content.SharedPreferences cache=context.getSharedPreferences("work-push",0);
        if(settings==null) {
            String saved=cache.getString("sdk",null);
            if(saved==null) return;
            settings=new JSONObject(saved);
        }
        String id=settings.getString("app_id"), key=settings.getString("api_key");
        if(!id.startsWith("1:1080299280104:android:") || !key.startsWith("AIza")) throw new IllegalArgumentException();
        if(FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context,new FirebaseOptions.Builder()
                .setProjectId("openprojectx-messenger").setGcmSenderId("1080299280104")
                .setApplicationId(id).setApiKey(key).build());
        }
        cache.edit().putString("sdk",new JSONObject().put("app_id",id).put("api_key",key).toString()).apply();
    }
}
