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
import org.json.JSONObject;
import java.util.function.Consumer;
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
    private final WorkSession wire;
    private boolean files;
    private volatile boolean allowGroups;
    private static final ExecutorService transfers = Executors.newFixedThreadPool(2);
    private static final ExecutorService listener = Executors.newSingleThreadExecutor();

    private EnterpriseConnection(int slot, String server, String bearer, long deadline, WorkSession session) {
        wire = session;
        account = slot;
        origin = server;
        token = bearer;
        expires = deadline;
    }

    public static String serverFor(int slot) {
        EnterpriseConnection connection = active;
        return connection != null && connection.account == slot ? connection.origin : null;
    }

    public static String login(LaunchActivity parent, String origin, String token, long id, String name, long expires, org.json.JSONObject device, boolean files) {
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
        EnterpriseConnection connection;
        try {
            connection = new EnterpriseConnection(slot, origin, token, expires, new WorkSession(device));
        } catch (Exception invalidSession) {
            return "This server does not support the required MTProto layer.";
        }
        connection.files = files;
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
        work(slot,new JSONObject(java.util.Collections.singletonMap("op","capabilities")), policy ->
            connection.allowGroups = policy != null && policy.optBoolean("create_groups"));
        parent.switchToAccount(slot, true);
        org.telegram.messenger.WorkSyncService.start(parent);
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
        if (UserConfig.selectedAccount == account) {
            Utilities.stageQueue.postRunnable(() -> {
                if (active == this) MessagesController.getInstance(account).getDifference();
            });
        }
        // A separate TLS wait does not block sends on the ordered MTProto writer.
        listener.execute(() -> {
            if (active != this) return;
            int delay = 450;
            try {
                SerializedData wait = new SerializedData();
                wait.writeInt32(0x70b9dc02);
                wait.writeInt32(MessagesStorage.getInstance(account).getLastPtsValue());
                byte[] answer = post("/v1/rpc", wait.toByteArray());
                if (answer.length != 4) delay = 4000;
            } catch (Exception failure) {
                delay = 4000;
            }
            AndroidUtilities.runOnUIThread(this::poll, delay);
        });
    }

    private void expire() {
        if (active == this) MessagesController.getInstance(account).performLogout(2);
    }

    public static void logout(int slot) {
        EnterpriseConnection connection = active;
        if (connection == null || connection.account != slot) return;
        active = null;
        org.telegram.messenger.WorkSyncService.stop(ApplicationLoader.applicationContext);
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
            h.setDoOutput(request != null);
            if (!path.equals("/api")) h.setRequestProperty("Authorization", "Bearer " + token);
            h.setRequestProperty("Content-Type", path.equals("/v1/logout") ? "application/json" : "application/octet-stream");
            if (request != null) {
                h.setFixedLengthStreamingMode(request.length);
                try (OutputStream output = h.getOutputStream()) { output.write(request); }
            }
            int code = h.getResponseCode();
            if (code == 401 && !path.startsWith("/v1/files")) AndroidUtilities.runOnUIThread(this::expire);
            if (code != 200) throw new java.io.IOException();
            try (InputStream input = h.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (out.size() + count > 8 * 1024 * 1024) throw new java.io.IOException();
                    out.write(buffer, 0, count);
                }
                return out.toByteArray();
            }
        } finally { h.disconnect(); }
    }

    public static boolean canCreateGroups(int slot) {
        EnterpriseConnection c=active;
        return c!=null && c.account==slot && c.allowGroups;
    }

    public static boolean hasFiles(int slot) {
        EnterpriseConnection c=active;
        return c!=null && c.account==slot && c.files;
    }

    public static void transfer(int slot,long peer,android.net.Uri uri,String file,Consumer<Boolean> done) {
        EnterpriseConnection c=active;
        if(c==null || c.account!=slot || !c.files) return;
        transfers.execute(() -> {
            if(active!=c) return;
            boolean ok=false;
            try {
                if(!"content".equals(uri.getScheme())) throw new java.io.IOException();
                android.content.ContentResolver resolver=ApplicationLoader.applicationContext.getContentResolver();
                if(file==null) {
                    String name="attachment";
                    String column=android.provider.OpenableColumns.DISPLAY_NAME;
                    try(android.database.Cursor cursor=resolver.query(uri,new String[]{column},null,null,null)) {
                        if(cursor!=null && cursor.moveToFirst() && !cursor.isNull(0)) name=cursor.getString(0);
                    }
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    try(InputStream stream=resolver.openInputStream(uri)) {
                        byte[] chunk=new byte[16384];
                        int n;
                        while((n=stream.read(chunk))!=-1) {
                            if(bytes.size()+n>8388608) throw new java.io.IOException();
                            bytes.write(chunk,0,n);
                        }
                    }
                    if(bytes.size()==0 || active!=c) throw new java.io.IOException();
                    byte[] reply=c.post("/v1/files?name="+android.net.Uri.encode(name),bytes.toByteArray());
                    String id=new JSONObject(new String(reply,java.nio.charset.StandardCharsets.UTF_8)).getString("file_id");
                    JSONObject send=new JSONObject().put("op","send").put("peer",peer)
                        .put("random_id",Utilities.random.nextLong()).put("file_id",id).put("body","📎 "+name);
                    work(slot,send,result->{
                        done.accept(result!=null);
                        if(result!=null) Utilities.stageQueue.postRunnable(()-> {
                            if(active==c) MessagesController.getInstance(slot).getDifference();
                        });
                    });
                    return;
                } else {
                    if(!file.matches("[a-f0-9]{48}")) throw new java.io.IOException();
                    byte[] data=c.post("/v1/files/"+file,null);
                    if(active!=c) return;
                    try(OutputStream stream=resolver.openOutputStream(uri,"wt")) { stream.write(data); }
                }
                ok=true;
            } catch(Exception ignored) { }
            boolean success=ok;
            AndroidUtilities.runOnUIThread(()->{ if(active==c) done.accept(success); });
        });
    }

    private JSONObject call(JSONObject data) throws Exception {
        SerializedData out = new SerializedData();
        out.writeInt32(0x70b9dc01);
        out.writeString(data.toString());
        SerializedData result = new SerializedData(wire.decode(post("/api", wire.encode(out.toByteArray()))));
        if (result.readInt32(true) != TLRPC.TL_dataJSON.constructor) throw new java.io.IOException();
        return new JSONObject(result.readString(true));
    }

    public static void work(int slot, JSONObject request, Consumer<JSONObject> callback) {
        EnterpriseConnection session = active;
        if (session == null || session.account != slot) return;
        io.execute(() -> {
            if (active != session) return;
            JSONObject response;
            try {
                response = session.call(request);
            } catch (Exception failure) {
                response = null;
            }
            JSONObject delivered = response;
            AndroidUtilities.runOnUIThread(() -> {
                if (active == session) callback.accept(delivered);
            });
        });
    }

    private static boolean supported(TLObject request) {
        return request instanceof TLRPC.TL_contacts_getContacts
            || request instanceof TLRPC.TL_contacts_search
            || request instanceof TLRPC.TL_messages_getPeerDialogs
            || request instanceof TLRPC.TL_messages_getPinnedDialogs
            || request instanceof TLRPC.TL_messages_getDialogFilters
            || request instanceof TLRPC.TL_messages_getDialogs
            || request instanceof TLRPC.TL_messages_getHistory
            || request instanceof TLRPC.TL_messages_search
            || request instanceof TLRPC.TL_messages_editMessage
            || request instanceof TLRPC.TL_messages_sendReaction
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
                connection.dispatch(request,data.toByteArray(),complete,0);
            } catch (Exception failure) {
                complete.run(null,error(400,"SERIALIZATION_FAILED"));
            }
        });
    }

    private void dispatch(TLObject request,byte[] payload,RequestDelegate complete,int attempt) {
        if (active != this) return;
        if (System.currentTimeMillis()>=expires) {
            AndroidUtilities.runOnUIThread(this::expire);
            return;
        }
        try {
                byte[] response = wire.decode(post("/api",wire.encode(payload)));
                SerializedData input = new SerializedData(response);
                int constructor = input.readInt32(true);
                if (constructor == 0x2144ca19) {
                    complete.run(null, error(input.readInt32(true), input.readString(true)));
                } else {
                    TLObject object = request.deserializeResponse(input, constructor, true);
                    if (object == null) throw new java.io.IOException();
                    complete.run(object, null);
                }
        } catch (Exception failure) {
            // A lost acknowledgement must reuse random_id, but use a fresh MTProto envelope.
            if (request instanceof TLRPC.TL_messages_sendMessage && failure instanceof java.io.IOException && attempt<30) {
                int delay = Math.min(15000,500 << Math.min(attempt,5));
                AndroidUtilities.runOnUIThread(() -> io.execute(() ->
                    dispatch(request,payload,complete,attempt+1)),delay);
                return;
            }
            complete.run(null,error(500,"REQUEST_FAILED"));
        }
    }
}
