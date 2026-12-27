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

/** One device enrollment per installation. Neither the key nor the ciphertext is backed up. */
final class WorkVault {
    private static final String ALIAS="org.openprojectx.device.v1";
    private static AtomicFile file() {
        return new AtomicFile(new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(),"work-device"));
    }

    private static KeyStore store() throws Exception {
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        return keys;
    }

    static synchronized void create(JSONObject data) throws Exception {
        KeyGenerator generator=KeyGenerator.getInstance("AES","AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        SecretKey key=generator.generateKey();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key);
        byte[] encrypted=cipher.doFinal(data.toString().getBytes(StandardCharsets.UTF_8));
        if (cipher.getIV().length!=12) throw new java.io.IOException();
        AtomicFile target=file();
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

    static synchronized JSONObject load() throws Exception {
        byte[] bytes=file().readFully();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,store().getKey(ALIAS,null),new GCMParameterSpec(128,bytes,0,12));
        return new JSONObject(new String(cipher.doFinal(bytes,12,bytes.length-12),StandardCharsets.UTF_8));
    }

    static void ready(long id) {
        ApplicationLoader.applicationContext.getSharedPreferences("work-owner",0).edit().putLong("id",id).commit();
    }

    static boolean ownsStorage(long id) {
        return id!=0 && ApplicationLoader.applicationContext.getSharedPreferences("work-owner",0).getLong("id",0)==id;
    }

    static synchronized void clear() {
        ready(0);
        file().delete();
        try { store().deleteEntry(ALIAS); } catch(Exception ignored) {}
    }
}
