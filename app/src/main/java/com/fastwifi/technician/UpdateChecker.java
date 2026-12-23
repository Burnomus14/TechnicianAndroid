package com.fastwifi.technician;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.math.BigInteger;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    private static final Pattern SEMVER_PATTERN = Pattern.compile(
            "^[vV]?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)" +
                    "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?" +
                    "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?$");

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
        SemanticVersion va = parseVersion(a);
        SemanticVersion vb = parseVersion(b);
        for (int i = 0; i < 3; i++) {
            int compared = va.core[i].compareTo(vb.core[i]);
            if (compared != 0) return compared;
        }
        if (va.prerelease.length == 0 || vb.prerelease.length == 0) {
            if (va.prerelease.length == vb.prerelease.length) return 0;
            return va.prerelease.length == 0 ? 1 : -1;
        }
        int identifiers = Math.min(va.prerelease.length, vb.prerelease.length);
        for (int i = 0; i < identifiers; i++) {
            String left = va.prerelease[i];
            String right = vb.prerelease[i];
            boolean leftNumeric = isNumericIdentifier(left);
            boolean rightNumeric = isNumericIdentifier(right);
            int compared;
            if (leftNumeric && rightNumeric) {
                compared = new BigInteger(left).compareTo(new BigInteger(right));
            } else if (leftNumeric != rightNumeric) {
                compared = leftNumeric ? -1 : 1;
            } else {
                compared = left.compareTo(right);
            }
            if (compared != 0) return compared;
        }
        return Integer.compare(va.prerelease.length, vb.prerelease.length);
    }

    static boolean isNewer(String currentVersion, String latestTag) {
        return compareVersions(latestTag, currentVersion) > 0;
    }

    static boolean isAllowedReleaseUrl(String address) {
        if (address == null) return false;
        try {
            URL url = new URL(address.trim());
            if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getUserInfo() != null) return false;
            String host = url.getHost().toLowerCase(Locale.ROOT);
            return "github.com".equals(host) || host.endsWith(".githubusercontent.com");
        } catch (Exception e) {
            return false;
        }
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

    private static SemanticVersion parseVersion(String raw) {
        if (raw == null) throw new IllegalArgumentException("Version is missing");
        Matcher matcher = SEMVER_PATTERN.matcher(raw.trim());
        if (!matcher.matches()) throw new IllegalArgumentException("Invalid semantic version: " + raw);

        BigInteger[] core = new BigInteger[]{
                new BigInteger(matcher.group(1)),
                new BigInteger(matcher.group(2)),
                new BigInteger(matcher.group(3))
        };
        String prerelease = matcher.group(4);
        String[] identifiers = prerelease == null ? new String[0] : prerelease.split("\\.");
        for (String identifier : identifiers) {
            if (isNumericIdentifier(identifier) && identifier.length() > 1 && identifier.charAt(0) == '0') {
                throw new IllegalArgumentException("Numeric prerelease identifiers cannot have leading zeroes");
            }
        }
        return new SemanticVersion(core, identifiers);
    }

    private static boolean isNumericIdentifier(String identifier) {
        if (identifier.isEmpty()) return false;
        for (int i = 0; i < identifier.length(); i++) {
            if (identifier.charAt(i) < '0' || identifier.charAt(i) > '9') return false;
        }
        return true;
    }

    private static final class SemanticVersion {
        final BigInteger[] core;
        final String[] prerelease;

        SemanticVersion(BigInteger[] core, String[] prerelease) {
            this.core = core;
            this.prerelease = prerelease;
        }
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
                    if (apkUrl == null && aname.endsWith(".apk") && isAllowedReleaseUrl(dl)) {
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
                    if (code == 403 || code == 429) {
                        return new CheckResult(null, "GitHub API rate limit reached or access was denied (HTTP " + code + "). Try again later.");
                    }
                    if (code == 404) {
                        return new CheckResult(null, "Repository or latest public release was not found (HTTP 404). The repository may be private or have no published release.");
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
