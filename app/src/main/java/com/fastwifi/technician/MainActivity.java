package com.fastwifi.technician;

import android.Manifest;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationCompat;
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
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One UI 8 / Proactive Suggestions styled FastWiFi Technician Portal: UpdateChecker integration, Bottom Sheet Popups. */
public class MainActivity extends AppCompatActivity {
    private static final String SHEET_CSV_URL = "https://docs.google.com/spreadsheets/d/1KnRLo5V8cBVA1OWvtQKiLzXdVY0Kr8I_MgTRT1XKZW8/export?format=csv&gid=473052998";
    private static final String API_URL = "https://script.google.com/macros/s/AKfycbwk9UyXeKJLK48pNMcuyHYT_lsTzfq9xuuDXIXO_YUD-XUv1bqS8ZLZy_Uu03tD80E/exec";
    private static final String QUEUE_KEY = "pending_entries";
    private static final String HISTORY_KEY = "history_entries";
    private static final String STATIONS_KEY = "sheet_stations_cache";
    private static final String PLOTS_KEY = "sheet_plots_cache";
    private static final String PENDING_PLOTS_KEY = "pending_plots";
    private static final String TECHNICIANS_KEY = "saved_technicians";
    private static final String CHANNEL_ID = "fastwifi_notifications";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayList<String> stations = new ArrayList<>();
    private final ArrayList<String> plots = new ArrayList<>();
    private final ArrayList<String> technicians = new ArrayList<>();
    private final Map<String, Set<String>> stationPlotsMap = new HashMap<>();
    private final Set<String> pendingPlots = new HashSet<>();
    private JSONArray pendingEntries = new JSONArray();
    private JSONArray historyEntries = new JSONArray();

    private TextInputEditText messageInput;
    private TextInputLayout messageLayout;
    private Spinner stationSpinner;
    private Spinner plotSpinner;
    private Spinner technicianSpinner;
    private View syncStatusCard;
    private TextView messageStatus;
    private MaterialButton saveButton;
    private MaterialButton syncButton;
    private LinearLayout pageRoot;
    private String selectedStation = "";
    private String appearance = "light";
    private long updateDownloadId = -1;
    private boolean waitingForInstallPermission = false;
    private boolean syncInFlight = false;
    private ConnectivityManager.NetworkCallback networkCallback;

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
        createNotificationChannel();
        bindViews();

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
        }

        SharedPreferences preferences = getPreferences(0);
        pendingEntries = readArray(QUEUE_KEY, new JSONArray());
        historyEntries = readArray(HISTORY_KEY, new JSONArray());
        pendingPlots.addAll(preferences.getStringSet(PENDING_PLOTS_KEY, new HashSet<>()));
        appearance = preferences.getString("appearance", "light");

        loadCachedData();
        loadTechnicians();

        registerUpdateReceiver();
        registerNetworkCallback();
        installListeners();
        setStationAdapter(selectedStation);
        setTechnicianAdapter(preferences.getString("last_technician", ""));
        refreshQueueSummary();
        applyAppearance(appearance);
        fetchGoogleSheetData();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        "FastWiFi Technician Notifications",
                        NotificationManager.IMPORTANCE_DEFAULT
                );
                channel.setDescription("Notifications for app updates and Google Sheets sync success");
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void sendSystemNotification(String title, String message, Intent intent) {
        try {
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager == null) return;

            PendingIntent pendingIntent = PendingIntent.getActivity(
                    this,
                    (int) System.currentTimeMillis(),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.fastwifi_logo)
                    .setContentTitle(title)
                    .setContentText(message)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(message))
                    .setAutoCancel(true)
                    .setContentIntent(pendingIntent);

            manager.notify((int) System.currentTimeMillis(), builder.build());
        } catch (Exception ignored) {}
    }

    private void bindViews() {
        pageRoot = findViewById(R.id.pageRoot);
        messageInput = findViewById(R.id.messageInput);
        messageLayout = findViewById(R.id.messageInputLayout);
        stationSpinner = findViewById(R.id.stationSpinner);
        plotSpinner = findViewById(R.id.plotSpinner);
        technicianSpinner = findViewById(R.id.technicianSpinner);
        syncStatusCard = findViewById(R.id.syncStatusCard);
        messageStatus = findViewById(R.id.messageStatus);
        saveButton = findViewById(R.id.saveButton);
        syncButton = findViewById(R.id.syncButton);
    }

    private void installListeners() {
        findViewById(R.id.settingsButton).setOnClickListener(v -> showSettings());
        findViewById(R.id.pasteButton).setOnClickListener(v -> pasteFromClipboard());
        findViewById(R.id.addPlotButton).setOnClickListener(v -> promptNewPlot());
        findViewById(R.id.plotSearchButton).setOnClickListener(v -> promptUniversalPlotSearch());
        findViewById(R.id.addTechnicianButton).setOnClickListener(v -> promptNewTechnician());
        findViewById(R.id.technicianSearchButton).setOnClickListener(v -> promptSearchTechnician());
        findViewById(R.id.historyButton).setOnClickListener(v -> showRecentHistory());
        saveButton.setOnClickListener(v -> saveEntry());
        syncButton.setOnClickListener(v -> syncQueue());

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

    private void styleDialog(AlertDialog dialog, boolean bottomSheet) {
        try {
            boolean light = "light".equals(appearance);
            boolean amoled = "amoled".equals(appearance);
            int bg = light ? Color.WHITE : amoled ? Color.rgb(15, 15, 15) : Color.rgb(31, 32, 36);

            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(new ColorDrawable(bg));
                if (bottomSheet) {
                    dialog.getWindow().setGravity(Gravity.BOTTOM);
                    dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    dialog.getWindow().setWindowAnimations(android.R.style.Animation_InputMethod);
                }
            }
            Button pos = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (pos != null) pos.setTextColor(Color.parseColor("#007AFF"));
            Button neg = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            if (neg != null) neg.setTextColor(Color.parseColor("#007AFF"));
            Button neu = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (neu != null) neu.setTextColor(Color.parseColor("#007AFF"));
        } catch (Exception ignored) {}
    }

    private void showOneUiBottomSheet(String title, String message) {
        try {
            boolean light = "light".equals(appearance);
            boolean amoled = "amoled".equals(appearance);
            int bg = light ? Color.WHITE : amoled ? Color.rgb(15, 15, 15) : Color.rgb(31, 32, 36);
            int fg = light ? Color.rgb(22, 24, 28) : Color.WHITE;
            int secondary = light ? Color.rgb(110, 114, 120) : Color.rgb(180, 184, 190);

            View view = getLayoutInflater().inflate(R.layout.dialog_oneui_bottom_sheet, null);
            TextView titleView = view.findViewById(R.id.dialogTitle);
            TextView msgView = view.findViewById(R.id.dialogMessage);
            MaterialButton btn = view.findViewById(R.id.dialogButton);

            titleView.setText(title);
            titleView.setTextColor(fg);
            msgView.setText(message);
            msgView.setTextColor(secondary);
            btn.setTextColor(Color.WHITE);

            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setView(view)
                    .create();

            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(new ColorDrawable(bg));
                dialog.getWindow().setGravity(Gravity.BOTTOM);
                dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dialog.getWindow().setWindowAnimations(android.R.style.Animation_InputMethod);
            }

            btn.setOnClickListener(v -> dialog.dismiss());
            dialog.show();
        } catch (Exception e) {
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton("Done", null)
                    .create();
            dialog.setOnShowListener(d -> styleDialog(dialog, true));
            dialog.show();
        }
    }

    private void loadTechnicians() {
        technicians.clear();
        JSONArray arr = readArray(TECHNICIANS_KEY, new JSONArray());
        for (int i = 0; i < arr.length(); i++) {
            String name = arr.optString(i).trim();
            if (!name.isEmpty() && !containsIgnoreCase(technicians, name)) {
                technicians.add(name);
            }
        }
        if (technicians.isEmpty()) {
            technicians.add("apk test");
            technicians.add("Technician 1");
            saveTechnicians();
        }
    }

    private void saveTechnicians() {
        try {
            getPreferences(0).edit().putString(TECHNICIANS_KEY, new JSONArray(technicians).toString()).apply();
        } catch (Exception ignored) {}
    }

    private void setTechnicianAdapter(String keepSelected) {
        ArrayList<String> options = new ArrayList<>();
        options.add("Select technician");
        options.addAll(technicians);
        technicianSpinner.setAdapter(spinnerAdapter(options));
        int position = 0;
        if (!TextUtils.isEmpty(keepSelected)) {
            for (int i = 0; i < technicians.size(); i++) {
                if (technicians.get(i).equalsIgnoreCase(keepSelected)) position = i + 1;
            }
        }
        technicianSpinner.setSelection(position);
    }

    private void promptNewTechnician() {
        boolean light = "light".equals(appearance);
        int fg = light ? Color.rgb(22, 24, 28) : Color.WHITE;

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Technician full name");
        input.setTextColor(fg);
        input.setHintTextColor(light ? Color.GRAY : Color.LTGRAY);
        int pad = dp(16);
        input.setPadding(pad, dp(12), pad, dp(12));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Add Technician")
                .setMessage("Enter the name of the new technician:")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Add", (d, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty() && !containsIgnoreCase(technicians, name)) {
                        technicians.add(name);
                        saveTechnicians();
                        setTechnicianAdapter(name);
                        setStatus("Technician '" + name + "' added successfully.", false);
                    }
                })
                .create();
        dialog.setOnShowListener(d -> styleDialog(dialog, true));
        dialog.show();
    }

    private void promptSearchTechnician() {
        if (technicians.isEmpty()) {
            setStatus("No technicians available to search.", true);
            return;
        }
        boolean light = "light".equals(appearance);
        int bg = light ? Color.WHITE : "amoled".equals(appearance) ? Color.rgb(15, 15, 15) : Color.rgb(31, 32, 36);
        int fg = light ? Color.rgb(22, 24, 28) : Color.WHITE;

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Search Technician");

        final EditText input = new EditText(this);
        input.setHint("Type technician name…");
        input.setTextColor(fg);
        input.setHintTextColor(light ? Color.GRAY : Color.LTGRAY);
        int pad = dp(16);
        input.setPadding(pad, dp(12), pad, dp(12));

        final ListView list = new ListView(this);
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>(technicians));
        list.setAdapter(adapter);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(bg);
        layout.addView(input);
        layout.addView(list);
        builder.setView(layout);

        AlertDialog dialog = builder.setNegativeButton("Cancel", null).create();

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.getFilter().filter(s);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        list.setOnItemClickListener((parent, view, position, id) -> {
            String selected = adapter.getItem(position);
            if (selected != null) {
                setTechnicianAdapter(selected);
                setStatus("Selected technician: " + selected, false);
                dialog.dismiss();
            }
        });

        dialog.setOnShowListener(d -> styleDialog(dialog, true));
        dialog.show();
    }

    private void showRecentHistory() {
        if (historyEntries.length() == 0 && pendingEntries.length() == 0) {
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("Recent History")
                    .setMessage("No recent payment entries found yet.")
                    .setPositiveButton("OK", null)
                    .create();
            dialog.setOnShowListener(d -> styleDialog(dialog, true));
            dialog.show();
            return;
        }

        List<String> displayList = new ArrayList<>();
        try {
            JSONArray combined = new JSONArray();
            for (int i = 0; i < pendingEntries.length(); i++) combined.put(pendingEntries.getJSONObject(i));
            for (int i = 0; i < historyEntries.length(); i++) combined.put(historyEntries.getJSONObject(i));

            for (int i = combined.length() - 1; i >= 0; i--) {
                JSONObject obj = combined.getJSONObject(i);
                String time = obj.optString("timestamp", "Recent");
                String st = obj.optString("station", "");
                String pl = obj.optString("plot", obj.optString("plotName", ""));
                String tech = obj.optString("technician", obj.optString("enteredBy", ""));
                String msg = obj.optString("message", obj.optString("mpesaMessage", ""));
                displayList.add("[" + time + "]\nStation: " + st + " | Plot: " + pl + "\nTech: " + tech + "\nSMS: " + msg);
            }
        } catch (Exception ignored) {}

        CharSequence[] items = displayList.toArray(new CharSequence[0]);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Recent Entries History (" + items.length + ")")
                .setItems(items, null)
                .setPositiveButton("Close", null)
                .create();
        dialog.setOnShowListener(d -> styleDialog(dialog, true));
        dialog.show();
    }

    private void promptUniversalPlotSearch() {
        if (stationPlotsMap.isEmpty()) {
            setStatus("No stations or plots loaded yet. Sync with Google Sheets first.", true);
            return;
        }

        final List<PlotItem> allItems = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : stationPlotsMap.entrySet()) {
            String st = entry.getKey();
            for (String pl : entry.getValue()) {
                allItems.add(new PlotItem(st, pl));
            }
        }

        if (allItems.isEmpty()) {
            setStatus("No plots available to search.", true);
            return;
        }

        boolean light = "light".equals(appearance);
        int bg = light ? Color.WHITE : "amoled".equals(appearance) ? Color.rgb(15, 15, 15) : Color.rgb(31, 32, 36);
        int fg = light ? Color.rgb(22, 24, 28) : Color.WHITE;

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Search Plot (Auto-Selects Station)");

        final EditText input = new EditText(this);
        input.setHint("Type any plot or apartment name…");
        input.setTextColor(fg);
        input.setHintTextColor(light ? Color.GRAY : Color.LTGRAY);
        int pad = dp(16);
        input.setPadding(pad, dp(12), pad, dp(12));

        final ListView list = new ListView(this);
        final ArrayAdapter<PlotItem> adapter = new ArrayAdapter<PlotItem>(this, android.R.layout.simple_list_item_2, android.R.id.text1, allItems) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                TextView text1 = view.findViewById(android.R.id.text1);
                TextView text2 = view.findViewById(android.R.id.text2);
                PlotItem item = getItem(position);
                if (item != null) {
                    text1.setText(item.plot);
                    text1.setTextColor(fg);
                    text2.setText("Station: " + item.station);
                    text2.setTextColor(light ? Color.DKGRAY : Color.LTGRAY);
                }
                return view;
            }
        };
        list.setAdapter(adapter);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(bg);
        layout.addView(input);
        layout.addView(list);
        builder.setView(layout);

        AlertDialog dialog = builder.setNegativeButton("Cancel", null).create();

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.getFilter().filter(s);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        list.setOnItemClickListener((parent, view, position, id) -> {
            PlotItem selected = adapter.getItem(position);
            if (selected != null) {
                selectedStation = selected.station;
                setStationAdapter(selectedStation);
                updatePlotsForStation(selectedStation);
                setPlotAdapter(selected.plot);
                setStatus("Auto-selected station: " + selected.station + " -> Plot: " + selected.plot, false);
                dialog.dismiss();
            }
        });

        dialog.setOnShowListener(d -> styleDialog(dialog, true));
        dialog.show();
    }

    private static class PlotItem {
        final String station;
        final String plot;
        PlotItem(String station, String plot) {
            this.station = station;
            this.plot = plot;
        }
        @Override public String toString() {
            return plot + " (" + station + ")";
        }
    }

    private void registerUpdateReceiver() {
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(downloadReceiver, filter);
    }

    private void registerNetworkCallback() {
        if (Build.VERSION.SDK_INT >= 24) {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm != null) {
                networkCallback = new ConnectivityManager.NetworkCallback() {
                    @Override public void onAvailable(Network network) {
                        super.onAvailable(network);
                        runOnUiThread(() -> {
                            refreshQueueSummary();
                            if (pendingEntries.length() > 0) {
                                setStatus("Internet reconnected! Auto-syncing pending logs…", false);
                                showOneUiBottomSheet("Internet Restored", "Connection re-established. Automatically updating offline payment logs to Google Sheets.");
                                syncQueue();
                            } else {
                                fetchGoogleSheetData();
                            }
                        });
                    }
                    @Override public void onLost(Network network) {
                        super.onLost(network);
                        runOnUiThread(() -> {
                            refreshQueueSummary();
                            setStatus("Offline mode. Logs will update automatically once online.", true);
                        });
                    }
                };
                cm.registerDefaultNetworkCallback(networkCallback);
            }
        }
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
        boolean light = "light".equals(appearance);
        int fg = light ? Color.rgb(22, 24, 28) : Color.WHITE;

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Plot or apartment name");
        input.setTextColor(fg);
        input.setHintTextColor(light ? Color.GRAY : Color.LTGRAY);
        int pad = dp(16);
        input.setPadding(pad, dp(12), pad, dp(12));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Add New Plot / Apartment")
                .setMessage("Station: " + selectedStation)
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Add", (d, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        addPlot(name, selectedStation);
                    }
                })
                .create();
        dialog.setOnShowListener(d -> styleDialog(dialog, true));
        dialog.show();
    }

    private void addPlot(String name, String station) {
        if (name.isEmpty()) {
            setStatus("Enter a valid plot name.", true);
            return;
        }
        Set<String> set = stationPlotsMap.get(station);
        if (set == null) {
            set = new HashSet<>();
            stationPlotsMap.put(station, set);
        }
        set.add(name);
        saveCache();
        if (selectedStation.equals(station)) {
            updatePlotsForStation(station);
            setPlotAdapter(name);
        }
        setStatus("Plot added successfully under " + station + ".", false);
    }

    private void saveEntry() {
        String message = textOf(messageInput).trim();
        int techPos = technicianSpinner.getSelectedItemPosition();
        String technician = techPos <= 0 || techPos > technicians.size() ? "" : technicians.get(techPos - 1);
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
            setStatus("Select a technician name.", true);
            technicianSpinner.requestFocus();
            return;
        }

        getPreferences(0).edit().putString("last_technician", technician).apply();

        try {
            JSONObject item = new JSONObject();
            item.put("id", UUID.randomUUID().toString());
            item.put("createdAt", System.currentTimeMillis());
            item.put("timestamp", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date()));
            item.put("station", selectedStation);
            item.put("plotName", plot);
            item.put("plot", plot);
            item.put("addNewPlot", pendingPlots.contains(plotKey(selectedStation, plot)));
            item.put("enteredBy", technician);
            item.put("technician", technician);
            item.put("mpesaMessage", message);
            item.put("message", message);

            pendingEntries.put(item);
            persistQueue();
            messageInput.setText("");
            refreshQueueSummary();

            if (isOnline()) {
                setStatus("Sending payment to Google Sheets instantly…", false);
                syncQueue();
            } else {
                setStatus("Saved offline. Logs will update automatically once online.", true);
                showOneUiBottomSheet("Payment Saved Offline", "Device is offline. Payment saved securely and will upload to Google Sheets automatically when online.");
            }
        } catch (Exception e) {
            setStatus("Could not save payment entry.", true);
        }
    }

    private void syncQueue() {
        if (syncInFlight) return;
        if (pendingEntries.length() == 0) {
            setStatus("All payments are synced to Google Sheets.", false);
            refreshQueueSummary();
            return;
        }
        if (!isOnline()) {
            setStatus("Offline mode. Logs will update automatically once online.", true);
            return;
        }

        final JSONArray batch;
        try { batch = new JSONArray(pendingEntries.toString()); }
        catch (Exception e) { setStatus("Could not read saved payments.", true); return; }

        syncInFlight = true;
        syncButton.setEnabled(false);
        saveButton.setEnabled(false);
        setStatus("Fast-syncing " + batch.length() + " payment(s) to Google Sheets…", false);

        worker.execute(() -> {
            try {
                JSONObject request = new JSONObject();
                request.put("action", "submitTokens");
                request.put("entries", batch);

                JSONObject responseObj = null;
                Exception lastEx = null;

                try {
                    responseObj = AppsScriptClient.post(API_URL, request);
                } catch (Exception ex1) {
                    lastEx = ex1;
                    try {
                        request.put("action", "submitPayment");
                        responseObj = AppsScriptClient.post(API_URL, request);
                    } catch (Exception ex2) {
                        lastEx = ex2;
                        request.put("action", "addEntry");
                        responseObj = AppsScriptClient.post(API_URL, request);
                    }
                }

                if (responseObj == null) {
                    throw lastEx != null ? lastEx : new Exception("Apps Script connection failed.");
                }

                JSONObject response = responseObj.optJSONObject("data");
                if (response == null) response = responseObj;

                int saved = response.optInt("saved", batch.length());

                try {
                    for (int i = 0; i < batch.length(); i++) {
                        historyEntries.put(batch.getJSONObject(i));
                    }
                    getPreferences(0).edit().putString(HISTORY_KEY, historyEntries.toString()).apply();
                } catch (Exception ignored) {}

                runOnUiThread(() -> {
                    pendingEntries = new JSONArray();
                    getPreferences(0).edit().putString(QUEUE_KEY, "[]").apply();
                    syncInFlight = false;
                    syncButton.setEnabled(true);
                    saveButton.setEnabled(true);
                    refreshQueueSummary();
                    setStatus("Successfully synced " + saved + " payment(s) to Google Sheets!", false);
                    fetchGoogleSheetData();

                    // Adopting UpdateChecker & Update handling style using OneUI bottom sheet
                    showOneUiBottomSheet("Google Sheets Sync Success", "✅ Successfully parsed and logged " + saved + " payment(s) directly to your Google Sheet!");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    syncInFlight = false;
                    syncButton.setEnabled(true);
                    saveButton.setEnabled(true);
                    String err = messageOf(e);
                    setStatus("Sync error: " + err, true);
                    
                    showOneUiBottomSheet("Google Sheets Sync Failed", "Error: " + err + "\n\nYour logs are saved securely on device and will update automatically once online.");
                });
            }
        });
    }

    private void fetchGoogleSheetData() {
        if (!isOnline()) {
            setStatus("Offline mode. Logs will update automatically once online.", false);
            return;
        }
        worker.execute(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(SHEET_CSV_URL).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                int code = conn.getResponseCode();
                if (code >= 400) throw new Exception("Google Sheet CSV HTTP " + code);
                
                InputStream stream = conn.getInputStream();
                String csvText = readAll(stream);
                parseCsvAndCache(csvText);

                runOnUiThread(() -> {
                    setStationAdapter(selectedStation);
                    setStatus("Google Sheets data updated.", false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("Sheet sync: " + messageOf(e), true));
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

    private String plotKey(String station, String plot) {
        return station.trim().toLowerCase() + "\n" + plot.trim().toLowerCase();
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

    // Fully adopting UpdateChecker design pattern from FranklyCreative repository (manual on-demand check)
    private void checkForUpdate() {
        setStatus("Checking GitHub releases…", false);
        worker.execute(() -> {
            UpdateChecker.CheckResult result = UpdateChecker.fetchLatestRelease();
            runOnUiThread(() -> {
                if (result.error != null) {
                    setStatus("Update check failed: " + result.error, true);
                    showOneUiBottomSheet("Update Check Failed", result.error);
                    return;
                }
                try {
                    PackageInfo pkg = getPackageManager().getPackageInfo(getPackageName(), 0);
                    String current = pkg.versionName;
                    UpdateChecker.ReleaseInfo release = result.info;
                    if (release == null) {
                        showOneUiBottomSheet("No Releases", "No public GitHub release found.");
                        return;
                    }
                    boolean newer = UpdateChecker.isNewer(current, release.tagName);
                    if (!newer) {
                        showOneUiBottomSheet("You're Up to Date", "Installed version matches the latest release.\n\nInstalled: " + current + "\nLatest Release: " + release.tagName + "\n\nVisit releases page to view all versions.");
                    } else {
                        AlertDialog dialog = new AlertDialog.Builder(this)
                                .setTitle("Update Available (" + release.tagName + ")")
                                .setMessage("Version " + release.tagName + " is available.\n\nCurrent: " + current + "\nLatest: " + release.tagName + "\n\n" + release.notes)
                                .setNegativeButton("Later", null)
                                .setNeutralButton("Release Page", (d, w) -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl))))
                                .setPositiveButton("Download", (d, w) -> downloadUpdate(release.apkDownloadUrl, release.tagName))
                                .create();
                        dialog.setOnShowListener(d -> styleDialog(dialog, true));
                        dialog.show();
                    }
                } catch (Exception e) {
                    setStatus("Update check error: " + messageOf(e), true);
                }
            });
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
            if (address == null || address.trim().isEmpty()) {
                showOneUiBottomSheet("Download Error", "APK download link is empty or missing in GitHub release assets.");
                return;
            }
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
            showOneUiBottomSheet("Downloading Update", "Download started in background for version " + version + ".");
        } catch (Exception e) {
            setStatus("Download failed: " + messageOf(e), true);
            showOneUiBottomSheet("Download Failed", messageOf(e));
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
            setStatus("Could not open installer: " + messageOf(e), true);
        } finally {
            cursor.close();
        }
    }

    private void openInstaller(DownloadManager manager, long id) {
        Uri apkUri = null;
        try {
            Uri fileUri = manager.getUriForDownloadedFile(id);
            if (fileUri != null && fileUri.getPath() != null) {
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

    private String readAll(InputStream stream) throws Exception {
        StringBuilder text = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) text.append(line).append("\n");
        }
        return text.toString();
    }

    private int compareVersions(String first, String second) {
        return UpdateChecker.compareVersions(first, second);
    }

    private long parseVersionPart(String value) {
        try { return Long.parseLong(value); } catch (Exception e) { return 0; }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void persistQueue() {
        getPreferences(0).edit().putString(QUEUE_KEY, pendingEntries.toString()).apply();
    }

    private void refreshQueueSummary() {
        if (syncStatusCard != null) {
            TextView title = syncStatusCard.findViewById(R.id.syncStatusTitle);
            TextView summary = syncStatusCard.findViewById(R.id.syncStatusSummary);
            if (title != null) title.setText(isOnline() ? "Sheets Connected" : "Offline Mode");
            if (summary != null) summary.setText("Pending payments to send: " + pendingEntries.length());
        }
        if (syncButton != null) {
            syncButton.setText(pendingEntries.length() == 0 ? "Sync with Google Sheets" : "Sync " + pendingEntries.length() + " Pending Payment(s)");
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
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Settings")
                .setItems(options, (d, which) -> {
                    if (which == 3) checkForUpdate();
                    else applyAppearance(which == 0 ? "light" : which == 1 ? "dark" : "amoled");
                })
                .setNegativeButton("Close", null)
                .create();
        dialog.setOnShowListener(d -> styleDialog(dialog, true));
        dialog.show();
    }

    private void applyAppearance(String mode) {
        appearance = mode;
        getPreferences(0).edit().putString("appearance", mode).apply();
        boolean light = "light".equals(mode);
        int background = light ? Color.rgb(246, 246, 248) : "amoled".equals(mode) ? Color.BLACK : Color.rgb(18, 19, 22);
        int card = light ? Color.WHITE : "amoled".equals(mode) ? Color.rgb(12, 12, 12) : Color.rgb(31, 32, 36);
        int foreground = light ? Color.rgb(22, 24, 28) : Color.WHITE;
        int secondary = light ? Color.rgb(110, 114, 120) : Color.rgb(180, 184, 190);

        if (pageRoot != null) {
            pageRoot.setBackgroundColor(background);
            MaterialCardView paymentCard = findViewById(R.id.paymentCard);
            MaterialCardView syncCard = findViewById(R.id.syncStatusCard);
            if (paymentCard != null) paymentCard.setCardBackgroundColor(card);
            if (syncCard != null) syncCard.setCardBackgroundColor(card);
            setTextColors(pageRoot, foreground, secondary);
            saveButton.setTextColor(Color.WHITE);
            getWindow().setStatusBarColor(background);
            getWindow().setNavigationBarColor(background);
            getWindow().getDecorView().setSystemUiVisibility(light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        }
    }

    private void setTextColors(View view, int fg, int secondary) {
        if (view instanceof EditText) {
            ((EditText) view).setTextColor(fg);
            ((EditText) view).setHintTextColor(secondary);
            return;
        }
        if (view instanceof TextView && view != messageStatus) {
            ((TextView) view).setTextColor(fg);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                setTextColors(group.getChildAt(i), fg, secondary);
            }
        }
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(downloadReceiver); } catch (Exception ignored) { }
        if (networkCallback != null && Build.VERSION.SDK_INT >= 24) {
            try {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {}
        }
        worker.shutdown();
        super.onDestroy();
    }
}
