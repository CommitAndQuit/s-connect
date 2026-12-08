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

import com.suzuki.sconnect.R;
import com.suzuki.sconnect.notifications.GoogleMapsNotificationParser;
import com.suzuki.sconnect.notifications.NotificationAccessHelper;
import com.suzuki.sconnect.services.NavigationService;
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

        maneuverIcon.setImageResource(mapTurnIconToDrawable(turnIconId));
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

    private int mapTurnIconToDrawable(int iconId) {
        switch (iconId) {
            case 1:
            case 2:
            case 3:
            case 27:
            case 29:
            case 31:
                return R.drawable.ic_nav_turn_left;
            case 4:
            case 5:
            case 6:
            case 10:
            case 28:
            case 30:
            case 32:
                return R.drawable.ic_nav_turn_right;
            case 7:
            case 39:
                return R.drawable.ic_nav_uturn;
            case 9:
                return R.drawable.ic_nav_destination;
            case 20:
            case 21:
            case 22:
            case 23:
            case 24:
            case 25:
            case 26:
            case 45:
                return R.drawable.ic_nav_roundabout;
            case 8:
            default:
                return R.drawable.ic_nav_straight;
        }
    }
}
