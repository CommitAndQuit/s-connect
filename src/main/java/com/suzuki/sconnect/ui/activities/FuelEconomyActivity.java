package com.suzuki.sconnect.ui.activities;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.google.android.material.textfield.TextInputEditText;
import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.FuelRefillRepository;
import com.suzuki.sconnect.data.model.FuelRefillRecord;
import com.suzuki.sconnect.ui.fragments.FuelEconomyOverviewFragment;
import com.suzuki.sconnect.ui.fragments.FuelRefillHistoryFragment;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Fuel Economy Activity
 *
 * Tracks odometer + fuel refill history (manual entry and automated HP Pay notification parsing)
 * with full-tank-to-full-tank efficiency analytics.
 */
public class FuelEconomyActivity extends AppCompatActivity {

    public static final String EXTRA_CONFIRM_REFILL_ID = "extra_confirm_refill_id";
    public static final String EXTRA_OPEN_ADD_SHEET = "extra_open_add_sheet";
    public static final String EXTRA_PREFILL_TIMESTAMP_MS = "extra_prefill_timestamp_ms";
    public static final String EXTRA_PREFILL_ODO = "extra_prefill_odo";

    private ViewPager2 viewPager;
    private TabLayout tabLayout;
    private boolean isReceiverRegistered = false;
    private final SimpleDateFormat dateTimeFmt = new SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US);

    private final BroadcastReceiver refillUpdateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (FuelRefillRepository.ACTION_REFILL_UPDATED.equals(intent.getAction())) {
                refreshChildFragments();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fuel_economy);

        Toolbar toolbar = findViewById(R.id.toolbar_fuel);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Fuel Economy");
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        viewPager = findViewById(R.id.pager_fuel);
        tabLayout = findViewById(R.id.tabs_fuel);
        FloatingActionButton fabAdd = findViewById(R.id.fab_add_refill);

        FuelPagerAdapter adapter = new FuelPagerAdapter(this);
        viewPager.setAdapter(adapter);

        new TabLayoutMediator(tabLayout, viewPager, (tab, position) -> {
            if (position == 0) {
                tab.setText("OVERVIEW");
            } else {
                tab.setText("REFILL LOG");
            }
        }).attach();

        fabAdd.setOnClickListener(v -> openAddRefillSheet(
                System.currentTimeMillis(),
                FuelRefillRepository.getPreferredOdometer(this)));

        handleLaunchIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!isReceiverRegistered) {
            IntentFilter filter = new IntentFilter(FuelRefillRepository.ACTION_REFILL_UPDATED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(refillUpdateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(refillUpdateReceiver, filter);
            }
            isReceiverRegistered = true;
        }
        refreshChildFragments();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isReceiverRegistered) {
            try {
                unregisterReceiver(refillUpdateReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            isReceiverRegistered = false;
        }
    }

    public void openFirstPendingRefill() {
        List<FuelRefillRecord> all = FuelRefillRepository.getAllRefills();
        for (FuelRefillRecord r : all) {
            if (r.isNeedsOdoConfirmation()) {
                viewPager.setCurrentItem(1, true);
                openEditRefillSheet(r);
                return;
            }
        }
    }

    public void openAddRefillSheet(long prefillTimestampMs, int prefillOdo) {
        showRefillSheet(null, prefillTimestampMs, prefillOdo);
    }

    public void openEditRefillSheet(FuelRefillRecord existing) {
        if (existing == null) {
            return;
        }
        showRefillSheet(existing, existing.getTimestampMs(), existing.getOdometerKm());
    }

    private void handleLaunchIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String confirmId = intent.getStringExtra(EXTRA_CONFIRM_REFILL_ID);
        if (confirmId != null && !confirmId.isEmpty()) {
            FuelRefillRecord record = FuelRefillRepository.getRefillById(confirmId);
            if (record != null) {
                viewPager.setCurrentItem(1, false);
                openEditRefillSheet(record);
            }
            intent.removeExtra(EXTRA_CONFIRM_REFILL_ID);
            return;
        }

        if (intent.getBooleanExtra(EXTRA_OPEN_ADD_SHEET, false)) {
            long ts = intent.getLongExtra(EXTRA_PREFILL_TIMESTAMP_MS, System.currentTimeMillis());
            int odo = intent.getIntExtra(EXTRA_PREFILL_ODO,
                    FuelRefillRepository.getPreferredOdometer(this));
            openAddRefillSheet(ts, odo);
            intent.removeExtra(EXTRA_OPEN_ADD_SHEET);
        }
    }

    private void showRefillSheet(FuelRefillRecord existing, long initialTimestampMs, int initialOdo) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View sheetView = getLayoutInflater().inflate(R.layout.bottom_sheet_add_refill, null);
        dialog.setContentView(sheetView);

        TextView tvTitle = sheetView.findViewById(R.id.tv_sheet_title);
        TextView tvSubtitle = sheetView.findViewById(R.id.tv_sheet_subtitle);
        TextInputEditText etLitres = sheetView.findViewById(R.id.et_refill_litres);
        TextInputEditText etOdo = sheetView.findViewById(R.id.et_refill_odo);
        MaterialButton btnUseBleOdo = sheetView.findViewById(R.id.btn_use_ble_odo);
        TextInputEditText etDateTime = sheetView.findViewById(R.id.et_refill_datetime);
        SwitchMaterial switchFullTank = sheetView.findViewById(R.id.switch_full_tank);
        TextView tvWarning = sheetView.findViewById(R.id.tv_sheet_warning);
        MaterialButton btnDelete = sheetView.findViewById(R.id.btn_delete_refill);
        MaterialButton btnSave = sheetView.findViewById(R.id.btn_save_refill);

        final Calendar selectedCal = Calendar.getInstance();
        selectedCal.setTimeInMillis(initialTimestampMs > 0 ? initialTimestampMs : System.currentTimeMillis());
        etDateTime.setText(dateTimeFmt.format(selectedCal.getTime()));

        int syncedBleOdo = FuelRefillRepository.getPreferredOdometer(this);
        if (syncedBleOdo > 0) {
            btnUseBleOdo.setVisibility(View.VISIBLE);
            btnUseBleOdo.setText(String.format(Locale.US, "Use last BLE ODO (%,d km)", syncedBleOdo));
            btnUseBleOdo.setOnClickListener(v -> etOdo.setText(String.valueOf(syncedBleOdo)));
        }

        if (existing != null) {
            tvTitle.setText(existing.isNeedsOdoConfirmation() ? "Confirm Refill" : "Edit Refill");
            if (existing.isNeedsOdoConfirmation()) {
                tvSubtitle.setVisibility(View.VISIBLE);
            }
            etLitres.setText(String.format(Locale.US, "%.2f", existing.getLitres()));
            if (existing.getOdometerKm() > 0) {
                etOdo.setText(String.valueOf(existing.getOdometerKm()));
            }
            switchFullTank.setChecked(existing.isFullTank());
            btnDelete.setVisibility(View.VISIBLE);
            btnSave.setText(existing.isNeedsOdoConfirmation() ? "CONFIRM & SAVE" : "UPDATE REFILL");
        } else {
            tvTitle.setText("Log Fuel Refill");
            if (initialOdo > 0) {
                etOdo.setText(String.valueOf(initialOdo));
            }
            switchFullTank.setChecked(false);
        }

        Runnable checkOdoOrderWarning = () -> updateOdometerOrderWarning(
                existing != null ? existing.getId() : null,
                selectedCal.getTimeInMillis(),
                etOdo.getText() != null ? etOdo.getText().toString().trim() : "",
                tvWarning);

        etOdo.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                checkOdoOrderWarning.run();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        etDateTime.setOnClickListener(v -> pickDateTime(selectedCal, () -> {
            etDateTime.setText(dateTimeFmt.format(selectedCal.getTime()));
            checkOdoOrderWarning.run();
        }));

        btnDelete.setOnClickListener(v -> {
            if (existing != null) {
                FuelRefillRepository.deleteRefill(existing.getId());
                dialog.dismiss();
                refreshChildFragments();
                Toast.makeText(this, "Refill deleted", Toast.LENGTH_SHORT).show();
            }
        });

        btnSave.setOnClickListener(v -> {
            String litresStr = etLitres.getText() != null ? etLitres.getText().toString().trim() : "";
            String odoStr = etOdo.getText() != null ? etOdo.getText().toString().trim() : "";

            float litres;
            int odoKm;
            try {
                litres = Float.parseFloat(litresStr);
            } catch (NumberFormatException e) {
                etLitres.setError("Enter valid litres");
                return;
            }
            if (litres <= 0f || litres > 100f) {
                etLitres.setError("Litres must be between 0.1 and 100");
                return;
            }

            try {
                odoKm = Integer.parseInt(odoStr);
            } catch (NumberFormatException e) {
                etOdo.setError("Enter odometer in km");
                return;
            }
            if (odoKm <= 0) {
                etOdo.setError("Odometer must be greater than 0");
                return;
            }

            FuelRefillRepository.saveManualRefill(
                    existing != null ? existing.getId() : null,
                    selectedCal.getTimeInMillis(),
                    odoKm,
                    litres,
                    switchFullTank.isChecked());

            dialog.dismiss();
            refreshChildFragments();
        });

        checkOdoOrderWarning.run();
        dialog.show();
    }

    private void pickDateTime(Calendar cal, Runnable onPicked) {
        new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
            cal.set(Calendar.YEAR, year);
            cal.set(Calendar.MONTH, month);
            cal.set(Calendar.DAY_OF_MONTH, dayOfMonth);
            new TimePickerDialog(this, (tView, hourOfDay, minute) -> {
                cal.set(Calendar.HOUR_OF_DAY, hourOfDay);
                cal.set(Calendar.MINUTE, minute);
                cal.set(Calendar.SECOND, 0);
                onPicked.run();
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show();
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void updateOdometerOrderWarning(
            String editingId, long timestampMs, String odoText, TextView tvWarning) {
        int odoKm;
        try {
            odoKm = Integer.parseInt(odoText);
        } catch (NumberFormatException e) {
            tvWarning.setVisibility(View.GONE);
            return;
        }
        if (odoKm <= 0) {
            tvWarning.setVisibility(View.GONE);
            return;
        }

        List<FuelRefillRecord> all = FuelRefillRepository.getAllRefills();
        for (FuelRefillRecord other : all) {
            if (editingId != null && editingId.equals(other.getId())) {
                continue;
            }
            if (other.getOdometerKm() <= 0) {
                continue;
            }
            if (other.getTimestampMs() < timestampMs && other.getOdometerKm() > odoKm) {
                tvWarning.setText(String.format(Locale.US,
                        "Note: An earlier refill has higher ODO (%,d km)", other.getOdometerKm()));
                tvWarning.setVisibility(View.VISIBLE);
                return;
            }
            if (other.getTimestampMs() > timestampMs && other.getOdometerKm() < odoKm) {
                tvWarning.setText(String.format(Locale.US,
                        "Note: A later refill has lower ODO (%,d km)", other.getOdometerKm()));
                tvWarning.setVisibility(View.VISIBLE);
                return;
            }
        }
        tvWarning.setVisibility(View.GONE);
    }

    private void refreshChildFragments() {
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (!fragment.isAdded()) {
                continue;
            }
            if (fragment instanceof FuelEconomyOverviewFragment) {
                ((FuelEconomyOverviewFragment) fragment).refreshData();
            } else if (fragment instanceof FuelRefillHistoryFragment) {
                ((FuelRefillHistoryFragment) fragment).refreshData();
            }
        }
    }

    private static class FuelPagerAdapter extends FragmentStateAdapter {

        FuelPagerAdapter(@NonNull FragmentActivity fragmentActivity) {
            super(fragmentActivity);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            if (position == 0) {
                return new FuelEconomyOverviewFragment();
            }
            return new FuelRefillHistoryFragment();
        }

        @Override
        public int getItemCount() {
            return 2;
        }
    }
}
