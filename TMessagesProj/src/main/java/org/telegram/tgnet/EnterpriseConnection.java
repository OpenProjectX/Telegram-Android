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
    private static final java.util.concurrent.ConcurrentMap<Integer,EnterpriseConnection> accounts = new java.util.concurrent.ConcurrentHashMap<>();
    private boolean community, teams;
    public static boolean supportsTeams(int slot) {
        EnterpriseConnection c=accounts.get(slot);
        return c!=null && c.teams;
    }
    public static boolean community(int slot) {
        EnterpriseConnection c=accounts.get(slot);
        return c!=null && c.community;
    }
    final int account;
    private final String origin;
    private final String token;
    private final long expires;
    private final WorkSession wire;
    private volatile boolean files;
    private volatile boolean allowGroups, apps;
    private final WorkUploads uploads;
    static final ExecutorService transfers = Executors.newFixedThreadPool(2);
    private static final ExecutorService listener = Executors.newFixedThreadPool(UserConfig.MAX_ACCOUNT_COUNT);

    private EnterpriseConnection(int slot, String server, String bearer, long deadline, WorkSession session) {
        wire = session;
        account = slot;
        origin = server;
        token = bearer;
        expires = deadline;
        uploads = new WorkUploads(this,session.id());
    }

    public static String serverFor(int slot) {
        EnterpriseConnection connection = accounts.get(slot);
        return connection != null && connection.account == slot ? connection.origin : null;
    }

    private static TLRPC.TL_user identity(long id, String name) {
        TLRPC.TL_user user = new TLRPC.TL_user();
        user.flags = 3 | (1 << 10);
        user.self = true;
        user.id = id;
        user.first_name = name;
        user.phone = "";
        return user;
    }

    public static void restore() {
        if (!accounts.isEmpty()) return;
        if (android.os.Build.VERSION.SDK_INT>=28 && !android.app.Application.getProcessName()
                .equals(ApplicationLoader.applicationContext.getPackageName())) return;
        WorkVault.locateLegacy();
        int preferred=ApplicationLoader.applicationContext.getSharedPreferences("work-owner",0).getInt("selected",UserConfig.selectedAccount);
        for(int slot=0;slot<UserConfig.MAX_ACCOUNT_DEFAULT_COUNT;slot++) restoreSlot(slot);
        if (accounts.containsKey(preferred)) UserConfig.selectedAccount=preferred;
    }

    private static void restoreSlot(int slot) {
        try {
            JSONObject record=WorkVault.load(slot);
            if (record.getInt("slot")!=slot) return;
            JSONObject device=record.getJSONObject("device");

            long expires=device.getLong("expires_at")*1000L;
            if (expires<=System.currentTimeMillis()) {
                WorkVault.clear(slot);
                return;
            }
            EnterpriseConnection c=new EnterpriseConnection(slot,record.getString("origin"),
                device.getString("api_token"),expires,new WorkSession(device));
            if (!WorkVault.ownsStorage(slot,c.wire.id())) return;
            c.community=record.optBoolean("community");
            c.files=record.getBoolean("files");
            TLRPC.TL_user user=identity(device.getLong("user_id"),device.getString("display_name"));
            UserConfig config=UserConfig.getInstance(slot);
            config.loadConfig();
            config.enterprise=true;
            config.syncContacts=false;
            config.setCurrentUser(user);
            UserConfig.selectedAccount=slot;
            accounts.put(slot,c);
            AndroidUtilities.runOnUIThread(()->{
                if (accounts.get(c.account)!=c) return;
                c.start();
                MessagesController.getInstance(slot).loadDialogs(0,0,50,false);
            });
        } catch (Exception unavailable) {
            // No enrollment, locked keystore or invalid ciphertext. Never fall back to a personal account.
        }
    }

    public static boolean recover() {
        boolean live=false;
        for (EnterpriseConnection c:accounts.values()) live |= recover(c);
        return live;
    }
    private static boolean recover(EnterpriseConnection c) {
        if (c==null) return false;
        if (System.currentTimeMillis()>=c.expires) {
            AndroidUtilities.runOnUIThread(c::expire);
            return false;
        }
        Utilities.stageQueue.postRunnable(()->{
            if (accounts.get(c.account)==c) MessagesController.getInstance(c.account).getDifference();
        });
        return true;
    }

    private void start() {
        org.telegram.messenger.WorkRecovery.schedule(true);
        if (files) uploads.resume();
        else transfers.execute(() -> {
            // Older enrollments may predate the server enabling attachment storage.
            // Refresh public capabilities without sending a bearer or replacing the vault.
            if (!live()) return;
            try {
                JSONObject config = new JSONObject(new String(post("/v1/config", null), "UTF-8"));
                if (config.optBoolean("files")) AndroidUtilities.runOnUIThread(() -> {
                    if (live() && !files) {
                        files = true;
                        uploads.resume();
                    }
                });
            } catch (Exception unavailable) {
                // The existing enrollment and chat sync remain usable offline.
            }
        });
        discoverPush();
        AndroidUtilities.runOnUIThread(this::poll, 1000);
    }

    public static String login(LaunchActivity parent, String origin, String token, long id, String name, long expires, org.json.JSONObject device, boolean files, boolean community) {
        if (expires <= System.currentTimeMillis() || id <= 0 || !token.matches("[0-9a-f]{64}")) {
            return "The server did not issue a valid session.";
        }
        for (EnterpriseConnection existing:accounts.values()) {
            if (origin.equals(existing.origin) && UserConfig.getInstance(existing.account).getClientUserId()==id)
                return "This account is already connected.";
        }
        int slot = -1;
        for (int i = UserConfig.MAX_ACCOUNT_DEFAULT_COUNT - 1; i >= 0; --i) {
            if (i != UserConfig.selectedAccount && !UserConfig.isValidAccount(i) && !WorkVault.occupied(i)) {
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
        connection.community=community;
        try {
            WorkVault.create(slot,new JSONObject().put("community",community).put("device", device).put("origin", origin)
                .put("slot",slot).put("files",files));
        } catch (Exception failure) {
            io.execute(()->{
                try { connection.post("/v1/logout", new byte[]{123,125}); } catch(Exception ignored) {}
            });
            return "Unable to save the work account securely. Unlock this device and try again.";
        }
        accounts.put(slot,connection);
        config.enterprise = true;
        ConnectionsManager.getInstance(slot).checkConnection();
        TLRPC.TL_user user = identity(id,name);
        MessagesController controller = MessagesController.getInstance(slot);
        controller.cleanup();
        MessagesStorage storage = MessagesStorage.getInstance(slot);
        storage.cleanup(true);
        // A kill while switching employees must never restore against the previous cache.
        storage.getStorageQueue().postRunnable(()->{
            if (connection.live()) WorkVault.ready(connection.account,connection.wire.id());
        });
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
        connection.start();
        parent.switchToAccount(slot, true);
        org.telegram.messenger.WorkSyncService.start(parent);
        controller.loadDialogs(0, 0, 50, false);
        ContactsController.getInstance(slot).loadContacts(false, 0);

        return null;
    }

    private void poll() {
        if (accounts.get(account) != this) return;
        if (System.currentTimeMillis() >= expires) {
            expire();
            return;
        }
        if (UserConfig.selectedAccount == account) {
            Utilities.stageQueue.postRunnable(() -> {
                if (accounts.get(account) == this) MessagesController.getInstance(account).getDifference();
            });
        }
        // A separate TLS wait does not block sends on the ordered MTProto writer.
        listener.execute(() -> {
            if (accounts.get(account) != this) return;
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
        if (accounts.get(account) == this) MessagesController.getInstance(account).performLogout(2);
    }

    public static void logout(int slot) {
        EnterpriseConnection connection = accounts.get(slot);
        if (connection == null || connection.account != slot) return;
        accounts.remove(slot,connection);
        WorkVault.clear(slot);
        ApplicationLoader.applicationContext.getSharedPreferences("work-push"+WorkVault.suffix(slot),0).edit().clear().apply();
        connection.uploads.clear();
        org.telegram.messenger.WorkThumbnail.clear();
        org.telegram.messenger.WorkRecovery.schedule(!accounts.isEmpty());
        org.telegram.messenger.WorkSyncService.start(ApplicationLoader.applicationContext);
        AndroidUtilities.runOnUIThread(() -> ConnectionsManager.getInstance(slot).checkConnection(), 100);
        io.execute(() -> {
            try { connection.post("/v1/logout", new byte[]{123,125}); }
            catch (Exception ignored) { /* Expiry still applies. */ }
        });
    }

    boolean live() {return accounts.get(account)==this && System.currentTimeMillis()<expires;}

    byte[] post(String path, byte[] request) throws Exception {
        HttpsURLConnection h = (HttpsURLConnection) new URL(origin + path).openConnection();
        try {
            h.setInstanceFollowRedirects(false);
            h.setUseCaches(false);
            h.setConnectTimeout(6000);
            h.setReadTimeout(12000);
            h.setDoOutput(request != null);
            if (!path.equals("/api") && !path.equals("/v1/config")) h.setRequestProperty("Authorization", "Bearer " + token);
            h.setRequestProperty("Content-Type", path.equals("/v1/logout") ? "application/json" : "application/octet-stream");
            if (request != null) {
                h.setFixedLengthStreamingMode(request.length);
                try (OutputStream output = h.getOutputStream()) { output.write(request); }
            }
            int code = h.getResponseCode();
            if (code == 401 && path.equals("/v1/rpc")) AndroidUtilities.runOnUIThread(this::expire);
            if (code >= 400 && code < 500 && code != 408 && code != 429 && code != 401)
                throw new IllegalArgumentException();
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

    public static boolean hasApps(int slot) {
        EnterpriseConnection c=accounts.get(slot);
        return c!=null && c.account==slot && c.apps;
    }

    public static boolean canCreateGroups(int slot) {
        EnterpriseConnection c=accounts.get(slot);
        return c!=null && c.account==slot && c.allowGroups;
    }

    public static boolean hasFiles(int slot) {
        EnterpriseConnection c=accounts.get(slot);
        return c!=null && c.account==slot && c.files;
    }

    private boolean pushPending, ntfyReady, firebaseAvailable, ntfyAvailable;
    private volatile boolean firebase;
    private int pushVersion;

    private void discoverPush() {
        if (!live()) return;
        work(account,new JSONObject(Collections.singletonMap("op","capabilities")),policy->{
            if (policy==null) {
                AndroidUtilities.runOnUIThread(this::discoverPush,15000);
                return;
            }
            teams=policy.optBoolean("workspaces");
            apps=policy.optBoolean("bots");
            allowGroups=policy.optBoolean("create_groups");
            ntfyAvailable=policy.optBoolean("ntfy");
            firebaseAvailable=policy.optBoolean("firebase")
                && "https://tg.openprojectx.org".equalsIgnoreCase(origin)
                && "org.openprojectx.messenger".equals(ApplicationLoader.applicationContext.getPackageName());
            firebase=firebaseAvailable && ApplicationLoader.applicationContext
                .getSharedPreferences("work-push"+WorkVault.suffix(account),0).getBoolean("firebase",false);
            if (firebase) registerPush();
            else if (ntfyAvailable) enableNtfy();
        });
    }

    private void enableNtfy() {
        if (!live() || firebase || !ntfyAvailable) return;
        int version=++pushVersion;
        work(account,new JSONObject(Collections.singletonMap("op","ntfy")),result->{
            if (version!=pushVersion || firebase) return;
            ntfyReady=result!=null && result.optBoolean("ok");
            if (ntfyReady) org.telegram.messenger.WorkSyncService.start(ApplicationLoader.applicationContext);
            else AndroidUtilities.runOnUIThread(()->{if (version==pushVersion) enableNtfy();},15000);
        });
    }

    public static long ntfySession(int slot) {
        EnterpriseConnection c=accounts.get(slot);
        return c!=null && c.live() && c.ntfyReady ? c.wire.id() : 0;
    }

    public static void ntfyEvent(int slot,long session,String event) {
        EnterpriseConnection c=accounts.get(slot);
        if (c==null || session!=c.wire.id()) return;
        if ("revoked".equals(event)) c.expire();
        else if ("register".equals(event)) c.enableNtfy();
        else if ("sync".equals(event) || "open".equals(event)) {
            recover(c);
            if ("sync".equals(event)) {
                work(slot,new JSONObject(Collections.singletonMap("op","wake_received")),ignored->{});
            }
        }
    }

    public static boolean usesFirebase() {
        int slot=UserConfig.selectedAccount;
        EnterpriseConnection c=accounts.get(slot);
        return c!=null && c.firebase;
    }

    public static boolean canUseFirebase() {
        int slot=UserConfig.selectedAccount;
        EnterpriseConnection c=accounts.get(slot);
        return c!=null && c.firebaseAvailable;
    }

    public static boolean chooseFirebase(boolean enabled) {
        int slot=UserConfig.selectedAccount;
        EnterpriseConnection c=accounts.get(slot);
        if (c==null || !c.live() || (enabled ? !c.firebaseAvailable : !c.ntfyAvailable)) return false;
        c.firebase=enabled;
        c.pushVersion++;
        ApplicationLoader.applicationContext.getSharedPreferences("work-push"+WorkVault.suffix(slot),0).edit()
            .putBoolean("firebase",enabled).apply();
        if(enabled) registerPush();
        else c.enableNtfy();
        return true;
    }

    public static void registerPush() {
        for (EnterpriseConnection c:accounts.values()) registerPush(c);
    }
    private static void registerPush(EnterpriseConnection c) {
        if (c==null || !c.firebase || !"https://tg.openprojectx.org".equalsIgnoreCase(c.origin)
                || !"org.openprojectx.messenger".equals(ApplicationLoader.applicationContext.getPackageName())) return;
        if(c.pushPending) return;
        c.pushPending=true;
        transfers.execute(()->{
            try {
                if(!c.live()) return;
                android.content.Context context=ApplicationLoader.applicationContext;
                com.google.firebase.FirebaseApp firebase;
                try { firebase=com.google.firebase.FirebaseApp.getInstance(); }
                catch(IllegalStateException missing) {
                    // Only the deployment above may supply public Android SDK configuration.
                    JSONObject config=new JSONObject(new String(c.post("/v1/config",null),"UTF-8")).getJSONObject("firebase");
                    org.telegram.messenger.WorkPush.initialize(context,config);
                    firebase=com.google.firebase.FirebaseApp.getInstance();
                }
                if(!"openprojectx-messenger".equals(firebase.getOptions().getProjectId())) throw new IllegalStateException();
                String token=com.google.android.gms.tasks.Tasks.await(
                    com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken(),30,java.util.concurrent.TimeUnit.SECONDS);
                if(!c.live()) return;
                JSONObject q=new JSONObject().put("op","push").put("token",token);
                AndroidUtilities.runOnUIThread(()->{
                    if (!c.live() || !c.firebase) { c.pushPending=false; return; }
                    work(c.account,q,result->c.pushResult(result!=null && result.optBoolean("ok")));
                });
            } catch(Exception failure) {
                AndroidUtilities.runOnUIThread(()->c.pushResult(false));
            }
        });
    }

    private void pushResult(boolean ok) {
        pushPending=false;
        if (ok && live() && firebase) {
            ntfyReady=false;
            org.telegram.messenger.WorkSyncService.start(ApplicationLoader.applicationContext);
        }
        if(!ok && live()) AndroidUtilities.runOnUIThread(()->{ if(live()) registerPush(); },300000);
    }

    void sendFile(JSONObject request) throws Exception {
        io.submit(()->{
            if (!live()) throw new IllegalStateException();
            call(request);
            Utilities.stageQueue.postRunnable(()->{ if(live()) MessagesController.getInstance(account).getDifference(); });
            return true;
        }).get();
    }

    public static void transfer(int slot,long peer,android.net.Uri uri,String file,int parts,Consumer<Boolean> done) {
        EnterpriseConnection c=accounts.get(slot);
        if(c==null || c.account!=slot || !c.files) return;
        if(file==null) {
            c.uploads.enqueue(peer,uri,done);
            return;
        }
        transfers.execute(() -> {
            if(!c.live()) return;
            boolean ok=false;
            try {
                if(!"content".equals(uri.getScheme()) || !file.matches("[a-f0-9]{48}") || parts<0 || parts>128)
                    throw new IllegalArgumentException();
                android.content.ContentResolver resolver=ApplicationLoader.applicationContext.getContentResolver();
                try(OutputStream stream=resolver.openOutputStream(uri,"wt")) {
                    for(int i=0;i<Math.max(1,parts);i++) {
                        String path="/v1/files/"+file+(parts==0?"":"?part="+i);
                        for(int retry=0;;retry++) {
                            if(!c.live()) return;
                            byte[] data;
                            try { data=c.post(path,null); }
                            catch(java.io.IOException failure) {
                                if(retry>=3) throw failure;
                                Thread.sleep(1000L<<retry);
                                continue;
                            }
                            if(!c.live()) return;
                            stream.write(data);
                            break;
                        }
                    }
                }
                ok=true;
            } catch(Exception ignored) { }
            boolean success=ok;
            AndroidUtilities.runOnUIThread(()->{ if(accounts.get(c.account)==c) done.accept(success); });
        });
    }

    public static void preview(int slot,long peer,int message,Consumer<android.graphics.Bitmap> done) {
        EnterpriseConnection c=accounts.get(slot);
        if(c==null || c.account!=slot || !c.files) return;
        try {
            JSONObject q=new JSONObject().put("op","preview").put("peer",peer).put("message",message);
            work(slot,q,result->{
                String id=result==null?"":result.optString("file");
                if(!id.matches("[a-f0-9]{48}")) return;
                transfers.execute(()->{
                    if(!c.live()) return;
                    try {
                        byte[] data=c.post("/v1/files/"+id+"?preview=true",null);
                        if(data.length>131072) return;
                        android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options();
                        opts.inJustDecodeBounds=true;
                        android.graphics.BitmapFactory.decodeByteArray(data,0,data.length,opts);
                        if(opts.outWidth<=0 || opts.outHeight<=0 || opts.outWidth>512 || opts.outHeight>512) return;
                        android.graphics.Bitmap bitmap=android.graphics.BitmapFactory.decodeByteArray(data,0,data.length);
                        AndroidUtilities.runOnUIThread(()->{ if(c.live() && bitmap!=null) done.accept(bitmap); });
                    } catch(Exception ignored) {}
                });
            });
        } catch(Exception ignored) {}
    }

    private JSONObject call(JSONObject data) throws Exception {
        SerializedData out = new SerializedData();
        out.writeInt32(0x70b9dc01);
        out.writeString(data.toString());
        SerializedData result = new SerializedData(wire.decode(post("/api", wire.encode(out.toByteArray()))));
        int type=result.readInt32(true);
        if (type==0x2144ca19 && result.readInt32(true)<500) throw new IllegalArgumentException();
        if (type != TLRPC.TL_dataJSON.constructor) throw new java.io.IOException();
        return new JSONObject(result.readString(true));
    }

    public static void work(int slot, JSONObject request, Consumer<JSONObject> callback) {
        EnterpriseConnection session = accounts.get(slot);
        if (session == null || session.account != slot) return;
        io.execute(() -> {
            if (accounts.get(slot) != session) return;
            JSONObject response;
            try {
                response = session.call(request);
            } catch (Exception failure) {
                response = null;
            }
            JSONObject delivered = response;
            AndroidUtilities.runOnUIThread(() -> {
                if (accounts.get(slot) == session) callback.accept(delivered);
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
            || request instanceof TLRPC.TL_messages_deleteMessages
            || request instanceof TLRPC.TL_messages_editMessage
            || request instanceof TLRPC.TL_messages_sendReaction
            || request instanceof TLRPC.TL_messages_getBotCallbackAnswer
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
        EnterpriseConnection connection = accounts.get(slot);
        RequestDelegate complete = (result, failure) -> Utilities.stageQueue.postRunnable(() -> {
            if (connection != accounts.get(slot)) return;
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
            if (accounts.get(slot) != connection) return;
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
        if (accounts.get(account) != this) return;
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
            if (request instanceof TLRPC.TL_messages_sendMessage && failure instanceof java.io.IOException) {
                int delay = Math.min(15000,500 << Math.min(attempt,5));
                AndroidUtilities.runOnUIThread(() -> io.execute(() ->
                    dispatch(request,payload,complete,Math.min(5,attempt+1))),delay);
                return;
            }
            complete.run(null,error(500,"REQUEST_FAILED"));
        }
    }
}
