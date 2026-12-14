package com.fastwifi.technician;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One UI 8 styled FastWiFi Technician Portal connected directly to Google Sheets CSV. */
public class MainActivity extends AppCompatActivity {
    private static final String SHEET_CSV_URL = "https://docs.google.com/spreadsheets/d/1KnRLo5V8cBVA1OWvtQKiLzXdVY0Kr8I_MgTRT1XKZW8/export?format=csv&gid=473052998";
    private static final String RELEASE_API = "https://api.github.com/repos/Burnomus14/TechnicianAndroid/releases/latest";
    private static final String RELEASE_PAGE = "https://github.com/Burnomus14/TechnicianAndroid/releases";
    private static final String QUEUE_KEY = "saved_payments_queue";
    private static final String STATIONS_KEY = "sheet_stations_cache";
    private static final String PLOTS_KEY = "sheet_plots_cache";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayList<String> stations = new ArrayList<>();
    private final ArrayList<String> plots = new ArrayList<>();
    private final Map<String, Set<String>> stationPlotsMap = new HashMap<>();
    private JSONArray savedPayments = new JSONArray();

    private TextInputEditText messageInput;
    private TextInputEditText technicianInput;
    private TextInputLayout messageLayout;
    private Spinner stationSpinner;
    private Spinner plotSpinner;
    private View syncStatusCard;
    private TextView messageStatus;
    private MaterialButton saveButton;
    private MaterialButton syncButton;
    private LinearLayout pageRoot;
    private String selectedStation = "";
    private String appearance = "light";
    private long updateDownloadId = -1;
    private boolean waitingForInstallPermission = false;

    private final BroadcastReceiver downloadReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) return;
            long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
            if (id == updateDownloadId) handleUpdateDownload(id);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        bindViews();

        SharedPreferences preferences = getPreferences(0);
        savedPayments = readArray(QUEUE_KEY, new JSONArray());
        appearance = preferences.getString("appearance", "light");

        // Load cached stations & plots if available
        loadCachedData();

        String savedTech = preferences.getString("technician_name", "");
        if (!savedTech.isEmpty() && technicianInput != null) {
            technicianInput.setText(savedTech);
        }

        registerUpdateReceiver();
        installListeners();
        setStationAdapter(selectedStation);
        refreshQueueSummary();
        applyAppearance(appearance);
        fetchGoogleSheetData();
    }

    private void bindViews() {
        pageRoot = findViewById(R.id.pageRoot);
        messageInput = findViewById(R.id.messageInput);
        technicianInput = findViewById(R.id.technicianInput);
        messageLayout = findViewById(R.id.messageInputLayout);
        stationSpinner = findViewById(R.id.stationSpinner);
        plotSpinner = findViewById(R.id.plotSpinner);
        syncStatusCard = findViewById(R.id.syncStatusCard);
        messageStatus = findViewById(R.id.messageStatus);
        saveButton = findViewById(R.id.saveButton);
        syncButton = findViewById(R.id.syncButton);
    }

    private void installListeners() {
        findViewById(R.id.settingsButton).setOnClickListener(v -> showSettings());
        findViewById(R.id.pasteButton).setOnClickListener(v -> pasteFromClipboard());
        findViewById(R.id.addPlotButton).setOnClickListener(v -> promptNewPlot());
        saveButton.setOnClickListener(v -> saveEntry());
        syncButton.setOnClickListener(v -> fetchGoogleSheetData());
        findViewById(R.id.checkUpdateButton).setOnClickListener(v -> checkForUpdate());

        stationSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(AdapterView<?> parent) { }
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String station = position <= 0 || position > stations.size() ? "" : stations.get(position - 1);
                if (!station.equals(selectedStation)) {
                    selectedStation = station;
                    updatePlotsForStation(station);
                }
            }
        });
    }

    private void registerUpdateReceiver() {
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(downloadReceiver, filter);
    }

    private void pasteFromClipboard() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || !clipboard.hasPrimaryClip()) {
            setStatus("Copy the M-Pesa message first, then tap Paste.", true);
            return;
        }
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            setStatus("Clipboard is empty.", true);
            return;
        }
        CharSequence text = clip.getItemAt(0).coerceToText(this);
        if (text == null || text.toString().trim().isEmpty()) {
            setStatus("Clipboard does not contain text.", true);
            return;
        }
        messageInput.setText(text);
        messageInput.setSelection(messageInput.length());
        messageLayout.setError(null);
        setStatus("M-Pesa message pasted successfully.", false);
    }

    private void promptNewPlot() {
        if (selectedStation.isEmpty()) {
            setStatus("Select a station before adding a plot.", true);
            return;
        }
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Plot or apartment name");
        int pad = dp(16);
        input.setPadding(pad, dp(12), pad, dp(12));
        new AlertDialog.Builder(this)
                .setTitle("Add New Plot / Apartment")
                .setMessage("Station: " + selectedStation)
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Add", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        addCustomPlot(selectedStation, name);
                    }
                })
                .show();
    }

    private void addCustomPlot(String station, String name) {
        Set<String> set = stationPlotsMap.get(station);
        if (set == null) {
            set = new HashSet<>();
            stationPlotsMap.put(station, set);
        }
        set.add(name);
        saveCache();
        updatePlotsForStation(station);
        setPlotAdapter(name);
        setStatus("New plot added locally under " + station + ".", false);
    }

    private void saveEntry() {
        String message = textOf(messageInput).trim();
        String technician = textOf(technicianInput).trim();
        int plotPosition = plotSpinner.getSelectedItemPosition();
        String plot = plotPosition > 0 && plotPosition <= plots.size() ? plots.get(plotPosition - 1) : "";

        if (message.isEmpty()) {
            messageLayout.setError("Paste the M-Pesa confirmation message.");
            messageInput.requestFocus();
            return;
        }
        messageLayout.setError(null);
        if (selectedStation.isEmpty()) { setStatus("Select a station.", true); return; }
        if (plot.isEmpty()) { setStatus("Select or add a plot/apartment.", true); return; }
        if (technician.isEmpty()) {
            TextInputLayout layout = findViewById(R.id.technicianInputLayout);
            layout.setError("Enter your name.");
            technicianInput.requestFocus();
            return;
        }
        ((TextInputLayout) findViewById(R.id.technicianInputLayout)).setError(null);

        getPreferences(0).edit().putString("technician_name", technician).apply();

        try {
            JSONObject item = new JSONObject();
            item.put("id", UUID.randomUUID().toString());
            item.put("timestamp", System.currentTimeMillis());
            item.put("station", selectedStation);
            item.put("plot", plot);
            item.put("technician", technician);
            item.put("message", message);

            savedPayments.put(item);
            persistQueue();
            messageInput.setText("");
            refreshQueueSummary();
            setStatus("Payment saved successfully! Ready to export or sync.", false);

            new AlertDialog.Builder(this)
                    .setTitle("Payment Saved")
                    .setMessage("Saved locally for " + selectedStation + " -> " + plot + ".\n\nTotal saved records: " + savedPayments.length())
                    .setPositiveButton("OK", null)
                    .show();
        } catch (Exception e) {
            setStatus("Could not save payment entry.", true);
        }
    }

    private void fetchGoogleSheetData() {
        if (!isOnline()) {
            setStatus("Offline. Using cached Google Sheets data.", false);
            return;
        }
        setStatus("Syncing directly with Google Sheet…", false);
        worker.execute(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(SHEET_CSV_URL).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                int code = conn.getResponseCode();
                if (code >= 400) throw new Exception("Google Sheet returned HTTP " + code);
                
                InputStream stream = conn.getInputStream();
                String csvText = readAll(stream);
                parseCsvAndCache(csvText);

                runOnUiThread(() -> {
                    setStationAdapter(selectedStation);
                    setStatus("Successfully synced with Google Sheet!", false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("Sheet sync failed: " + messageOf(e), true));
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private void parseCsvAndCache(String csv) {
        stations.clear();
        stationPlotsMap.clear();
        String[] lines = csv.split("\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            List<String> cols = parseCsvLine(line);
            if (cols.size() > 2) {
                String station = cols.get(1).trim();
                String plot = cols.get(2).trim();
                if (!station.isEmpty() && !station.equalsIgnoreCase("Station")) {
                    if (!containsIgnoreCase(stations, station)) {
                        stations.add(station);
                    }
                    Set<String> plotSet = stationPlotsMap.get(station);
                    if (plotSet == null) {
                        plotSet = new HashSet<>();
                        stationPlotsMap.put(station, plotSet);
                    }
                    if (!plot.isEmpty()) {
                        plotSet.add(plot);
                    }
                }
            }
        }
        saveCache();
    }

    private List<String> parseCsvLine(String line) {
        List<String> result = new ArrayList<>();
        boolean inQuotes = false;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                result.add(cur.toString().trim());
                cur = new StringBuilder();
            } else {
                cur.append(c);
            }
        }
        result.add(cur.toString().trim());
        return result;
    }

    private void saveCache() {
        try {
            SharedPreferences.Editor editor = getPreferences(0).edit();
            editor.putString(STATIONS_KEY, new JSONArray(stations).toString());
            JSONObject plotsObj = new JSONObject();
            for (Map.Entry<String, Set<String>> entry : stationPlotsMap.entrySet()) {
                plotsObj.put(entry.getKey(), new JSONArray(entry.getValue()));
            }
            editor.putString(PLOTS_KEY, plotsObj.toString());
            editor.apply();
        } catch (Exception ignored) {}
    }

    private void loadCachedData() {
        try {
            SharedPreferences prefs = getPreferences(0);
            String stJson = prefs.getString(STATIONS_KEY, "[]");
            JSONArray stArr = new JSONArray(stJson);
            stations.clear();
            for (int i = 0; i < stArr.length(); i++) stations.add(stArr.getString(i));

            String plJson = prefs.getString(PLOTS_KEY, "{}");
            JSONObject plObj = new JSONObject(plJson);
            stationPlotsMap.clear();
            JSONArray keys = plObj.names();
            if (keys != null) {
                for (int i = 0; i < keys.length(); i++) {
                    String st = keys.getString(i);
                    JSONArray arr = plObj.getJSONArray(st);
                    Set<String> set = new HashSet<>();
                    for (int j = 0; j < arr.length(); j++) set.add(arr.getString(j));
                    stationPlotsMap.put(st, set);
                }
            }
        } catch (Exception ignored) {}
    }

    private void updatePlotsForStation(String station) {
        plots.clear();
        Set<String> set = stationPlotsMap.get(station);
        if (set != null) {
            plots.addAll(set);
        }
        setPlotAdapter(null);
    }

    private void setStationAdapter(String keepSelected) {
        ArrayList<String> options = new ArrayList<>();
        options.add("Select station");
        options.addAll(stations);
        stationSpinner.setAdapter(spinnerAdapter(options));
        int position = 0;
        if (!TextUtils.isEmpty(keepSelected)) {
            for (int i = 0; i < stations.size(); i++) if (stations.get(i).equalsIgnoreCase(keepSelected)) position = i + 1;
        }
        stationSpinner.setSelection(position);
    }

    private void setPlotAdapter(String keepSelected) {
        ArrayList<String> options = new ArrayList<>();
        options.add(plots.isEmpty() ? "No plots found" : "Select plot / apartment");
        options.addAll(plots);
        plotSpinner.setAdapter(spinnerAdapter(options));
        if (!TextUtils.isEmpty(keepSelected)) {
            for (int i = 0; i < plots.size(); i++) if (plots.get(i).equalsIgnoreCase(keepSelected)) {
                plotSpinner.setSelection(i + 1);
                return;
            }
        }
        plotSpinner.setSelection(0);
    }

    private ArrayAdapter<String> spinnerAdapter(ArrayList<String> items) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private void checkForUpdate() {
        setStatus("Checking for app update…", false);
        worker.execute(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(RELEASE_API).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "FastWiFi-Technician-Android");
                int code = conn.getResponseCode();
                InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                if (stream == null) throw new Exception("GitHub HTTP " + code);
                JSONObject release = new JSONObject(readAll(stream));
                String latest = release.optString("tag_name", "").trim();
                JSONObject apk = findApk(release.optJSONArray("assets"));
                if (apk == null) throw new Exception("No APK attached to release.");
                PackageInfo pkg = getPackageManager().getPackageInfo(getPackageName(), 0);
                String current = pkg.versionName == null ? "1.0" : pkg.versionName;
                int cmp = compareVersions(latest, current);
                String releaseUrl = release.optString("html_url", RELEASE_PAGE);
                final Uri finalReleaseUri = Uri.parse(releaseUrl);

                runOnUiThread(() -> {
                    if (cmp <= 0) {
                        new AlertDialog.Builder(this)
                                .setTitle("No Update")
                                .setMessage("You are using the latest version (" + current + ").")
                                .setPositiveButton("OK", null)
                                .show();
                    } else {
                        new AlertDialog.Builder(this)
                                .setTitle("Update Available (" + latest + ")")
                                .setMessage("Installed: " + current + "\nLatest: " + latest)
                                .setNegativeButton("Later", null)
                                .setNeutralButton("Release Page", (d, w) -> startActivity(new Intent(Intent.ACTION_VIEW, finalReleaseUri)))
                                .setPositiveButton("Download", (d, w) -> downloadUpdate(apk.optString("browser_download_url"), latest))
                                .show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("Update check failed: " + messageOf(e), true));
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private JSONObject findApk(JSONArray assets) {
        if (assets == null) return null;
        JSONObject first = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null || !asset.optString("name", "").toLowerCase().endsWith(".apk")) continue;
            if (first == null) first = asset;
            String name = asset.optString("name", "").toLowerCase();
            if (name.contains("universal") || name.contains("app-release")) return asset;
        }
        return first;
    }

    private void downloadUpdate(String address, String version) {
        try {
            Uri uri = Uri.parse(address);
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            DownloadManager.Request request = new DownloadManager.Request(uri)
                    .setTitle("FastWiFi Update v" + version)
                    .setDescription("Downloading APK")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS,
                            "fastwifi-update-" + version.replaceAll("[^A-Za-z0-9._-]", "_") + ".apk");
            updateDownloadId = manager.enqueue(request);
            setStatus("Downloading v" + version + "…", false);
        } catch (Exception e) {
            setStatus("Download failed: " + messageOf(e), true);
        }
    }

    private void handleUpdateDownload(long id) {
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        Cursor cursor = manager.query(new DownloadManager.Query().setFilterById(id));
        try {
            if (!cursor.moveToFirst()) throw new Exception("Download not found.");
            int column = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
            if (column < 0 || cursor.getInt(column) != DownloadManager.STATUS_SUCCESSFUL)
                throw new Exception("Download unsuccessful.");

            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                waitingForInstallPermission = true;
                setStatus("Grant permission to install apps, then return.", false);
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                return;
            }
            openInstaller(manager, id);
        } catch (Exception e) {
            setStatus("Install failed: " + messageOf(e), true);
        } finally {
            cursor.close();
        }
    }

    private void openInstaller(DownloadManager manager, long id) {
        Uri apkUri = null;
        try {
            Uri fileUri = manager.getUriForDownloadedFile(id);
            if (fileUri != null && "file".equalsIgnoreCase(fileUri.getScheme())) {
                File file = new File(fileUri.getPath());
                apkUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            }
        } catch (Exception ignored) {}

        if (apkUri == null) { setStatus("APK file missing.", true); return; }
        waitingForInstallPermission = false;
        Intent install = new Intent(Intent.ACTION_VIEW);
        install.setDataAndType(apkUri, "application/vnd.android.package-archive");
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(install);
    }

    @Override protected void onResume() {
        super.onResume();
        if (waitingForInstallPermission && updateDownloadId >= 0) {
            waitingForInstallPermission = false;
            if (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls()) {
                openInstaller((DownloadManager) getSystemService(DOWNLOAD_SERVICE), updateDownloadId);
            } else {
                setStatus("Permission required. Tap Check for App Update again.", true);
            }
        }
    }

    private boolean isOnline() {
        ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (manager == null) return false;
        NetworkInfo network = manager.getActiveNetworkInfo();
        return network != null && network.isConnected();
    }

    private String messageOf(Throwable t) {
        String msg = t == null ? null : t.getMessage();
        return msg == null || msg.trim().isEmpty() ? "Unknown error" : msg;
    }

    private String textOf(TextInputEditText field) {
        return field.getText() == null ? "" : field.getText().toString();
    }

    private boolean containsIgnoreCase(ArrayList<String> items, String value) {
        for (String item : items) if (item.equalsIgnoreCase(value)) return true;
        return false;
    }

    private JSONArray readArray(String key, JSONArray fallback) {
        try { return new JSONArray(getPreferences(0).getString(key, fallback.toString())); }
        catch (Exception e) { return fallback; }
    }

    private ArrayList<String> toList(JSONArray array) {
        ArrayList<String> result = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i).trim();
            if (!value.isEmpty() && !containsIgnoreCase(result, value)) result.add(value);
        }
        return result;
    }

    private String readAll(InputStream stream) throws Exception {
        StringBuilder text = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) text.append(line).append("\n");
        }
        return text.toString();
    }

    private int compareVersions(String first, String second) {
        String[] left = first.trim().replaceFirst("^[vV]", "").split("[^0-9]+");
        String[] right = second.trim().replaceFirst("^[vV]", "").split("[^0-9]+");
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            long a = i < left.length ? parseVersionPart(left[i]) : 0;
            long b = i < right.length ? parseVersionPart(right[i]) : 0;
            if (a != b) return Long.compare(a, b);
        }
        return 0;
    }

    private long parseVersionPart(String value) {
        try { return Long.parseLong(value); } catch (Exception e) { return 0; }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void persistQueue() {
        getPreferences(0).edit().putString(QUEUE_KEY, savedPayments.toString()).apply();
    }

    private void refreshQueueSummary() {
        if (syncStatusCard != null) {
            TextView title = syncStatusCard.findViewById(R.id.syncStatusTitle);
            TextView summary = syncStatusCard.findViewById(R.id.syncStatusSummary);
            if (title != null) title.setText(isOnline() ? "Google Sheets Connected" : "Offline Mode");
            if (summary != null) summary.setText("Saved payment records: " + savedPayments.length());
        }
        if (syncButton != null) {
            syncButton.setText(savedPayments.length() == 0 ? "Refresh Sheets Data" : "View / Export " + savedPayments.length() + " Saved Record(s)");
        }
    }

    private void setStatus(String text, boolean error) {
        if (messageStatus != null) {
            messageStatus.setText(text);
            messageStatus.setTextColor(error ? Color.rgb(186, 44, 44) : Color.rgb(55, 104, 71));
        }
        refreshQueueSummary();
    }

    private void showSettings() {
        final String[] options = {"Light appearance", "Dark appearance", "AMOLED appearance", "Check for update"};
        new AlertDialog.Builder(this)
                .setTitle("Settings")
                .setItems(options, (dialog, which) -> {
                    if (which == 3) checkForUpdate();
                    else applyAppearance(which == 0 ? "light" : which == 1 ? "dark" : "amoled");
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void applyAppearance(String mode) {
        appearance = mode;
        getPreferences(0).edit().putString("appearance", mode).apply();
        boolean light = "light".equals(mode);
        int background = light ? Color.rgb(246, 246, 248) : "amoled".equals(mode) ? Color.BLACK : Color.rgb(18, 19, 22);
        int card = light ? Color.WHITE : "amoled".equals(mode) ? Color.rgb(12, 12, 12) : Color.rgb(31, 32, 36);
        int foreground = light ? Color.rgb(22, 24, 28) : Color.WHITE;
        if (pageRoot != null) {
            pageRoot.setBackgroundColor(background);
            MaterialCardView paymentCard = findViewById(R.id.paymentCard);
            MaterialCardView installationCard = findViewById(R.id.installationCard);
            if (paymentCard != null) paymentCard.setCardBackgroundColor(card);
            if (installationCard != null) installationCard.setCardBackgroundColor(card);
            setTextColors(pageRoot, foreground);
            saveButton.setTextColor(Color.WHITE);
            getWindow().setStatusBarColor(background);
            getWindow().setNavigationBarColor(background);
            getWindow().getDecorView().setSystemUiVisibility(light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        }
    }

    private void setTextColors(View view, int color) {
        if (view instanceof EditText) {
            ((EditText) view).setTextColor(color);
            ((EditText) view).setHintTextColor(color == Color.WHITE ? Color.LTGRAY : Color.GRAY);
            return;
        }
        if (view instanceof TextView && view != messageStatus) ((TextView) view).setTextColor(color);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) setTextColors(group.getChildAt(i), color);
        }
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(downloadReceiver); } catch (Exception ignored) { }
        worker.shutdown();
        super.onDestroy();
    }
}
