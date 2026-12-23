package net.kdt.pojavlaunch;

import android.util.Log;

import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.utils.DownloadUtils;
import net.kdt.pojavlaunch.utils.FileUtils;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import org.json.JSONObject;

import java.io.File;

/**
 * 은월마을 기본 Fabric 프로필을 만든다.
 *
 * Minecraft 26.2 / Fabric Loader 0.20.1 프로필을 생성하고 처음 한 번만 선택한다.
 * 베이스 버전과 Java 런타임 다운로드는 Amethyst의 일반 게임 실행 흐름에 맡긴다.
 */
public final class EunwolSetup {
    private static final String TAG = "EunwolSetup";
    private static final String PROFILE_NAME = "은월";
    private static final String FABRIC_PROFILE_URL =
            "https://meta.fabricmc.net/v2/versions/loader/26.2/0.20.1/profile/json";

    private EunwolSetup() {
    }

    public static void ensureProfileAsync() {
        Thread thread = new Thread(() -> {
            try {
                ensureProfile();
            } catch (Exception e) {
                Log.w(TAG, "은월 기본 프로필 생성 실패", e);
            }
        }, "EunwolSetup");
        thread.setDaemon(true);
        thread.start();
    }

    public static void ensureProfile() throws Exception {
        LauncherProfiles.load();
        String existingKey = findEunwolProfileKey();
        if (existingKey != null) return;

        String json = DownloadUtils.downloadString(FABRIC_PROFILE_URL);
        JSONObject profileJson = new JSONObject(json);
        String versionId = profileJson.getString("id");

        File versionDir = new File(Tools.DIR_HOME_VERSION, versionId);
        FileUtils.ensureDirectory(versionDir);
        File versionFile = new File(versionDir, versionId + ".json");
        Tools.write(versionFile.getAbsolutePath(), json);

        MinecraftProfile profile = new MinecraftProfile();
        profile.name = PROFILE_NAME;
        profile.lastVersionId = versionId;
        profile.icon = "fabric";
        LauncherProfiles.insertMinecraftProfile(profile);
        LauncherProfiles.write();

        String profileKey = findEunwolProfileKey();
        if (profileKey != null) {
            LauncherPreferences.DEFAULT_PREF.edit()
                    .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, profileKey)
                    .apply();
        }
        Log.i(TAG, "은월 기본 프로필 생성: " + versionId);
    }

    public static void writeUpdaterConfig(File gameDir) throws Exception {
        File configDir = new File(gameDir, "config");
        FileUtils.ensureDirectory(configDir);
        File configFile = new File(configDir, "giraffe-updater.json");
        Tools.write(configFile.getAbsolutePath(), "{\n  \"enabled\": false\n}\n");
    }

    private static String findEunwolProfileKey() {
        if (LauncherProfiles.mainProfileJson == null || LauncherProfiles.mainProfileJson.profiles == null) {
            return null;
        }
        for (java.util.Map.Entry<String, MinecraftProfile> entry
                : LauncherProfiles.mainProfileJson.profiles.entrySet()) {
            MinecraftProfile profile = entry.getValue();
            if (profile != null && PROFILE_NAME.equals(profile.name)) {
                return entry.getKey();
            }
        }
        return null;
    }
}
