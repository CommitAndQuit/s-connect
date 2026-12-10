package com.suzuki.sconnect.ui.activities;

import com.suzuki.sconnect.R;
import com.suzuki.sconnect.ble.BleConnectionService;
import com.suzuki.sconnect.notifications.ClusterAlertPrefs;
import com.suzuki.sconnect.notifications.NotificationAccessHelper;
import com.suzuki.sconnect.utils.SpeedAlertPrefs;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

public class SettingsActivity extends AppCompatActivity {

    private ImageButton btnBack;

    private static final int REQ_CALL_PERMISSIONS = 201;
    private static final String KEY_CALL_PERMS_REQUESTED = "call_perms_requested";

    private EditText etUsername;
    private TextView tvStatus;
    private TextView tvCallPermissionsStatus;
    private Button btnDisconnect;
    private Button btnGrantCallPermissions;

    private Switch switchNotifications;
    private Switch switchAlertMaster;
    private Switch switchAlertIncomingCalls;
    private Switch switchAlertMissedCalls;
    private Switch switchAlertWhatsappCalls;
    private Switch switchAlertWhatsappMsgs;
    private Switch switchContactsOnly;
    private LinearLayout layoutAlertCategories;

    private Switch switchSpeedAlert;
    private SeekBar seekBarSpeedLimit;
    private TextView tvSpeedLimitValue;
    private LinearLayout layoutSpeedLimit;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        btnBack = findViewById(R.id.btnBack);

        etUsername = findViewById(R.id.etUsernameSettings);
        tvStatus = findViewById(R.id.tvSettingsStatus);
        tvCallPermissionsStatus = findViewById(R.id.tvCallPermissionsStatus);
        btnDisconnect = findViewById(R.id.btnDisconnectSettings);
        btnGrantCallPermissions = findViewById(R.id.btnGrantCallPermissions);
        switchNotifications = findViewById(R.id.switchNotifications);
        switchAlertMaster = findViewById(R.id.switchAlertMaster);
        switchAlertIncomingCalls = findViewById(R.id.switchAlertIncomingCalls);
        switchAlertMissedCalls = findViewById(R.id.switchAlertMissedCalls);
        switchAlertWhatsappCalls = findViewById(R.id.switchAlertWhatsappCalls);
        switchAlertWhatsappMsgs = findViewById(R.id.switchAlertWhatsappMsgs);
        switchContactsOnly = findViewById(R.id.switchContactsOnly);
        layoutAlertCategories = findViewById(R.id.layoutAlertCategories);
        switchSpeedAlert = findViewById(R.id.switchSpeedAlert);
        seekBarSpeedLimit = findViewById(R.id.seekBarSpeedLimit);
        tvSpeedLimitValue = findViewById(R.id.tvSpeedLimitValue);
        layoutSpeedLimit = findViewById(R.id.layoutSpeedLimit);

        btnBack.setOnClickListener(v -> finish());

        // Notification Access Toggle
        switchNotifications.setOnClickListener(v -> NotificationAccessHelper.openSettings(this));

        btnGrantCallPermissions.setOnClickListener(v -> requestCallAndContactPermissions());

        bindAlertSwitches();
        bindSpeedAlert();

        // Load existing username if any
        String savedUser = getSharedPreferences("SConnectPrefs", MODE_PRIVATE).getString("user_name", "USER");
        etUsername.setText(savedUser);

        btnDisconnect.setOnClickListener(v -> {
            Intent serviceIntent = new Intent(this, BleConnectionService.class);
            stopService(serviceIntent);
            tvStatus.setText("Status: Disconnected");
            btnDisconnect.setVisibility(View.GONE);
        });

    }

    @Override
    protected void onPause() {
        super.onPause();
        // Save username when leaving settings
        String newUser = etUsername.getText().toString().trim();
        if (!newUser.isEmpty()) {
            getSharedPreferences("SConnectPrefs", MODE_PRIVATE)
                    .edit()
                    .putString("user_name", newUser)
                    .apply();
        }

        SpeedAlertPrefs.setEnabled(this, switchSpeedAlert.isChecked());
        SpeedAlertPrefs.setLimitKmh(this, seekBarSpeedLimit.getProgress());
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkNotificationPermission();
        updateCallPermissionsUi();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
            @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CALL_PERMISSIONS) {
            updateCallPermissionsUi();
        }
    }

    private void bindAlertSwitches() {
        boolean master = ClusterAlertPrefs.isMasterEnabled(this);
        switchAlertMaster.setChecked(master);
        layoutAlertCategories.setVisibility(master ? View.VISIBLE : View.GONE);

        switchAlertIncomingCalls.setChecked(
                getSharedPreferences(ClusterAlertPrefs.PREFS_NAME, MODE_PRIVATE)
                        .getBoolean(ClusterAlertPrefs.KEY_INCOMING_CALLS, true));
        switchAlertMissedCalls.setChecked(
                getSharedPreferences(ClusterAlertPrefs.PREFS_NAME, MODE_PRIVATE)
                        .getBoolean(ClusterAlertPrefs.KEY_MISSED_CALLS, true));
        switchAlertWhatsappCalls.setChecked(
                getSharedPreferences(ClusterAlertPrefs.PREFS_NAME, MODE_PRIVATE)
                        .getBoolean(ClusterAlertPrefs.KEY_WHATSAPP_CALLS, true));
        switchAlertWhatsappMsgs.setChecked(
                getSharedPreferences(ClusterAlertPrefs.PREFS_NAME, MODE_PRIVATE)
                        .getBoolean(ClusterAlertPrefs.KEY_WHATSAPP_MSGS, true));
        switchContactsOnly.setChecked(ClusterAlertPrefs.isSavedContactsOnly(this));

        switchAlertMaster.setOnCheckedChangeListener((buttonView, isChecked) -> {
            ClusterAlertPrefs.setBoolean(this, ClusterAlertPrefs.KEY_MASTER_ENABLED, isChecked);
            layoutAlertCategories.setVisibility(isChecked ? View.VISIBLE : View.GONE);
        });
        switchAlertIncomingCalls.setOnCheckedChangeListener((buttonView, isChecked) -> {
            ClusterAlertPrefs.setBoolean(this, ClusterAlertPrefs.KEY_INCOMING_CALLS, isChecked);
            if (isChecked && !hasAllCallPermissions()) {
                requestCallAndContactPermissions();
            }
        });
        switchAlertMissedCalls.setOnCheckedChangeListener((buttonView, isChecked) -> {
            ClusterAlertPrefs.setBoolean(this, ClusterAlertPrefs.KEY_MISSED_CALLS, isChecked);
            if (isChecked && !hasAllCallPermissions()) {
                requestCallAndContactPermissions();
            }
        });
        switchAlertWhatsappCalls.setOnCheckedChangeListener((buttonView, isChecked) ->
                ClusterAlertPrefs.setBoolean(this, ClusterAlertPrefs.KEY_WHATSAPP_CALLS, isChecked));
        switchAlertWhatsappMsgs.setOnCheckedChangeListener((buttonView, isChecked) ->
                ClusterAlertPrefs.setBoolean(this, ClusterAlertPrefs.KEY_WHATSAPP_MSGS, isChecked));
        switchContactsOnly.setOnCheckedChangeListener((buttonView, isChecked) -> {
            ClusterAlertPrefs.setBoolean(this, ClusterAlertPrefs.KEY_CONTACTS_ONLY, isChecked);
            if (isChecked && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestCallAndContactPermissions();
            }
        });
    }

    private void bindSpeedAlert() {
        int limitKmh = SpeedAlertPrefs.getLimitKmh(this);
        boolean enabled = SpeedAlertPrefs.isEnabled(this);

        seekBarSpeedLimit.setMin(SpeedAlertPrefs.MIN_LIMIT_KMH);
        seekBarSpeedLimit.setMax(SpeedAlertPrefs.MAX_LIMIT_KMH);
        seekBarSpeedLimit.setProgress(limitKmh);
        switchSpeedAlert.setChecked(enabled);
        layoutSpeedLimit.setVisibility(enabled ? View.VISIBLE : View.GONE);
        updateSpeedLimitLabel(limitKmh);

        switchSpeedAlert.setOnCheckedChangeListener((buttonView, isChecked) -> {
            SpeedAlertPrefs.setEnabled(this, isChecked);
            layoutSpeedLimit.setVisibility(isChecked ? View.VISIBLE : View.GONE);
        });

        seekBarSpeedLimit.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int value = Math.max(SpeedAlertPrefs.MIN_LIMIT_KMH, progress);
                updateSpeedLimitLabel(value);
                if (fromUser) {
                    SpeedAlertPrefs.setLimitKmh(SettingsActivity.this, value);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                SpeedAlertPrefs.setLimitKmh(SettingsActivity.this,
                        Math.max(SpeedAlertPrefs.MIN_LIMIT_KMH, seekBar.getProgress()));
            }
        });
    }

    private void updateSpeedLimitLabel(int limitKmh) {
        tvSpeedLimitValue.setText(String.format(java.util.Locale.US, "Limit: %d km/h", limitKmh));
    }

    private boolean hasAllCallPermissions() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG)
                == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestCallAndContactPermissions() {
        boolean requestedBefore = getSharedPreferences(
                ClusterAlertPrefs.PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_CALL_PERMS_REQUESTED, false);
        if (requestedBefore && !hasAllCallPermissions()) {
            // A second prompt normally means the user permanently denied a permission.
            openAppSettings();
            return;
        }
        getSharedPreferences(ClusterAlertPrefs.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CALL_PERMS_REQUESTED, true)
                .apply();
        ActivityCompat.requestPermissions(this, new String[]{
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.READ_CONTACTS
        }, REQ_CALL_PERMISSIONS);
    }

    private void openAppSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    private void updateCallPermissionsUi() {
        if (tvCallPermissionsStatus == null || btnGrantCallPermissions == null) {
            return;
        }
        if (hasAllCallPermissions()) {
            getSharedPreferences(ClusterAlertPrefs.PREFS_NAME, MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_CALL_PERMS_REQUESTED, false)
                    .apply();
            tvCallPermissionsStatus.setText("Phone, Call Log, and Contacts permissions granted");
            btnGrantCallPermissions.setVisibility(View.GONE);
        } else {
            boolean requestedBefore = getSharedPreferences(
                    ClusterAlertPrefs.PREFS_NAME, MODE_PRIVATE)
                    .getBoolean(KEY_CALL_PERMS_REQUESTED, false);
            tvCallPermissionsStatus.setText("Required for cellular caller ID & missed call sync");
            btnGrantCallPermissions.setText(requestedBefore
                    ? "Open App Settings"
                    : "Grant Call & Contacts Access");
            btnGrantCallPermissions.setVisibility(View.VISIBLE);
        }
    }

    private void checkNotificationPermission() {
        if (switchNotifications == null)
            return;

        switchNotifications.setChecked(NotificationAccessHelper.isGranted(this));
    }
}
