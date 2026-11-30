package dev.bookshelf.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Only ciphertext is written to disk; the AES key never leaves AndroidKeyStore. */
final class SecureStore implements ApiClient.SessionStorage {
    private static final String ALIAS = "dev.bookshelf.tv.session.v1";
    private static final String RECORD = "encrypted_session";
    private static final byte[] AAD = "dev.bookshelf.tv.session.v1".getBytes(StandardCharsets.UTF_8);
    private final SharedPreferences preferences;

    SecureStore(Context context) {
        preferences = context.getSharedPreferences("encrypted_auth", Context.MODE_PRIVATE);
    }

    @Override public synchronized ApiClient.Session load() throws IOException {
        String record = preferences.getString(RECORD, null);
        if (record == null) return null;
        try {
            JSONObject envelope = new JSONObject(record);
            if (envelope.getInt("version") != 1) throw new IOException("Unknown stored session format.");
            byte[] iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP);
            if (iv.length != 12) throw new IOException("Invalid stored session.");
            byte[] ciphertext = Base64.decode(envelope.getString("ciphertext"), Base64.NO_WRAP);
            KeyStore store = keyStore();
            SecretKey key = (SecretKey) store.getKey(ALIAS, null);
            if (key == null) throw new IOException("The saved session key is unavailable. Sign in again.");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(AAD);
            JSONObject data = new JSONObject(new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8));
            return new ApiClient.Session(data.getString("server"), data.getString("username"),
                    data.getString("access"), data.optString("refresh", ""));
        } catch (GeneralSecurityException | JSONException | IllegalArgumentException e) {
            throw new IOException("The saved session could not be decrypted. Sign in again.");
        }
    }

    @Override public synchronized void save(ApiClient.Session session) throws IOException {
        try {
            KeyStore store = keyStore();
            SecretKey key = (SecretKey) store.getKey(ALIAS, null);
            if (key == null) {
                KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setRandomizedEncryptionRequired(true)
                        .setKeySize(256)
                        .build());
                key = generator.generateKey();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            cipher.updateAAD(AAD);
            byte[] cleartext = ApiClient.json("server", session.server, "username", session.username,
                    "access", session.access, "refresh", session.refresh).toString().getBytes(StandardCharsets.UTF_8);
            byte[] ciphertext;
            try {
                ciphertext = cipher.doFinal(cleartext);
            } finally {
                java.util.Arrays.fill(cleartext, (byte) 0);
            }
            String record = ApiClient.json("version", 1,
                    "iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP),
                    "ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP)).toString();
            if (!preferences.edit().putString(RECORD, record).commit()) {
                throw new IOException("The session could not be saved securely.");
            }
        } catch (GeneralSecurityException e) {
            throw new IOException("Secure storage is unavailable on this device.");
        }
    }

    @Override public synchronized void clear() {
        // Revoke the local decryption key too: even a stale disk copy cannot restore a session.
        boolean removed = preferences.edit().remove(RECORD).commit();
        try {
            keyStore().deleteEntry(ALIAS);
        } catch (GeneralSecurityException | IOException e) {
            if (!removed) throw new IllegalStateException("The saved session could not be erased securely.");
        }
    }

    private static KeyStore keyStore() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }
}
