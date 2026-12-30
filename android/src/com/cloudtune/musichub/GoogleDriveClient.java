package com.cloudtune.musichub;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Base64;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java standalone Google Drive REST API v3 client for Android (zero PC required once authorized!).
 *
 * Capabilities:
 * - Dual authorization paths:
 *   1) One-tap LAN credential sync from PC CloudTune (/api/gdrive/sync-credentials)
 *   2) Standalone phone browser OAuth 2.0 + PKCE (RFC 8252 127.0.0.1 loopback callback) & logout
 * - Drive folder browsing & automatic nested subfolder creation (preserves local directory trees)
 * - True Google Drive REST API v3 Resumable Upload with 2 MB streaming chunks (multiple of 256 KB),
 *   strict O(1) memory footprint (never loads large FLACs into RAM), conflict skip/overwrite toggle,
 *   automatic token refresh, exponential-backoff network-drop resume, real-time speed calculation,
 *   and per-item failure capture for 1-tap retry.
 */
public class GoogleDriveClient {

    private static final String PREFS = "cloudtune_gdrive_v1";
    private static final String AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String REVOKE_URL = "https://oauth2.googleapis.com/revoke";
    private static final String DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files";
    private static final String DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files";
    private static final String DRIVE_ABOUT_URL = "https://www.googleapis.com/drive/v3/about?fields=user(emailAddress,displayName)";
    private static final String SCOPE = "https://www.googleapis.com/auth/drive.file";

    public interface AuthStateListener {
        void onAuthSuccess(String accountEmail);
        void onAuthError(String message);
    }

    private static volatile AuthStateListener activeAuthListener = null;

    public static void setAuthStateListener(AuthStateListener l) {
        activeAuthListener = l;
    }

    /** 2 MB chunk size (exact multiple of Google Drive v3 256 KB granularity, zero OOM for huge FLACs). */
    public static final int CHUNK_SIZE = 2 * 1024 * 1024;
    private static final String DEFAULT_ROOT_NAME = "CloudTune_Music";

    public static class DriveFolder {
        public final String id;
        public final String name;
        public DriveFolder(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public static class DriveUploadItem {
        public final Uri uri;
        public final String fileName;
        public final String relativeDir; // e.g. "" or "华语流行" or "周杰伦/叶惠美"
        public final long knownSize;

        public DriveUploadItem(Uri uri, String fileName, String relativeDir, long knownSize) {
            this.uri = uri;
            this.fileName = fileName == null ? "audio.flac" : fileName;
            this.relativeDir = relativeDir == null ? "" : relativeDir;
            this.knownSize = knownSize;
        }
    }

    public static class DriveUploadResult {
        public int total;
        public int uploaded;
        public int overwritten;
        public int skipped;
        public int failed;
        public final List<DriveUploadItem> failedItems = new ArrayList<>();
        public final List<String> logs = new ArrayList<>();
    }

    public interface DriveProgressListener {
        void onProgress(int doneCount, int totalCount, int overallPercent, String currentFile, String speedText, String statusText);
    }

    public interface OAuthCallback {
        void onSuccess(String accountEmail);
        void onError(String message);
    }

    public interface OAuthCompletionCallback {
        void onFinished(boolean success, String emailOrError);
    }

    public static void dispatchAuthStateNow(final boolean success, final String emailOrError) {
        Handler mainH = new Handler(Looper.getMainLooper());
        mainH.post(new Runnable() {
            @Override
            public void run() {
                AuthStateListener l = activeAuthListener;
                if (l != null) {
                    if (success) l.onAuthSuccess(emailOrError);
                    else l.onAuthError(emailOrError);
                }
            }
        });
    }

    private final Context ctx;
    private final SharedPreferences sp;
    private volatile ServerSocket activeOAuthSocket = null;

    public GoogleDriveClient(Context context) {
        this.ctx = context.getApplicationContext();
        this.sp = this.ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ==================== Config & Auth State ====================

    public boolean hasClientConfig() {
        return !getClientId().isEmpty();
    }

    public boolean isAuthorized() {
        return !getClientId().isEmpty() && !getRefreshToken().isEmpty();
    }

    public String getClientId() {
        String builtIn = BuildConfig.GDRIVE_ANDROID_CLIENT_ID != null
                ? BuildConfig.GDRIVE_ANDROID_CLIENT_ID.trim() : "";
        if (!builtIn.isEmpty()) return builtIn;
        return sp.getString("client_id", "").trim();
    }

    public String getClientSecret() {
        String builtIn = BuildConfig.GDRIVE_ANDROID_CLIENT_ID != null
                ? BuildConfig.GDRIVE_ANDROID_CLIENT_ID.trim() : "";
        // Android OAuth PKCE clients MUST NOT send a client_secret.
        if (!builtIn.isEmpty()) return "";
        return sp.getString("client_secret", "").trim();
    }

    public String getRedirectUri() {
        String scheme = BuildConfig.GDRIVE_REDIRECT_SCHEME != null
                ? BuildConfig.GDRIVE_REDIRECT_SCHEME.trim() : "";
        if (scheme.isEmpty()) return "";
        return scheme + ":/oauth2redirect";
    }
    public String getRefreshToken() { return sp.getString("refresh_token", "").trim(); }
    public String getAccessToken() { return sp.getString("access_token", "").trim(); }
    public long getTokenExpiryMs() { return sp.getLong("token_expiry_ms", 0L); }
    public String getAccountEmail() { return sp.getString("account_email", "").trim(); }
    public String getAccountName() { return sp.getString("account_name", "").trim(); }
    public String getTargetFolderId() { return sp.getString("target_folder_id", "").trim(); }
    public String getTargetFolderName() { return sp.getString("target_folder_name", DEFAULT_ROOT_NAME).trim(); }
    public boolean isOverwriteExisting() { return sp.getBoolean("overwrite_existing", false); }

    public void setOverwriteExisting(boolean overwrite) {
        sp.edit().putBoolean("overwrite_existing", overwrite).apply();
    }

    public void setTargetFolder(String id, String name) {
        sp.edit()
                .putString("target_folder_id", id == null ? "" : id.trim())
                .putString("target_folder_name", (name == null || name.trim().isEmpty()) ? "我的云端硬盘" : name.trim())
                .apply();
    }

    public void saveClientConfig(String clientId, String clientSecret) {
        sp.edit()
                .putString("client_id", clientId == null ? "" : clientId.trim())
                .putString("client_secret", clientSecret == null ? "" : clientSecret.trim())
                .apply();
    }

    /** Parse either a raw Google Cloud OAuth JSON file or plain client_id string. */
    public void importClientConfigRaw(String rawInput) throws Exception {
        String s = rawInput == null ? "" : rawInput.trim();
        if (s.isEmpty()) throw new Exception("输入不能为空");
        if (s.startsWith("{")) {
            JSONObject obj = new JSONObject(s);
            JSONObject node = obj.optJSONObject("installed");
            if (node == null) node = obj.optJSONObject("web");
            if (node == null) node = obj;
            String cid = node.optString("client_id", "").trim();
            String csec = node.optString("client_secret", "").trim();
            if (cid.isEmpty()) throw new Exception("JSON 中未找到 client_id 字段");
            saveClientConfig(cid, csec);
        } else {
            saveClientConfig(s, getClientSecret());
        }
    }

    public void logoutAsync() {
        final String tok = getRefreshToken().isEmpty() ? getAccessToken() : getRefreshToken();
        sp.edit()
                .remove("refresh_token")
                .remove("access_token")
                .remove("token_expiry_ms")
                .remove("account_email")
                .remove("account_name")
                .apply();
        if (!tok.isEmpty()) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        httpPostForm(REVOKE_URL, "token=" + URLEncoder.encode(tok, "UTF-8"), 5000);
                    } catch (Exception ignored) {
                    }
                }
            }, "CloudTune-GDriveRevoke").start();
        }
    }

    public void cancelPendingOAuth() {
        ServerSocket ss = activeOAuthSocket;
        activeOAuthSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (Exception ignored) {}
        }
    }

    // ==================== 1. One-Tap LAN Sync of OAuth Credentials from PC ====================

    public static class SyncAuthResult {
        public boolean authorized;
        public boolean clientConfigSynced;
        public String accountEmail;
        public String targetFolderName;
        public String message;
    }

    public SyncAuthResult syncCredentialsFromPc(String rawBaseUrl) throws Exception {
        String baseUrl = normalizeBaseUrl(rawBaseUrl);
        if (baseUrl.isEmpty()) {
            String found = SyncManager.discoverPcServer(2200);
            if (found != null) baseUrl = normalizeBaseUrl(found);
        }
        if (baseUrl.isEmpty()) {
            throw new Exception("未发现局域网电脑端，请确认电脑已启动云韵音乐且在同一 Wi-Fi");
        }
        String respText;
        try {
            respText = httpGetTextSimple(baseUrl + "/api/gdrive/sync-credentials", 4000);
        } catch (Exception firstErr) {
            String found = SyncManager.discoverPcServer(2200);
            if (found != null && !normalizeBaseUrl(found).equals(baseUrl)) {
                baseUrl = normalizeBaseUrl(found);
                respText = httpGetTextSimple(baseUrl + "/api/gdrive/sync-credentials", 4000);
            } else {
                throw new Exception("连接电脑端失败：" + firstErr.getMessage());
            }
        }

        JSONObject obj = new JSONObject(respText);
        String cid = obj.optString("client_id", "").trim();
        String csec = obj.optString("client_secret", "").trim();
        String rtok = obj.optString("refresh_token", "").trim();
        String atok = obj.optString("access_token", "").trim();
        long expSec = obj.optLong("expires_at", 0L);
        String email = obj.optString("account_email", "").trim();
        String name = obj.optString("account_name", "").trim();
        String rootId = obj.optString("root_folder_id", "").trim();
        String rootName = obj.optString("root_folder_name", DEFAULT_ROOT_NAME).trim();

        SyncAuthResult out = new SyncAuthResult();
        if (!rootId.isEmpty() && getTargetFolderId().isEmpty()) {
            setTargetFolder(rootId, rootName.isEmpty() ? DEFAULT_ROOT_NAME : rootName);
        }
        if (cid.isEmpty()) {
            out.authorized = false;
            out.clientConfigSynced = false;
            out.message = "电脑端尚未配置 Google Drive OAuth 凭据，请先在电脑端「手机同步中心」或手机端配置凭据后登录";
            return out;
        }

        SharedPreferences.Editor ed = sp.edit()
                .putString("client_id", cid)
                .putString("client_secret", csec);
        if (!rtok.isEmpty()) ed.putString("refresh_token", rtok);
        if (!atok.isEmpty()) ed.putString("access_token", atok);
        if (expSec > 0) ed.putLong("token_expiry_ms", expSec * 1000L);
        if (!email.isEmpty()) ed.putString("account_email", email);
        if (!name.isEmpty()) ed.putString("account_name", name);
        ed.apply();

        out.clientConfigSynced = true;
        if (rtok.isEmpty()) {
            out.authorized = false;
            out.message = "已同步电脑端的 OAuth 客户端凭据，请点击「手机浏览器授权登录」完成账号登录";
            return out;
        }

        // Verify refresh token works immediately on phone (ensures 5G standalone readiness!)
        ensureValidAccessToken();
        if (getAccountEmail().isEmpty()) {
            fetchAndSaveAccountProfile();
        }
        ensureDefaultTargetFolderExists();
        out.authorized = true;
        out.accountEmail = getAccountEmail().isEmpty() ? "Google 账号" : getAccountEmail();
        out.targetFolderName = getTargetFolderName();
        out.message = "已从电脑同步授权 (" + out.accountEmail + ")，现在可脱离电脑随时用 5G 直传 Google Drive！";
        return out;
    }

    // ==================== 2. Zero-Config Android PKCE OAuth (External Browser / Chrome Custom Tabs) ====================

    public void startMobileBrowserOAuth(final Activity act, final OAuthCallback cb) {
        final String clientId = getClientId();
        final String redirectUri = getRedirectUri();
        if (clientId.isEmpty() || redirectUri.isEmpty()) {
            if (cb != null) cb.onError("当前安装包未注入 Google Drive 客户端配置");
            return;
        }
        cancelPendingOAuth();

        try {
            final String codeVerifier = generateRandomUrlSafe(48);
            final String codeChallenge = sha256UrlSafe(codeVerifier);
            final String state = generateRandomUrlSafe(24);

            sp.edit()
                    .putString("pending_pkce_verifier", codeVerifier)
                    .putString("pending_oauth_state", state)
                    .putString("pending_redirect_uri", redirectUri)
                    .commit();

            final String authUrl = AUTH_URL
                    + "?client_id=" + URLEncoder.encode(clientId, "UTF-8")
                    + "&redirect_uri=" + URLEncoder.encode(redirectUri, "UTF-8")
                    + "&response_type=code"
                    + "&scope=" + URLEncoder.encode(SCOPE, "UTF-8")
                    + "&access_type=offline"
                    + "&prompt=consent"
                    + "&state=" + URLEncoder.encode(state, "UTF-8")
                    + "&code_challenge=" + URLEncoder.encode(codeChallenge, "UTF-8")
                    + "&code_challenge_method=S256";

            // Launch via Chrome Custom Tabs (or system external browser fallback) — NEVER WebView!
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(authUrl));
            Bundle customTabsExtras = new Bundle();
            customTabsExtras.putBinder("android.support.customtabs.extra.SESSION", null);
            intent.putExtras(customTabsExtras);
            intent.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF0E111A);
            intent.putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1);
            intent.addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY);
            act.startActivity(intent);
        } catch (Exception ex) {
            if (cb != null) cb.onError("无法打开系统浏览器进行登录：" + ex.getMessage());
        }
    }

    /**
     * Handles the reversed Client ID redirect URI returned from Google OAuth in OAuthCallbackActivity.
     */
    public static void handleOAuthRedirect(final Context context, final Uri redirectUri) {
        handleOAuthRedirect(context, redirectUri, null);
    }

    /**
     * Handles the reversed Client ID redirect URI (including single-slash com.googleusercontent.apps.<prefix>:/oauth2redirect)
     * and invokes {@code onDone} on the main thread after PKCE token exchange completes.
     */
    public static void handleOAuthRedirect(final Context context,
                                           final Uri redirectUri,
                                           final OAuthCompletionCallback onDone) {
        if (context == null || redirectUri == null) {
            if (onDone != null) {
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() { onDone.onFinished(false, "无效的授权回调"); }
                });
            }
            return;
        }
        final Context appCtx = context.getApplicationContext();
        final GoogleDriveClient client = new GoogleDriveClient(appCtx);
        final Handler mainH = new Handler(Looper.getMainLooper());

        final String err = extractQueryParamSafe(redirectUri, "error");
        final String code = extractQueryParamSafe(redirectUri, "code");
        final String retState = extractQueryParamSafe(redirectUri, "state");
        final String expectedState = client.sp.getString("pending_oauth_state", "");
        final String codeVerifier = client.sp.getString("pending_pkce_verifier", "");
        final String usedRedirect = client.sp.getString("pending_redirect_uri", client.getRedirectUri());

        if (err != null && !err.isEmpty()) {
            notifyAuthError(appCtx, mainH, "Google 登录已取消 (" + err + ")", onDone);
            return;
        }
        if (code == null || code.isEmpty() || expectedState.isEmpty() || !expectedState.equals(retState) || codeVerifier.isEmpty()) {
            notifyAuthError(appCtx, mainH, "Google 登录校验失败，请重新点击一键登录", onDone);
            return;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String clientId = client.getClientId();
                    StringBuilder form = new StringBuilder();
                    form.append("code=").append(URLEncoder.encode(code, "UTF-8"));
                    form.append("&client_id=").append(URLEncoder.encode(clientId, "UTF-8"));
                    form.append("&redirect_uri=").append(URLEncoder.encode(usedRedirect, "UTF-8"));
                    form.append("&grant_type=authorization_code");
                    form.append("&code_verifier=").append(URLEncoder.encode(codeVerifier, "UTF-8"));

                    JSONObject tok = client.httpPostForm(TOKEN_URL, form.toString(), 15000);
                    String access = tok.optString("access_token", "");
                    String refresh = tok.optString("refresh_token", "");
                    long expiresIn = tok.optLong("expires_in", 3600L);
                    if (access.isEmpty()) {
                        notifyAuthError(appCtx, mainH, "未能获取 Google 访问令牌，请重试", onDone);
                        return;
                    }
                    if (refresh.isEmpty()) refresh = client.getRefreshToken();

                    client.sp.edit()
                            .putString("access_token", access)
                            .putString("refresh_token", refresh)
                            .putLong("token_expiry_ms", System.currentTimeMillis() + Math.max(60L, expiresIn - 60L) * 1000L)
                            .remove("pending_pkce_verifier")
                            .remove("pending_oauth_state")
                            .remove("pending_redirect_uri")
                            .commit();

                    client.fetchAndSaveAccountProfile();
                    client.ensureDefaultTargetFolderExists();

                    final String email = client.getAccountEmail().isEmpty() ? "Google 账号" : client.getAccountEmail();
                    mainH.post(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(appCtx, "Google Drive 登录成功 (" + email + ")，已绑定 CloudTune_Music 目录", Toast.LENGTH_LONG).show();
                            AuthStateListener l = activeAuthListener;
                            if (l != null) l.onAuthSuccess(email);
                            if (onDone != null) onDone.onFinished(true, email);
                        }
                    });
                } catch (Exception ex) {
                    notifyAuthError(appCtx, mainH, "Google 登录失败：" + (ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName()), onDone);
                }
            }
        }, "CloudTune-PkceTokenExchange").start();
    }

    /** Safely reads query params even on custom single-slash URIs (scheme:/path?k=v) across all Android OEMs. */
    private static String extractQueryParamSafe(Uri uri, String key) {
        if (uri == null || key == null) return null;
        try {
            if (!uri.isOpaque()) {
                String v = uri.getQueryParameter(key);
                if (v != null) return v;
            }
        } catch (Throwable ignored) {
        }
        String raw = uri.toString();
        int q = raw.indexOf('?');
        if (q < 0 || q + 1 >= raw.length()) return null;
        String qs = raw.substring(q + 1);
        int hash = qs.indexOf('#');
        if (hash >= 0) qs = qs.substring(0, hash);
        for (String pair : qs.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = pair.substring(0, eq);
                if (key.equals(k)) {
                    try {
                        return java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                    } catch (Exception e) {
                        return pair.substring(eq + 1);
                    }
                }
            }
        }
        return null;
    }

    private static void notifyAuthError(final Context appCtx, Handler mainH, final String msg, final OAuthCompletionCallback onDone) {
        mainH.post(new Runnable() {
            @Override public void run() {
                Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show();
                AuthStateListener l = activeAuthListener;
                if (l != null) l.onAuthError(msg);
                if (onDone != null) onDone.onFinished(false, msg);
            }
        });
    }

    private void postOAuthError(Activity act, final OAuthCallback cb, final String msg) {
        if (cb == null) return;
        act.runOnUiThread(new Runnable() {
            @Override public void run() { cb.onError(msg); }
        });
    }

    private static void writeLoopbackHtml(Socket sock, boolean ok, String msg) {
        try {
            String html = "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<title>云韵音乐 Google Drive 授权</title></head>"
                    + "<body style='background:#0E1018;color:#E5E9F4;font-family:sans-serif;text-align:center;padding:48px 20px'>"
                    + "<h2 style='color:" + (ok ? "#4ADE80" : "#F87171") + "'>" + (ok ? "✓ Google Drive 授权成功" : "授权未完成") + "</h2>"
                    + "<p style='color:#9CA3B8;line-height:1.6'>" + msg + "</p></body></html>";
            byte[] body = html.getBytes(StandardCharsets.UTF_8);
            String hdr = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
            OutputStream os = sock.getOutputStream();
            os.write(hdr.getBytes(StandardCharsets.US_ASCII));
            os.write(body);
            os.flush();
        } catch (Exception ignored) {
        }
    }

    // ==================== 3. Token Refresh, Profile & Drive Folder APIs ====================

    public synchronized String ensureValidAccessToken() throws Exception {
        String access = getAccessToken();
        long expiry = getTokenExpiryMs();
        if (!access.isEmpty() && expiry > System.currentTimeMillis() + 90_000L) {
            return access;
        }
        String cid = getClientId();
        String rtok = getRefreshToken();
        if (cid.isEmpty() || rtok.isEmpty()) {
            throw new Exception("尚未授权 Google Drive，请先同步电脑授权或手机登录");
        }
        StringBuilder form = new StringBuilder();
        form.append("client_id=").append(URLEncoder.encode(cid, "UTF-8"));
        String csec = getClientSecret();
        if (!csec.isEmpty()) {
            form.append("&client_secret=").append(URLEncoder.encode(csec, "UTF-8"));
        }
        form.append("&refresh_token=").append(URLEncoder.encode(rtok, "UTF-8"));
        form.append("&grant_type=refresh_token");

        JSONObject tok = httpPostForm(TOKEN_URL, form.toString(), 15000);
        String newAccess = tok.optString("access_token", "");
        long expiresIn = tok.optLong("expires_in", 3600L);
        if (newAccess.isEmpty()) {
            throw new Exception("刷新 Google Drive 令牌失败，请重新登录授权");
        }
        sp.edit()
                .putString("access_token", newAccess)
                .putLong("token_expiry_ms", System.currentTimeMillis() + Math.max(60L, expiresIn - 60L) * 1000L)
                .apply();
        return newAccess;
    }

    private void fetchAndSaveAccountProfile() {
        try {
            String token = ensureValidAccessToken();
            JSONObject obj = driveGetJson(DRIVE_ABOUT_URL, token);
            JSONObject user = obj.optJSONObject("user");
            if (user != null) {
                String email = user.optString("emailAddress", "").trim();
                String name = user.optString("displayName", "").trim();
                sp.edit()
                        .putString("account_email", email)
                        .putString("account_name", name)
                        .apply();
            }
        } catch (Exception ignored) {
        }
    }

    private void ensureDefaultTargetFolderExists() {
        try {
            String curId = getTargetFolderId();
            if (!curId.isEmpty()) return;
            String token = ensureValidAccessToken();
            String id = findOrCreateFolder("root", DEFAULT_ROOT_NAME, token);
            if (id != null && !id.isEmpty()) {
                setTargetFolder(id, DEFAULT_ROOT_NAME);
            }
        } catch (Exception ignored) {
        }
    }

    public List<DriveFolder> listFoldersInParent(String parentId) throws Exception {
        String token = ensureValidAccessToken();
        String pid = (parentId == null || parentId.isEmpty()) ? "root" : parentId;
        String q = "'" + escapeDriveQuery(pid) + "' in parents and mimeType='application/vnd.google-apps.folder' and trashed=false";
        String url = DRIVE_FILES_URL
                + "?q=" + URLEncoder.encode(q, "UTF-8")
                + "&fields=" + URLEncoder.encode("files(id,name)", "UTF-8")
                + "&orderBy=name&pageSize=100";
        JSONObject obj = driveGetJson(url, token);
        JSONArray arr = obj.optJSONArray("files");
        List<DriveFolder> out = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.getJSONObject(i);
                out.add(new DriveFolder(f.optString("id"), f.optString("name", "文件夹")));
            }
        }
        return out;
    }

    public String createFolder(String parentId, String name) throws Exception {
        String token = ensureValidAccessToken();
        String pid = (parentId == null || parentId.isEmpty()) ? "root" : parentId;
        JSONObject meta = new JSONObject();
        meta.put("name", name);
        meta.put("mimeType", "application/vnd.google-apps.folder");
        JSONArray parents = new JSONArray();
        parents.put(pid);
        meta.put("parents", parents);
        JSONObject created = drivePostJson(DRIVE_FILES_URL + "?fields=id,name", token, meta);
        return created.optString("id", "");
    }

    private String findOrCreateFolder(String parentId, String name, String token) throws Exception {
        String pid = (parentId == null || parentId.isEmpty()) ? "root" : parentId;
        String q = "'" + escapeDriveQuery(pid) + "' in parents and name='" + escapeDriveQuery(name)
                + "' and mimeType='application/vnd.google-apps.folder' and trashed=false";
        String url = DRIVE_FILES_URL
                + "?q=" + URLEncoder.encode(q, "UTF-8")
                + "&fields=" + URLEncoder.encode("files(id,name)", "UTF-8")
                + "&pageSize=1";
        JSONObject obj = driveGetJson(url, token);
        JSONArray arr = obj.optJSONArray("files");
        if (arr != null && arr.length() > 0) {
            return arr.getJSONObject(0).optString("id", "");
        }
        return createFolder(pid, name);
    }

    private String ensureSubfolderPath(String rootId, String relDir, Map<String, String> cache) throws Exception {
        String base = (rootId == null || rootId.isEmpty()) ? "root" : rootId;
        if (relDir == null || relDir.trim().isEmpty()) return base;
        String norm = relDir.replace('\\', '/').trim();
        while (norm.startsWith("/")) norm = norm.substring(1);
        while (norm.endsWith("/")) norm = norm.substring(0, norm.length() - 1);
        if (norm.isEmpty()) return base;

        String cached = cache.get(norm);
        if (cached != null) return cached;

        String[] parts = norm.split("/");
        String curParent = base;
        StringBuilder pathSoFar = new StringBuilder();
        String token = ensureValidAccessToken();
        for (String seg : parts) {
            String clean = seg.trim();
            if (clean.isEmpty() || ".".equals(clean) || "..".equals(clean)) continue;
            if (pathSoFar.length() > 0) pathSoFar.append('/');
            pathSoFar.append(clean);
            String key = pathSoFar.toString();
            String hit = cache.get(key);
            if (hit != null) {
                curParent = hit;
            } else {
                curParent = findOrCreateFolder(curParent, clean, token);
                cache.put(key, curParent);
            }
        }
        return curParent;
    }

    private String findExistingFileId(String parentId, String fileName, String token) throws Exception {
        String pid = (parentId == null || parentId.isEmpty()) ? "root" : parentId;
        String q = "'" + escapeDriveQuery(pid) + "' in parents and name='" + escapeDriveQuery(fileName)
                + "' and trashed=false";
        String url = DRIVE_FILES_URL
                + "?q=" + URLEncoder.encode(q, "UTF-8")
                + "&fields=" + URLEncoder.encode("files(id,name,size)", "UTF-8")
                + "&pageSize=1";
        JSONObject obj = driveGetJson(url, token);
        JSONArray arr = obj.optJSONArray("files");
        if (arr != null && arr.length() > 0) {
            return arr.getJSONObject(0).optString("id", "");
        }
        return null;
    }

    // ==================== 4. Google Drive REST API v3 Resumable Chunked Upload ====================

    public DriveUploadResult uploadItemsResumable(
            List<DriveUploadItem> items,
            boolean overwriteExisting,
            DriveProgressListener listener
    ) throws Exception {
        if (!isAuthorized()) {
            throw new Exception("尚未授权 Google Drive，请先同步电脑授权或手机登录");
        }
        ensureDefaultTargetFolderExists();
        String rootFolderId = getTargetFolderId();
        if (rootFolderId.isEmpty()) rootFolderId = "root";

        DriveUploadResult res = new DriveUploadResult();
        res.total = items.size();
        Map<String, String> folderCache = new HashMap<>();
        byte[] chunkBuf = new byte[CHUNK_SIZE]; // Single 2 MB reusable buffer -> ZERO OOM!

        for (int i = 0; i < items.size(); i++) {
            DriveUploadItem item = items.get(i);
            int basePct = (int) ((i * 100L) / Math.max(1, items.size()));
            if (listener != null) {
                listener.onProgress(i, items.size(), basePct, item.fileName, "",
                        "准备上传 (" + (i + 1) + "/" + items.size() + ")：" + item.fileName);
            }
            try {
                String token = ensureValidAccessToken();
                String targetParent = ensureSubfolderPath(rootFolderId, item.relativeDir, folderCache);
                String existingId = findExistingFileId(targetParent, item.fileName, token);

                if (existingId != null && !existingId.isEmpty() && !overwriteExisting) {
                    res.skipped++;
                    res.logs.add("＝ " + item.fileName + "：云盘已存在，已跳过");
                    int donePct = (int) (((i + 1) * 100L) / Math.max(1, items.size()));
                    if (listener != null) {
                        listener.onProgress(i + 1, items.size(), donePct, item.fileName, "",
                                "已跳过同名 (" + (i + 1) + "/" + items.size() + ")：" + item.fileName);
                    }
                    continue;
                }

                boolean isUpdate = (existingId != null && !existingId.isEmpty());
                long totalBytes = resolveTotalSize(item);
                String mime = guessAudioMime(item.fileName);

                String sessionUri = startResumableSession(token, targetParent, existingId, item.fileName, mime, totalBytes);
                uploadStreamChunks(sessionUri, item, totalBytes, chunkBuf, i, items.size(), listener);

                if (isUpdate) {
                    res.overwritten++;
                    res.logs.add("⬆ " + item.fileName + "：已覆盖更新到 Google Drive");
                } else {
                    res.uploaded++;
                    res.logs.add("✓ " + item.fileName + "：已直传 Google Drive");
                }
            } catch (Exception ex) {
                res.failed++;
                res.failedItems.add(item);
                res.logs.add("✕ " + item.fileName + "：" + (ex.getMessage() != null ? ex.getMessage() : "网络中断"));
            }
        }
        return res;
    }

    private String startResumableSession(
            String token,
            String parentId,
            String existingFileId,
            String fileName,
            String mimeType,
            long totalBytes
    ) throws Exception {
        boolean isUpdate = existingFileId != null && !existingFileId.isEmpty();
        String endpoint = isUpdate
                ? (DRIVE_UPLOAD_URL + "/" + URLEncoder.encode(existingFileId, "UTF-8") + "?uploadType=resumable")
                : (DRIVE_UPLOAD_URL + "?uploadType=resumable");

        JSONObject meta = new JSONObject();
        meta.put("name", fileName);
        if (!isUpdate) {
            JSONArray parents = new JSONArray();
            parents.put(parentId);
            meta.put("parents", parents);
        }
        byte[] metaBytes = meta.toString().getBytes(StandardCharsets.UTF_8);

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(25000);
        conn.setDoOutput(true);
        conn.setRequestMethod(isUpdate ? "PATCH" : "POST");
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("X-Upload-Content-Type", mimeType);
        if (totalBytes > 0) {
            conn.setRequestProperty("X-Upload-Content-Length", String.valueOf(totalBytes));
        }
        try (OutputStream os = conn.getOutputStream()) {
            os.write(metaBytes);
        }
        int code = conn.getResponseCode();
        String location = conn.getHeaderField("Location");
        if (code == 401) {
            conn.disconnect();
            sp.edit().remove("access_token").putLong("token_expiry_ms", 0L).apply();
            String fresh = ensureValidAccessToken();
            return startResumableSession(fresh, parentId, existingFileId, fileName, mimeType, totalBytes);
        }
        if (code < 200 || code >= 300 || location == null || location.isEmpty()) {
            String err = readStreamUtf8(conn.getErrorStream());
            conn.disconnect();
            throw new Exception("创建断点续传会话失败 (HTTP " + code + ") " + err);
        }
        conn.disconnect();
        return location;
    }

    private void uploadStreamChunks(
            String sessionUri,
            DriveUploadItem item,
            long totalBytes,
            byte[] chunkBuf,
            int fileIdx,
            int totalFiles,
            DriveProgressListener listener
    ) throws Exception {
        if (totalBytes <= 0) {
            throw new Exception("无法读取音频文件大小");
        }
        long offset = 0L;
        long speedWindowStart = System.currentTimeMillis();
        long speedWindowBytes = 0L;
        String lastSpeedText = "";

        try (InputStream is = openItemStream(item.uri)) {
            if (is == null) throw new Exception("无法打开手机音频文件");

            while (offset < totalBytes) {
                int toRead = (int) Math.min((long) chunkBuf.length, totalBytes - offset);
                int len = readFully(is, chunkBuf, toRead);
                if (len <= 0) break;

                long chunkStart = offset;
                long chunkEnd = offset + len - 1L;
                boolean sent = false;
                Exception lastEx = null;

                for (int attempt = 0; attempt < 4 && !sent; attempt++) {
                    if (attempt > 0) {
                        Thread.sleep(1000L * attempt);
                        long serverAck = queryResumableOffset(sessionUri, totalBytes);
                        if (serverAck >= totalBytes) {
                            offset = totalBytes;
                            sent = true;
                            break;
                        }
                        if (serverAck > chunkStart && serverAck <= chunkEnd + 1) {
                            // Server already received part of this chunk -> adjust sub-slice
                            int skip = (int) (serverAck - chunkStart);
                            System.arraycopy(chunkBuf, skip, chunkBuf, 0, len - skip);
                            len -= skip;
                            chunkStart = serverAck;
                            chunkEnd = chunkStart + len - 1L;
                        }
                    }

                    HttpURLConnection conn = null;
                    try {
                        conn = (HttpURLConnection) new URL(sessionUri).openConnection();
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(60000);
                        conn.setDoOutput(true);
                        conn.setFixedLengthStreamingMode(len);
                        conn.setRequestMethod("PUT");
                        conn.setRequestProperty("Content-Type", guessAudioMime(item.fileName));
                        conn.setRequestProperty("Content-Range",
                                "bytes " + chunkStart + "-" + chunkEnd + "/" + totalBytes);

                        try (OutputStream os = conn.getOutputStream()) {
                            os.write(chunkBuf, 0, len);
                            os.flush();
                        }

                        int code = conn.getResponseCode();
                        if (code == 200 || code == 201) {
                            offset = chunkEnd + 1L;
                            sent = true;
                        } else if (code == 308) {
                            String rangeHdr = conn.getHeaderField("Range");
                            long ack = parseRangeEnd(rangeHdr);
                            offset = (ack >= 0) ? (ack + 1L) : (chunkEnd + 1L);
                            sent = true;
                        } else if (code >= 500 || code == 429) {
                            lastEx = new IOException("Google Drive 临时繁忙 HTTP " + code);
                        } else {
                            String err = readStreamUtf8(conn.getErrorStream());
                            throw new Exception("分块上传失败 HTTP " + code + " " + err);
                        }
                    } catch (IOException ioe) {
                        lastEx = ioe;
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                }

                if (!sent) {
                    throw (lastEx != null ? lastEx : new Exception("分块传输重试失败，请检查网络后重试"));
                }

                speedWindowBytes += len;
                long now = System.currentTimeMillis();
                long elapsed = now - speedWindowStart;
                if (elapsed >= 450 || offset >= totalBytes) {
                    double bps = elapsed > 0 ? (speedWindowBytes * 1000.0 / elapsed) : 0;
                    lastSpeedText = formatSpeed(bps);
                    speedWindowStart = now;
                    speedWindowBytes = 0L;
                }

                if (listener != null) {
                    double fileFrac = Math.min(1.0, (double) offset / (double) totalBytes);
                    int overallPct = (int) Math.min(100, Math.round(((fileIdx + fileFrac) / Math.max(1, totalFiles)) * 100.0));
                    String st = "直传中 (" + (fileIdx + 1) + "/" + totalFiles + ") "
                            + (int) Math.round(fileFrac * 100) + "%"
                            + (lastSpeedText.isEmpty() ? "" : " · " + lastSpeedText);
                    listener.onProgress(fileIdx, totalFiles, overallPct, item.fileName, lastSpeedText, st);
                }
            }
        }
    }

    private long queryResumableOffset(String sessionUri, long totalBytes) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(sessionUri).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(0);
            conn.setRequestMethod("PUT");
            conn.setRequestProperty("Content-Range", "bytes */" + totalBytes);
            int code = conn.getResponseCode();
            if (code == 200 || code == 201) return totalBytes;
            if (code == 308) {
                long end = parseRangeEnd(conn.getHeaderField("Range"));
                return end >= 0 ? (end + 1L) : 0L;
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return -1L;
    }

    private static long parseRangeEnd(String rangeHdr) {
        if (rangeHdr == null) return -1L;
        int dash = rangeHdr.lastIndexOf('-');
        if (dash < 0 || dash + 1 >= rangeHdr.length()) return -1L;
        try {
            return Long.parseLong(rangeHdr.substring(dash + 1).trim());
        } catch (Exception e) {
            return -1L;
        }
    }

    private InputStream openItemStream(Uri uri) throws Exception {
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            return new FileInputStream(new File(uri.getPath()));
        }
        return ctx.getContentResolver().openInputStream(uri);
    }

    private long resolveTotalSize(DriveUploadItem item) {
        if (item.knownSize > 0) return item.knownSize;
        if ("file".equalsIgnoreCase(item.uri.getScheme())) {
            File f = new File(item.uri.getPath());
            if (f.exists()) return f.length();
        }
        long qsz = SyncManager.queryFileSize(ctx, item.uri);
        if (qsz > 0) return qsz;
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(item.uri, "r")) {
            if (pfd != null && pfd.getStatSize() > 0) return pfd.getStatSize();
        } catch (Exception ignored) {
        }
        return -1L;
    }

    private static int readFully(InputStream is, byte[] buf, int targetLen) throws IOException {
        int off = 0;
        while (off < targetLen) {
            int n = is.read(buf, off, targetLen - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    // ==================== HTTP & Crypto Helpers ====================

    private JSONObject driveGetJson(String urlStr, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(20000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Authorization", "Bearer " + token);
        int code = conn.getResponseCode();
        if (code == 401) {
            conn.disconnect();
            sp.edit().remove("access_token").putLong("token_expiry_ms", 0L).apply();
            return driveGetJson(urlStr, ensureValidAccessToken());
        }
        String body = readStreamUtf8(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        conn.disconnect();
        if (code < 200 || code >= 300) throw new Exception("Google Drive API HTTP " + code + " " + body);
        return new JSONObject(body);
    }

    private JSONObject drivePostJson(String urlStr, String token, JSONObject payload) throws Exception {
        byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(20000);
        conn.setDoOutput(true);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        int code = conn.getResponseCode();
        String body = readStreamUtf8(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        conn.disconnect();
        if (code < 200 || code >= 300) throw new Exception("Google Drive API HTTP " + code + " " + body);
        return new JSONObject(body);
    }

    private static JSONObject httpPostForm(String urlStr, String formBody, int timeoutMs) throws Exception {
        byte[] bytes = formBody.getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        conn.setDoOutput(true);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        int code = conn.getResponseCode();
        String body = readStreamUtf8(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        conn.disconnect();
        if (code < 200 || code >= 300) throw new Exception("OAuth HTTP " + code + ": " + body);
        return new JSONObject(body.isEmpty() ? "{}" : body);
    }

    private static String httpGetTextSimple(String urlStr, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        conn.setRequestMethod("GET");
        int code = conn.getResponseCode();
        String body = readStreamUtf8(code == 200 ? conn.getInputStream() : conn.getErrorStream());
        conn.disconnect();
        if (code != 200) throw new Exception("HTTP " + code);
        return body;
    }

    private static String readStreamUtf8(InputStream is) {
        if (is == null) return "";
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        String s = raw.trim();
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://" + s;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static String escapeDriveQuery(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("'", "\\'");
    }

    private static String generateRandomUrlSafe(int byteLen) {
        byte[] b = new byte[byteLen];
        new SecureRandom().nextBytes(b);
        return Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private static String sha256UrlSafe(String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(input.getBytes(StandardCharsets.US_ASCII));
        return Base64.encodeToString(digest, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private static String guessAudioMime(String fileName) {
        String low = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (low.endsWith(".flac")) return "audio/flac";
        if (low.endsWith(".wav")) return "audio/wav";
        if (low.endsWith(".m4a") || low.endsWith(".mp4")) return "audio/mp4";
        if (low.endsWith(".ogg")) return "audio/ogg";
        if (low.endsWith(".opus")) return "audio/opus";
        if (low.endsWith(".aac")) return "audio/aac";
        return "audio/mpeg";
    }

    public static String formatSpeed(double bytesPerSec) {
        if (bytesPerSec <= 0) return "";
        if (bytesPerSec >= 1024 * 1024) {
            return String.format(Locale.US, "%.2f MB/s", bytesPerSec / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0);
    }
}
