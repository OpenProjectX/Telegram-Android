package org.telegram.messenger;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import androidx.core.app.NotificationCompat;
import org.telegram.ui.LaunchActivity;

/** Keep the enrolled session's live update listener running while the UI is in the background. */
public final class WorkSyncService extends Service {
    private static final String CHANNEL = "work-session";
    private final long[] listening=new long[UserConfig.MAX_ACCOUNT_DEFAULT_COUNT];
    private final org.telegram.tgnet.NtfyListener[] listeners=new org.telegram.tgnet.NtfyListener[listening.length];
    public static void start(Context context) {
        long[] sessions=new long[UserConfig.MAX_ACCOUNT_DEFAULT_COUNT];
        boolean any=false;
        for(int i=0;i<sessions.length;i++){
            sessions[i]=org.telegram.tgnet.EnterpriseConnection.ntfySession(i);
            any |= sessions[i]!=0;
        }
        if (!any) { stop(context); return; }
        Intent intent = new Intent(context, WorkSyncService.class).putExtra("sessions",sessions);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (IllegalStateException | SecurityException unavailable) {
            // The UI will still synchronize while this process is alive.
        }
    }
    public static void stop(Context context) {
        context.stopService(new Intent(context,WorkSyncService.class));
    }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager=getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Work session",NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,LaunchActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            startForeground(78133,new NotificationCompat.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Work messages").setContentText("Listening for new messages")
            .setContentIntent(open).setOngoing(true).setSilent(true).build());
            long[] sessions=intent==null?null:intent.getLongArrayExtra("sessions");
            if (sessions!=null && sessions.length==listening.length) {
                for (int i=0;i<sessions.length;i++){
                    if (sessions[i]==listening[i] && listeners[i]!=null && listeners[i].isAlive()) continue;
                    if (listeners[i]!=null) listeners[i].close();
                    listeners[i]=null;
                    listening[i]=sessions[i];
                    if (sessions[i]!=0) {
                        listeners[i]=new org.telegram.tgnet.NtfyListener(this,i,sessions[i]);
                        listeners[i].start();
                    }
                }
                return START_REDELIVER_INTENT;
            }
            stopSelf(id);
        } catch (IllegalStateException | SecurityException unavailable) {
            stopSelf(id);
        }
        return START_NOT_STICKY;
    }
    @Override public void onDestroy() {
        for (org.telegram.tgnet.NtfyListener listener:listeners) if (listener!=null) listener.close();
        super.onDestroy();
    }
    @Override public void onTimeout(int startId,int fgsType) { stopSelf(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
