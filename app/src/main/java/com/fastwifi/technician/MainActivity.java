package com.fastwifi.technician;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    // Existing Apps Script deployment. Update this if you later redeploy under a new URL.
    private static final String API_URL = "https://script.google.com/macros/s/AKfycbxRRXxMqpglzY0tDfS61t6QYLU-QY0E3-LN5rTLskXfaFvqy90jsWXto4yxiBQj5w/exec";
    private static final String PREFS = "fastwifi_mobile";
    private static final String QUEUE = "pending_entries";
    private static final String STATIONS = "station_cache";
    private static final String PLOTS = "plot_cache";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Spinner stationSpinner, plotSpinner;
    private EditText smsInput, nameInput;
    private TextView status, queuedLabel;
    private LinearLayout root;
    private JSONArray pending = new JSONArray();
    private ArrayList<String> stations = new ArrayList<>();
    private ArrayList<String> plots = new ArrayList<>();
    private String selectedStation = "";
    private String theme = "light";
    private boolean pendingNewPlot = false;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        pending = readArray(QUEUE, new JSONArray());
        stations = toList(readArray(STATIONS, new JSONArray()));
        buildScreen();
        loadStations();
        updateQueueLabel();
    }

    private void buildScreen() {
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(18), dp(20), dp(28));
        scroll.addView(root);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_kplc_power);
        logo.setContentDescription("Electricity service icon");
        root.addView(logo, new LinearLayout.LayoutParams(dp(56), dp(56)));

        TextView title = new TextView(this);
        title.setText("M-Pesa Log");
        title.setTextSize(30);
        title.setTextColor(Color.rgb(23, 25, 28));
        title.setTypeface(null, 1);
        root.addView(title);
        TextView subtitle = new TextView(this);
        subtitle.setText("Save payment records. Entries sync when you’re online.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.GRAY);
        root.addView(subtitle);

        status = new TextView(this);
        status.setText("Checking connection…");
        status.setPadding(0, dp(16), 0, dp(12));
        root.addView(status);
        queuedLabel = new TextView(this);
        root.addView(queuedLabel);

        label("M-Pesa message");
        smsInput = new EditText(this);
        smsInput.setHint("Paste the complete M-Pesa confirmation SMS");
        smsInput.setMinLines(4);
        smsInput.setGravity(Gravity.TOP);
        smsInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        root.addView(smsInput, fullWidth());

        label("Station");
        stationSpinner = new Spinner(this);
        root.addView(stationSpinner, fullWidth());
        label("Registered plot / apartment");
        plotSpinner = new Spinner(this);
        root.addView(plotSpinner, fullWidth());
        Button addPlot = button("＋ Add new installation");
        root.addView(addPlot, fullWidth());
        addPlot.setOnClickListener(v -> promptNewPlot());

        label("Entered by");
        nameInput = new EditText(this);
        nameInput.setHint("Technician name");
        nameInput.setSingleLine(true);
        root.addView(nameInput, fullWidth());

        Button save = button("Save M-Pesa entry");
        root.addView(save, fullWidth());
        save.setOnClickListener(v -> saveEntry());
        Button sync = button("Sync pending entries");
        root.addView(sync, fullWidth());
        sync.setOnClickListener(v -> syncQueue());

        label("Appearance");
        LinearLayout themes = new LinearLayout(this);
        for (String t : new String[]{"Light", "Dark", "AMOLED"}) {
            Button b = button(t);
            themes.addView(b, new LinearLayout.LayoutParams(0, dp(48), 1));
            b.setOnClickListener(v -> applyTheme(t.toLowerCase()));
        }
        root.addView(themes);
        applyTheme(theme);
        setContentView(scroll);
    }

    private void promptNewPlot() {
        if (selectedStation.isEmpty()) {
            say("Choose a station first.", true);
            return;
        }
        EditText input = new EditText(this);
        input.setHint("New plot / apartment name");
        new AlertDialog.Builder(this).setTitle("Add installation under " + selectedStation)
                .setView(input).setNegativeButton("Cancel", null)
                .setPositiveButton("Add", (d, w) -> {
                    String plot = input.getText().toString().trim();
                    if (plot.isEmpty()) {
                        say("Enter the installation name.", true);
                        return;
                    }
                    if (!isOnline()) {
                        if (!plots.contains(plot)) plots.add(plot);
                        pendingNewPlot = true;
                        setPlotAdapter();
                        say("Offline. This installation will register when its payment entry syncs.", false);
                        return;
                    }
                    JSONObject req = new JSONObject();
                    try {
                        req.put("action", "addPlot");
                        req.put("station", selectedStation);
                        req.put("plotName", plot);
                        req.put("enteredBy", nameInput.getText().toString().trim());
                    } catch (Exception ignored) {
                    }
                    worker.execute(() -> {
                        try {
                            JSONArray list = new JSONArray(api(req).getJSONArray("data").toString());
                            runOnUiThread(() -> {
                                plots = toList(list);
                                pendingNewPlot = false;
                                setPlotAdapter();
                                selectPlot(plot);
                                say("Plot registered under " + selectedStation + ".", false);
                            });
                        } catch (Exception ex) {
                            runOnUiThread(() -> {
                                if (!plots.contains(plot)) plots.add(plot);
                                pendingNewPlot = true;
                                setPlotAdapter();
                                selectPlot(plot);
                                say("Could not reach the server. Plot will register when you save and sync an entry.", true);
                            });
                        }
                    });
                }).show();
    }

    private void saveEntry() {
        String message = smsInput.getText().toString().trim();
        String tech = nameInput.getText().toString().trim();
        Object plotObj = plotSpinner.getSelectedItem();
        String plot = plotObj == null ? "" : plotObj.toString();
        if (message.isEmpty()) {
            say("Paste the full M-Pesa message.", true);
            return;
        }
        if (selectedStation.isEmpty()) {
            say("Choose a station.", true);
            return;
        }
        if (plot.isEmpty()) {
            say("Choose or add a plot.", true);
            return;
        }
        if (tech.isEmpty()) {
            say("Enter the technician name.", true);
            return;
        }
        try {
            JSONObject item = new JSONObject();
            item.put("id", UUID.randomUUID().toString());
            item.put("createdAt", System.currentTimeMillis());
            item.put("station", selectedStation);
            item.put("plotName", plot);
            item.put("addNewPlot", pendingNewPlot);
            item.put("enteredBy", tech);
            item.put("mpesaMessage", message);
            pending.put(item);
            getPreferences(0).edit().putString(QUEUE, pending.toString()).apply();
            smsInput.setText("");
            updateQueueLabel();
            say("Saved on this device. Syncing…", false);
            if (isOnline()) syncQueue();
            else say("Saved offline. It will sync when you’re online.", false);
        } catch (Exception ex) {
            say("Could not save this entry on the phone.", true);
        }
    }

    private void syncQueue() {
        if (pending.length() == 0) {
            say("Everything is synced.", false);
            return;
        }
        if (!isOnline()) {
            say("Offline. Entries remain saved on this phone.", true);
            return;
        }
        try {
            final JSONArray batch;
            try {
                batch = new JSONArray(pending.toString());
            } catch (Exception ex) {
                say("Could not read the saved entries on this phone.", true);
                return;
            }
            JSONObject req = new JSONObject();
            req.put("action", "submitTokens");
            req.put("entries", batch);
            status.setText("Syncing " + batch.length() + " entr(y/ies)…");
            worker.execute(() -> {
                try {
                    JSONObject result = api(req).getJSONObject("data");
                    int saved = result.optInt("saved", 0), duplicates = result.optInt("duplicates", 0);
                    pending = new JSONArray();
                    getPreferences(0).edit().putString(QUEUE, "[]").apply();
                    runOnUiThread(() -> {
                        updateQueueLabel();
                        say("Sync complete: " + saved + " saved, " + duplicates + " already synced.", false);
                    });
                } catch (Exception ex) {
                    runOnUiThread(() -> say("Sync failed. Entries are still saved on this phone: " + ex.getMessage(), true));
                }
            });
        } catch (Exception ex) {
            say("Could not prepare sync batch.", true);
        }
    }

    private JSONObject api(JSONObject request) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(API_URL).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        byte[] data = request.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = c.getOutputStream()) {
            os.write(data);
        }
        int code = c.getResponseCode();
        BufferedReader reader = new BufferedReader(new InputStreamReader(code >= 400 ? c.getErrorStream() : c.getInputStream(), StandardCharsets.UTF_8));
        StringBuilder body = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) body.append(line);
        reader.close();
        c.disconnect();
        JSONObject response = new JSONObject(body.toString());
        if (!response.optBoolean("ok", false))
            throw new Exception(response.optString("error", "Server error"));
        return response;
    }

    private void loadStations() {
        if (!isOnline()) {
            setStationsAdapter();
            say("Offline. Using saved station list.", false);
            return;
        }
        JSONObject req = new JSONObject();
        try {
            req.put("action", "getStations");
        } catch (Exception ignored) {
        }
        worker.execute(() -> {
            try {
                JSONArray data = api(req).getJSONArray("data");
                stations = toList(data);
                getPreferences(0).edit().putString(STATIONS, data.toString()).apply();
                runOnUiThread(this::setStationsAdapter);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    setStationsAdapter();
                    say("Could not load stations. Check Apps Script API deployment.", true);
                });
            }
        });
    }

    private void setStationsAdapter() {
        ArrayList<String> list = new ArrayList<>();
        list.add("Select a station");
        list.addAll(stations);
        stationSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, list));
        stationSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }

            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                selectedStation = pos == 0 ? "" : stations.get(pos - 1);
                loadPlots(selectedStation);
            }
        });
    }

    private void loadPlots(String station) {
        plots.clear();
        setPlotAdapter();
        if (station.isEmpty()) return;
        JSONObject cache = readObject(PLOTS, new JSONObject());
        JSONArray cached = cache.optJSONArray(station);
        if (cached != null) plots = toList(cached);
        setPlotAdapter();
        if (!isOnline()) return;
        JSONObject req = new JSONObject();
        try {
            req.put("action", "getPlots");
            req.put("station", station);
        } catch (Exception ignored) {
        }
        worker.execute(() -> {
            try {
                JSONArray data = api(req).getJSONArray("data");
                JSONObject c = readObject(PLOTS, new JSONObject());
                c.put(station, data);
                getPreferences(0).edit().putString(PLOTS, c.toString()).apply();
                runOnUiThread(() -> {
                    if (selectedStation.equals(station)) {
                        plots = toList(data);
                        setPlotAdapter();
                    }
                });
            } catch (Exception ignored) {
            }
        });
    }

    private void setPlotAdapter() {
        ArrayList<String> list = new ArrayList<>();
        list.add(plots.isEmpty() ? "No plots yet — add installation" : "Select a plot");
        list.addAll(plots);
        plotSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, list));
    }

    private void selectPlot(String name) {
        for (int i = 0; i < plots.size(); i++)
            if (plots.get(i).equalsIgnoreCase(name)) {
                plotSpinner.setSelection(i + 1);
                break;
            }
    }

    private JSONArray readArray(String key, JSONArray fallback) {
        try {
            return new JSONArray(getPreferences(0).getString(key, fallback.toString()));
        } catch (Exception e) {
            return fallback;
        }
    }

    private JSONObject readObject(String key, JSONObject fallback) {
        try {
            return new JSONObject(getPreferences(0).getString(key, fallback.toString()));
        } catch (Exception e) {
            return fallback;
        }
    }

    private ArrayList<String> toList(JSONArray a) {
        ArrayList<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i).trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }

    private void updateQueueLabel() {
        if (queuedLabel != null) queuedLabel.setText("Waiting to sync: " + pending.length());
    }

    private boolean isOnline() {
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        android.net.NetworkInfo n = cm.getActiveNetworkInfo();
        return n != null && n.isConnected();
    }

    private void say(String text, boolean error) {
        status.setText(text);
        status.setTextColor(error ? Color.rgb(190, 45, 45) : Color.rgb(22, 132, 73));
    }

    private void applyTheme(String t) {
        theme = t;
        if (root == null) return;
        int bg = t.equals("amoled") ? Color.BLACK : t.equals("dark") ? Color.rgb(23, 25, 28) : Color.rgb(244, 245, 247);
        int fg = t.equals("light") ? Color.rgb(23, 25, 28) : Color.WHITE;
        root.setBackgroundColor(bg);
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (v instanceof TextView) ((TextView) v).setTextColor(fg);
        }
    }

    private void label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setTypeface(null, 1);
        t.setPadding(0, dp(16), 0, dp(5));
        root.addView(t);
    }

    private Button button(String text) {
        Button b = new Button(this);
        b.setText(text);
        return b;
    }

    private LinearLayout.LayoutParams fullWidth() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private int dp(int n) {
        return (int) (n * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
