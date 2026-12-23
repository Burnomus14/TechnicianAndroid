package com.fastwifi.technician;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class UpdateCheckerTest {
    @Test
    public void comparesSemanticVersionsAndLeadingV() {
        assertTrue(UpdateChecker.isNewer("1.1.5", "v1.1.6"));
        assertFalse(UpdateChecker.isNewer("1.1.6", "v1.1.6"));
        assertTrue(UpdateChecker.isNewer("1.9.9", "1.10.0"));
        assertTrue(UpdateChecker.isNewer("0.99.99", "1.0.0"));
    }

    @Test
    public void appliesSemanticPrereleaseOrdering() {
        assertTrue(UpdateChecker.compareVersions("1.0.0", "1.0.0-rc.1") > 0);
        assertTrue(UpdateChecker.compareVersions("1.0.0-rc.2", "1.0.0-rc.1") > 0);
        assertTrue(UpdateChecker.compareVersions("1.0.0-alpha", "1.0.0-1") > 0);
        assertEquals(0, UpdateChecker.compareVersions("v1.2.3+build.7", "1.2.3+build.9"));
    }

    @Test
    public void rejectsMalformedSemanticVersions() {
        try {
            UpdateChecker.compareVersions("1.2", "1.2.0");
            fail("Expected invalid semantic version to be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Invalid semantic version"));
        }
    }

    @Test
    public void parsesApkAssetAndUsesReleasePageWhenMissing() {
        String release = "{\"tag_name\":\"v1.2.0\",\"html_url\":\"https://github.com/Burnomus14/TechnicianAndroid/releases/tag/v1.2.0\",\"assets\":[{\"name\":\"app.apk\",\"browser_download_url\":\"https://github.com/Burnomus14/TechnicianAndroid/releases/download/v1.2.0/app.apk\"}],\"body\":\"Notes\"}";
        UpdateChecker.ReleaseInfo withApk = UpdateChecker.parseReleaseJson(release);
        assertNotNull(withApk);
        assertTrue(withApk.apkDownloadUrl.endsWith("/app.apk"));

        UpdateChecker.ReleaseInfo withoutApk = UpdateChecker.parseReleaseJson(
                "{\"tag_name\":\"v1.2.0\",\"html_url\":\"https://github.com/Burnomus14/TechnicianAndroid/releases/tag/v1.2.0\",\"assets\":[]}");
        assertNotNull(withoutApk);
        assertNull(withoutApk.apkDownloadUrl);
        assertTrue(UpdateChecker.isAllowedReleaseUrl(withoutApk.htmlUrl));
    }

    @Test
    public void rejectsUrlsThatOnlyContainGithubInTheirHostname() {
        assertFalse(UpdateChecker.isAllowedReleaseUrl("https://github.com.attacker.example/release.apk"));
        assertFalse(UpdateChecker.isAllowedReleaseUrl("http://github.com/release.apk"));
    }
}
