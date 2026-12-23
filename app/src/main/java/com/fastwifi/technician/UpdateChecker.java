package com.fastwifi.technician;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

/**
 * Manual, on-demand GitHub Releases update checker.
 * Never called automatically in the background.
 */
final class UpdateChecker {
    private static final int TIMEOUT_MS = 8000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final int MAX_NOTES_CHARS = 600;
    static final int MAX_REDIRECTS = 5;

    private UpdateChecker() {}

    static final class ReleaseInfo {
        final String tagName;
        final String name;
        final String htmlUrl;
        final String apkDownloadUrl;
        final String notes;

        ReleaseInfo(String tagName, String name, String htmlUrl, String apkDownloadUrl, String notes) {
            this.tagName = tagName;
            this.name = name;
            this.htmlUrl = htmlUrl;
            this.apkDownloadUrl = apkDownloadUrl;
            this.notes = notes;
        }
    }

    static final class CheckResult {
        final ReleaseInfo info;
        final String error;

        CheckResult(ReleaseInfo info, String error) {
            this.info = info;
            this.error = error;
        }
    }

    static int compareVersions(String a, String b) {
        int[] pa = parseVersionParts(a);
        int[] pb = parseVersionParts(b);
        if (pa == null || pb == null) return 0;
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? pa[i] : 0;
            int vb = i < pb.length ? pb[i] : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    static boolean isNewer(String currentVersion, String latestTag) {
        return compareVersions(latestTag, currentVersion) > 0;
    }

    static boolean isAllowedReleaseUrl(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(Locale.ROOT);
        return u.startsWith("https://github.com/")
                || u.startsWith("https://api.github.com/")
                || u.contains("github.com")
                || u.contains("githubusercontent.com");
    }

    static boolean isRedirectStatus(int statusCode) {
        return statusCode == 301
                || statusCode == 302
                || statusCode == 303
                || statusCode == 307
                || statusCode == 308;
    }

    static boolean isAllowedGitHubHost(URL url) {
        if (url == null) return false;
        if (!"https".equalsIgnoreCase(url.getProtocol())) return false;
        if (url.getUserInfo() != null) return false;
        String host = url.getHost();
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        return "api.github.com".equals(h)
                || "github.com".equals(h)
                || h.endsWith(".githubusercontent.com");
    }

    static URL resolveAllowedRedirect(URL currentUrl, String location) {
        if (currentUrl == null || location == null) return null;
        String loc = location.trim();
        if (loc.isEmpty()) return null;
        try {
            URL next = new URL(currentUrl, loc);
            return isAllowedGitHubHost(next) ? next : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int[] parseVersionParts(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (s.charAt(0) == 'v' || s.charAt(0) == 'V') {
            s = s.substring(1).trim();
        }
        int dash = s.indexOf('-');
        if (dash >= 0) {
            s = s.substring(0, dash).trim();
        }
        if (s.isEmpty()) return null;
        String[] segs = s.split("\\.");
        if (segs.length == 0) return null;
        int[] out = new int[segs.length];
        for (int i = 0; i < segs.length; i++) {
            String seg = segs[i].trim();
            if (seg.isEmpty()) return null;
            try {
                int v = Integer.parseInt(seg);
                if (v < 0) return null;
                out[i] = v;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }

    static ReleaseInfo parseReleaseJson(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(json);
            if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) {
                return null;
            }
            String tag = obj.optString("tag_name", "").trim();
            if (tag.isEmpty()) return null;
            String name = obj.optString("name", tag).trim();
            if (name.isEmpty()) name = tag;

            String htmlUrl = obj.optString("html_url", "").trim();
            if (!isAllowedReleaseUrl(htmlUrl)) {
                htmlUrl = Config.URL_LATEST_RELEASE;
            }

            String apkUrl = null;
            JSONArray assets = obj.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String aname = a.optString("name", "").trim().toLowerCase(Locale.ROOT);
                    String dl = a.optString("browser_download_url", "").trim();
                    if (apkUrl == null && aname.endsWith(".apk")) {
                        apkUrl = dl;
                    }
                }
            }

            String body = obj.optString("body", "").trim();
            if (body.length() > MAX_NOTES_CHARS) {
                body = body.substring(0, MAX_NOTES_CHARS).trim() + "...";
            }
            return new ReleaseInfo(tag, name, htmlUrl, apkUrl, body);
        } catch (Throwable t) {
            return null;
        }
    }

    static CheckResult fetchLatestRelease() {
        try {
            URL current = new URL(Config.URL_LATEST_RELEASE_API);
            if (!isAllowedGitHubHost(current)) {
                return new CheckResult(null, "Update endpoint is not an allowed GitHub host");
            }
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                HttpsURLConnection conn = null;
                try {
                    conn = (HttpsURLConnection) current.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(TIMEOUT_MS);
                    conn.setReadTimeout(TIMEOUT_MS);
                    conn.setInstanceFollowRedirects(false);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "FastWiFi-Technician-Android");

                    int code = conn.getResponseCode();
                    if (isRedirectStatus(code)) {
                        String location = conn.getHeaderField("Location");
                        URL next = resolveAllowedRedirect(current, location);
                        if (next == null) {
                            return new CheckResult(null, "Rejected redirect target from GitHub (HTTP " + code + ")");
                        }
                        if (hop == MAX_REDIRECTS) {
                            return new CheckResult(null, "Too many redirects from GitHub (max " + MAX_REDIRECTS + ")");
                        }
                        current = next;
                        continue;
                    }
                    if (code != 200) {
                        return new CheckResult(null, "GitHub returned HTTP " + code);
                    }
                    String json = readBoundedUtf8(conn.getInputStream(), MAX_RESPONSE_BYTES);
                    ReleaseInfo info = parseReleaseJson(json);
                    if (info == null) {
                        return new CheckResult(null, "Could not parse GitHub release metadata");
                    }
                    return new CheckResult(info, null);
                } finally {
                    if (conn != null) {
                        try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                }
            }
            return new CheckResult(null, "Too many redirects from GitHub");
        } catch (Throwable t) {
            String msg = t.getMessage();
            return new CheckResult(null, "Update check failed: " + (msg != null && !msg.isEmpty() ? msg : t.getClass().getSimpleName()));
        }
    }

    private static String readBoundedUtf8(InputStream in, int maxBytes) throws Exception {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = s.read(buf)) != -1) {
                int remain = maxBytes - total;
                if (remain <= 0) break;
                int take = Math.min(n, remain);
                out.write(buf, 0, take);
                total += take;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
