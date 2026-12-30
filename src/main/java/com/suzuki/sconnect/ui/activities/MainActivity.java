package com.suzuki.sconnect.ui.activities;

import com.suzuki.sconnect.BuildConfig;
import com.suzuki.sconnect.R;
import com.suzuki.sconnect.ble.BleConnectionService;
import com.suzuki.sconnect.ble.SuzukiBleScanner;
import com.suzuki.sconnect.notifications.NotificationAccessHelper;
import com.suzuki.sconnect.services.NavigationService;
import com.suzuki.sconnect.ui.adapters.DeviceAdapter;
import com.suzuki.sconnect.utils.NavigationStateHolder;
import com.suzuki.sconnect.utils.VehicleStateHolder;

import android.Manifest;
import android.util.Log;
import android.app.ActivityOptions;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import android.content.SharedPreferences;
import android.text.format.DateUtils;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.List;

import com.mappls.sdk.maps.MapView;
import com.mappls.sdk.maps.MapplsMap;
import com.mappls.sdk.maps.OnMapReadyCallback;
import com.mappls.sdk.maps.Style;
import com.mappls.sdk.maps.camera.CameraPosition;
import com.mappls.sdk.maps.camera.CameraUpdateFactory;
import com.mappls.sdk.maps.geometry.LatLng;
import com.mappls.sdk.maps.location.LocationComponent;
import com.mappls.sdk.maps.location.LocationComponentActivationOptions;
import com.mappls.sdk.maps.location.modes.CameraMode;
import com.mappls.sdk.maps.location.modes.RenderMode;
import com.mappls.sdk.services.account.MapplsAccountManager;
import com.mappls.sdk.maps.Mappls;
import com.mappls.sdk.maps.location.permissions.PermissionsManager;
import com.mappls.sdk.maps.annotations.MarkerOptions;
import com.mappls.sdk.maps.annotations.Marker;

import io.realm.Realm;

public class MainActivity extends AppCompatActivity implements OnMapReadyCallback {
    private static final int REQUEST_PERMISSIONS = 100;

    private SuzukiBleScanner scanner;
    private BluetoothDevice selectedDevice;

    // UI Elements
    private ImageButton btnPower, btnSettings;
    private TextView tvDeviceName, tvOdoValue, tvFuelValue, tvGearValue, tvTripAValue, tvTripBValue, tvSpeedValue;
    private TextView tvMileageValue;        // P3: live mileage
    private MaterialCardView cvDataCard;
    private MaterialCardView cardNavMirror;
    private TextView tvNavMirrorTitle, tvNavMirrorSubtitle;
    private ImageView ivBluetoothStatus;
    private View mapCard;
    private MapView mapView;
    private MapplsMap mapplsMap;
    private NestedScrollView nestedScrollView;
    private Marker parkedMarker;


    // Device Selection Sheet
    private BottomSheetDialog bottomSheetDialog;
    private DeviceAdapter deviceAdapter;
    private List<BluetoothDevice> discoveredDevices = new ArrayList<>();

    // Connection state tracking
    private boolean isConnected = false;
    private Boolean lastMapConnectedState = null;
    private float lastParkedLat = 0.0f;
    private float lastParkedLng = 0.0f;

    private BroadcastReceiver serviceReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BleConnectionService.ACTION_STATE_CHANGE.equals(action)) {
                String state = intent.getStringExtra("state");
                updateConnectionUI(state);
            } else if (NavigationService.ACTION_NAV_UPDATE.equals(action)
                    || NavigationService.ACTION_NAV_ARRIVED.equals(action)) {
                updateNavMirrorCard();
            } else if (BleConnectionService.ACTION_VEHICLE_DATA.equals(action)) {
                int speed = intent.getIntExtra("speed", 0);
                int odo = intent.getIntExtra("odometer", 0);
                float tripA = intent.getFloatExtra("tripA", 0);
                float tripB = intent.getFloatExtra("tripB", 0);
                char gear = (char) intent.getIntExtra("gear", 'N');
                int fuel = intent.getIntExtra("fuelLevel", 0);
                float mileageKmL = intent.getFloatExtra("mileageKmL", 0f); // P3

                updateVehicleData(speed, odo, tripA, tripB, gear, fuel, mileageKmL);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Initialize Mappls SDK (already initialized in Application, keeping here for safety but cleaned up)
        Mappls.getInstance(this);

        setContentView(R.layout.activity_main);

        initializeViews(savedInstanceState);
        checkPermissions();

        scanner = new SuzukiBleScanner();
    }

    private void initializeViews(Bundle savedInstanceState) {
        btnPower = findViewById(R.id.btnPower);
        btnSettings = findViewById(R.id.btnSettings);
        tvDeviceName = findViewById(R.id.tvDeviceName);
        tvOdoValue = findViewById(R.id.tvOdoValue);
        tvFuelValue = findViewById(R.id.tvFuelValue);
        tvGearValue = findViewById(R.id.tvGearValue);
        tvTripAValue = findViewById(R.id.tvTripAValue);
        tvTripBValue = findViewById(R.id.tvTripBValue);
        tvSpeedValue = findViewById(R.id.tvSpeedValue);
        tvMileageValue = findViewById(R.id.tvMileageValue);      // P3
        cvDataCard = findViewById(R.id.cvDataCard);
        cardNavMirror = findViewById(R.id.cardNavMirror);
        tvNavMirrorTitle = findViewById(R.id.tvNavMirrorTitle);
        tvNavMirrorSubtitle = findViewById(R.id.tvNavMirrorSubtitle);
        ivBluetoothStatus = findViewById(R.id.ivBluetoothStatus);
        mapCard = findViewById(R.id.mapCard);
        mapView = findViewById(R.id.map_view);

        if (savedInstanceState != null) {
            mapView.onCreate(savedInstanceState);
        } else {
            mapView.onCreate(null);
        }
        mapView.getMapAsync(this);

        nestedScrollView = findViewById(R.id.nestedScrollView);

        btnPower.setOnClickListener(v -> {
            if (isConnected) {
                disconnectFromVehicle();
            } else {
                showDeviceSelectionSheet();
            }
        });
        btnSettings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));

        // Open full-screen map when map preview is clicked
        mapCard.setOnClickListener(v -> openFullScreenMap());

        // Open vehicle details when data card is clicked
        cvDataCard.setOnClickListener(v -> openVehicleDetails());

        // cardNavMirror clickability is configured in updateNavMirrorCard() based on permission state

        // Setup scroll listener
        setupScrollAnimation();
    }

    private void ensureDeviceSelectionSheet() {
        if (bottomSheetDialog != null) {
            return;
        }
        bottomSheetDialog = new BottomSheetDialog(this);
        View sheetView = getLayoutInflater().inflate(R.layout.device_selection_sheet, null);
        bottomSheetDialog.setContentView(sheetView);

        RecyclerView rvDevices = sheetView.findViewById(R.id.rvDevices);
        sheetView.findViewById(R.id.btnCancelScan).setOnClickListener(v -> bottomSheetDialog.dismiss());

        deviceAdapter = new DeviceAdapter(discoveredDevices, device -> {
            selectedDevice = device;
            connectToVehicle(device);
            bottomSheetDialog.dismiss();
        });

        rvDevices.setLayoutManager(new LinearLayoutManager(this));
        rvDevices.setAdapter(deviceAdapter);
    }

    private void setupScrollAnimation() {
        nestedScrollView.setOnScrollChangeListener(
                (NestedScrollView.OnScrollChangeListener) (v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                    if (scrollY <= oldScrollY) {
                        return;
                    }
                    View child = v.getChildAt(0);
                    if (child == null) {
                        return;
                    }
                    int maxScroll = child.getMeasuredHeight() - v.getMeasuredHeight();
                    if (maxScroll > 0 && scrollY >= maxScroll) {
                        nestedScrollView.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener) null);
                        openFullScreenMap();
                    }
                });
    }

    private void openFullScreenMap() {
        Intent intent = new Intent(this, FullScreenMapActivity.class);

        double lat = 28.6139; // Default to Delhi
        double lng = 77.2090;
        double zoom = 13.0;
        boolean isParked = false;

        if (!isConnected) {
            SharedPreferences prefs = getSharedPreferences("SConnectPrefs", MODE_PRIVATE);
            float parkedLat = prefs.getFloat("last_parked_lat", 0.0f);
            float parkedLng = prefs.getFloat("last_parked_lng", 0.0f);
            if (parkedLat != 0.0f && parkedLng != 0.0f) {
                lat = parkedLat;
                lng = parkedLng;
                isParked = true;
                zoom = 15.0; // Zoom in a bit for parked location
            }
        }

        if (!isParked && mapplsMap != null) {
            LatLng currentPosition = mapplsMap.getCameraPosition().target;
            lat = currentPosition.getLatitude();
            lng = currentPosition.getLongitude();
            zoom = mapplsMap.getCameraPosition().zoom;
        }

        intent.putExtra("latitude", lat);
        intent.putExtra("longitude", lng);
        intent.putExtra("zoom", zoom);
        intent.putExtra("is_parked_location", isParked);

        startActivity(intent);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void openVehicleDetails() {
        Intent intent = new Intent(this, VehicleDetailsActivity.class);

        // Shared element transition for seamless expansion
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            android.util.Pair<View, String> p1 = android.util.Pair.create(cvDataCard, "dataCardTransition");
            android.util.Pair<View, String> p2 = android.util.Pair.create(tvOdoValue, "odoValueTransition");
            android.util.Pair<View, String> p3 = android.util.Pair.create(tvFuelValue, "fuelValueTransition");
            android.util.Pair<View, String> p4 = android.util.Pair.create(tvGearValue, "gearValueTransition");

            ActivityOptions options = ActivityOptions.makeSceneTransitionAnimation(
                    this, p1, p2, p3, p4);
            startActivity(intent, options.toBundle());
        } else {
            startActivity(intent);
        }
    }

    private void showDeviceSelectionSheet() {
        ensureDeviceSelectionSheet();
        discoveredDevices.clear();
        deviceAdapter.notifyDataSetChanged();
        bottomSheetDialog.show();

        ProgressBar pb = bottomSheetDialog.findViewById(R.id.pbScanning);
        if (pb != null)
            pb.setVisibility(View.VISIBLE);

        scanner.startScan(this, new SuzukiBleScanner.ScanResultListener() {
            @Override
            public void onDeviceFound(BluetoothDevice device, String deviceName, int rssi) {
                runOnUiThread(() -> {
                    if (!discoveredDevices.contains(device)) {
                        discoveredDevices.add(device);
                        deviceAdapter.notifyDataSetChanged();
                    }
                });
            }

            @Override
            public void onScanComplete() {
                runOnUiThread(() -> {
                    if (pb != null)
                        pb.setVisibility(View.GONE);
                });
            }
        });
    }

    private void connectToVehicle(BluetoothDevice device) {
        tvDeviceName.setText("Connecting...");
        ivBluetoothStatus.setAlpha(0.5f);

        Intent serviceIntent = new Intent(this, BleConnectionService.class);
        serviceIntent.putExtra("device", device);
        serviceIntent.putExtra("deviceName", device.getName());
        String savedUser = getSharedPreferences("SConnectPrefs", MODE_PRIVATE).getString("user_name", "USER");
        serviceIntent.putExtra("userName", savedUser);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
    }

    private void updateConnectionUI(String state) {
        runOnUiThread(() -> {
            tvDeviceName.setText(state);
            if (state.equals("READY")) {
                isConnected = true;
                ivBluetoothStatus.setAlpha(1.0f);
                ivBluetoothStatus.setColorFilter(Color.parseColor("#10B981"));
                btnPower.setColorFilter(Color.parseColor("#10B981"));

                // Update device name to show connected device
                if (selectedDevice != null && selectedDevice.getName() != null) {
                    tvDeviceName.setText(selectedDevice.getName());
                } else {
                    String cachedName = getSharedPreferences("SConnectPrefs", MODE_PRIVATE)
                            .getString("ble_device_name", "Ready");
                    tvDeviceName.setText(cachedName);
                }
            } else if (state.equals("CONNECTED")) {
                isConnected = true;
                ivBluetoothStatus.setAlpha(0.75f);
                ivBluetoothStatus.setColorFilter(Color.parseColor("#F59E0B"));
                btnPower.setColorFilter(Color.parseColor("#F59E0B"));
                tvDeviceName.setText("Initializing...");
            } else if (state.equals("DISCONNECTED")) {
                isConnected = false;
                ivBluetoothStatus.setAlpha(0.3f);
                ivBluetoothStatus.setColorFilter(Color.parseColor("#EF4444"));
                btnPower.setColorFilter(null);
                tvDeviceName.setText("Disconnected");
            } else if (state.equals("CONNECTING")) {
                isConnected = false;
                ivBluetoothStatus.setAlpha(0.5f);
                ivBluetoothStatus.setColorFilter(Color.parseColor("#F59E0B"));
                btnPower.setColorFilter(null);
                tvDeviceName.setText("Connecting...");
            }
            // Update map centering and markers based on connection status
            updateMapForConnectionStatus();
        });
    }

    private void updateMapForConnectionStatus() {
        if (mapplsMap == null) return;

        if (!isConnected) {
            SharedPreferences prefs = getSharedPreferences("SConnectPrefs", MODE_PRIVATE);
            float parkedLat = prefs.getFloat("last_parked_lat", 0.0f);
            float parkedLng = prefs.getFloat("last_parked_lng", 0.0f);

            if (lastMapConnectedState != null && !lastMapConnectedState
                    && parkedLat == lastParkedLat && parkedLng == lastParkedLng) {
                return;
            }
            lastMapConnectedState = false;
            lastParkedLat = parkedLat;
            lastParkedLng = parkedLng;

            if (parkedLat != 0.0f && parkedLng != 0.0f) {
                LatLng parkedLatLng = new LatLng(parkedLat, parkedLng);

                // Add or update marker
                if (parkedMarker != null) {
                    mapplsMap.removeMarker(parkedMarker);
                }
                parkedMarker = mapplsMap.addMarker(new MarkerOptions()
                        .position(parkedLatLng)
                        .title("Last Parked Location"));

                // Center map
                mapplsMap.animateCamera(CameraUpdateFactory.newLatLngZoom(parkedLatLng, 13.0));
            }
        } else {
            if (Boolean.TRUE.equals(lastMapConnectedState)) {
                return;
            }
            lastMapConnectedState = true;
            // If connected, remove parked marker
            if (parkedMarker != null) {
                mapplsMap.removeMarker(parkedMarker);
                parkedMarker = null;
            }
        }
    }

    private void updateVehicleData(int speed, int odo, float tripA, float tripB, char gear, int fuel, float mileageKmL) {
        runOnUiThread(() -> {
            if (tvSpeedValue != null)
                tvSpeedValue.setText(String.valueOf(speed));
            tvOdoValue.setText(String.format("%,d", odo));

            // Convert 1-6 bars to percentage (roughly)
            int fuelPercent = Math.min(100, Math.round((fuel / 6.0f) * 100));
            tvFuelValue.setText(String.format("%d%%", fuelPercent));

            tvGearValue.setText(String.valueOf(gear));
            tvTripAValue.setText(String.format("%.1f km", tripA));
            tvTripBValue.setText(String.format("%.1f km", tripB));

            // P3: Update mileage display
            if (tvMileageValue != null) {
                tvMileageValue.setText(mileageKmL > 0
                        ? String.format("%.1f", mileageKmL)
                        : "--");
            }
        });
    }

    private void disconnectFromVehicle() {
        // Stop the BLE service
        Intent serviceIntent = new Intent(this, BleConnectionService.class);
        stopService(serviceIntent);

        // Clear saved MAC address so it doesn't auto-connect again until explicitly connected
        getSharedPreferences("SConnectPrefs", MODE_PRIVATE)
                .edit()
                .remove("ble_mac_address")
                .apply();

        // Update UI immediately
        isConnected = false;
        tvDeviceName.setText("Disconnected");
        ivBluetoothStatus.setAlpha(0.3f);
        ivBluetoothStatus.setColorFilter(Color.parseColor("#EF4444"));
        btnPower.setColorFilter(null);

        Toast.makeText(this, "Disconnected from vehicle. Auto-connect disabled.", Toast.LENGTH_SHORT).show();
    }

    /**
     * P1: Refresh last parked time (Optional: currently no subtitle)
     * P2: Refresh trip count (Optional: currently no subtitle)
     */
    private void refreshDashboardCards() {
        // Subtitles were removed to fit 3 cards in a row.
        // This method is kept for future logic if needed.
    }
    private void checkPermissions() {
        List<String> permissions = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN);
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        } else {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }

        List<String> toRequest = new ArrayList<>();
        for (String p : permissions) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                toRequest.add(p);
            }
        }

        if (!toRequest.isEmpty()) {
            ActivityCompat.requestPermissions(this, toRequest.toArray(new String[0]), REQUEST_PERMISSIONS);
        }
    }

    @Override
    public void onMapReady(MapplsMap map) {
        this.mapplsMap = map;

        // Set default zoom to show ~4km x 4km area
        LatLng defaultLocation = new LatLng(28.6139, 77.2090); // Default to Delhi
        map.setCameraPosition(new CameraPosition.Builder()
                .target(defaultLocation)
                .zoom(13.0)
                .build());

        map.getStyle(new Style.OnStyleLoaded() {
            @Override
            public void onStyleLoaded(@androidx.annotation.NonNull Style style) {
                enableLocationComponent(style);
                updateMapForConnectionStatus();
            }
        });
    }

    @Override
    public void onMapError(int errorCode, String errorMessage) {
        Log.e("MainActivity", "Mappls Map Error (" + errorCode + "): " + errorMessage);
        runOnUiThread(() -> Toast.makeText(this, "Map Error: " + errorMessage, Toast.LENGTH_LONG).show());
    }

    private void enableLocationComponent(Style style) {
        if (PermissionsManager.areLocationPermissionsGranted(this)) {
            LocationComponent locationComponent = mapplsMap.getLocationComponent();
            LocationComponentActivationOptions options = LocationComponentActivationOptions.builder(this, style)
                    .build();
            locationComponent.activateLocationComponent(options);
            locationComponent.setLocationComponentEnabled(true);
            locationComponent.setCameraMode(CameraMode.TRACKING);
            locationComponent.setRenderMode(RenderMode.COMPASS);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        mapView.onStart();
    }

    @Override
    protected void onStop() {
        super.onStop();
        mapView.onStop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mapView.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        mapView.onSaveInstanceState(outState);
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        mapView.onLowMemory();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mapView.onPause();
        unregisterReceiver(serviceReceiver);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mapView.onResume();
        IntentFilter filter = new IntentFilter();
        filter.addAction(BleConnectionService.ACTION_STATE_CHANGE);
        filter.addAction(BleConnectionService.ACTION_VEHICLE_DATA);
        filter.addAction(NavigationService.ACTION_NAV_UPDATE);
        filter.addAction(NavigationService.ACTION_NAV_ARRIVED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(serviceReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(serviceReceiver, filter);
        }

        // Re-enable scroll listener when returning from full-screen map
        setupScrollAnimation();
        
        // Load initial state if available
        VehicleStateHolder state = VehicleStateHolder.getInstance();
        state.loadState(this);
        if (state.hasData()) {
            updateVehicleData(
                    state.getSpeed(),
                    state.getOdometer(),
                    state.getTripA(),
                    state.getTripB(),
                    state.getGear(),
                    state.getFuelLevel(),
                    state.getMileageKmL()
            );
        }

        // P1 + P2: Refresh Last Parked time and Trip count every time we return here
        refreshDashboardCards();

        // Update map for connection status
        updateMapForConnectionStatus();
        updateNavMirrorCard();
    }

    private void updateNavMirrorCard() {
        if (tvNavMirrorTitle == null || tvNavMirrorSubtitle == null) {
            return;
        }
        if (!NotificationAccessHelper.isGranted(this)) {
            tvNavMirrorTitle.setText("Google Maps Mirror: Permission Needed");
            tvNavMirrorSubtitle.setText("Tap to grant Notification Access for turn-by-turn cluster sync");
            cardNavMirror.setClickable(true);
            cardNavMirror.setFocusable(true);
            cardNavMirror.setOnClickListener(v -> NotificationAccessHelper.openSettings(this));
            return;
        }
        cardNavMirror.setOnClickListener(null);
        cardNavMirror.setClickable(false);
        cardNavMirror.setFocusable(false);
        NavigationStateHolder state = NavigationStateHolder.getInstance();
        if (state.isNavigating() && state.getLastInstruction() != null && !state.getLastInstruction().isEmpty()) {
            String distStr = state.getLastDistance() > 0
                    ? String.format(java.util.Locale.US, "%dm · ", state.getLastDistance())
                    : "";
            tvNavMirrorTitle.setText("Google Maps Mirror Active");
            tvNavMirrorSubtitle.setText(distStr + state.getLastInstruction());
        } else {
            tvNavMirrorTitle.setText("Google Maps Mirror Ready");
            tvNavMirrorSubtitle.setText("Start navigation in Google Maps to sync turns");
        }
    }
}
