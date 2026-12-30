package com.suzuki.sconnect.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.suzuki.sconnect.BuildConfig;
import com.suzuki.sconnect.R;
import com.suzuki.sconnect.ble.BleConnectionService;
import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;
import com.suzuki.sconnect.data.model.TripRecord;
import com.suzuki.sconnect.ui.activities.NavigationActivity;
import com.suzuki.sconnect.utils.DebugLogger;
import com.suzuki.sconnect.utils.NavigationStateHolder;

import java.util.Locale;
import java.util.UUID;

import io.realm.Realm;

/**
 * Foreground service that streams Google Maps notification turn-by-turn data to the bike cluster
 * and records trip metrics.
 */
public class NavigationService extends Service {

    private static final String TAG = "NavigationService";
    private static final String CHANNEL_ID = "NavigationServiceChannel";
    private static final int NOTIFICATION_ID = 101;

    public static final String ACTION_GMAPS_NAV_UPDATE = "com.suzuki.sconnect.ACTION_GMAPS_NAV_UPDATE";
    public static final String ACTION_GMAPS_NAV_STOP = "com.suzuki.sconnect.ACTION_GMAPS_NAV_STOP";
    public static final String ACTION_DEBUG_TEST_ICON = "com.suzuki.sconnect.ACTION_DEBUG_TEST_ICON";
    public static final String ACTION_DEBUG_SWEEP_ICONS = "com.suzuki.sconnect.ACTION_DEBUG_SWEEP_ICONS";

    public static final String ACTION_NAV_UPDATE = "com.suzuki.sconnect.ACTION_NAV_UPDATE";
    public static final String ACTION_NAV_ARRIVED = "com.suzuki.sconnect.ACTION_NAV_ARRIVED";

    public static final String EXTRA_DISTANCE = "distance";
    public static final String EXTRA_REMAINING_DISTANCE = "remainingDistance";
    public static final String EXTRA_TURN_ICON = "turnIcon";
    public static final String EXTRA_INSTRUCTION = "instruction";
    public static final String EXTRA_ETA = "eta";
    public static final String EXTRA_REROUTING = "rerouting";
    public static final String EXTRA_ICON_LIST = "iconList";
    public static final String EXTRA_SWEEP_INTERVAL_MS = "sweepIntervalMs";

    private static volatile boolean running = false;
    private static volatile NavigationService activeInstance;

    private LocationManager locationManager;
    private NotificationManager notificationManager;

    private final Handler clusterHandler = new Handler(Looper.getMainLooper());
    private static final long CLUSTER_INTERVAL_MS = 200;
    private static final long SYSTEM_STATUS_CACHE_MS = 1000L;
    private static final long NOTIFICATION_UPDATE_MIN_INTERVAL_MS = 1000L;
    private boolean isNavigationStarted = false;
    private boolean isDebugTestMode = false;
    private boolean usesInvertedChecksum = false;
    private long lastSystemCheckMs = 0L;
    private boolean cachedAirplaneMode = false;
    private boolean cachedHasGps = true;
    private long lastNotifUpdateMs = 0L;
    private String lastNotifInstruction = "";
    private int[] debugSweepIcons = null;
    private int debugSweepIndex = 0;
    private long debugSweepIntervalMs = 2000L;
    private boolean isRerouting = false;
    private int lastDistance = 0;
    private int lastRemainingDistance = 0;
    private int lastTurnIcon = SuzukiPacketBuilder.TurnIcon.NONE;
    private String lastEtaStr = "1200PM";
    private String lastInstruction = "Waiting for Google Maps";

    // Trip Recording
    private Realm realm;
    private String currentTripId = null;
    private int tripStartOdometer = -1;
    private int tripTopSpeedKmh = 0;
    private double tripTotalSpeedSum = 0;
    private int tripSpeedSamples = 0;

    private final BroadcastReceiver vehicleDataReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int speed = intent.getIntExtra("speed", 0);
            int odometer = intent.getIntExtra("odometer", -1);

            if (speed > tripTopSpeedKmh) {
                tripTopSpeedKmh = speed;
            }
            if (speed > 0) {
                tripTotalSpeedSum += speed;
                tripSpeedSamples++;
            }
            if (tripStartOdometer == -1 && odometer > 0) {
                tripStartOdometer = odometer;
            }
            if (tripStartOdometer >= 0 && odometer > tripStartOdometer && currentTripId != null && realm != null && !realm.isClosed()) {
                float distKm = odometer - tripStartOdometer;
                realm.executeTransactionAsync(r -> {
                    TripRecord t = r.where(TripRecord.class).equalTo("id", currentTripId).findFirst();
                    if (t != null) {
                        t.setDistanceKm(distKm);
                    }
                });
            }
        }
    };

    public static boolean isRunning() {
        return running;
    }

    /**
     * In-process fast path for live Google Maps updates when NavigationService is already running.
     * Avoids AMS startService IPC wait and dispatches a ?1 packet immediately.
     */
    public static boolean onLiveNavigationUpdate(int distance, int remainingDistance, int turnIcon,
            String instruction, String eta, boolean rerouting) {
        NavigationService svc = activeInstance;
        if (svc == null || !running || !svc.isNavigationStarted) {
            return false;
        }
        Runnable apply = () -> svc.applyNavigationUpdate(
                distance, remainingDistance, turnIcon, instruction, eta, rerouting);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply.run();
        } else {
            svc.clusterHandler.post(apply);
        }
        return true;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.d(TAG, "NavigationService created");
        running = true;
        activeInstance = this;
        usesInvertedChecksum = getSharedPreferences("SConnectPrefs", MODE_PRIVATE)
                .getBoolean("usesInvertedChecksum", false);
        createNotificationChannel();
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        realm = Realm.getDefaultInstance();

        IntentFilter filter = new IntentFilter(BleConnectionService.ACTION_VEHICLE_DATA);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(vehicleDataReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(vehicleDataReceiver, filter);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if ("STOP_NAVIGATION".equals(action) || ACTION_GMAPS_NAV_STOP.equals(action)) {
            stopAndExitCluster();
            return START_NOT_STICKY;
        }

        if (BuildConfig.DEBUG && ACTION_DEBUG_TEST_ICON.equals(action)) {
            handleDebugTestIcon(intent);
            return START_NOT_STICKY;
        }
        if (BuildConfig.DEBUG && ACTION_DEBUG_SWEEP_ICONS.equals(action)) {
            handleDebugSweepIcons(intent);
            return START_NOT_STICKY;
        }

        isDebugTestMode = false;
        clusterHandler.removeCallbacks(debugSweepRunnable);
        if (intent != null && intent.hasExtra(EXTRA_INSTRUCTION)) {
            lastDistance = intent.getIntExtra(EXTRA_DISTANCE, 0);
            lastRemainingDistance = intent.getIntExtra(EXTRA_REMAINING_DISTANCE, lastDistance);
            lastTurnIcon = intent.getIntExtra(EXTRA_TURN_ICON, SuzukiPacketBuilder.TurnIcon.NONE);
            lastInstruction = intent.getStringExtra(EXTRA_INSTRUCTION);
            lastEtaStr = intent.getStringExtra(EXTRA_ETA);
            isRerouting = intent.getBooleanExtra(EXTRA_REROUTING, false);
        } else {
            NavigationStateHolder state = NavigationStateHolder.getInstance();
            if (!state.isNavigating()) {
                Log.w(TAG, "No active Google Maps navigation state; stopping service.");
                stopSelf();
                return START_NOT_STICKY;
            }
            lastDistance = Math.max(0, state.getLastDistance());
            lastRemainingDistance = state.getLastRemainingDistance();
            lastTurnIcon = state.getLastTurnIcon();
            lastInstruction = state.getLastInstruction();
            lastEtaStr = state.getLastEta();
            isRerouting = state.isRerouting();
        }

        if (!isNavigationStarted) {
            running = true;
            activeInstance = this;
            usesInvertedChecksum = getSharedPreferences("SConnectPrefs", MODE_PRIVATE)
                    .getBoolean("usesInvertedChecksum", false);
            isNavigationStarted = true;
            startForeground(NOTIFICATION_ID, buildNotification(formatNotificationText()));
            lastNotifUpdateMs = SystemClock.elapsedRealtime();
            lastNotifInstruction = lastInstruction != null ? lastInstruction : "";
            BleConnectionService.setHighPriorityMode(true);
            sendIdentificationPacket();
            dispatchImmediateNavigationPacket();
            startTripRecording("Google Maps", "Navigation");
        } else {
            usesInvertedChecksum = getSharedPreferences("SConnectPrefs", MODE_PRIVATE)
                    .getBoolean("usesInvertedChecksum", false);
            updateNotificationIfNeeded();
            dispatchImmediateNavigationPacket();
        }

        return START_NOT_STICKY;
    }

    private void applyNavigationUpdate(int distance, int remainingDistance, int turnIcon,
            String instruction, String eta, boolean rerouting) {
        isDebugTestMode = false;
        clusterHandler.removeCallbacks(debugSweepRunnable);
        usesInvertedChecksum = getSharedPreferences("SConnectPrefs", MODE_PRIVATE)
                .getBoolean("usesInvertedChecksum", false);
        lastDistance = distance;
        lastRemainingDistance = remainingDistance;
        lastTurnIcon = turnIcon;
        lastInstruction = instruction;
        lastEtaStr = eta;
        isRerouting = rerouting;
        updateNotificationIfNeeded();
        dispatchImmediateNavigationPacket();
    }

    private void dispatchImmediateNavigationPacket() {
        clusterHandler.removeCallbacks(clusterRunnable);
        sendCurrentNavigationPacket();
        clusterHandler.postDelayed(clusterRunnable, CLUSTER_INTERVAL_MS);
    }

    private void handleDebugTestIcon(Intent intent) {
        clusterHandler.removeCallbacks(debugSweepRunnable);
        int iconId = intent.getIntExtra(EXTRA_TURN_ICON, SuzukiPacketBuilder.TurnIcon.STRAIGHT);
        int dist = intent.getIntExtra(EXTRA_DISTANCE, 250);
        int rem = intent.getIntExtra(EXTRA_REMAINING_DISTANCE, 500);
        applyDebugIconStep(iconId, dist, rem, "TEST_ICON");
    }

    private void handleDebugSweepIcons(Intent intent) {
        clusterHandler.removeCallbacks(debugSweepRunnable);
        int[] icons = intent.getIntArrayExtra(EXTRA_ICON_LIST);
        if (icons == null || icons.length == 0) {
            icons = new int[46];
            for (int i = 0; i < 46; i++) {
                icons[i] = i + 1;
            }
        }
        debugSweepIcons = icons;
        debugSweepIndex = 0;
        debugSweepIntervalMs = Math.max(500L, intent.getLongExtra(EXTRA_SWEEP_INTERVAL_MS, 2000L));
        clusterHandler.post(debugSweepRunnable);
    }

    private void applyDebugIconStep(int iconId, int dist, int rem, String sourceTag) {
        isDebugTestMode = true;
        isRerouting = false;
        lastDistance = dist;
        lastRemainingDistance = rem;
        lastTurnIcon = iconId;
        lastEtaStr = "1200PM";
        String label = SuzukiPacketBuilder.getTurnIconLabel(iconId);
        lastInstruction = "Icon #" + iconId + ": " + label;

        DebugLogger.i("DebugIconTest", sourceTag + " icon=" + iconId + " label=" + label
                + " clusterReady=" + BleConnectionService.isClusterReady);

        NavigationStateHolder.getInstance().setNavigationUpdate(
                lastDistance, lastRemainingDistance, lastTurnIcon, lastInstruction, lastEtaStr, false);
        Intent uiIntent = new Intent(ACTION_NAV_UPDATE);
        uiIntent.setPackage(getPackageName());
        uiIntent.putExtra(EXTRA_DISTANCE, lastDistance);
        uiIntent.putExtra(EXTRA_REMAINING_DISTANCE, lastRemainingDistance);
        uiIntent.putExtra(EXTRA_TURN_ICON, lastTurnIcon);
        uiIntent.putExtra(EXTRA_INSTRUCTION, lastInstruction);
        uiIntent.putExtra(EXTRA_ETA, lastEtaStr);
        uiIntent.putExtra(EXTRA_REROUTING, false);
        sendBroadcast(uiIntent);

        if (!isNavigationStarted) {
            isNavigationStarted = true;
            startForeground(NOTIFICATION_ID, buildNotification(formatNotificationText()));
            if (BleConnectionService.isClusterReady) {
                sendIdentificationPacket();
                clusterHandler.post(clusterRunnable);
            }
        } else {
            updateNotification();
        }

        if (!BleConnectionService.isClusterReady) {
            SharedPreferences prefs = getSharedPreferences("SConnectPrefs", MODE_PRIVATE);
            boolean usesImg = prefs.getBoolean("usesInvertedChecksum", false);
            byte[] packet = SuzukiPacketBuilder.buildNavigationPacket(
                    lastDistance, lastRemainingDistance, lastTurnIcon, lastEtaStr, "1", true, usesImg);
            DebugLogger.logPacket("DebugIconTest", "Offline ?1 preview (" + label + ")", packet);
        }
    }

    private final Runnable debugSweepRunnable = new Runnable() {
        @Override
        public void run() {
            if (debugSweepIcons == null || debugSweepIndex >= debugSweepIcons.length) {
                DebugLogger.i("DebugIconTest", "SWEEP completed");
                stopAndExitCluster();
                return;
            }
            int iconId = debugSweepIcons[debugSweepIndex];
            applyDebugIconStep(iconId, 250, 500,
                    "SWEEP(" + (debugSweepIndex + 1) + "/" + debugSweepIcons.length + ")");
            debugSweepIndex++;
            clusterHandler.postDelayed(this, debugSweepIntervalMs);
        }
    };

    private void stopAndExitCluster() {
        running = false;
        isNavigationStarted = false;
        isDebugTestMode = false;
        clusterHandler.removeCallbacks(clusterRunnable);
        clusterHandler.removeCallbacks(debugSweepRunnable);
        BleConnectionService.setHighPriorityMode(false);

        if (BleConnectionService.isClusterReady) {
            byte[] exitPacket = SuzukiPacketBuilder.buildNavigationPacket(
                    0, 0, SuzukiPacketBuilder.TurnIcon.NONE, lastEtaStr, "5", false, usesInvertedChecksum);
            sendBlePacket(exitPacket);
        }

        finalizeTripRecording();
        Intent arrivedIntent = new Intent(ACTION_NAV_ARRIVED);
        arrivedIntent.setPackage(getPackageName());
        sendBroadcast(arrivedIntent);
        stopSelf();
    }

    private final Runnable clusterRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isNavigationStarted) {
                return;
            }
            if (!BleConnectionService.isClusterReady) {
                // Keep polling slowly so streaming resumes if readiness recovers transiently.
                clusterHandler.postDelayed(this, 1000L);
                return;
            }
            sendCurrentNavigationPacket();
            clusterHandler.postDelayed(this, CLUSTER_INTERVAL_MS);
        }
    };

    private void sendCurrentNavigationPacket() {
        if (!isNavigationStarted || !BleConnectionService.isClusterReady) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (lastSystemCheckMs == 0L || (now - lastSystemCheckMs) >= SYSTEM_STATUS_CACHE_MS) {
            cachedAirplaneMode = Settings.Global.getInt(
                    getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
            cachedHasGps = locationManager != null
                    && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
            lastSystemCheckMs = now;
        }

        String statusCode;
        if (cachedAirplaneMode) {
            statusCode = "0";
        } else if (isRerouting) {
            statusCode = "2";
        } else if (!cachedHasGps) {
            statusCode = "4";
        } else {
            statusCode = "1";
        }

        byte[] packet = SuzukiPacketBuilder.buildNavigationPacket(
                Math.max(0, lastDistance),
                Math.max(0, lastRemainingDistance),
                lastTurnIcon,
                lastEtaStr,
                statusCode,
                true,
                usesInvertedChecksum);
        sendBlePacket(packet);
    }

    private void sendIdentificationPacket() {
        SharedPreferences prefs = getSharedPreferences("SConnectPrefs", MODE_PRIVATE);
        String userName = prefs.getString("user_name", "USER");

        byte[] packet = SuzukiPacketBuilder.buildIdentificationPacket(userName, false, usesInvertedChecksum);
        sendBlePacket(packet);
    }

    private void sendBlePacket(byte[] packet) {
        if (!BleConnectionService.sendPacketDirect(packet)) {
            Intent intent = new Intent(BleConnectionService.ACTION_SEND_PACKET);
            intent.setPackage(getPackageName());
            intent.putExtra(BleConnectionService.EXTRA_PACKET, packet);
            sendBroadcast(intent);
        }
    }

    private void startTripRecording(String originName, String destName) {
        tripStartOdometer = -1;
        tripTopSpeedKmh = 0;
        tripTotalSpeedSum = 0;
        tripSpeedSamples = 0;
        currentTripId = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();

        realm.executeTransactionAsync(r -> {
            TripRecord trip = r.createObject(TripRecord.class, currentTripId);
            trip.setStartTimeMs(now);
            trip.setStartPlaceName(originName);
            trip.setEndPlaceName(destName);
            trip.setStatus("IN_PROGRESS");
        });
    }

    private void finalizeTripRecording() {
        if (currentTripId == null || realm == null || realm.isClosed()) {
            return;
        }
        final String tripId = currentTripId;
        currentTripId = null;

        long endTime = System.currentTimeMillis();
        int topSpeed = tripTopSpeedKmh;
        float avgSpeed = tripSpeedSamples > 0 ? (float) (tripTotalSpeedSum / tripSpeedSamples) : 0f;

        realm.executeTransactionAsync(r -> {
            TripRecord trip = r.where(TripRecord.class).equalTo("id", tripId).findFirst();
            if (trip != null) {
                if (trip.getDistanceKm() == 0 && tripStartOdometer >= 0) {
                    trip.setDistanceKm(0);
                }
                trip.setEndTimeMs(endTime);
                trip.setTopSpeedKmh(topSpeed);
                trip.setAvgSpeedKmh(avgSpeed);
                trip.setStatus("COMPLETED");
            }
        });
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel serviceChannel = new NotificationChannel(
                    CHANNEL_ID,
                    "Navigation Service Channel",
                    NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(serviceChannel);
            }
        }
    }

    private Notification buildNotification(String text) {
        Intent notificationIntent = new Intent(this, NavigationActivity.class);
        notificationIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(this,
                0, notificationIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, NavigationService.class);
        stopIntent.setAction(ACTION_GMAPS_NAV_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("RideSync Navigation Mirror")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_location_pin)
                .setContentIntent(pendingIntent)
                .addAction(android.R.drawable.ic_delete, "Stop", stopPendingIntent)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    private String formatNotificationText() {
        String instr = (lastInstruction == null || lastInstruction.isEmpty())
                ? "Google Maps Active" : lastInstruction;
        if (lastDistance > 0) {
            return String.format(Locale.US, "%s (%dm)", instr, lastDistance);
        }
        return instr;
    }

    private void updateNotificationIfNeeded() {
        long now = SystemClock.elapsedRealtime();
        String currentInstr = lastInstruction != null ? lastInstruction : "";
        if (!currentInstr.equals(lastNotifInstruction)
                || (now - lastNotifUpdateMs) >= NOTIFICATION_UPDATE_MIN_INTERVAL_MS) {
            lastNotifInstruction = currentInstr;
            lastNotifUpdateMs = now;
            updateNotification();
        }
    }

    private void updateNotification() {
        if (notificationManager != null) {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(formatNotificationText()));
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (activeInstance == this) {
            activeInstance = null;
        }
        isNavigationStarted = false;
        isDebugTestMode = false;
        clusterHandler.removeCallbacks(clusterRunnable);
        clusterHandler.removeCallbacks(debugSweepRunnable);
        BleConnectionService.setHighPriorityMode(false);
        finalizeTripRecording();
        try {
            unregisterReceiver(vehicleDataReceiver);
        } catch (Exception ignored) {
        }
        if (realm != null && !realm.isClosed()) {
            realm.close();
        }
        super.onDestroy();
        Log.d(TAG, "NavigationService destroyed");
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
