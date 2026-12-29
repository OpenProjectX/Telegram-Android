package org.telegram.messenger;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import org.telegram.tgnet.EnterpriseConnection;

/** Network-constrained recovery when Android reclaims the live listener process. */
public final class WorkRecovery extends JobService {
    private static final int ID=78134;
    private final Handler handler=new Handler(Looper.getMainLooper());

    public static void schedule(boolean enabled) {
        Context context=ApplicationLoader.applicationContext;
        JobScheduler scheduler=context.getSystemService(JobScheduler.class);
        if (scheduler==null) return;
        try {
            if (!enabled) scheduler.cancel(ID);
            else if (scheduler.getAllPendingJobs().stream().noneMatch(job -> job.getId()==ID)) {
                scheduler.schedule(new JobInfo.Builder(ID,new ComponentName(context,WorkRecovery.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                    .setPeriodic(15*60*1000L).build());
            }
        } catch (RuntimeException unavailable) { FileLog.e(unavailable); }
    }

    @Override public boolean onStartJob(JobParameters params) {
        ApplicationLoader.postInitApplication();
        if (!EnterpriseConnection.recover()) {
            schedule(false);
            return false;
        }
        handler.postDelayed(()->jobFinished(params,false),30000);
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        handler.removeCallbacksAndMessages(null);
        return false;
    }
}
