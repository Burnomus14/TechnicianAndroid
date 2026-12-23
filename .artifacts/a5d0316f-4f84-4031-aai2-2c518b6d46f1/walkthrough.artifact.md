# FastWiFi Technician App Version & Update Check Fix Report

1. **`app/build.gradle`**:
   - Set `versionName "1.1.4"` and increased `versionCode 2`.
2. **`MainActivity.java`**:
   - Removed hard-coded `"1.0"` version fallback and retrieved installed version directly from `PackageManager.getPackageInfo(getPackageName(), 0).versionName`.
3. **`UpdateChecker.java`**:
   - Strips leading `"v"` and compares version numbers segment by segment. Shows the update popup only if the GitHub release version is newer than the installed version.
4. **Preserved**:
   - `applicationId`, signing configuration, Google Sheets sync, and UI design remain completely untouched.

## Changed Files & Lines
- [build.gradle](file:///C:/Users/schngor/Documents/Codex/2026-12-01/i-w/outputs/TechnicianAndroid/app/build.gradle#L8-L9): `versionCode 2`, `versionName '1.1.4'`
- [MainActivity.java](file:///C:/Users/schngor/Documents/Codex/2026-12-01/i-w/outputs/TechnicianAndroid/app/src/main/java/com/fastwifi/technician/MainActivity.java#L968-L969): Retrieved `pkg.versionName` without `"1.0"` fallback.
- [UpdateChecker.java](file:///C:/Users/schngor/Documents/Codex/2026-12-01/i-w/outputs/TechnicianAndroid/app/src/main/java/com/fastwifi/technician/UpdateChecker.java#L55-L70): Version parsing and number-by-number comparison (`compareVersions` / `isNewer`).
