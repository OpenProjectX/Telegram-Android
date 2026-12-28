package org.telegram.messenger;

import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.Context;
import org.telegram.tgnet.EnterpriseConnection;

/** Internal explicit broadcast. Only the main process owns the encrypted RPC writer. */
public final class WorkWakeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        ApplicationLoader.postInitApplication();
        EnterpriseConnection.ntfyEvent(intent.getIntExtra("slot",-1),intent.getLongExtra("session",0),intent.getStringExtra("event"));
        // Allow the asynchronous difference request to finish on a cold background start.
        PendingResult pending = goAsync();
        AndroidUtilities.runOnUIThread(pending::finish,7000);
    }
}
