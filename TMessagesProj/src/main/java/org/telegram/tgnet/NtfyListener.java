package org.telegram.tgnet;

import android.content.Context;
import android.content.Intent;
import org.json.JSONObject;
import org.telegram.messenger.WorkWakeReceiver;
import java.io.InputStream;
import java.io.IOException;
import java.net.URL;
import java.util.Random;
import javax.net.ssl.HttpsURLConnection;

/** Runs only in :workpush. Never writes MTProto sequence numbers or opens Telegram's database. */
public final class NtfyListener extends Thread {
    private final Context context;
    private final long session;
    private final int slot;
    private final Random jitter = new Random();
    private volatile boolean stopped;
    private volatile HttpsURLConnection stream;

    public NtfyListener(Context context, int slot, long session) {
        super("work-ntfy");
        this.context = context;
        this.session = session;
        this.slot=slot;
    }

    public void close() {
        stopped = true;
        interrupt();
        HttpsURLConnection connection = stream;
        if (connection != null) new Thread(connection::disconnect, "ntfy-close").start();
    }

    private void signal(String event) {
        if (!stopped) context.sendBroadcast(new Intent(context, WorkWakeReceiver.class)
            .putExtra("slot",slot).putExtra("event", event).putExtra("session", session));
    }

    // Bound every line, including responses from a user-specified work server.
    private static String line(InputStream input) throws IOException {
        StringBuilder text = new StringBuilder();
        while (text.length() < 32) {
            int next = input.read();
            if (next < 0) throw new IOException();
            if (next == '\n') return text.toString();
            text.append((char)next);
        }
        throw new IOException();
    }

    @Override public void run() {
        long delay = 1000;
        while (!stopped) {
            try {
                JSONObject record = WorkVault.load(slot);
                if (slot!=record.getInt("slot")) return;
                JSONObject device = record.getJSONObject("device");
                if (session != device.getLong("session_id")) return;
                if (System.currentTimeMillis()/1000 >= device.getLong("expires_at")) {
                    signal("revoked");
                    return;
                }
                HttpsURLConnection h = (HttpsURLConnection)new URL(
                    record.getString("origin") + "/v1/push/ntfy").openConnection();
                stream = h;
                if (stopped) return;
                h.setInstanceFollowRedirects(false);
                h.setUseCaches(false);
                h.setConnectTimeout(8000);
                h.setReadTimeout(75000);
                h.setRequestProperty("Authorization","Bearer " + device.getString("api_token"));
                h.setRequestProperty("Accept-Encoding","identity");
                int code = h.getResponseCode();
                if (code == 401) { signal("revoked"); return; }
                if (code == 400) { signal("register"); return; }
                if (code != 200) throw new IOException();
                try (InputStream input = new java.io.BufferedInputStream(h.getInputStream())) {
                    if (!"open".equals(line(input))) throw new IOException();
                    signal("open");
                    while (!stopped) {
                        String event = line(input);
                        if ("revoked".equals(event)) { signal(event); return; }
                        if ("sync".equals(event)) signal(event);
                        else if (!"keepalive".equals(event)) throw new IOException();
                        delay = 1000;
                    }
                }
            } catch (Exception unavailable) {
                // The durable timeline is fetched on reconnect. Never switch to Google here.
            } finally {
                HttpsURLConnection connection = stream;
                stream = null;
                if (connection != null) connection.disconnect();
            }
            if (stopped) return;
            try { sleep(delay + jitter.nextInt(1000)); }
            catch (InterruptedException cancelled) { return; }
            delay = Math.min(delay*2,60000);
        }
    }
}
