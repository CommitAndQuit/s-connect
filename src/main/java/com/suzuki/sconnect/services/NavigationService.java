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
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.suzuki.sconnect.R;
import com.suzuki.sconnect.ble.BleConnectionService;
import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;
import com.suzuki.sconnect.data.model.TripRecord;
import com.suzuki.sconnect.ui.activities.NavigationActivity;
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

    public static final String ACTION_NAV_UPDATE = "com.suzuki.sconnect.ACTION_NAV_UPDATE";
    public static final String ACTION_NAV_ARRIVED = "com.suzuki.sconnect.ACTION_NAV_ARRIVED";

    public static final String EXTRA_DISTANCE = "distance";
    public static final String EXTRA_REMAINING_DISTANCE = "remainingDistance";
    public static final String EXTRA_TURN_ICON = "turnIcon";
    public static final String EXTRA_INSTRUCTION = "instruction";
    public static final String EXTRA_ETA = "eta";
    public static final String EXTRA_REROUTING = "rerouting";

    private static volatile boolean running = false;

    private LocationManager locationManager;
    private NotificationManager notificationManager;

    private final Handler clusterHandler = new Handler(Looper.getMainLooper());
    private static final long CLUSTER_INTERVAL_MS = 200;
    private boolean isNavigationStarted = false;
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

    @Override
    public void onCreate() {
        super.onCreate();
        Log.d(TAG, "NavigationService created");
        running = true;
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
            isNavigationStarted = true;
            startForeground(NOTIFICATION_ID, buildNotification(formatNotificationText()));
            sendIdentificationPacket();
            clusterHandler.post(clusterRunnable);
            startTripRecording("Google Maps", "Navigation");
        } else {
            updateNotification();
        }

        return START_NOT_STICKY;
    }

    private void stopAndExitCluster() {
        isNavigationStarted = false;
        clusterHandler.removeCallbacks(clusterRunnable);

        if (BleConnectionService.isClusterReady) {
            SharedPreferences prefs = getSharedPreferences("SConnectPrefs", MODE_PRIVATE);
            boolean usesImg = prefs.getBoolean("usesInvertedChecksum", false);
            byte[] exitPacket = SuzukiPacketBuilder.buildNavigationPacket(
                    0, 0, SuzukiPacketBuilder.TurnIcon.NONE, lastEtaStr, "5", false, usesImg);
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
            if (!isNavigationStarted || !BleConnectionService.isClusterReady) {
                return;
            }

            SharedPreferences prefs = getSharedPreferences("SConnectPrefs", MODE_PRIVATE);
            boolean usesImg = prefs.getBoolean("usesInvertedChecksum", false);

            boolean airplaneMode = Settings.System.getInt(
                    getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
            boolean hasGps = locationManager != null
                    && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);

            String statusCode;
            if (airplaneMode) {
                statusCode = "0";
            } else if (isRerouting) {
                statusCode = "2";
            } else if (!hasGps) {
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
                    usesImg);
            sendBlePacket(packet);

            clusterHandler.postDelayed(this, CLUSTER_INTERVAL_MS);
        }
    };

    private void sendIdentificationPacket() {
        SharedPreferences prefs = getSharedPreferences("SConnectPrefs", MODE_PRIVATE);
        boolean usesImg = prefs.getBoolean("usesInvertedChecksum", false);
        String userName = prefs.getString("user_name", "USER");

        byte[] packet = SuzukiPacketBuilder.buildIdentificationPacket(userName, false, usesImg);
        sendBlePacket(packet);
    }

    private void sendBlePacket(byte[] packet) {
        Intent intent = new Intent(BleConnectionService.ACTION_SEND_PACKET);
        intent.setPackage(getPackageName());
        intent.putExtra(BleConnectionService.EXTRA_PACKET, packet);
        sendBroadcast(intent);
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
                .setContentTitle("SConnect Navigation Mirror")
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

    private void updateNotification() {
        if (notificationManager != null) {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(formatNotificationText()));
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        isNavigationStarted = false;
        clusterHandler.removeCallbacks(clusterRunnable);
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
