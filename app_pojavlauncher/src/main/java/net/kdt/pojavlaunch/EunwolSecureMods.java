package net.kdt.pojavlaunch;

import android.util.Base64;
import android.util.Log;

import net.kdt.pojavlaunch.utils.FileUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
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
    private static final int HEADER_SIZE = 8 + 12 + 16;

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
            // PC 전용 대용량 에셋 모드와 PC 전용 자동 업데이터는 Android에서 제외한다.
            // giraffe-clientinfo는 자동 업데이터가 System.exit(0)을 호출해 게임을 종료시킨다.
            if (jarName.startsWith("giraffe-assets-")
                    || jarName.startsWith("giraffe-clientinfo-")
                    || jarName.startsWith("mcef-modern-")) {
                Log.i(TAG, "Android 제외 보안 모드: " + jarName);
                continue;
            }

            File target = new File(modsDir, jarName);
            long plainSize = entry.optLong("plainSize", -1L);
            if (target.isFile() && (plainSize < 0 || target.length() == plainSize)) {
                installed++;
                continue;
            }

            String encoded = URLEncoder.encode(encName, "UTF-8").replace("+", "%20");
            String version = entry.optString("sha256", "");
            File encTmp = new File(modsDir, jarName + ".enc.tmp");
            File plainTmp = new File(modsDir, jarName + ".plain.tmp");
            try {
                EunwolBackend.downloadToFile("/secure-mods/" + encoded + "?v=" + version, null, encTmp);
                if (!version.isEmpty() && !version.equalsIgnoreCase(sha256(encTmp))) {
                    throw new IOException("보안 모드 다운로드 검증 실패: " + jarName);
                }
                decryptFile(encTmp, plainTmp, key);
                if (plainSize >= 0 && plainTmp.length() != plainSize) {
                    throw new IOException("보안 모드 복호화 크기 불일치: " + jarName);
                }
                if (target.exists() && !target.delete()) {
                    throw new IOException("보안 모드 교체 실패: " + jarName);
                }
                if (!plainTmp.renameTo(target)) {
                    throw new IOException("보안 모드 저장 실패: " + jarName);
                }
                installed++;
            } finally {
                if (encTmp.isFile()) encTmp.delete();
                if (plainTmp.isFile()) plainTmp.delete();
            }
        }
        Log.i(TAG, "보안 모드 준비 완료: " + installed + "개");
    }

    private static boolean verifyManifest(String manifest, String signature, byte[] key) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        byte[] expected = mac.doFinal(manifest.getBytes(StandardCharsets.UTF_8));
        return MessageDigest.isEqual(expected, hexToBytes(signature));
    }

    private static void decryptFile(File source, File target, byte[] key) throws Exception {
        byte[] header = new byte[HEADER_SIZE];
        try (InputStream input = new FileInputStream(source)) {
            readFully(input, header);
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (header[i] != MAGIC[i]) {
                throw new IOException("보안 모드 암호화 형식이 올바르지 않습니다.");
            }
        }
        byte[] nonce = Arrays.copyOfRange(header, 8, 20);
        byte[] tag = Arrays.copyOfRange(header, 20, 36);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));

        try (InputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(target)) {
            skipFully(input, HEADER_SIZE);
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                byte[] plain = cipher.update(buffer, 0, read);
                if (plain != null && plain.length > 0) output.write(plain);
            }
            byte[] tail = cipher.doFinal(tag);
            if (tail != null && tail.length > 0) output.write(tail);
        }
    }

    private static void readFully(InputStream input, byte[] target) throws IOException {
        int offset = 0;
        while (offset < target.length) {
            int read = input.read(target, offset, target.length - offset);
            if (read < 0) throw new IOException("보안 모드 파일이 잘렸습니다.");
            offset += read;
        }
    }

    private static void skipFully(InputStream input, long amount) throws IOException {
        long remaining = amount;
        while (remaining > 0) {
            long skipped = input.skip(remaining);
            if (skipped <= 0) {
                if (input.read() < 0) throw new IOException("보안 모드 파일이 잘렸습니다.");
                skipped = 1;
            }
            remaining -= skipped;
        }
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) >= 0) digest.update(buffer, 0, read);
        }
        return hex(digest.digest());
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
