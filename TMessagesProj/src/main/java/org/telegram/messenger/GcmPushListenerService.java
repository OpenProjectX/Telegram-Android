/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import androidx.annotation.NonNull;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import org.telegram.tgnet.EnterpriseConnection;

public class GcmPushListenerService extends FirebaseMessagingService {
    @Override public void onMessageReceived(@NonNull RemoteMessage message) {
        if ("sync".equals(message.getData().get("work"))) wake();
    }

    @Override public void onDeletedMessages() { wake(); }

    private void wake() {
        AndroidUtilities.runOnUIThread(()->{
            ApplicationLoader.postInitApplication();
            if(EnterpriseConnection.recover()) WorkSyncService.start(this);
        });
    }

    @Override public void onNewToken(@NonNull String token) {
        AndroidUtilities.runOnUIThread(()->{
            ApplicationLoader.postInitApplication();
            EnterpriseConnection.registerPush();
        });
    }
}
