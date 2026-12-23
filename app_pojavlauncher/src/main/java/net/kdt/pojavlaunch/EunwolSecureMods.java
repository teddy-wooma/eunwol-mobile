package net.kdt.pojavlaunch;

import android.util.Base64;
import android.util.Log;

import net.kdt.pojavlaunch.utils.FileUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 은월 보안 모드 manifest를 받아 키로 검증하고 암호화된 JAR을 복호화해 mods/에 배치한다.
 */
public final class EunwolSecureMods {
    private static final String TAG = "EunwolSecureMods";
    private static final byte[] MAGIC = "EUNWOLM1".getBytes(StandardCharsets.US_ASCII);

    private EunwolSecureMods() {
    }

    public static void sync(File gameDir) throws Exception {
        String sessionToken = EunwolBackend.getSessionToken();
        if (sessionToken == null) throw new IOException("은월 백엔드 세션이 없습니다.");

        JSONObject keyResponse = EunwolBackend.getJson("/v1/mod/key", sessionToken);
        String keyBase64 = keyResponse.optString("key", "");
        if (keyBase64.isEmpty()) throw new IOException("보안 모드 키를 받을 수 없습니다.");
        byte[] key = Base64.decode(keyBase64, Base64.DEFAULT);
        if (key.length != 32) throw new IOException("보안 모드 키 길이가 올바르지 않습니다.");

        String manifestText = EunwolBackend.getString(
                "/secure-mods/manifest.json?t=" + System.currentTimeMillis(), null);
        String signature = EunwolBackend.getString("/secure-mods/manifest.sig", null).trim();
        if (!verifyManifest(manifestText, signature, key)) {
            throw new IOException("보안 모드 목록 서명이 올바르지 않습니다.");
        }

        JSONObject manifest = new JSONObject(manifestText);
        JSONArray files = manifest.optJSONArray("files");
        if (files == null) return;

        File modsDir = new File(gameDir, "mods");
        FileUtils.ensureDirectory(modsDir);
        int installed = 0;
        for (int i = 0; i < files.length(); i++) {
            JSONObject entry = files.optJSONObject(i);
            if (entry == null || entry.optBoolean("disabled", false)) continue;
            String encName = entry.optString("file", "");
            String jarName = entry.optString("jar", "");
            if (encName.isEmpty() || jarName.isEmpty()) continue;

            String encoded = URLEncoder.encode(encName, "UTF-8").replace("+", "%20");
            String version = entry.optString("sha256", "");
            byte[] payload = EunwolBackend.getBytes("/secure-mods/" + encoded + "?v=" + version, null);
            if (!version.isEmpty() && !version.equalsIgnoreCase(hex(sha256(payload)))) {
                throw new IOException("보안 모드 다운로드 검증 실패: " + jarName);
            }
            byte[] jar = decrypt(payload, key);
            File target = new File(modsDir, jarName);
            try (FileOutputStream output = new FileOutputStream(target)) {
                output.write(jar);
            }
            installed++;
        }
        Log.i(TAG, "보안 모드 준비 완료: " + installed + "개");
    }

    private static boolean verifyManifest(String manifest, String signature, byte[] key) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        byte[] expected = mac.doFinal(manifest.getBytes(StandardCharsets.UTF_8));
        return MessageDigest.isEqual(expected, hexToBytes(signature));
    }

    private static byte[] decrypt(byte[] payload, byte[] key) throws Exception {
        if (payload.length < 36 || !startsWithMagic(payload)) {
            throw new IOException("보안 모드 암호화 형식이 올바르지 않습니다.");
        }
        byte[] nonce = Arrays.copyOfRange(payload, 8, 20);
        byte[] tag = Arrays.copyOfRange(payload, 20, 36);
        byte[] ciphertext = Arrays.copyOfRange(payload, 36, payload.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(new byte[0]);
        // JCE의 GCM은 ciphertext와 tag를 합친 입력을 요구한다.
        byte[] combined = new byte[ciphertext.length + tag.length];
        System.arraycopy(ciphertext, 0, combined, 0, ciphertext.length);
        System.arraycopy(tag, 0, combined, ciphertext.length, tag.length);
        return cipher.doFinal(combined);
    }

    private static boolean startsWithMagic(byte[] payload) {
        for (int i = 0; i < MAGIC.length; i++) {
            if (payload[i] != MAGIC[i]) return false;
        }
        return true;
    }

    private static byte[] sha256(byte[] data) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    private static String hex(byte[] data) {
        StringBuilder builder = new StringBuilder();
        for (byte value : data) builder.append(String.format("%02x", value & 0xff));
        return builder.toString();
    }

    private static byte[] hexToBytes(String value) {
        if (value == null || (value.length() & 1) != 0) return new byte[0];
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }
}
