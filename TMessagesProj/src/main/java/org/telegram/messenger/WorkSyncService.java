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
    private org.telegram.tgnet.NtfyListener listener;
    private long listening;
    public static void start(Context context) {
        long session = org.telegram.tgnet.EnterpriseConnection.ntfySession();
        if (session==0) return;
        Intent intent = new Intent(context, WorkSyncService.class).putExtra("session",session);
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
            long session=intent==null?0:intent.getLongExtra("session",0);
            if (session!=0) {
                if (session!=listening || listener==null || !listener.isAlive()) {
                    if (listener!=null) listener.close();
                    listening=session;
                    listener=new org.telegram.tgnet.NtfyListener(this,session);
                    listener.start();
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
        if (listener!=null) listener.close();
        super.onDestroy();
    }
    @Override public void onTimeout(int startId,int fgsType) { stopSelf(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
