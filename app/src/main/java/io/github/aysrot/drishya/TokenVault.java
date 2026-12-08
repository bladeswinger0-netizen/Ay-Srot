// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyPermanentlyInvalidatedException;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import android.util.Base64;

/** Encrypts the optional Setu token with a key protected by Android Keystore. */
final class TokenVault {
    private static final String ALIAS = "aysrot.setu.token.v1";
    private static final String ENCRYPTED = "token.enc";
    private static final String LEGACY = "token";
    private static final String PREFIX = "v1:";

    private TokenVault() {}

    static synchronized String read(SharedPreferences prefs) {
        String stored = prefs.getString(ENCRYPTED, "");
        if (!stored.isEmpty()) return decrypt(stored);

        String legacy = prefs.getString(LEGACY, "");
        if (legacy.isEmpty()) return "";

        String encrypted = encrypt(legacy);
        if (!prefs.edit().putString(ENCRYPTED, encrypted).commit()) {
            throw new IllegalStateException("Could not migrate saved token");
        }
        // Remove plaintext only after encrypted storage is durably committed.
        prefs.edit().remove(LEGACY).commit();
        return legacy;
    }

    static synchronized void write(SharedPreferences prefs, String value) {
        String token = value == null ? "" : value.trim();
        if (token.isEmpty()) {
            if (!prefs.edit().remove(ENCRYPTED).remove(LEGACY).commit()) {
                throw new IllegalStateException("Could not clear saved token");
            }
            return;
        }
        String encrypted;
        try {
            encrypted = encrypt(token);
        } catch (IllegalStateException e) {
            if (!isPermanentlyInvalidated(e)) throw e;
            try {
                deleteKey();
                encrypted = encrypt(token);
            } catch (Exception recoveryError) {
                recoveryError.addSuppressed(e);
                throw new IllegalStateException(
                        "Could not recover the invalidated encryption key.",
                        recoveryError
                );
            }
        }
        if (!prefs.edit().putString(ENCRYPTED, encrypted).remove(LEGACY).commit()) {
            throw new IllegalStateException("Could not save encrypted token");
        }
    }

    private static String encrypt(String plain) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(body, 0, combined, iv.length, body.length);
            return PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP);
        } catch (Exception e) {
            throw new IllegalStateException("Token encryption failed", e);
        }
    }

    private static String decrypt(String stored) {
        try {
            if (!stored.startsWith(PREFIX)) {
                throw new IllegalStateException("Unsupported encrypted token format");
            }
            byte[] combined = Base64.decode(stored.substring(PREFIX.length()), Base64.NO_WRAP);
            if (combined.length <= 12) throw new IllegalStateException("Invalid encrypted token");
            byte[] iv = new byte[12];
            byte[] body = new byte[combined.length - 12];
            System.arraycopy(combined, 0, iv, 0, 12);
            System.arraycopy(combined, 12, body, 0, body.length);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Saved token could not be decrypted. Re-enter it in Settings.", e);
        }
    }

    private static boolean isPermanentlyInvalidated(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof KeyPermanentlyInvalidatedException) return true;
        }
        return false;
    }

    private static void deleteKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) store.deleteEntry(ALIAS);
    }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;

        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }
}
