package org.telegram.tgnet;

import org.json.JSONObject;
import org.telegram.messenger.Utilities;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.Arrays;
import java.io.IOException;

/** MTProto 2.0 over HTTPS. Enrollment provides one single-writer device session. */
final class WorkSession {
    private final byte[] key;
    private final long keyId, salt, session;
    private long requestId, responseId;
    private int sequence, reserved, responseSeq = -1;

    // Commit a high-water mark before using a block. Gaps are legal after a crash.
    private void reserve() throws IOException {
        android.content.SharedPreferences prefs = org.telegram.messenger.ApplicationLoader.applicationContext
            .getSharedPreferences("work-sequence", android.content.Context.MODE_PRIVATE);
        String id = Long.toHexString(keyId);
        int start = prefs.getInt(id,1);
        if (start < 1 || start > Integer.MAX_VALUE-8192 ||
                !prefs.edit().clear().putInt(id,start+8192).commit()) throw new IOException();
        sequence=start;
        reserved=start+8192;
    }

    WorkSession(JSONObject device) throws Exception {
        String hex = device.getString("auth_key");
        if (!hex.matches("[0-9a-f]{512}") || device.getInt("layer") != 237) throw new IOException();
        key = Utilities.hexToBytes(hex);
        keyId = buffer(MessageDigest.getInstance("SHA-1").digest(key)).getLong(12);
        salt = device.getLong("salt");
        session = device.getLong("session_id");
    }

    long id() { return session; }

    private static ByteBuffer buffer(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    private byte[] hash(int start, int size, byte[] data, boolean prefix) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        if (prefix) digest.update(data);
        digest.update(key, start, size);
        if (!prefix) digest.update(data);
        return digest.digest();
    }

    private void crypt(byte[] body, byte[] msg, boolean outgoing) throws Exception {
        int x = outgoing ? 0 : 8;
        byte[] a = hash(x, 36, msg, true), b = hash(x + 40, 36, msg, false);
        byte[] aes = ByteBuffer.allocate(32).put(a,0,8).put(b,8,16).put(a,24,8).array();
        byte[] iv = ByteBuffer.allocate(32).put(b,0,8).put(a,8,16).put(b,24,8).array();
        Utilities.aesIgeEncryptionByteArray(body, aes, iv, outgoing, true, 0, body.length);
    }

    byte[] encode(byte[] rpc) throws Exception {
        if (sequence>=reserved) reserve();
        long now = System.currentTimeMillis();
        requestId = Math.max(requestId + 4, (now / 1000 << 32) | ((now % 1000 << 32) / 1000 & ~3L) | 4);
        byte[] body = new byte[(32 + rpc.length + 12 + 15) & ~15];
        Utilities.random.nextBytes(body);
        buffer(body).putLong(salt).putLong(session).putLong(requestId).putInt(sequence).putInt(rpc.length).put(rpc);
        sequence += 2;
        byte[] msg = Arrays.copyOfRange(hash(88,32,body,false),8,24);
        crypt(body, msg, true);
        return buffer(new byte[24 + body.length]).putLong(keyId).put(msg).put(body).array();
    }

    byte[] decode(byte[] frame) throws Exception {
        if (frame.length < 88 || (frame.length-24)%16 != 0 || buffer(frame).getLong() != keyId) throw new IOException();
        byte[] msg = Arrays.copyOfRange(frame,8,24), body = Arrays.copyOfRange(frame,24,frame.length);
        crypt(body,msg,false);
        if (!MessageDigest.isEqual(msg, Arrays.copyOfRange(hash(96,32,body,false),8,24))) throw new IOException();
        ByteBuffer in = buffer(body);
        if (in.getLong()!=salt || in.getLong()!=session) throw new IOException();
        long id = in.getLong();
        int seq = in.getInt(), length = in.getInt(), padding = body.length-32-length;
        if (id<=responseId || (id&3)!=1 || seq<=responseSeq || (seq&1)!=1 ||
            Math.abs(System.currentTimeMillis()/1000-(id>>>32))>300 ||
            length<16 || length%4!=0 || padding<12 || padding>1024 ||
            in.getInt()!=0xf35c6d01 || in.getLong()!=requestId) throw new IOException();
        responseId=id;
        responseSeq=seq;
        return Arrays.copyOfRange(body,44,32+length);
    }
}
