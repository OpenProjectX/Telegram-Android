package org.telegram.tgnet;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.LaunchActivity;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

/** Account-scoped boxed TL transport. Private requests never enter native_sendRequest. */
public final class EnterpriseConnection {
    private static final ExecutorService io = Executors.newSingleThreadExecutor();
    private static volatile EnterpriseConnection active;
    private final int account;
    private final String origin;
    private final String token;
    private final long expires;

    private EnterpriseConnection(int slot, String server, String bearer, long deadline) {
        account = slot;
        origin = server;
        token = bearer;
        expires = deadline;
    }

    public static String serverFor(int slot) {
        EnterpriseConnection connection = active;
        return connection != null && connection.account == slot ? connection.origin : null;
    }

    public static String login(LaunchActivity parent, String origin, String token, long id, String name, long expires) {
        if (expires <= System.currentTimeMillis() || id <= 0 || !token.matches("[0-9a-f]{64}")) {
            return "The server did not issue a valid session.";
        }
        if (active != null) return "Sign out of your private account before changing servers.";
        int slot = -1;
        for (int i = UserConfig.MAX_ACCOUNT_DEFAULT_COUNT - 1; i >= 0; --i) {
            if (i != UserConfig.selectedAccount && !UserConfig.isValidAccount(i)) {
                slot = i;
                break;
            }
        }
        if (slot < 0) return "A free account slot is required.";
        UserConfig config = UserConfig.getInstance(slot);
        config.loadConfig();
        if (config.isClientActivated()) return "Account slot unavailable.";
        EnterpriseConnection connection = new EnterpriseConnection(slot, origin, token, expires);
        active = connection;
        config.enterprise = true;
        ConnectionsManager.getInstance(slot).checkConnection();
        TLRPC.TL_user user = new TLRPC.TL_user();
        user.flags = 3 | (1 << 10);
        user.self = true;
        user.id = id;
        user.first_name = name;
        user.phone = "";
        MessagesController controller = MessagesController.getInstance(slot);
        controller.cleanup();
        MessagesStorage storage = MessagesStorage.getInstance(slot);
        storage.cleanup(true);
        // Offsets can outlive the in-memory credential across process restarts.
        for (int folder = 0; folder <= 1; folder++) {
            config.setDialogsLoadOffset(folder, 0, 0, 0, 0, 0, 0);
            config.setTotalDialogsCount(folder, 0);
            config.setPinnedDialogsLoaded(folder, false);
        }
        config.syncContacts = false;
        config.setCurrentUser(user);
        config.saveConfig(true);
        storage.putUsersAndChats(Collections.singletonList(user), null, true, true);
        controller.putUser(user, false);
        parent.switchToAccount(slot, true);
        controller.loadDialogs(0, 0, 50, false);
        ContactsController.getInstance(slot).loadContacts(false, 0);
        AndroidUtilities.runOnUIThread(connection::poll, 4000);
        return null;
    }

    private void poll() {
        if (active != this) return;
        if (System.currentTimeMillis() >= expires) {
            expire();
            return;
        }
        if (!ApplicationLoader.mainInterfacePaused && UserConfig.selectedAccount == account) {
            Utilities.stageQueue.postRunnable(() -> {
                if (active == this) MessagesController.getInstance(account).getDifference();
            });
        }
        AndroidUtilities.runOnUIThread(this::poll, 4000);
    }

    private void expire() {
        if (active == this) MessagesController.getInstance(account).performLogout(2);
    }

    public static void logout(int slot) {
        EnterpriseConnection connection = active;
        if (connection == null || connection.account != slot) return;
        active = null;
        AndroidUtilities.runOnUIThread(() -> ConnectionsManager.getInstance(slot).checkConnection(), 100);
        io.execute(() -> {
            try { connection.post("/v1/logout", new byte[]{123,125}); }
            catch (Exception ignored) { /* Expiry still applies. */ }
        });
    }

    private byte[] post(String path, byte[] request) throws Exception {
        HttpsURLConnection h = (HttpsURLConnection) new URL(origin + path).openConnection();
        try {
            h.setInstanceFollowRedirects(false);
            h.setUseCaches(false);
            h.setConnectTimeout(6000);
            h.setReadTimeout(12000);
            h.setDoOutput(true);
            h.setRequestProperty("Authorization", "Bearer " + token);
            h.setRequestProperty("Content-Type", path.equals("/v1/rpc") ? "application/octet-stream" : "application/json");
            h.setFixedLengthStreamingMode(request.length);
            try (OutputStream output = h.getOutputStream()) { output.write(request); }
            int code = h.getResponseCode();
            if (code == 401) AndroidUtilities.runOnUIThread(this::expire);
            if (code != 200) throw new java.io.IOException();
            try (InputStream input = h.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (out.size() + count > 4 * 1024 * 1024) throw new java.io.IOException();
                    out.write(buffer, 0, count);
                }
                return out.toByteArray();
            }
        } finally { h.disconnect(); }
    }

    private static boolean supported(TLObject request) {
        return request instanceof TLRPC.TL_contacts_getContacts
            || request instanceof TLRPC.TL_contacts_search
            || request instanceof TLRPC.TL_messages_getPeerDialogs
            || request instanceof TLRPC.TL_messages_getPinnedDialogs
            || request instanceof TLRPC.TL_messages_getDialogFilters
            || request instanceof TLRPC.TL_messages_getDialogs
            || request instanceof TLRPC.TL_messages_getHistory
            || request instanceof TLRPC.TL_messages_readHistory
            || request instanceof TLRPC.TL_messages_sendMessage
            || request instanceof TLRPC.TL_updates_getState
            || request instanceof TLRPC.TL_updates_getDifference
            || request instanceof TLRPC.TL_users_getUsers;
    }

    private static TLRPC.TL_error error(int code, String message) {
        TLRPC.TL_error e = new TLRPC.TL_error();
        e.code = code;
        e.text = message;
        return e;
    }

    static void send(int slot, TLObject request, RequestDelegate callback, RequestDelegateTimestamp timed) {
        EnterpriseConnection connection = active;
        RequestDelegate complete = (result, failure) -> Utilities.stageQueue.postRunnable(() -> {
            if (connection != active) return;
            if (callback != null) callback.run(result, failure);
            else if (timed != null) timed.run(result, failure, System.currentTimeMillis());
            else if (result instanceof TLRPC.Updates)
                MessagesController.getInstance(slot).processUpdates((TLRPC.Updates) result, false);
            if (result != null) result.freeResources();
        });
        if (connection == null || connection.account != slot || System.currentTimeMillis() >= connection.expires) {
            complete.run(null, error(401, "SESSION_EXPIRED"));
            return;
        }
        if (!supported(request)) {
            complete.run(null, error(400, "METHOD_INVALID"));
            return;
        }
        io.execute(() -> {
            if (active != connection) return;
            try {
                SerializedData data = new SerializedData();
                request.serializeToStream(data);
                request.freeResources();
                byte[] response = connection.post("/v1/rpc", data.toByteArray());
                SerializedData input = new SerializedData(response);
                int constructor = input.readInt32(true);
                if (constructor == 0x2144ca19) {
                    complete.run(null, error(input.readInt32(true), input.readString(true)));
                } else {
                    TLObject object = request.deserializeResponse(input, constructor, true);
                    if (object == null) throw new java.io.IOException();
                    complete.run(object, null);
                }
            } catch (Exception e) {
                complete.run(null, error(500, "REQUEST_FAILED"));
            }
        });
    }
}
