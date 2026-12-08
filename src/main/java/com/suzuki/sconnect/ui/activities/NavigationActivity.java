package com.suzuki.sconnect.ui.activities;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;

import com.suzuki.sconnect.BuildConfig;
import com.suzuki.sconnect.R;
import com.suzuki.sconnect.ble.BleConnectionService;
import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;
import com.suzuki.sconnect.notifications.GoogleMapsNotificationParser;
import com.suzuki.sconnect.notifications.NotificationAccessHelper;
import com.suzuki.sconnect.services.NavigationService;
import com.suzuki.sconnect.utils.DebugLogger;
import com.suzuki.sconnect.utils.NavigationStateHolder;

import java.util.Locale;

/**
 * Displays live turn-by-turn navigation mirrored from Google Maps notifications.
 */
public class NavigationActivity extends AppCompatActivity {

    private CardView guidanceCard;
    private CardView permissionCard;
    private TextView tvDistance;
    private TextView tvInstruction;
    private TextView tvEta;
    private TextView tvStatusHint;
    private ImageView maneuverIcon;
    private ImageButton btnStopNav;
    private Button btnOpenMaps;
    private Button btnGrantAccess;
    private TextView tvDebugIconLabel;
    private int debugIconId = SuzukiPacketBuilder.TurnIcon.TURN_LEFT;

    private final BroadcastReceiver navUpdateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            String action = intent.getAction();
            if (NavigationService.ACTION_NAV_UPDATE.equals(action)) {
                int distance = intent.getIntExtra(NavigationService.EXTRA_DISTANCE, 0);
                int remaining = intent.getIntExtra(NavigationService.EXTRA_REMAINING_DISTANCE, 0);
                int turnIcon = intent.getIntExtra(NavigationService.EXTRA_TURN_ICON, 46);
                String instruction = intent.getStringExtra(NavigationService.EXTRA_INSTRUCTION);
                String eta = intent.getStringExtra(NavigationService.EXTRA_ETA);
                updateGuidanceUI(distance, remaining, turnIcon, instruction, eta);
            } else if (NavigationService.ACTION_NAV_ARRIVED.equals(action)) {
                showIdleState();
            }
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_navigation);

        guidanceCard = findViewById(R.id.guidance_card);
        permissionCard = findViewById(R.id.permission_card);
        tvDistance = findViewById(R.id.tv_distance);
        tvInstruction = findViewById(R.id.tv_instruction);
        tvEta = findViewById(R.id.tv_eta);
        tvStatusHint = findViewById(R.id.tv_nav_status_hint);
        maneuverIcon = findViewById(R.id.maneuver_icon);
        btnStopNav = findViewById(R.id.btn_stop_nav);
        btnOpenMaps = findViewById(R.id.btn_open_google_maps);
        btnGrantAccess = findViewById(R.id.btn_grant_notification_access);

        findViewById(R.id.btn_back_nav).setOnClickListener(v -> finish());

        btnStopNav.setOnClickListener(v -> {
            if (NavigationService.isRunning()) {
                Intent stopIntent = new Intent(this, NavigationService.class);
                stopIntent.setAction(NavigationService.ACTION_GMAPS_NAV_STOP);
                startService(stopIntent);
            }
            NavigationStateHolder.getInstance().clear();
            showIdleState();
        });

        btnGrantAccess.setOnClickListener(v -> NotificationAccessHelper.openSettings(this));
        btnOpenMaps.setOnClickListener(v -> openGoogleMaps());

        setupDebugIconTester();
    }

    private void setupDebugIconTester() {
        CardView debugCard = findViewById(R.id.debug_icon_card);
        if (!BuildConfig.DEBUG || debugCard == null) {
            return;
        }
        debugCard.setVisibility(View.GONE);
        View titleView = findViewById(R.id.tv_nav_title);
        if (titleView != null) {
            titleView.setOnLongClickListener(v -> {
                boolean show = debugCard.getVisibility() != View.VISIBLE;
                debugCard.setVisibility(show ? View.VISIBLE : View.GONE);
                return true;
            });
        }
        tvDebugIconLabel = findViewById(R.id.tv_debug_icon_label);
        updateDebugIconLabel();

        findViewById(R.id.btn_debug_prev_icon).setOnClickListener(v -> {
            debugIconId = (debugIconId <= 1) ? 46 : debugIconId - 1;
            sendDebugIcon(debugIconId);
        });
        findViewById(R.id.btn_debug_next_icon).setOnClickListener(v -> {
            debugIconId = (debugIconId >= 46) ? 1 : debugIconId + 1;
            sendDebugIcon(debugIconId);
        });
        findViewById(R.id.btn_debug_sweep_ambiguous).setOnClickListener(v -> {
            // Key IDs that vary across cluster hardware or merit visual confirmation
            int[] keyIds = {10, 11, 12, 13, 14, 27, 28, 29, 30, 31, 32, 33, 38, 39, 43, 44, 45, 46};
            startDebugSweep(keyIds);
        });
        findViewById(R.id.btn_debug_sweep_all).setOnClickListener(v -> startDebugSweep(null));
    }

    private void updateDebugIconLabel() {
        if (tvDebugIconLabel != null) {
            tvDebugIconLabel.setText("Icon #" + debugIconId + ": "
                    + SuzukiPacketBuilder.getTurnIconLabel(debugIconId));
        }
    }

    private void sendDebugIcon(int iconId) {
        updateDebugIconLabel();
        if (!BleConnectionService.isClusterReady) {
            String label = SuzukiPacketBuilder.getTurnIconLabel(iconId);
            String previewInstr = "Preview #" + iconId + ": " + label;
            byte[] pkt = SuzukiPacketBuilder.buildNavigationPacket(250, 500, iconId, "1200PM", "1", true, false);
            DebugLogger.i("DebugIconTest", "OFFLINE_PREVIEW icon=" + iconId + " label=" + label);
            DebugLogger.logPacket("DebugIconTest", "Offline ?1 (" + label + ")", pkt);
            updateGuidanceUI(250, 500, iconId, previewInstr, "1200PM");
            Toast.makeText(this, "Cluster not connected — logged #" + iconId + " (" + label + ")", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, NavigationService.class);
        intent.setAction(NavigationService.ACTION_DEBUG_TEST_ICON);
        intent.putExtra(NavigationService.EXTRA_TURN_ICON, iconId);
        intent.putExtra(NavigationService.EXTRA_DISTANCE, 250);
        intent.putExtra(NavigationService.EXTRA_REMAINING_DISTANCE, 500);
        startForegroundService(intent);
    }

    private void startDebugSweep(int[] iconIds) {
        if (!BleConnectionService.isClusterReady) {
            Toast.makeText(this, "Connect bike cluster via BLE before sweeping icons", Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(this, NavigationService.class);
        intent.setAction(NavigationService.ACTION_DEBUG_SWEEP_ICONS);
        if (iconIds != null) {
            intent.putExtra(NavigationService.EXTRA_ICON_LIST, iconIds);
        }
        intent.putExtra(NavigationService.EXTRA_SWEEP_INTERVAL_MS, 2000L);
        startForegroundService(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter();
        filter.addAction(NavigationService.ACTION_NAV_UPDATE);
        filter.addAction(NavigationService.ACTION_NAV_ARRIVED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(navUpdateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(navUpdateReceiver, filter);
        }
        refreshUI();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(navUpdateReceiver);
        } catch (Exception ignored) {
        }
    }

    private void refreshUI() {
        boolean hasAccess = NotificationAccessHelper.isGranted(this);
        permissionCard.setVisibility(hasAccess ? View.GONE : View.VISIBLE);

        NavigationStateHolder state = NavigationStateHolder.getInstance();
        if (state.isNavigating() && state.getLastInstruction() != null && !state.getLastInstruction().isEmpty()) {
            updateGuidanceUI(
                    Math.max(0, state.getLastDistance()),
                    state.getLastRemainingDistance(),
                    state.getLastTurnIcon(),
                    state.getLastInstruction(),
                    state.getLastEta());
        } else {
            showIdleState();
        }
    }

    private void showIdleState() {
        guidanceCard.setVisibility(View.GONE);
        tvStatusHint.setVisibility(View.VISIBLE);
        tvStatusHint.setText(NotificationAccessHelper.isGranted(this)
                ? "Start navigation in Google Maps. Turn-by-turn directions will mirror automatically to your bike cluster."
                : "Enable Notification Access first, then start navigation in Google Maps.");
    }

    private void updateGuidanceUI(int distanceMeters, int remainingMeters, int turnIconId,
            String instruction, String eta) {
        tvStatusHint.setVisibility(View.GONE);
        guidanceCard.setVisibility(View.VISIBLE);

        String distText = formatMeters(distanceMeters);
        tvDistance.setText(distanceMeters > 0 ? "In " + distText : "Now");
        tvInstruction.setText(instruction != null ? instruction : "");

        String remText = remainingMeters > 0 ? formatMeters(remainingMeters) + " left" : "";
        String etaText = (eta != null && !eta.isEmpty()) ? "ETA " + eta : "";
        if (!remText.isEmpty() && !etaText.isEmpty()) {
            tvEta.setText(remText + " · " + etaText);
        } else {
            tvEta.setText(!remText.isEmpty() ? remText : etaText);
        }

        applyManeuverPreviewIcon(maneuverIcon, turnIconId);
    }

    private String formatMeters(int meters) {
        if (meters < 1000) {
            return String.format(Locale.US, "%d m", meters);
        }
        return String.format(Locale.US, "%.1f km", meters / 1000.0);
    }

    private void openGoogleMaps() {
        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(
                GoogleMapsNotificationParser.GOOGLE_MAPS_PACKAGE);
        if (launchIntent != null) {
            startActivity(launchIntent);
        } else {
            Toast.makeText(this, "Google Maps app not installed", Toast.LENGTH_LONG).show();
        }
    }

    private void applyManeuverPreviewIcon(ImageView view, int iconId) {
        view.setRotation(0f);
        view.setScaleX(1f);

        if (iconId >= 46) {
            view.setImageDrawable(null);
            return;
        }

        switch (iconId) {
            case 2: // Sharp Left (135° down-left)
            case 29: // Fork Sharp Left
            case 34: // Curve Left Loop
            case 35: // Curve Left S
                view.setImageResource(R.drawable.ic_nav_sharp_left);
                break;
            case 3: // Slight Left (45° up-left)
            case 27: // Fork Left
            case 31: // Merge Left
            case 38: // Off-Ramp Left (segmented LCD)
            case 44: // Off-Ramp Left
                view.setImageResource(R.drawable.ic_nav_slight_left);
                break;
            case 5: // Sharp Right (135° down-right)
            case 30: // Fork Sharp Right
            case 36: // Curve Right Loop
            case 37: // Curve Right S
                view.setImageResource(R.drawable.ic_nav_sharp_left);
                view.setScaleX(-1f);
                break;
            case 6: // Slight Right (45° up-right)
            case 10: // Off-Ramp Right
            case 28: // Fork Right
            case 32: // Merge Right
                view.setImageResource(R.drawable.ic_nav_slight_left);
                view.setScaleX(-1f);
                break;
            case 1:
            case 11:
            case 13:
                view.setImageResource(R.drawable.ic_nav_turn_left);
                break;
            case 4:
            case 12:
            case 14:
                view.setImageResource(R.drawable.ic_nav_turn_right);
                break;
            case 7: // CCW U-Turn
                view.setImageResource(R.drawable.ic_nav_uturn);
                break;
            case 39: // CW U-Turn (India LHT)
                view.setImageResource(R.drawable.ic_nav_uturn);
                view.setScaleX(-1f);
                break;
            case 9:
                view.setImageResource(R.drawable.ic_nav_destination);
                break;
            case 15: // Depart SE
                view.setImageResource(R.drawable.ic_nav_straight);
                view.setRotation(135f);
                break;
            case 16: // Depart S
                view.setImageResource(R.drawable.ic_nav_straight);
                view.setRotation(180f);
                break;
            case 17: // Depart SW
                view.setImageResource(R.drawable.ic_nav_straight);
                view.setRotation(225f);
                break;
            case 18: // Depart W
                view.setImageResource(R.drawable.ic_nav_straight);
                view.setRotation(270f);
                break;
            case 19: // Depart NW
                view.setImageResource(R.drawable.ic_nav_straight);
                view.setRotation(315f);
                break;
            case 41: // Depart NE
                view.setImageResource(R.drawable.ic_nav_straight);
                view.setRotation(45f);
                break;
            case 42: // Depart E
                view.setImageResource(R.drawable.ic_nav_straight);
                view.setRotation(90f);
                break;
            case 20:
            case 21:
            case 22:
            case 23:
            case 24:
            case 25:
            case 26:
            case 45:
                view.setImageResource(R.drawable.ic_nav_roundabout);
                break;
            case 8:
            case 33:
            case 40: // Depart N
            case 43: // Ferry
            default:
                view.setImageResource(R.drawable.ic_nav_straight);
                break;
        }
    }
}
