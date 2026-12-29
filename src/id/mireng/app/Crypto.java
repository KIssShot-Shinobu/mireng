package id.mireng.app;

import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Enkripsi lokal secret/antrean/log dengan kunci AES-GCM di Android
 * Keystore (API 23+), tanpa dependency tambahan. Nilai tersimpan
 * berawalan "enc:v1:" + base64(iv):base64(ciphertext).
 *
 * API 21-22 tidak punya Keystore AES: nilai disimpan apa adanya
 * (MODE_PRIVATE + allowBackup=false tetap berlaku) dan awalan tidak
 * ditambahkan. Nilai lama tanpa awalan dibaca apa adanya lalu
 * terenkripsi pada penulisan berikutnya (migrasi otomatis).
 */
final class Crypto {
    private static final String PREFIX = "enc:v1:";
    private static final String ALIAS = "mireng_local_v1";

    private Crypto() {}

    static boolean supported() {
        return Build.VERSION.SDK_INT >= 23;
    }

    static String encrypt(String plain) {
        if (plain == null) return null;
        if (!supported() || plain.startsWith(PREFIX)) return plain;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return PREFIX + Base64.encodeToString(iv, Base64.NO_WRAP)
                + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
        } catch (Exception e) {
            // Enkripsi gagal tidak boleh menghilangkan pembayaran:
            // simpan apa adanya; penulisan berikutnya mencoba lagi.
            return plain;
        }
    }

    /** true bila nilai tersimpan berbentuk ciphertext Mireng. */
    static boolean isEncrypted(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    /**
     * Dekripsi nilai tersimpan. Mengembalikan null HANYA bila nilai
     * terenkripsi tapi tidak bisa didekripsi (kunci hilang/rusak, API
     * <23, ciphertext rusak) — pemanggil wajib membedakan ini dari
     * nilai kosong/plaintext, dan tidak boleh menimpa raw-nya.
     */
    static String decrypt(String stored) {
        if (stored == null || !stored.startsWith(PREFIX)) return stored;
        if (!supported()) return null;
        try {
            String[] parts = stored.substring(PREFIX.length()).split(":", 2);
            byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
            byte[] ct = Base64.decode(parts[1], Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null; // kunci hilang/rusak: perlakukan seperti belum diisi
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
        return gen.generateKey();
    }
}
