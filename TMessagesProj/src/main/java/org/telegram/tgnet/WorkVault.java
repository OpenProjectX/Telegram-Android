package org.telegram.tgnet;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** One enrollment per slot. The original slot keeps its Keystore alias and file. Neither the key nor the ciphertext is backed up. */
final class WorkVault {
    private static final String ALIAS="org.openprojectx.device.v1";
    static String suffix(int slot) {
        return slot==ApplicationLoader.applicationContext.getSharedPreferences("work-owner",0)
            .getInt("legacySlot",2) ? "" : "."+slot;
    }

    static void locateLegacy() {
        android.content.SharedPreferences settings=ApplicationLoader.applicationContext.getSharedPreferences("work-owner",0);
        if (settings.contains("legacySlot")) return;
        int slot=2;
        try { slot=load(2).getInt("slot"); } catch(Exception ignored) {}
        settings.edit().putInt("legacySlot",slot).commit();
    }

    static boolean occupied(int slot) { return file(slot).getBaseFile().exists(); }

    private static AtomicFile file(int slot) {
        return new AtomicFile(new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(),"work-device"+suffix(slot)));
    }

    private static KeyStore store() throws Exception {
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        return keys;
    }

    static synchronized void create(int slot,JSONObject data) throws Exception {
        KeyGenerator generator=KeyGenerator.getInstance("AES","AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS+suffix(slot),KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        SecretKey key=generator.generateKey();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key);
        byte[] encrypted=cipher.doFinal(data.toString().getBytes(StandardCharsets.UTF_8));
        if (cipher.getIV().length!=12) throw new java.io.IOException();
        AtomicFile target=file(slot);
        FileOutputStream stream=target.startWrite();
        try {
            stream.write(cipher.getIV());
            stream.write(encrypted);
            target.finishWrite(stream);
        } catch(Exception e) {
            target.failWrite(stream);
            throw e;
        }
    }

    static synchronized JSONObject load(int slot) throws Exception {
        byte[] bytes=file(slot).readFully();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,store().getKey(ALIAS+suffix(slot),null),new GCMParameterSpec(128,bytes,0,12));
        return new JSONObject(new String(cipher.doFinal(bytes,12,bytes.length-12),StandardCharsets.UTF_8));
    }

    static void ready(int slot,long id) {
        ApplicationLoader.applicationContext.getSharedPreferences("work-owner",0).edit().putLong("id"+suffix(slot),id).commit();
    }

    static boolean ownsStorage(int slot,long id) {
        return id!=0 && ApplicationLoader.applicationContext.getSharedPreferences("work-owner",0).getLong("id"+suffix(slot),0)==id;
    }

    static synchronized void clear(int slot) {
        ready(slot,0);
        file(slot).delete();
        try { store().deleteEntry(ALIAS+suffix(slot)); } catch(Exception ignored) {}
    }
}
