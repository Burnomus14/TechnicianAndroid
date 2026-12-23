package com.fastwifi.technician;

import android.Manifest;
import android.app.AlertDialog;
import android.app.Dialog;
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
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.inputmethod.InputMethodManager;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** FastWiFi Technician Portal: Full One UI 10 Redesign (Payments, Date-Grouped History, Real M-Pesa Code, All Dialogs & Themes). */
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
    private static final long AUTO_UPDATE_CHECK_INTERVAL_MILLIS = 24L * 60 * 60 * 1000;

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
    private LinearLayout paymentsPageContainer;
    private LinearLayout historyPageContainer;
    private LinearLayout settingsPageContainer;
    private LinearLayout historyListContainer;
    private TextView navPayments;
    private TextView navHistory;
    private TextView navSettings;
    private MaterialCardView bottomNavigation;
    private String selectedStation = "";
    private String appearance = "light";
    private long updateDownloadId = -1;
    private boolean waitingForInstallPermission = false;
    private boolean syncInFlight = false;
    private boolean updateCheckInFlight = false;
    private boolean updatingAlertSwitch = false;
    private ConnectivityManager.NetworkCallback networkCallback;
    private AlertDialog updateProgressDialog;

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
        applyHeaderInsets();
        applySettingsHeaderInsets();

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
        maybeCheckForUpdateAutomatically();
        fetchGoogleSheetData();
    }

    private void applyHeaderInsets() {
        View header = findViewById(R.id.headerContent);
        if (header == null) return;
        int baseTopPadding = header.getPaddingTop();
        ViewCompat.setOnApplyWindowInsetsListener(header, (view, insets) -> {
            int statusBarInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
            view.setPadding(view.getPaddingLeft(), baseTopPadding + statusBarInset,
                    view.getPaddingRight(), view.getPaddingBottom());
            return insets;
        });
        ViewCompat.requestApplyInsets(header);
    }

    private void applySettingsHeaderInsets() {
        if (pageRoot == null) return;
        TextView settingsTitle = findViewById(R.id.settingsPageTitle);
        if (settingsTitle == null) return;
        int baseTopPadding = settingsTitle.getPaddingTop();
        ViewCompat.setOnApplyWindowInsetsListener(pageRoot, (view, insets) -> {
            int statusBarInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
            settingsTitle.setPadding(settingsTitle.getPaddingLeft(), baseTopPadding + statusBarInset,
                    settingsTitle.getPaddingRight(), settingsTitle.getPaddingBottom());
            return insets;
        });
        ViewCompat.requestApplyInsets(pageRoot);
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
        paymentsPageContainer = findViewById(R.id.paymentsPageContainer);
        historyPageContainer = findViewById(R.id.historyPageContainer);
        settingsPageContainer = findViewById(R.id.settingsPageContainer);
        historyListContainer = findViewById(R.id.historyListContainer);
        navPayments = findViewById(R.id.navPayments);
        navHistory = findViewById(R.id.navHistory);
        navSettings = findViewById(R.id.navSettings);
        bottomNavigation = findViewById(R.id.bottomNavigation);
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
        findViewById(R.id.settingsButton).setOnClickListener(v -> showFloatingPage("settings"));
        findViewById(R.id.pasteButton).setOnClickListener(v -> pasteFromClipboard());
        findViewById(R.id.addPlotButton).setOnClickListener(v -> promptNewPlot());
        findViewById(R.id.plotSearchButton).setOnClickListener(v -> promptUniversalPlotSearch());
        findViewById(R.id.addTechnicianButton).setOnClickListener(v -> promptNewTechnician());
        findViewById(R.id.technicianSearchButton).setOnClickListener(v -> promptSearchTechnician());
        findViewById(R.id.historyButton).setOnClickListener(v -> showFloatingPage("history"));
        navPayments.setOnClickListener(v -> showFloatingPage("payments"));
        navHistory.setOnClickListener(v -> showFloatingPage("history"));
        navSettings.setOnClickListener(v -> showFloatingPage("settings"));
        findViewById(R.id.settingsAppearanceButton).setOnClickListener(v -> showAppearanceSelector());
        MaterialSwitch alertSwitch = findViewById(R.id.settingsAlertSwitch);
        if (alertSwitch != null) {
            alertSwitch.setTextOn("");
            alertSwitch.setTextOff("");
            alertSwitch.setShowText(false);
        }
        alertSwitch.setOnCheckedChangeListener((button, enabled) -> {
            if (updatingAlertSwitch) return;
            getPreferences(0).edit().putBoolean("auto_update_alerts", enabled).apply();
            setStatus("Automatic update alerts are " + (enabled ? "on." : "off."), false);
        });
        findViewById(R.id.settingsAlertRow).setOnClickListener(
                v -> alertSwitch.setChecked(!alertSwitch.isChecked()));
        findViewById(R.id.settingsUpdateButton).setOnClickListener(v -> checkForUpdate());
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
        int surface = dialogSurfaceColor();
        int foreground = dialogForegroundColor();
        int secondary = dialogSecondaryColor();
        int accent = getColor(R.color.oneui_accent);

        Window window = dialog.getWindow();
        if (window != null) {
            GradientDrawable card = new GradientDrawable();
            card.setColor(surface);
            card.setCornerRadius(dp(28));
            card.setStroke(dp(1), dialogBorderColor());
            window.setBackgroundDrawable(new InsetDrawable(card, dp(16), dp(8), dp(16), dp(24)));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setWindowAnimations(R.style.OneUiFloatingDialogAnimation);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.dimAmount = 0.48f;
            window.setAttributes(attributes);
            applyDialogTheme(window.getDecorView(), surface, foreground, secondary);
        }

        styleDialogAction(dialog.getButton(AlertDialog.BUTTON_POSITIVE), true, accent, surface);
        styleDialogAction(dialog.getButton(AlertDialog.BUTTON_NEGATIVE), false, accent, surface);
        styleDialogAction(dialog.getButton(AlertDialog.BUTTON_NEUTRAL), false, accent, surface);
    }

    private void applyDialogTheme(View view, int surface, int foreground, int secondary) {
        if (view instanceof EditText) {
            EditText editText = (EditText) view;
            editText.setTextColor(foreground);
            editText.setHintTextColor(secondary);
        } else if (view instanceof Button) {
            ((Button) view).setTextColor(getColor(R.color.oneui_accent));
        } else if (view instanceof TextView) {
            ((TextView) view).setTextColor(view.getId() == android.R.id.message ? secondary : foreground);
        }
        if (view instanceof ListView) view.setBackgroundColor(surface);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyDialogTheme(group.getChildAt(i), surface, foreground, secondary);
            }
        }
    }

    private void styleDialogAction(Button button, boolean primary, int accent, int surface) {
        if (button == null) return;
        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(dp(24));
        pill.setColor(primary ? accent : surface);
        if (!primary) pill.setStroke(dp(1), dialogBorderColor());
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setCornerRadius(dp(24));
        mask.setColor(Color.WHITE);
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(Color.argb(36, 0, 122, 255)), pill, mask));
        button.setTextColor(primary ? Color.WHITE : accent);
        button.setMinHeight(dp(44));
        button.setPadding(dp(18), 0, dp(18), 0);
    }

    private int dialogSurfaceColor() {
        if ("light".equals(appearance)) return Color.WHITE;
        if ("amoled".equals(appearance)) return Color.rgb(24, 24, 24);
        return Color.rgb(37, 38, 42);
    }

    private int dialogForegroundColor() {
        return "light".equals(appearance) ? Color.rgb(24, 26, 31) : Color.rgb(248, 248, 250);
    }

    private int dialogSecondaryColor() {
        return "light".equals(appearance) ? Color.rgb(105, 110, 118) : Color.rgb(185, 188, 195);
    }

    private int dialogBorderColor() {
        if ("light".equals(appearance)) return Color.rgb(226, 228, 233);
        return Color.rgb(48, 49, 53);
    }

    private void showOneUiBottomSheet(String title, String message) {
        View view = getLayoutInflater().inflate(R.layout.dialog_oneui_bottom_sheet, null);
        TextView titleView = view.findViewById(R.id.dialogTitle);
        TextView msgView = view.findViewById(R.id.dialogMessage);
        MaterialButton btn = view.findViewById(R.id.dialogButton);
        View dragHandle = view.findViewById(R.id.dialogDragHandle);

        titleView.setText(title);
        titleView.setTextColor(dialogForegroundColor());
        msgView.setText(message);
        msgView.setTextColor(dialogSecondaryColor());
        btn.setTextColor(Color.WHITE);
        btn.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.oneui_accent)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(view)
                .create();
        btn.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnShowListener(d -> {
            styleDialog(dialog, true);
            titleView.setTextColor(dialogForegroundColor());
            msgView.setTextColor(dialogSecondaryColor());
            btn.setTextColor(Color.WHITE);
            GradientDrawable handle = new GradientDrawable();
            handle.setColor(dialogBorderColor());
            handle.setCornerRadius(dp(2));
            dragHandle.setBackground(handle);
        });
        dialog.show();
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
        SearchDialogViews search = createOneUiSearchDialog(
                "Search Technician", "Search technicians...", "No technicians match your search.");
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, 0, new ArrayList<>(technicians)) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                return bindSearchResultRow(convertView, parent, getItem(position), null);
            }
        };
        search.results.setAdapter(adapter);

        search.input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.getFilter().filter(s);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        search.results.setOnItemClickListener((parent, view, position, id) -> {
            String selected = adapter.getItem(position);
            if (selected != null) {
                setTechnicianAdapter(selected);
                setStatus("Selected technician: " + selected, false);
                search.dialog.dismiss();
            }
        });

        showOneUiSearchDialog(search);
    }

    private SearchDialogViews createOneUiSearchDialog(String title, String hint, String emptyMessage) {
        Dialog dialog = new Dialog(this);
        View root = getLayoutInflater().inflate(R.layout.dialog_oneui_search, null, false);
        dialog.setContentView(root);

        TextView titleView = root.findViewById(R.id.searchTitle);
        TextView sectionLabel = root.findViewById(R.id.searchSectionLabel);
        TextView emptyView = root.findViewById(R.id.searchEmptyState);
        EditText input = root.findViewById(R.id.searchInput);
        ImageView searchIcon = root.findViewById(R.id.searchIcon);
        ImageButton closeButton = root.findViewById(R.id.searchCloseButton);
        ImageButton clearButton = root.findViewById(R.id.searchClearButton);
        LinearLayout searchField = root.findViewById(R.id.searchField);
        MaterialCardView resultsCard = root.findViewById(R.id.searchResultsCard);
        ListView results = root.findViewById(R.id.searchResultsList);

        int background = searchScreenBackgroundColor();
        int foreground = dialogForegroundColor();
        int secondary = dialogSecondaryColor();
        root.setBackgroundColor(background);
        titleView.setText(title);
        titleView.setTextColor(foreground);
        sectionLabel.setTextColor(secondary);
        emptyView.setText(emptyMessage);
        emptyView.setTextColor(secondary);
        input.setHint(hint);
        input.setTextColor(foreground);
        input.setHintTextColor(secondary);
        setSearchIconTint(searchIcon, secondary);
        setSearchIconTint(closeButton, foreground);
        setSearchIconTint(clearButton, secondary);

        GradientDrawable pill = new GradientDrawable();
        pill.setColor(searchInputSurfaceColor());
        pill.setCornerRadius(dp(999));
        pill.setStroke(dp(1), searchBorderColor());
        searchField.setBackground(pill);

        resultsCard.setCardBackgroundColor(searchResultsSurfaceColor());
        resultsCard.setStrokeColor(searchBorderColor());
        resultsCard.setStrokeWidth(dp(1));
        resultsCard.setRadius(dp(26));
        resultsCard.setCardElevation(dp(2));
        results.setBackgroundColor(Color.TRANSPARENT);
        results.setSelector(new ColorDrawable(Color.TRANSPARENT));
        results.setDivider(new InsetDrawable(
                new ColorDrawable(searchDividerColor()), dp(18), 0, dp(18), 0));
        results.setDividerHeight(dp(1));
        results.setEmptyView(emptyView);

        closeButton.setOnClickListener(v -> dialog.dismiss());
        clearButton.setOnClickListener(v -> {
            input.setText("");
            input.requestFocus();
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                clearButton.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        applySearchWindowInsets(dialog, root);
        dialog.setCanceledOnTouchOutside(false);
        input.requestFocus();
        return new SearchDialogViews(dialog, input, results);
    }

    private void applySearchWindowInsets(Dialog dialog, View root) {
        Window window = dialog.getWindow();
        if (window == null) return;
        boolean light = "light".equals(appearance);
        int background = searchScreenBackgroundColor();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(background);
        window.setNavigationBarColor(background);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.getDecorView().setSystemUiVisibility(light
                ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                : 0);

        int baseLeft = root.getPaddingLeft();
        int baseTop = root.getPaddingTop();
        int baseRight = root.getPaddingRight();
        int baseBottom = root.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(baseLeft + safe.left, baseTop + safe.top,
                    baseRight + safe.right, baseBottom + Math.max(safe.bottom, ime.bottom));
            return insets;
        });
    }

    private void showOneUiSearchDialog(SearchDialogViews search) {
        search.dialog.show();
        Window window = search.dialog.getWindow();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        ViewCompat.requestApplyInsets(search.dialog.findViewById(R.id.searchDialogRoot));
        search.input.requestFocus();
        search.input.post(() -> {
            InputMethodManager keyboard =
                    (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(search.input, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void setSearchIconTint(ImageView image, int color) {
        Drawable drawable = image.getDrawable();
        if (drawable == null) return;
        Drawable tinted = DrawableCompat.wrap(drawable).mutate();
        DrawableCompat.setTint(tinted, color);
        image.setImageDrawable(tinted);
    }

    private View bindSearchResultRow(View convertView, ViewGroup parent, String title, String subtitle) {
        View row = convertView == null
                ? getLayoutInflater().inflate(R.layout.row_oneui_search_result, parent, false)
                : convertView;
        TextView titleView = row.findViewById(R.id.searchResultTitle);
        TextView subtitleView = row.findViewById(R.id.searchResultSubtitle);
        TextView chevronView = row.findViewById(R.id.searchResultChevron);
        titleView.setText(title == null ? "" : title);
        titleView.setTextColor(dialogForegroundColor());
        if (TextUtils.isEmpty(subtitle)) {
            subtitleView.setVisibility(View.GONE);
        } else {
            subtitleView.setText(subtitle);
            subtitleView.setTextColor(dialogSecondaryColor());
            subtitleView.setVisibility(View.VISIBLE);
        }
        chevronView.setTextColor(dialogSecondaryColor());
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(Color.argb(30, 0, 122, 255)),
                new ColorDrawable(Color.TRANSPARENT), mask));
        return row;
    }

    private int searchScreenBackgroundColor() {
        if ("light".equals(appearance)) return Color.rgb(246, 246, 248);
        return "amoled".equals(appearance) ? Color.BLACK : Color.rgb(18, 19, 22);
    }

    private int searchInputSurfaceColor() {
        if ("light".equals(appearance)) return Color.rgb(240, 241, 244);
        return Color.rgb(22, 22, 24);
    }

    private int searchResultsSurfaceColor() {
        if ("light".equals(appearance)) return Color.WHITE;
        return "amoled".equals(appearance) ? Color.rgb(20, 20, 22) : Color.rgb(31, 32, 36);
    }

    private int searchBorderColor() {
        if ("light".equals(appearance)) return Color.rgb(226, 228, 233);
        return "amoled".equals(appearance) ? Color.rgb(44, 44, 46) : Color.rgb(48, 49, 53);
    }

    private int searchDividerColor() {
        if ("light".equals(appearance)) return Color.rgb(229, 230, 234);
        return "amoled".equals(appearance) ? Color.rgb(38, 38, 40) : Color.rgb(48, 49, 53);
    }

    private static String extractMpesaCode(String sms) {
        if (sms == null || sms.trim().isEmpty()) return "M-Pesa";
        // Extract real M-Pesa code from the beginning of the SMS (e.g. 10 uppercase alphanumeric characters like QGH2X7K9LP)
        Matcher m = Pattern.compile("^\\s*([A-Z0-9]{10})\\b|\\b([A-Z0-9]{10})\\b").matcher(sms);
        if (m.find()) {
            return m.group(1) != null ? m.group(1) : m.group(2);
        }
        return "M-Pesa";
    }

    private static String extractAmount(String sms) {
        if (sms == null) return "Ksh 0";
        Matcher m = Pattern.compile("(?:Ksh|KES)\\s*([0-9,.]+)", Pattern.CASE_INSENSITIVE).matcher(sms);
        if (m.find()) return "Ksh " + m.group(1);
        return "Paid";
    }

    private void showFloatingPage(String page) {
        boolean payments = "payments".equals(page);
        boolean history = "history".equals(page);
        boolean settings = "settings".equals(page);

        paymentsPageContainer.setVisibility(payments ? View.VISIBLE : View.GONE);
        historyPageContainer.setVisibility(history ? View.VISIBLE : View.GONE);
        settingsPageContainer.setVisibility(settings ? View.VISIBLE : View.GONE);

        setNavigationSelected(navPayments, payments);
        setNavigationSelected(navHistory, history);
        setNavigationSelected(navSettings, settings);

        NestedScrollView scroll = findViewById(R.id.pageScroll);
        if (scroll != null) scroll.scrollTo(0, 0);

        if (history) populateHistoryPage();
        if (settings) populateSettingsPage();
    }

    private void setNavigationSelected(TextView item, boolean selected) {
        item.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        item.setTextSize(13f);
        item.setTextColor(selected
                ? Color.parseColor("#007AFF")
                : ("light".equals(appearance) ? Color.rgb(110, 114, 120) : Color.rgb(180, 184, 190)));
    }

    private void populateSettingsPage() {
        MaterialButton appearanceButton = findViewById(R.id.settingsAppearanceButton);
        MaterialSwitch alertSwitch = findViewById(R.id.settingsAlertSwitch);
        TextView updateSummary = findViewById(R.id.settingsUpdateSummary);
        SharedPreferences prefs = getPreferences(0);
        boolean alerts = prefs.getBoolean("auto_update_alerts", true);
        String lastCheckedText = lastUpdateCheckText(prefs);
        String label = appearance.substring(0, 1).toUpperCase(Locale.ROOT) + appearance.substring(1);
        appearanceButton.setText(label);
        if (alertSwitch.isChecked() != alerts) {
            updatingAlertSwitch = true;
            try {
                alertSwitch.setChecked(alerts);
            } finally {
                updatingAlertSwitch = false;
            }
        }
        updateSummary.setText("Installed version: " + displayVersion(installedVersionName()) +
                "\nLast checked: " + lastCheckedText);
    }

    private String lastUpdateCheckText(SharedPreferences prefs) {
        long checkedAt = prefs.getLong("last_update_check_time", 0);
        return checkedAt == 0
                ? "Never"
                : new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(checkedAt));
    }

    private void populateHistoryPage() {
        historyListContainer.removeAllViews();
        if (historyEntries.length() == 0 && pendingEntries.length() == 0) {
            MaterialCardView empty = new MaterialCardView(this);
            empty.setRadius(dp(28));
            empty.setCardElevation(0);
            empty.setCardBackgroundColor("light".equals(appearance) ? Color.WHITE
                    : "amoled".equals(appearance) ? Color.rgb(16, 16, 18) : Color.rgb(31, 32, 36));

            TextView text = new TextView(this);
            text.setText("No payment history yet");
            text.setTextColor("light".equals(appearance) ? Color.rgb(110, 114, 120) : Color.rgb(180, 184, 190));
            text.setTextSize(15f);
            text.setGravity(Gravity.CENTER);
            int pad = dp(24);
            text.setPadding(pad, dp(32), pad, dp(32));
            empty.addView(text);
            historyListContainer.addView(empty);
            return;
        }

        Map<String, List<JSONObject>> dateMap = new TreeMap<>(Collections.reverseOrder());
        try {
            JSONArray combined = new JSONArray();
            for (int i = 0; i < pendingEntries.length(); i++) combined.put(pendingEntries.getJSONObject(i));
            for (int i = 0; i < historyEntries.length(); i++) combined.put(historyEntries.getJSONObject(i));

            for (int i = combined.length() - 1; i >= 0; i--) {
                JSONObject obj = combined.getJSONObject(i);
                String ts = obj.optString("timestamp", "");
                String dateKey = ts.length() >= 10 ? ts.substring(0, 10) : "Recent";
                List<JSONObject> list = dateMap.get(dateKey);
                if (list == null) {
                    list = new ArrayList<>();
                    dateMap.put(dateKey, list);
                }
                list.add(obj);
            }
        } catch (Exception ignored) {}

        boolean light = "light".equals(appearance);
        int cardColor = light ? Color.WHITE : "amoled".equals(appearance) ? Color.rgb(16, 16, 18) : Color.rgb(31, 32, 36);
        int fg = light ? Color.rgb(22, 24, 28) : Color.WHITE;
        int secondary = light ? Color.rgb(110, 114, 120) : Color.rgb(180, 184, 190);

        for (Map.Entry<String, List<JSONObject>> entry : dateMap.entrySet()) {
            TextView dateHeading = new TextView(this);
            dateHeading.setText(entry.getKey());
            dateHeading.setTextColor(Color.parseColor("#007AFF"));
            dateHeading.setTypeface(null, Typeface.BOLD);
            dateHeading.setTextSize(14f);
            dateHeading.setPadding(dp(8), dp(12), dp(8), dp(6));
            historyListContainer.addView(dateHeading);

            for (JSONObject obj : entry.getValue()) {
                MaterialCardView card = new MaterialCardView(this);
                card.setRadius(dp(24));
                card.setCardElevation(0);
                card.setCardBackgroundColor(cardColor);
                LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cardParams.setMargins(0, 0, 0, dp(10));
                card.setLayoutParams(cardParams);

                LinearLayout content = new LinearLayout(this);
                content.setOrientation(LinearLayout.VERTICAL);
                content.setPadding(dp(18), dp(16), dp(18), dp(16));

                String station = obj.optString("station", "Station");
                String plot = obj.optString("plot", obj.optString("plotName", "Plot"));
                String sms = obj.optString("message", obj.optString("mpesaMessage", ""));
                String technician = obj.optString("technician", obj.optString("enteredBy", "Technician"));
                String timestamp = obj.optString("timestamp", "Recent");
                String code = extractMpesaCode(sms);

                TextView top = new TextView(this);
                top.setText(station + " • " + plot);
                top.setTextColor(fg);
                top.setTypeface(null, Typeface.BOLD);
                top.setTextSize(15f);

                TextView amount = new TextView(this);
                amount.setText(extractAmount(sms));
                amount.setTextColor(Color.parseColor("#007AFF"));
                amount.setTypeface(null, Typeface.BOLD);
                amount.setTextSize(19f);

                TextView details = new TextView(this);
                details.setText("Code: " + code + "\nTechnician: " + technician + "\n" + timestamp);
                details.setTextColor(secondary);
                details.setTextSize(12f);

                content.addView(top);
                content.addView(amount);
                content.addView(details);
                card.addView(content);
                card.setOnClickListener(v -> showOneUiBottomSheet(
                        "Transaction " + code,
                        sms.isEmpty() ? "Original M-Pesa SMS unavailable." : sms));
                historyListContainer.addView(card);
            }
        }
    }

    private void showRecentHistory() {
        if (historyEntries.length() == 0 && pendingEntries.length() == 0) {
            showOneUiBottomSheet("Recent History", "No recent payment entries found yet.");
            return;
        }

        final List<Object> displayItems = new ArrayList<>();
        final Map<String, List<JSONObject>> dateMap = new TreeMap<>(Collections.reverseOrder());
        try {
            JSONArray combined = new JSONArray();
            for (int i = 0; i < pendingEntries.length(); i++) combined.put(pendingEntries.getJSONObject(i));
            for (int i = 0; i < historyEntries.length(); i++) combined.put(historyEntries.getJSONObject(i));

            for (int i = combined.length() - 1; i >= 0; i--) {
                JSONObject obj = combined.getJSONObject(i);
                String ts = obj.optString("timestamp", "");
                String dateKey = ts.length() >= 10 ? ts.substring(0, 10) : "Recent";
                List<JSONObject> list = dateMap.get(dateKey);
                if (list == null) {
                    list = new ArrayList<>();
                    dateMap.put(dateKey, list);
                }
                list.add(obj);
            }

            for (Map.Entry<String, List<JSONObject>> entry : dateMap.entrySet()) {
                displayItems.add("📅 " + entry.getKey());
                for (JSONObject obj : entry.getValue()) {
                    displayItems.add(obj);
                }
            }
        } catch (Exception ignored) {}

        boolean light = "light".equals(appearance);
        int bg = light ? Color.WHITE : "amoled".equals(appearance) ? Color.rgb(12, 12, 14) : Color.rgb(31, 32, 36);
        int fg = light ? Color.rgb(22, 24, 28) : Color.WHITE;
        int secondary = light ? Color.rgb(110, 114, 120) : Color.rgb(180, 184, 190);

        ListView listView = new ListView(this);
        ArrayAdapter<Object> customAdapter = new ArrayAdapter<Object>(this, 0, displayItems) {
            @Override public int getItemViewType(int position) {
                return getItem(position) instanceof String ? 0 : 1;
            }
            @Override public int getViewTypeCount() {
                return 2;
            }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                Object item = getItem(position);
                if (item instanceof String) {
                    TextView tv = new TextView(getContext());
                    tv.setText((String) item);
                    tv.setPadding(dp(16), dp(12), dp(16), dp(6));
                    tv.setTextSize(14f);
                    tv.setTypeface(null, Typeface.BOLD);
                    tv.setTextColor(Color.parseColor("#007AFF"));
                    tv.setBackgroundColor(bg);
                    return tv;
                }

                View view = convertView;
                if (view == null || view.getTag() == null) {
                    view = getLayoutInflater().inflate(R.layout.item_history_card, parent, false);
                    view.setTag("card");
                }
                JSONObject obj = (JSONObject) item;
                if (obj != null) {
                    TextView sp = view.findViewById(R.id.historyStationPlot);
                    TextView amt = view.findViewById(R.id.historyAmount);
                    TextView code = view.findViewById(R.id.historyCode);
                    TextView tech = view.findViewById(R.id.historyTech);
                    TextView time = view.findViewById(R.id.historyTime);

                    String st = obj.optString("station", "Station");
                    String pl = obj.optString("plot", obj.optString("plotName", "Plot"));
                    String msg = obj.optString("message", obj.optString("mpesaMessage", ""));
                    String tname = obj.optString("technician", obj.optString("enteredBy", "Tech"));
                    String timestamp = obj.optString("timestamp", "Recent");

                    sp.setText(st + " • " + pl);
                    sp.setTextColor(fg);

                    String amountStr = extractAmount(msg);
                    amt.setText(amountStr);
                    amt.setTextColor(Color.parseColor("#007AFF"));

                    String mpesaCode = extractMpesaCode(msg);
                    code.setText("Code: " + mpesaCode);
                    code.setTextColor(secondary);

                    tech.setText("Tech: " + tname);
                    tech.setTextColor(secondary);

                    time.setText(timestamp);
                    time.setTextColor(secondary);
                }
                return view;
            }
        };

        listView.setAdapter(customAdapter);
        listView.setBackgroundColor(bg);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Transaction History")
                .setView(listView)
                .setPositiveButton("Close", null)
                .create();

        listView.setOnItemClickListener((parent, view, position, id) -> {
            Object item = customAdapter.getItem(position);
            if (item instanceof JSONObject) {
                JSONObject obj = (JSONObject) item;
                String fullSms = obj.optString("message", obj.optString("mpesaMessage", "No SMS text"));
                String time = obj.optString("timestamp", "");
                String mpesaCode = extractMpesaCode(fullSms);
                showOneUiBottomSheet("SMS Detail (" + mpesaCode + " - " + time + ")", fullSms);
            }
        });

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

        SearchDialogViews search = createOneUiSearchDialog(
                "Search Plot", "Search plots or apartments...", "No plots or apartments match your search.");
        ArrayAdapter<PlotItem> adapter = new ArrayAdapter<PlotItem>(this, 0, allItems) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                PlotItem item = getItem(position);
                return bindSearchResultRow(convertView, parent,
                        item == null ? "" : item.plot,
                        item == null ? null : "Station: " + item.station);
            }
        };
        search.results.setAdapter(adapter);

        search.input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.getFilter().filter(s);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        search.results.setOnItemClickListener((parent, view, position, id) -> {
            PlotItem selected = adapter.getItem(position);
            if (selected != null) {
                selectedStation = selected.station;
                setStationAdapter(selectedStation);
                updatePlotsForStation(selectedStation);
                setPlotAdapter(selected.plot);
                setStatus("Auto-selected station: " + selected.station + " -> Plot: " + selected.plot, false);
                search.dialog.dismiss();
            }
        });

        showOneUiSearchDialog(search);
    }

    private static final class SearchDialogViews {
        final Dialog dialog;
        final EditText input;
        final ListView results;

        SearchDialogViews(Dialog dialog, EditText input, ListView results) {
            this.dialog = dialog;
            this.input = input;
            this.results = results;
        }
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
        options.add(plots.isEmpty() ? "Select plot" : "Select plot / apartment");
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
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView item = (TextView) super.getView(position, convertView, parent);
                item.setTextColor(dialogForegroundColor());
                item.setPadding(dp(14), 0, dp(12), 0);
                item.setCompoundDrawablePadding(dp(8));
                Drawable arrow = getDrawable(R.drawable.ic_spinner_dropdown);
                if (arrow != null) {
                    arrow = DrawableCompat.wrap(arrow).mutate();
                    DrawableCompat.setTint(arrow, dialogForegroundColor());
                    item.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, arrow, null);
                }
                return item;
            }

            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView item = (TextView) super.getDropDownView(position, convertView, parent);
                item.setTextColor(dialogForegroundColor());
                item.setTextSize(15f);
                item.setMinHeight(dp(48));
                item.setPadding(dp(18), dp(10), dp(18), dp(10));
                item.setBackgroundColor(Color.TRANSPARENT);
                return item;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private void styleSpinnerPopups() {
        Spinner[] spinners = {stationSpinner, plotSpinner, technicianSpinner};
        GradientDrawable popup = new GradientDrawable();
        popup.setColor(spinnerSurfaceColor());
        popup.setCornerRadius(dp(16));
        popup.setStroke(dp(1), spinnerBorderColor());
        for (Spinner spinner : spinners) {
            spinner.setBackground(createSpinnerSurface());
            spinner.setPopupBackgroundDrawable(popup.getConstantState().newDrawable().mutate());
            if (spinner.getAdapter() instanceof ArrayAdapter<?>) {
                ((ArrayAdapter<?>) spinner.getAdapter()).notifyDataSetChanged();
            }
            spinner.requestLayout();
            spinner.invalidate();
        }
    }

    private Drawable createSpinnerSurface() {
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(spinnerSurfaceColor());
        surface.setCornerRadius(dp(16));
        surface.setStroke(dp(1), spinnerBorderColor());
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(16));
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(36, 0, 122, 255)), surface, mask);
    }

    private int spinnerSurfaceColor() {
        if ("light".equals(appearance)) return Color.WHITE;
        return "amoled".equals(appearance) ? Color.rgb(24, 24, 24) : Color.rgb(30, 30, 30);
    }

    private int spinnerBorderColor() {
        if ("light".equals(appearance)) return Color.rgb(229, 230, 234);
        return "amoled".equals(appearance) ? Color.rgb(38, 38, 38) : Color.rgb(46, 46, 46);
    }

    private void maybeCheckForUpdateAutomatically() {
        SharedPreferences prefs = getPreferences(0);
        if (!prefs.getBoolean("auto_update_alerts", true)) return;
        long lastAutomaticCheck = prefs.getLong("last_auto_update_check_time", 0);
        long now = System.currentTimeMillis();
        if (lastAutomaticCheck != 0 && now - lastAutomaticCheck < AUTO_UPDATE_CHECK_INTERVAL_MILLIS) return;
        prefs.edit().putLong("last_auto_update_check_time", now).apply();
        checkForUpdate(true);
    }

    private void checkForUpdate() {
        checkForUpdate(false);
    }

    private void checkForUpdate(boolean automatic) {
        if (updateCheckInFlight) return;
        if (automatic && !getPreferences(0).getBoolean("auto_update_alerts", true)) return;
        updateCheckInFlight = true;
        setStatus("Checking GitHub releases…", false);
        if (!automatic) showUpdateProgress();
        worker.execute(() -> {
            UpdateChecker.CheckResult result = UpdateChecker.fetchLatestRelease();
            if (result.error == null && result.info != null) {
                getPreferences(0).edit()
                        .putLong("last_update_check_time", System.currentTimeMillis())
                        .apply();
            }

            runOnUiThread(() -> {
                updateCheckInFlight = false;
                dismissUpdateProgress();
                populateSettingsPage();
                if (result.error != null) {
                    setStatus("Update check failed: " + result.error, true);
                    if (!automatic) showOneUiBottomSheet("Update Check Failed", result.error);
                    return;
                }
                try {
                    String current = installedVersionName();
                    UpdateChecker.ReleaseInfo release = result.info;
                    if (release == null) {
                        setStatus("No public GitHub release was returned.", true);
                        if (!automatic) {
                            showOneUiBottomSheet("No Releases", "GitHub did not return a public release.");
                        }
                        return;
                    }
                    int comparison = UpdateChecker.compareVersions(release.tagName, current);
                    String checkedAt = lastUpdateCheckText(getPreferences(0));
                    if (comparison <= 0) {
                        String installed = displayVersion(current);
                        setStatus("Up to date (" + installed + ")", false);
                        if (!automatic) {
                            showOneUiBottomSheet("You're Up to Date",
                                    "Up to date (" + installed + ")\n\nInstalled version: " + installed +
                                            "\nLatest release: " + displayVersion(release.tagName) +
                                            "\nLast checked: " + checkedAt);
                        }
                    } else {
                        if (automatic && !getPreferences(0).getBoolean("auto_update_alerts", true)) return;
                        String latest = displayVersion(release.tagName);
                        boolean hasApk = release.apkDownloadUrl != null;
                        String releaseNotes = release.notes.isEmpty() ? "No release notes were provided." : release.notes;
                        AlertDialog dialog = new AlertDialog.Builder(this)
                                .setTitle("Update Available")
                                .setMessage("Installed: " + displayVersion(current) +
                                        "\nLatest: " + latest + "\nLast checked: " + checkedAt +
                                        "\n\n" + releaseNotes +
                                        (hasApk ? "" : "\n\nNo APK is attached. Continue to the release page to download available files."))
                                .setNegativeButton("Later", null)
                                .setNeutralButton("Release Page", (d, w) -> openReleasePage(release.htmlUrl))
                                .setPositiveButton(hasApk ? "Download Update" : "Open Release Page",
                                        (d, w) -> {
                                            if (hasApk) downloadUpdate(release.apkDownloadUrl, release.tagName);
                                            else openReleasePage(release.htmlUrl);
                                        })
                                .create();
                        dialog.setOnShowListener(d -> styleDialog(dialog, true));
                        dialog.show();
                    }
                } catch (Exception e) {
                    setStatus("Update check error: " + messageOf(e), true);
                    if (!automatic) showOneUiBottomSheet("Update Check Failed", messageOf(e));
                }
            });
        });
    }

    private String displayVersion(String version) {
        String normalized = version == null ? "" : version.trim();
        while (normalized.startsWith("v") || normalized.startsWith("V")) {
            normalized = normalized.substring(1);
        }
        return "v" + normalized;
    }

    private String installedVersionName() {
        try {
            PackageManager packageManager = getPackageManager();
            PackageInfo packageInfo = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? packageManager.getPackageInfo(getPackageName(), PackageManager.PackageInfoFlags.of(0))
                    : packageManager.getPackageInfo(getPackageName(), 0);
            return TextUtils.isEmpty(packageInfo.versionName) ? BuildConfig.VERSION_NAME : packageInfo.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException("Unable to read the installed app version.", e);
        }
    }

    private void showUpdateProgress() {
        dismissUpdateProgress();
        LinearLayout content = new LinearLayout(this);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setPadding(dp(24), dp(24), dp(24), dp(24));
        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminateTintList(ColorStateList.valueOf(getColor(R.color.oneui_accent)));
        content.addView(progress, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView message = new TextView(this);
        message.setText("Checking GitHub releases…");
        message.setTextColor(dialogForegroundColor());
        message.setTextSize(15f);
        LinearLayout.LayoutParams messageParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        messageParams.leftMargin = dp(18);
        content.addView(message, messageParams);

        updateProgressDialog = new AlertDialog.Builder(this)
                .setView(content)
                .setCancelable(false)
                .create();
        updateProgressDialog.setOnShowListener(d -> styleDialog(updateProgressDialog, true));
        updateProgressDialog.show();
    }

    private void dismissUpdateProgress() {
        if (updateProgressDialog != null) {
            if (updateProgressDialog.isShowing()) updateProgressDialog.dismiss();
            updateProgressDialog = null;
        }
    }

    private void downloadUpdate(String address, String version) {
        try {
            if (!UpdateChecker.isAllowedReleaseUrl(address)) {
                throw new IllegalArgumentException("GitHub did not provide a valid APK download URL.");
            }
            Uri uri = Uri.parse(address);
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (manager == null) throw new IllegalStateException("Android DownloadManager is unavailable.");
            DownloadManager.Request request = new DownloadManager.Request(uri)
                    .setTitle("FastWiFi Update " + displayVersion(version))
                    .setDescription("Downloading FastWiFi Technician update")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS,
                            "fastwifi-update-" + version.replaceAll("[^A-Za-z0-9._-]", "_") + ".apk");
            updateDownloadId = manager.enqueue(request);
            setStatus("Downloading " + displayVersion(version) + "…", false);
            showOneUiBottomSheet("Downloading Update",
                    "Android DownloadManager is downloading " + displayVersion(version) +
                            ". You’ll receive a system notification when it finishes.");
        } catch (Exception e) {
            setStatus("Download failed: " + messageOf(e), true);
            showOneUiBottomSheet("Download Failed", messageOf(e));
        }
    }

    private void openReleasePage(String address) {
        if (!UpdateChecker.isAllowedReleaseUrl(address)) {
            setStatus("GitHub release page URL is invalid.", true);
            showOneUiBottomSheet("Release Page Unavailable", "GitHub did not provide a valid release page URL.");
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address)));
        } catch (Exception e) {
            setStatus("Could not open the GitHub release page: " + messageOf(e), true);
            showOneUiBottomSheet("Could Not Open Release Page", messageOf(e));
        }
    }

    private void handleUpdateDownload(long id) {
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null) {
            showOneUiBottomSheet("Download Failed", "Android DownloadManager is unavailable.");
            return;
        }
        Cursor cursor = manager.query(new DownloadManager.Query().setFilterById(id));
        if (cursor == null) {
            showOneUiBottomSheet("Download Failed", "Could not read the update download status.");
            return;
        }
        try {
            if (!cursor.moveToFirst()) throw new Exception("Download not found.");
            int column = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
            if (column < 0) throw new Exception("Download status is unavailable.");
            int status = cursor.getInt(column);
            if (status != DownloadManager.STATUS_SUCCESSFUL) {
                int reasonColumn = cursor.getColumnIndex(DownloadManager.COLUMN_REASON);
                String reason = reasonColumn < 0 ? "" : " (reason " + cursor.getInt(reasonColumn) + ")";
                throw new Exception("Update download did not complete" + reason + ".");
            }

            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                waitingForInstallPermission = true;
                setStatus("Grant permission to install apps, then return.", false);
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    waitingForInstallPermission = false;
                    throw e;
                }
                return;
            }
            openInstaller(manager, id);
        } catch (Exception e) {
            setStatus("Could not open installer: " + messageOf(e), true);
            showOneUiBottomSheet("Update Download Failed", messageOf(e));
        } finally {
            cursor.close();
        }
    }

    private void openInstaller(DownloadManager manager, long id) {
        try {
            Uri apkUri = manager.getUriForDownloadedFile(id);
            if (apkUri == null) throw new IllegalStateException("The downloaded APK file is missing.");
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(apkUri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(install);
            waitingForInstallPermission = false;
        } catch (Exception e) {
            setStatus("Could not open the APK installer: " + messageOf(e), true);
            showOneUiBottomSheet("Could Not Open Installer", messageOf(e));
        }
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
            messageStatus.setTextColor(error ? Color.rgb(255, 69, 58) : Color.rgb(52, 199, 89));
        }
        refreshQueueSummary();
    }

    private void showSettings() {
        SharedPreferences prefs = getPreferences(0);
        boolean autoUpdate = prefs.getBoolean("auto_update_alerts", true);
        long lastCheckedTime = prefs.getLong("last_update_check_time", 0);
        String lastCheckedStr = lastCheckedTime == 0 ? "Never" : new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(lastCheckedTime));

        final String installedVersion = installedVersionName();

        final String[] options = {
                "Appearance  •  " + appearance.substring(0, 1).toUpperCase(Locale.ROOT) + appearance.substring(1),
                "Update alerts  •  " + (autoUpdate ? "On" : "Off"),
                "Check for updates  •  " + displayVersion(installedVersion),
                "About  •  FastWiFi Technician"
        };

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Settings")
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        showAppearanceSelector();
                    } else if (which == 1) {
                        boolean newVal = !autoUpdate;
                        prefs.edit().putBoolean("auto_update_alerts", newVal).apply();
                        showOneUiBottomSheet("Update alerts", "Update alerts are " + (newVal ? "on" : "off") + ".\nLast checked: " + lastCheckedStr);
                    } else if (which == 2) {
                        checkForUpdate();
                    } else if (which == 3) {
                        showAbout(installedVersion);
                    }
                })
                .setNegativeButton("Close", null)
                .create();
        dialog.setOnShowListener(d -> styleDialog(dialog, true));
        dialog.show();
    }

    private void showAbout(String installedVersion) {
        showOneUiBottomSheet(
                "About",
                "FastWiFi Technician\nVersion " + installedVersion +
                        "\n\nGoogle Sheets and M-Pesa payment tools.\n\n" +
                        "Unofficial One UI-inspired design reference: tribalfs/oneui-design.\n" +
                        "Library licence: MIT.\n\n" +
                        "FastWiFi Technician is not affiliated with or endorsed by Samsung."
        );
    }

    private void showAppearanceSelector() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(18), dp(24), dp(20));
        content.setBackgroundColor(Color.TRANSPARENT);

        TextView title = new TextView(this);
        title.setText("Select Appearance Mode");
        title.setTextSize(20f);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(dialogForegroundColor());
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.bottomMargin = dp(12);
        content.addView(title, titleParams);

        String[] themes = {"Light", "Dark", "AMOLED"};
        String[] modes = {"light", "dark", "amoled"};
        TextView[] optionViews = new TextView[themes.length];
        AlertDialog dialog = new AlertDialog.Builder(this).setView(content).create();
        for (int i = 0; i < themes.length; i++) {
            final String mode = modes[i];
            TextView option = new TextView(this);
            optionViews[i] = option;
            option.setTextSize(16f);
            option.setGravity(Gravity.CENTER_VERTICAL);
            option.setMinHeight(dp(52));
            option.setPadding(dp(14), dp(10), dp(14), dp(10));
            option.setBackground(makeThemeOptionBackground(i == selectedThemeIndex(modes)));
            option.setOnClickListener(v -> {
                applyAppearance(mode);
                dialog.dismiss();
            });
            LinearLayout.LayoutParams optionParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            optionParams.bottomMargin = dp(8);
            content.addView(option, optionParams);
        }
        refreshThemeOptions(themes, modes, optionViews);

        MaterialButton cancel = new MaterialButton(this);
        cancel.setText("Cancel");
        cancel.setTextColor(getColor(R.color.oneui_accent));
        cancel.setBackgroundTintList(ColorStateList.valueOf(dialogSurfaceColor()));
        cancel.setStrokeColor(ColorStateList.valueOf(dialogBorderColor()));
        cancel.setStrokeWidth(dp(1));
        cancel.setCornerRadius(dp(24));
        cancel.setOnClickListener(v -> dialog.dismiss());
        content.addView(cancel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        dialog.setOnShowListener(d -> {
            styleDialog(dialog, true);
            refreshThemeOptions(themes, modes, optionViews);
        });
        dialog.show();
    }

    private int selectedThemeIndex(String[] modes) {
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(appearance)) return i;
        }
        return 0;
    }

    private GradientDrawable makeThemeOptionBackground(boolean selected) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(selected
                ? ("light".equals(appearance) ? Color.rgb(235, 243, 255) : Color.rgb(29, 49, 73))
                : dialogSurfaceColor());
        drawable.setCornerRadius(dp(14));
        drawable.setStroke(dp(1), selected ? getColor(R.color.oneui_accent) : dialogBorderColor());
        return drawable;
    }

    private void refreshThemeOptions(String[] themes, String[] modes, TextView[] optionViews) {
        for (int i = 0; i < optionViews.length; i++) {
            boolean selected = modes[i].equals(appearance);
            optionViews[i].setText((selected ? "✓   " : "      ") + themes[i]);
            optionViews[i].setTextColor(selected ? getColor(R.color.oneui_accent) : dialogForegroundColor());
            optionViews[i].setBackground(makeThemeOptionBackground(selected));
        }
    }

    private void applyAppearance(String mode) {
        appearance = mode;
        getPreferences(0).edit().putString("appearance", mode).apply();
        boolean light = "light".equals(mode);
        boolean amoled = "amoled".equals(mode);

        int background = light ? Color.rgb(246, 246, 248) : amoled ? Color.BLACK : Color.rgb(18, 19, 22);
        int card = light ? Color.WHITE : amoled ? Color.rgb(16, 16, 18) : Color.rgb(31, 32, 36);
        int foreground = light ? Color.rgb(22, 24, 28) : Color.WHITE;
        int secondary = light ? Color.rgb(110, 114, 120) : Color.rgb(180, 184, 190);

        if (pageRoot != null) {
            pageRoot.setBackgroundColor(background);
            MaterialCardView paymentCard = findViewById(R.id.paymentCard);
            MaterialCardView syncCard = findViewById(R.id.syncStatusCard);
            if (paymentCard != null) paymentCard.setCardBackgroundColor(card);
            if (syncCard != null) syncCard.setCardBackgroundColor(card);
            themeCards(pageRoot, card);
            setTextColors(pageRoot, foreground, secondary);
            TextView updateSummary = findViewById(R.id.settingsUpdateSummary);
            TextView updateAlertSubtitle = findViewById(R.id.settingsAlertSubtitle);
            if (updateSummary != null) updateSummary.setTextColor(secondary);
            if (updateAlertSubtitle != null) updateAlertSubtitle.setTextColor(secondary);
            styleUpdateAlertsSwitch(light);
            if (messageInput != null) {
                int hintColor = light ? secondary : Color.rgb(142, 142, 147);
                ColorStateList hintColors = ColorStateList.valueOf(hintColor);
                messageInput.setHintTextColor(hintColors);
                if (messageLayout != null) {
                    messageLayout.setDefaultHintTextColor(hintColors);
                    messageLayout.setHintTextColor(hintColors);
                }
            }
            saveButton.setTextColor(Color.WHITE);
            getWindow().setStatusBarColor(background);
            getWindow().setNavigationBarColor(background);
            getWindow().getDecorView().setSystemUiVisibility(light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        }
        MaterialCardView logoBadge = findViewById(R.id.companyLogoBadge);
        if (logoBadge != null) {
            logoBadge.setCardBackgroundColor(Color.WHITE);
            logoBadge.setStrokeColor(light ? Color.rgb(229, 230, 234) : Color.rgb(46, 46, 46));
        }
        if (bottomNavigation != null) {
            bottomNavigation.setCardBackgroundColor(card);
        }
        View appBarLayout = findViewById(R.id.appBarLayout);
        if (appBarLayout != null) appBarLayout.setBackgroundColor(background);
        if (stationSpinner != null && plotSpinner != null && technicianSpinner != null) styleSpinnerPopups();
        if (navPayments != null) setNavigationSelected(navPayments, paymentsPageContainer != null && paymentsPageContainer.getVisibility() == View.VISIBLE);
        if (navHistory != null) setNavigationSelected(navHistory, historyPageContainer != null && historyPageContainer.getVisibility() == View.VISIBLE);
        if (navSettings != null) setNavigationSelected(navSettings, settingsPageContainer != null && settingsPageContainer.getVisibility() == View.VISIBLE);
        populateSettingsPage();
        if (historyPageContainer != null && historyPageContainer.getVisibility() == View.VISIBLE) populateHistoryPage();
    }

    private void styleUpdateAlertsSwitch(boolean light) {
        MaterialSwitch alertSwitch = findViewById(R.id.settingsAlertSwitch);
        if (alertSwitch == null) return;
        alertSwitch.setTextOn("");
        alertSwitch.setTextOff("");
        alertSwitch.setShowText(false);
        int offTrack = light ? Color.rgb(209, 209, 214) : Color.rgb(58, 58, 60);
        int[][] states = {
                {android.R.attr.state_checked},
                {}
        };
        int[] colors = {getColor(R.color.oneui_accent), offTrack};
        alertSwitch.setTrackTintList(new ColorStateList(states, colors));
        alertSwitch.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
    }

    private void themeCards(View view, int cardColor) {
        if (view instanceof MaterialCardView) {
            ((MaterialCardView) view).setCardBackgroundColor(cardColor);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                themeCards(group.getChildAt(i), cardColor);
            }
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
