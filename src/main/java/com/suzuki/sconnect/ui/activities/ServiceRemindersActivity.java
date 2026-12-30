package com.suzuki.sconnect.ui.activities;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.ServiceBillPhotoStore;
import com.suzuki.sconnect.data.ServiceBillRepository;
import com.suzuki.sconnect.ui.fragments.ServiceHistoryFragment;
import com.suzuki.sconnect.ui.fragments.ServiceRemindersFragment;

import java.io.File;
import java.io.IOException;

/**
 * Maintenance hub hosting Periodic Reminders and scanned Service Bill History tabs.
 */
public class ServiceRemindersActivity extends AppCompatActivity {

    public static final String EXTRA_OPEN_HISTORY_TAB = "extra_open_history_tab";

    private ViewPager2 viewPager;
    private TabLayout tabLayout;
    private Uri pendingCameraUri;
    private boolean isReceiverRegistered = false;

    private final ActivityResultLauncher<Uri> takePictureLauncher =
            registerForActivityResult(new ActivityResultContracts.TakePicture(), success -> {
                if (Boolean.TRUE.equals(success) && pendingCameraUri != null) {
                    launchReviewWithImage(pendingCameraUri);
                }
            });

    private final ActivityResultLauncher<String> pickGalleryLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) {
                    launchReviewWithImage(uri);
                }
            });

    private final BroadcastReceiver billUpdateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (ServiceBillRepository.ACTION_BILL_UPDATED.equals(intent.getAction())) {
                refreshChildFragments();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_service_reminders);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Maintenance");
        }

        viewPager = findViewById(R.id.pager_maintenance);
        tabLayout = findViewById(R.id.tabs_maintenance);
        FloatingActionButton fab = findViewById(R.id.fab_add_service_bill);

        viewPager.setAdapter(new MaintenancePagerAdapter(this));
        new TabLayoutMediator(tabLayout, viewPager, (tab, position) -> {
            if (position == 0) {
                tab.setText("REMINDERS");
            } else {
                tab.setText("HISTORY");
            }
        }).attach();

        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_HISTORY_TAB, false)) {
            viewPager.setCurrentItem(1, false);
        }

        fab.setOnClickListener(v -> showAddBillSheet());
    }

    private void showAddBillSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View sheet = getLayoutInflater().inflate(R.layout.bottom_sheet_add_service_bill, null);
        dialog.setContentView(sheet);

        sheet.findViewById(R.id.btn_scan_camera).setOnClickListener(v -> {
            dialog.dismiss();
            startCameraCapture();
        });
        sheet.findViewById(R.id.btn_pick_gallery).setOnClickListener(v -> {
            dialog.dismiss();
            pickGalleryLauncher.launch("image/*");
        });
        sheet.findViewById(R.id.btn_add_manual).setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(this, ServiceBillReviewActivity.class);
            startActivity(intent);
        });

        dialog.show();
    }

    private void startCameraCapture() {
        try {
            File tempFile = ServiceBillPhotoStore.createTempCaptureFile(this);
            pendingCameraUri = ServiceBillPhotoStore.getFileProviderUri(this, tempFile);
            takePictureLauncher.launch(pendingCameraUri);
        } catch (IOException e) {
            Toast.makeText(this, "Could not open camera: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void launchReviewWithImage(Uri imageUri) {
        viewPager.setCurrentItem(1, false);
        Intent intent = new Intent(this, ServiceBillReviewActivity.class);
        intent.putExtra(ServiceBillReviewActivity.EXTRA_IMAGE_URI, imageUri.toString());
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!isReceiverRegistered) {
            IntentFilter filter = new IntentFilter(ServiceBillRepository.ACTION_BILL_UPDATED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(billUpdateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(billUpdateReceiver, filter);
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
                unregisterReceiver(billUpdateReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            isReceiverRegistered = false;
        }
    }

    private void refreshChildFragments() {
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (!fragment.isAdded()) {
                continue;
            }
            if (fragment instanceof ServiceRemindersFragment) {
                ((ServiceRemindersFragment) fragment).refreshData();
            } else if (fragment instanceof ServiceHistoryFragment) {
                ((ServiceHistoryFragment) fragment).refreshData();
            }
        }
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private static class MaintenancePagerAdapter extends FragmentStateAdapter {

        MaintenancePagerAdapter(@NonNull FragmentActivity fa) {
            super(fa);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            return position == 0 ? new ServiceRemindersFragment() : new ServiceHistoryFragment();
        }

        @Override
        public int getItemCount() {
            return 2;
        }
    }
}
