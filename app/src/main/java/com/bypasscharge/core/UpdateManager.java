package com.bypasscharge.core;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 应用内更新：从 GitHub 仓库读取 update.json（支持国内镜像加速），
 * 下载 GitHub Release 里的 APK（直连失败/过慢自动切换多个国内镜像），
 * 校验 SHA-256 后交给系统安装器。
 *
 * 元数据获取顺序：国内镜像拉 raw -> jsDelivr -> GitHub raw 直连 -> GitHub API。
 * APK 下载顺序：国内 GitHub 镜像 -> GitHub Release 直连；任一失败/超时/校验不符自动换下一个。
 */
public final class UpdateManager {

    private static final String TAG = "BypassUpdate";

    /** 发布仓库（改这里即可切换 owner/repo） */
    public static final String GITHUB_OWNER = "mengyang201520";
    public static final String GITHUB_REPO = "BypassCharge";
    public static final String REPO_URL = "https://github.com/" + GITHUB_OWNER + "/" + GITHUB_REPO;

    private static final String RAW_BASE = "https://raw.githubusercontent.com/"
            + GITHUB_OWNER + "/" + GITHUB_REPO + "/main/";

    /** 国内加速镜像（GitHub 反向代理，镜像地址 = 前缀 + 完整 GitHub URL） */
    public static final String[] DEFAULT_MIRRORS = {
            "https://gh-proxy.com/",
            "https://ghproxy.net/",
            "https://gh-proxy.org/",
            "https://ghfast.top/",
            "https://github.moeyy.xyz/",
            "https://ghproxy.cc/"
    };

    /** update.json 的候选地址（顺序即优先级） */
    private static final String[] META_URLS = {
            "https://gh-proxy.com/" + RAW_BASE + "update.json",
            "https://ghproxy.net/" + RAW_BASE + "update.json",
            "https://gh-proxy.org/" + RAW_BASE + "update.json",
            "https://ghfast.top/" + RAW_BASE + "update.json",
            "https://cdn.jsdelivr.net/gh/" + GITHUB_OWNER + "/" + GITHUB_REPO + "@main/update.json",
            "https://fastly.jsdelivr.net/gh/" + GITHUB_OWNER + "/" + GITHUB_REPO + "@main/update.json",
            RAW_BASE + "update.json",
            "https://api.github.com/repos/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases/latest"
    };

    private static final int CONNECT_TIMEOUT = 8000;
    private static final int READ_TIMEOUT = 15000;
    private static final int MAX_REDIRECT = 5;

    private UpdateManager() {
    }

    public static final class UpdateInfo {
        public int versionCode;
        public String versionName = "";
        public String notes = "";
        public String apkUrl = "";
        public String sha256 = "";
        public long size;
        public String repoUrl = REPO_URL;
        public String metaSource = "";
        public final List<String> mirrors = new ArrayList<>();

        public boolean isNewerThan(int currentCode) {
            return versionCode > currentCode;
        }
    }

    public interface CheckCallback {
        void onResult(UpdateInfo info, String error);
    }

    public interface ProgressCallback {
        /** progress: 0..100；total<=0 表示未知大小；source 为当前线路说明 */
        void onProgress(int progress, long downloaded, long total, String source);
    }

    public static final class DownloadResult {
        public boolean ok;
        public File file;
        public String source = "";
        public String error = "";
        public String sha256 = "";
    }

    // ------------------------------------------------------------------ 检查更新

    public static void checkAsync(final CheckCallback cb) {
        new Thread(() -> {
            final long nonce = System.currentTimeMillis();
            final int n = META_URLS.length;
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.min(6, n));
            java.util.concurrent.CompletionService<UpdateInfo> cs =
                    new java.util.concurrent.ExecutorCompletionService<>(pool);
            for (final String baseUrl : META_URLS) {
                cs.submit(() -> {
                    try {
                        String url = baseUrl;
                        // 给镜像地址加时间戳绕过 CDN 缓存，避免新版本发布后仍拿到旧 update.json
                        if (!url.contains("api.github.com")) {
                            url = url + (url.contains("?") ? "&" : "?") + "t=" + nonce;
                        }
                        String body = getText(url, 8192, 4500, 4500);
                        UpdateInfo info = parseMeta(body, baseUrl);
                        if (info != null && info.versionCode > 0
                                && info.apkUrl != null && !info.apkUrl.isEmpty()) {
                            info.metaSource = sourceLabel(baseUrl);
                            Log.i(TAG, "meta candidate v" + info.versionName + " (" + info.versionCode
                                    + ") via " + info.metaSource);
                            return info;
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "meta fail " + sourceLabel(baseUrl) + " : " + shortError(t));
                    }
                    return null;
                });
            }
            UpdateInfo best = null;
            int done = 0;
            long deadline = System.currentTimeMillis() + 6000;
            while (done < n) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) break;
                try {
                    java.util.concurrent.Future<UpdateInfo> f =
                            cs.poll(remain, java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (f == null) break;
                    done++;
                    try {
                        UpdateInfo info = f.get();
                        if (info != null && (best == null || info.versionCode > best.versionCode)) {
                            best = info;
                        }
                    } catch (Throwable ignored) {
                    }
                } catch (Throwable ignored) {
                    break;
                }
            }
            pool.shutdownNow();
            if (best != null) {
                Log.i(TAG, "check ok -> best v" + best.versionName + " (" + best.versionCode
                        + ") via " + best.metaSource);
                cb.onResult(best, null);
            } else {
                cb.onResult(null, "网络不可用");
            }
        }, "bypass-update-check").start();
    }

    private static UpdateInfo parseMeta(String body, String url) throws Exception {
        JSONObject o = new JSONObject(body);
        UpdateInfo info = new UpdateInfo();
        if (o.has("versionCode")) {
            info.versionCode = o.optInt("versionCode", 0);
            info.versionName = o.optString("versionName", String.valueOf(info.versionCode));
            info.notes = o.optString("notes", "");
            info.apkUrl = o.optString("apkUrl", "");
            info.sha256 = o.optString("sha256", "").toLowerCase(Locale.US);
            info.size = o.optLong("size", 0);
            if (o.has("repo")) info.repoUrl = o.optString("repo", REPO_URL);
            JSONArray arr = o.optJSONArray("mirrors");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String m = arr.optString(i, "");
                    if (!m.isEmpty()) info.mirrors.add(m);
                }
            }
        } else if (o.has("tag_name")) {
            // GitHub Releases API 兜底：versionCode 从 release body 的 "versionCode: N" 行读取；
            // 读不到就置 0（绝不按 tag 猜），避免与仓库里的递增 versionCode 方案冲突
            String tag = o.optString("tag_name", "").replaceFirst("^[vV]", "");
            info.versionName = tag;
            int code = 0;
            String bodyText = o.optString("body", "");
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?i)versionCode\\s*[=:]\\s*(\\d+)").matcher(bodyText);
            if (m.find()) {
                try {
                    code = Integer.parseInt(m.group(1));
                } catch (Throwable ignored) {
                }
            }
            info.versionCode = code;
            info.notes = extractNotes(bodyText);
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "");
                    if (name.endsWith(".apk")) {
                        info.apkUrl = a.optString("browser_download_url", "");
                        info.size = a.optLong("size", 0);
                        String digest = a.optString("digest", "");
                        if (digest.startsWith("sha256:")) info.sha256 = digest.substring(7).toLowerCase(Locale.US);
                        break;
                    }
                }
            }
        } else {
            return null;
        }
        if (info.mirrors.isEmpty()) info.mirrors.addAll(Arrays.asList(DEFAULT_MIRRORS));
        return info;
    }

    /** 从 Release 说明中提取简短的「更新内容」，避免把整篇 Markdown 塞进 App 卡片。 */
    private static String extractNotes(String body) {
        if (body == null) return "";
        String text = body;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?s)###\\s*(?:更新内容|更新日志|Changes|What's Changed)[^\\n]*\\n(.*?)(?:\\n###|\\n##|$)").matcher(body);
        if (m.find()) {
            text = m.group(1);
        } else {
            // 去掉安装/校验等尾部段落，只保留前半部分
            int cut = body.indexOf("### 安装");
            if (cut > 0) text = body.substring(0, cut);
        }
        text = text.replaceAll("(?m)^\\s*#{1,6}\\s*", "")
                .replaceAll("\\*\\*", "")
                .replaceAll("`([^`]*)`", "$1")
                .replaceAll("(?m)^\\s*[-*>]\\s?", "· ")
                .replaceAll("\\n{2,}", "\n").trim();
        if (text.length() > 320) text = text.substring(0, 320) + "…";
        return text;
    }

    private static String sourceLabel(String url) {
        try {
            return new URL(url).getHost();
        } catch (Throwable t) {
            return url;
        }
    }

    // ------------------------------------------------------------------ 下载 APK

    public static DownloadResult download(UpdateInfo info, Context ctx, ProgressCallback cb) {
        DownloadResult res = new DownloadResult();
        if (info == null || info.apkUrl == null || info.apkUrl.isEmpty()) {
            res.error = "下载地址为空";
            return res;
        }
        File dir = updateDir(ctx);
        if (!dir.exists()) dir.mkdirs();
        // 清理旧包
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                if (f.isFile() && f.getName().endsWith(".apk")) f.delete();
            }
        }
        String fileName = "update-" + info.versionCode + ".apk";
        File dst = new File(dir, fileName);

        List<String[]> candidates = buildCandidates(info);
        String lastErr = "下载失败";
        for (String[] c : candidates) {
            String url = c[0];
            String label = c[1];
            File part = new File(dir, fileName + ".part");
            if (part.exists()) part.delete();
            HttpURLConnection conn = null;
            InputStream in = null;
            FileOutputStream out = null;
            try {
                Log.i(TAG, "download try " + label + " -> " + url);
                conn = openConnection(url);
                int code = conn.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IOException("HTTP " + code);
                }
                long total = conn.getContentLengthLong();
                if (info.size > 0 && total > 0 && Math.abs(total - info.size) > 1024) {
                    throw new IOException("大小不一致 " + total + " != " + info.size);
                }
                in = new BufferedInputStream(conn.getInputStream(), 32 * 1024);
                out = new FileOutputStream(part);
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[32 * 1024];
                long done = 0;
                long lastCb = 0;
                int n;
                int lastPct = -1;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastCb > 120) {
                        lastCb = now;
                        int pct = total > 0 ? (int) Math.min(100, done * 100 / total) : -1;
                        if (pct != lastPct || total <= 0) {
                            lastPct = pct;
                            if (cb != null) cb.onProgress(pct, done, total, label);
                        }
                    }
                }
                out.flush();
                out.close();
                out = null;
                in.close();
                in = null;
                conn.disconnect();
                conn = null;

                if (total > 0 && done != total) {
                    throw new IOException("下载不完整 " + done + "/" + total);
                }
                if (info.size > 0 && Math.abs(done - info.size) > 1024) {
                    throw new IOException("文件大小不符 " + done + " != " + info.size);
                }
                String sha = hex(md.digest());
                if (info.sha256 != null && !info.sha256.isEmpty() && !info.sha256.equalsIgnoreCase(sha)) {
                    throw new IOException("SHA-256 校验失败");
                }
                if (!part.renameTo(dst)) {
                    // 某些文件系统 rename 失败，改用流拷贝
                    java.nio.channels.FileChannel srcCh = null, dstCh = null;
                    try {
                        srcCh = new java.io.FileInputStream(part).getChannel();
                        dstCh = new FileOutputStream(dst).getChannel();
                        dstCh.transferFrom(srcCh, 0, srcCh.size());
                    } finally {
                        if (srcCh != null) srcCh.close();
                        if (dstCh != null) dstCh.close();
                        part.delete();
                    }
                }
                res.ok = true;
                res.file = dst;
                res.source = label;
                res.sha256 = sha;
                Log.i(TAG, "download ok via " + label + " -> " + dst.getAbsolutePath() + " sha=" + sha);
                return res;
            } catch (Throwable t) {
                lastErr = shortError(t);
                Log.w(TAG, "download failed via " + label + ": " + lastErr);
                try {
                    if (out != null) out.close();
                } catch (Throwable ignored) {
                }
                try {
                    if (in != null) in.close();
                } catch (Throwable ignored) {
                }
                if (conn != null) conn.disconnect();
                if (part.exists()) part.delete();
                if (dst.exists()) dst.delete();
            }
        }
        res.error = lastErr;
        return res;
    }

    private static List<String[]> buildCandidates(UpdateInfo info) {
        List<String[]> list = new ArrayList<>();
        List<String> mirrors = info.mirrors.isEmpty()
                ? Arrays.asList(DEFAULT_MIRRORS) : info.mirrors;
        // 国内镜像优先（快、稳），最后直连 GitHub 兜底
        int idx = 1;
        for (String m : mirrors) {
            if (m == null || m.isEmpty()) continue;
            if (!m.endsWith("/")) m = m + "/";
            list.add(new String[]{m + info.apkUrl, "线路" + idx + " · " + hostOf(m)});
            idx++;
        }
        list.add(new String[]{info.apkUrl, "GitHub 直连"});
        return list;
    }

    private static String hostOf(String url) {
        try {
            return new URL(url).getHost();
        } catch (Throwable t) {
            return url;
        }
    }

    // ------------------------------------------------------------------ 安装

    public static File updateDir(Context ctx) {
        return new File(ctx.getFilesDir(), "update");
    }

    public static boolean canInstall(Context ctx) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                return ctx.getPackageManager().canRequestPackageInstalls();
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    // ------------------------------------------------------------------ 网络工具

    private static String getText(String url, long maxBytes, int connectMs, int readMs) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = openConnection(url, connectMs, readMs);
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + code);
            InputStream in = conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            char[] buf = new char[4096];
            int n;
            int total = 0;
            while ((n = br.read(buf)) != -1) {
                sb.append(buf, 0, n);
                total += n;
                if (total > maxBytes) throw new IOException("响应过大");
            }
            br.close();
            return sb.toString();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 手动跟随重定向（含 http->https 情形），并带连接/读取超时。 */
    private static HttpURLConnection openConnection(String urlStr) throws Exception {
        return openConnection(urlStr, CONNECT_TIMEOUT, READ_TIMEOUT);
    }

    private static HttpURLConnection openConnection(String urlStr, int connectMs, int readMs) throws Exception {
        String cur = urlStr;
        for (int i = 0; i <= MAX_REDIRECT; i++) {
            URL url = new URL(cur);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setRequestProperty("User-Agent", "BypassCharge-Updater");
            conn.setRequestProperty("Accept", "*/*");
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("重定向缺少地址");
                if (loc.startsWith("/")) {
                    String base = url.getProtocol() + "://" + url.getHost()
                            + (url.getPort() > 0 ? ":" + url.getPort() : "");
                    loc = base + loc;
                }
                cur = loc;
                continue;
            }
            return conn;
        }
        throw new IOException("重定向次数过多");
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x & 0xFF));
        return sb.toString();
    }

    private static String shortError(Throwable t) {
        String m = t.getMessage();
        if (m == null) m = t.getClass().getSimpleName();
        if (m.length() > 60) m = m.substring(0, 60);
        return m;
    }
}
