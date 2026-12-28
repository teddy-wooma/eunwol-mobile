package net.kdt.pojavlaunch;

import android.util.Log;

import net.kdt.pojavlaunch.utils.DownloadUtils;
import net.kdt.pojavlaunch.utils.FileUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * 은월마을 배포 인덱스의 일반 모드와 리소스팩을 게임 폴더에 준비한다.
 *
 * 보안 모드는 별도 단계에서 처리하며, 이 클래스는 distribution.json의 FabricMod/File만 다룬다.
 */
public final class EunwolDistributionSync {
    private static final String TAG = "EunwolSync";
    private static final String DISTRIBUTION_URL = "https://eunwol.duckdns.org/launcher/distribution.json";
    private static final String RESOURCE_PACK_URL = "https://eunwol.duckdns.org/v1/resourcepack";
    private static final String GIRAFFE_PACK_NAME = "eunwol-giraffe-resourcepack.zip";
    private static final String FONT_PACK_URL = "https://eunwol.duckdns.org/launcher/eunwol-fontpack.zip";
    private static final String FONT_PACK_NAME = "eunwol-fontpack.zip";
    private static final String FONT_PACK_SHA256 = "3cead27f413c7a709975413efab5935ab65429f0c7c10ce72c484ee0bb54420e";

    private static boolean sStarted;

    private EunwolDistributionSync() {
    }

    public static void syncAsync() {
        synchronized (EunwolDistributionSync.class) {
            if (sStarted) return;
            sStarted = true;
        }
        Thread thread = new Thread(() -> {
            try {
                sync(new File(Tools.DIR_GAME_NEW));
            } catch (Exception e) {
                Log.w(TAG, "은월 배포 동기화 실패", e);
            }
        }, "EunwolDistributionSync");
        thread.setDaemon(true);
        thread.start();
    }

    public static void sync(File gameDir) throws Exception {
        FileUtils.ensureDirectory(gameDir);
        JSONObject root = new JSONObject(DownloadUtils.downloadString(DISTRIBUTION_URL));
        JSONArray servers = root.optJSONArray("servers");
        JSONObject server = null;
        if (servers != null) {
            for (int i = 0; i < servers.length(); i++) {
                JSONObject candidate = servers.optJSONObject(i);
                if (candidate != null && "eunwol".equals(candidate.optString("id"))) {
                    server = candidate;
                    break;
                }
            }
        }
        if (server == null) throw new IOException("은월 서버 배포 정보를 찾을 수 없습니다.");

        List<String> extraPacks = new ArrayList<>();
        syncModules(gameDir, server.optJSONArray("modules"), extraPacks);
        // Android 전용 추가 모드는 PC 런처의 일반 배포 목록과 분리한다.
        syncModules(gameDir, root.optJSONArray("mobileModules"), extraPacks);

        DownloadGiraffePack(gameDir, extraPacks);
        downloadFontPack(gameDir, extraPacks);
        enableResourcePacks(gameDir, extraPacks);
        Log.i(TAG, "은월 배포 동기화 완료: " + extraPacks.size() + "개 리소스팩");
    }

    private static void syncModules(File gameDir, JSONArray modules, List<String> extraPacks) throws Exception {
        if (modules == null) return;
        for (int i = 0; i < modules.length(); i++) {
            JSONObject module = modules.optJSONObject(i);
            if (module == null) continue;
            String type = module.optString("type");
            JSONObject artifact = module.optJSONObject("artifact");
            if (artifact == null) continue;
            if ("FabricMod".equals(type)) {
                if (isAndroidExcluded(module)) {
                    Log.i(TAG, "Android 제외 모드: " + module.optString("name"));
                    continue;
                }
                downloadModule(gameDir, artifact, "mods/");
            } else if ("File".equals(type)) {
                String path = artifact.optString("path");
                if (path.startsWith("resourcepacks/")) {
                    downloadModule(gameDir, artifact, null);
                    extraPacks.add(new File(path).getName());
                }
            }
        }
    }

    private static boolean isAndroidExcluded(JSONObject module) {
        String modId = module.optString("modId");
        String jarModId = module.optString("jarModId");
        String id = module.optString("id");
        // Sodium/Iris는 Amethyst가 Android에서 지원하지 않으며,
        // Dawn Loader는 linux-arm 플랫폼을 지원하지 않는다.
        return "sodium".equals(modId) || "sodium".equals(jarModId)
                || "iris".equals(modId) || "iris".equals(jarModId)
                || "dawn".equals(modId) || "dawn".equals(jarModId)
                || "axiom".equals(modId) || "axiom".equals(jarModId)
                || id.startsWith("generated:sodium:") || id.startsWith("generated:iris:")
                || id.startsWith("generated:dawn:") || id.startsWith("generated:axiom:");
    }

    private static void downloadModule(File gameDir, JSONObject artifact, String prefix) throws Exception {
        String url = artifact.optString("url");
        if (url.isEmpty()) return;
        String path = artifact.optString("path");
        if (path.isEmpty()) path = prefix + fileName(url);
        File target = new File(gameDir, path);
        String md5 = artifact.optString("MD5").toLowerCase();
        if (target.isFile() && (md5.isEmpty() || md5.equals(hash(target, "MD5")))) {
            return;
        }
        Log.i(TAG, "다운로드: " + path);
        downloadVerified(url, target, md5, "MD5", path);
    }

    private static void downloadVerified(String url, File target, String expected, String algorithm,
                                         String label) throws Exception {
        Exception last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            File tmp = new File(target.getAbsolutePath() + ".tmp");
            try {
                FileUtils.ensureParentDirectory(target);
                try (FileOutputStream output = new FileOutputStream(tmp)) {
                    DownloadUtils.download(url, output);
                }
                String actual = hash(tmp, algorithm);
                if (!expected.isEmpty() && !expected.equalsIgnoreCase(actual)) {
                    throw new IOException(algorithm + " 불일치: " + label
                            + " expected=" + expected + " actual=" + actual + " size=" + tmp.length());
                }
                FileUtils.ensureParentDirectory(target);
                if (target.exists() && !target.delete()) {
                    throw new IOException("기존 파일을 교체하지 못했습니다: " + target);
                }
                if (!tmp.renameTo(target)) throw new IOException("파일을 저장하지 못했습니다: " + target);
                return;
            } catch (Exception e) {
                last = e;
                if (tmp.isFile()) tmp.delete();
                Log.w(TAG, "다운로드 재시도 " + attempt + "/3: " + label, e);
                if (attempt < 3) Thread.sleep(1000L * attempt);
            }
        }
        throw last != null ? last : new IOException("파일을 다운로드하지 못했습니다: " + label);
    }

    private static void DownloadGiraffePack(File gameDir, List<String> packs) {
        try {
            JSONObject response = new JSONObject(DownloadUtils.downloadString(RESOURCE_PACK_URL));
            JSONObject pack = response.optJSONObject("pack");
            if (pack == null) return;
            String url = pack.optString("url");
            String expected = pack.optString("hash").toLowerCase();
            if (url.isEmpty() || expected.isEmpty()) return;
            File target = new File(gameDir, "resourcepacks/" + GIRAFFE_PACK_NAME);
            if (!(target.isFile() && expected.equals(hash(target, "SHA-1")))) {
                downloadVerified(url, target, expected, "SHA-1", GIRAFFE_PACK_NAME);
            }
            packs.add(0, GIRAFFE_PACK_NAME);
        } catch (Exception e) {
            Log.w(TAG, "기린 리소스팩 동기화 실패", e);
        }
    }

    private static void downloadFontPack(File gameDir, List<String> packs) {
        try {
            File target = new File(gameDir, "resourcepacks/" + FONT_PACK_NAME);
            if (!(target.isFile() && FONT_PACK_SHA256.equals(hash(target, "SHA-256")))) {
                downloadVerified(FONT_PACK_URL, target, FONT_PACK_SHA256, "SHA-256", FONT_PACK_NAME);
            }
            // Giraffe 리소스팩의 폰트 정의가 참조하는 폰트 파일을 공급한다.
            packs.add(Math.min(1, packs.size()), FONT_PACK_NAME);
        } catch (Exception e) {
            Log.w(TAG, "은월 폰트 리소스팩 동기화 실패", e);
        }
    }

    private static void enableResourcePacks(File gameDir, List<String> names) throws Exception {
        if (names.isEmpty()) return;
        File optionsFile = new File(gameDir, "options.txt");
        List<String> lines = new ArrayList<>();
        if (optionsFile.isFile()) {
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new FileInputStream(optionsFile), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) lines.add(line);
            }
        }

        addPacks(lines, "resourcePacks", names);
        addPacks(lines, "incompatibleResourcePacks", names);

        try (FileOutputStream output = new FileOutputStream(optionsFile)) {
            for (String line : lines) {
                output.write(line.getBytes(StandardCharsets.UTF_8));
                output.write('\n');
            }
        }
    }

    private static void addPacks(List<String> lines, String key, List<String> names) {
        int index = -1;
        JSONArray packs = new JSONArray();
        String prefix = key + ":";
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!line.startsWith(prefix)) continue;
            index = i;
            try {
                packs = new JSONArray(line.substring(prefix.length()));
            } catch (Exception ignored) {
                packs = new JSONArray();
            }
            break;
        }
        for (String name : names) {
            String id = "file/" + name;
            boolean found = false;
            for (int i = 0; i < packs.length(); i++) {
                if (id.equals(packs.optString(i))) {
                    found = true;
                    break;
                }
            }
            if (!found) packs.put(id);
        }
        String value = prefix + packs;
        if (index >= 0) lines.set(index, value);
        else lines.add(value);
    }

    private static String fileName(String url) throws Exception {
        String path = new java.net.URL(url).getPath();
        String name = path.substring(path.lastIndexOf('/') + 1);
        return URLDecoder.decode(name, "UTF-8");
    }

    private static String hash(File file, String algorithm) throws Exception {
        MessageDigest digest = MessageDigest.getInstance(algorithm);
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
        }
        StringBuilder result = new StringBuilder();
        for (byte value : digest.digest()) {
            result.append(String.format("%02x", value & 0xff));
        }
        return result.toString();
    }
}
