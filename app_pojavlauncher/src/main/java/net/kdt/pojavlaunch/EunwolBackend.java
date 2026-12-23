package net.kdt.pojavlaunch;

import android.app.Activity;
import android.util.Log;

import net.kdt.pojavlaunch.utils.FileUtils;
import net.kdt.pojavlaunch.value.MinecraftAccount;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 은월마을 백엔드의 런처 승인 세션과 하트비트를 담당한다.
 *
 * 승인된 세션의 modToken/refreshToken을 custom_env.txt에 기록해
 * 게임 JVM의 보안 모드가 사용할 수 있게 한다.
 */
public final class EunwolBackend {
    private static final String TAG = "EunwolBackend";
    public static final String BASE_URL = "https://eunwol.duckdns.org";
    private static final String LAUNCHER_VERSION = "1.0.76";
    private static final int HTTP_TIMEOUT_MS = 20000;

    private static volatile String sessionToken;
    private static volatile String modToken;
    private static volatile String refreshToken;
    private static volatile boolean heartbeatStarted;
    private static ScheduledExecutorService heartbeatExecutor;

    private EunwolBackend() {
    }

    public static synchronized void prepare(Activity activity, MinecraftAccount account) throws Exception {
        if (account == null || account.isLocal() || account.isDemo()) {
            Log.i(TAG, "로컬/데모 계정이라 백엔드 세션을 생략합니다.");
            return;
        }
        if (account.accessToken == null || account.accessToken.trim().isEmpty()) {
            throw new IOException("Minecraft 로그인 토큰이 없습니다. 다시 로그인해 주세요.");
        }

        JSONObject body = new JSONObject();
        body.put("minecraftAccessToken", account.accessToken);
        body.put("launcherVersion", LAUNCHER_VERSION);
        body.put("os", "android");
        // 모바일은 별도 HWID를 강제하지 않는다. 게임 JVM의 CoreAuth HWID와
        // 불일치하지 않도록 여기서는 hwidHash를 생략한다.

        HttpResult result = request("POST", "/v1/launcher/session/start", null, body);
        JSONObject response = result.json();
        String status = response.optString("status");
        if (result.status == 200 && "approved".equals(status) && response.optString("sessionToken", "").length() > 0) {
            sessionToken = response.optString("sessionToken", null);
            modToken = response.optString("modToken", null);
            refreshToken = response.optString("refreshToken", null);

            // 게임 실행용 자식 세션을 발급받는다. 실패하면 부모 토큰을 그대로 사용한다.
            try {
                JSONObject childBody = new JSONObject();
                childBody.put("clientId", java.util.UUID.randomUUID().toString());
                HttpResult child = request("POST", "/v1/mod/session/child", sessionToken, childBody);
                if (child.status == 200) {
                    JSONObject childJson = child.json();
                    if (childJson.optString("modToken", "").length() > 0) modToken = childJson.optString("modToken");
                    if (childJson.optString("refreshToken", "").length() > 0) refreshToken = childJson.optString("refreshToken");
                }
            } catch (Exception e) {
                Log.w(TAG, "게임 자식 세션 발급 실패, 부모 토큰 사용", e);
            }

            writeCustomEnv();
            startHeartbeat();
            Log.i(TAG, "은월 백엔드 세션 승인 완료");
            return;
        }

        if ("pending".equals(status)) {
            String requestId = response.optString("requestId", "");
            throw new IOException("관리자 승인 대기 중입니다. 요청번호: " + requestId);
        }
        if (result.status == 403) {
            JSONObject error = response.optJSONObject("error");
            String message = error != null ? error.optString("message") : response.optString("message");
            throw new IOException(message == null || message.isBlank() ? "사용할 수 없는 계정입니다." : message);
        }
        if (result.status == 426) {
            throw new IOException("런처 버전이 오래되었습니다.");
        }
        JSONObject error = response.optJSONObject("error");
        throw new IOException(error != null ? error.optString("message") : ("은월 백엔드 세션 오류 (HTTP " + result.status + ")"));
    }

    public static String getSessionToken() {
        return sessionToken;
    }

    public static JSONObject getJson(String path, String token) throws Exception {
        return request("GET", path, token, null).json();
    }

    public static String getString(String path, String token) throws Exception {
        return request("GET", path, token, null).body;
    }

    public static byte[] getBytes(String path, String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(BASE_URL + path).openConnection();
        connection.setConnectTimeout(HTTP_TIMEOUT_MS);
        connection.setReadTimeout(HTTP_TIMEOUT_MS);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("User-Agent", "은월 런처/Android " + LAUNCHER_VERSION);
        if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
        try {
            int status = connection.getResponseCode();
            InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (status < 200 || status >= 300) {
                throw new IOException("은월 백엔드 다운로드 오류 (HTTP " + status + ")");
            }
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            if (input != null) {
                try (InputStream stream = input) {
                    byte[] buffer = new byte[65536];
                    int read;
                    while ((read = stream.read(buffer)) >= 0) output.write(buffer, 0, read);
                }
            }
            return output.toByteArray();
        } finally {
            connection.disconnect();
        }
    }

    private static void startHeartbeat() {
        if (heartbeatStarted || sessionToken == null) return;
        heartbeatStarted = true;
        heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "EunwolHeartbeat");
            thread.setDaemon(true);
            return thread;
        });
        heartbeatExecutor.scheduleWithFixedDelay(() -> {
            String token = sessionToken;
            if (token == null) return;
            try {
                JSONObject body = new JSONObject();
                body.put("launcherVersion", LAUNCHER_VERSION);
                body.put("uptimeSeconds", 0);
                HttpResult result = request("POST", "/v1/launcher/heartbeat", token, body);
                if (result.status == 403) {
                    Log.w(TAG, "하트비트에서 계정이 차단되었습니다.");
                }
            } catch (Exception e) {
                Log.w(TAG, "은월 하트비트 실패", e);
            }
        }, 30, 60, TimeUnit.SECONDS);
    }

    private static void writeCustomEnv() throws Exception {
        File envFile = new File(Tools.DIR_GAME_HOME, "custom_env.txt");
        FileUtils.ensureDirectory(new File(Tools.DIR_GAME_HOME));
        Map<String, String> values = new LinkedHashMap<>();
        if (envFile.isFile()) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(envFile), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int index = line.indexOf('=');
                    if (index > 0) values.put(line.substring(0, index), line.substring(index + 1));
                }
            }
        }
        if (modToken != null) {
            values.put("EUNWOL_MOD_TOKEN", modToken);
            values.put("EUNWOL_TRADE_TOKEN", modToken);
        }
        if (refreshToken != null) values.put("EUNWOL_MOD_REFRESH", refreshToken);
        values.put("EUNWOL_API_URL", BASE_URL);
        values.put("EUNWOL_LAUNCHER_VERSION", LAUNCHER_VERSION);

        try (FileOutputStream output = new FileOutputStream(envFile)) {
            for (Map.Entry<String, String> entry : values.entrySet()) {
                output.write((entry.getKey() + "=" + entry.getValue() + "\n").getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private static HttpResult request(String method, String path, String token, JSONObject body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(BASE_URL + path).openConnection();
        connection.setConnectTimeout(HTTP_TIMEOUT_MS);
        connection.setReadTimeout(HTTP_TIMEOUT_MS);
        connection.setRequestMethod(method);
        connection.setRequestProperty("User-Agent", "은월 런처/Android " + LAUNCHER_VERSION);
        if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = connection.getResponseCode();
        InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String responseText = "";
        if (input != null) {
            try (InputStream stream = input; BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                StringBuilder builder = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) builder.append(line);
                responseText = builder.toString();
            }
        }
        connection.disconnect();
        return new HttpResult(status, responseText);
    }

    private static final class HttpResult {
        final int status;
        final String body;

        HttpResult(int status, String body) {
            this.status = status;
            this.body = body;
        }

        JSONObject json() {
            try {
                return new JSONObject(body == null ? "{}" : body);
            } catch (Exception e) {
                return new JSONObject();
            }
        }
    }
}
