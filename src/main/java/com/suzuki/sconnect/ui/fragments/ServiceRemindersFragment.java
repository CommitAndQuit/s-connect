package com.suzuki.sconnect.ui.fragments;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.ServiceReminderManager;
import com.suzuki.sconnect.data.model.ServiceReminder;
import com.suzuki.sconnect.ui.adapters.ServiceReminderAdapter;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import io.realm.Realm;
import io.realm.RealmResults;

public class ServiceRemindersFragment extends Fragment {

    private RecyclerView rvReminders;
    private ServiceReminderAdapter adapter;
    private TextView tvHealthStatus, tvOdoDisplay;
    private ImageView ivHealthIndicator;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_service_reminders, container, false);
        tvHealthStatus = view.findViewById(R.id.tvHealthStatus);
        tvOdoDisplay = view.findViewById(R.id.tvOdoDisplay);
        ivHealthIndicator = view.findViewById(R.id.ivHealthIndicator);
        rvReminders = view.findViewById(R.id.rvServiceReminders);
        rvReminders.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new ServiceReminderAdapter(Collections.emptyList(), 0);
        rvReminders.setAdapter(adapter);

        refreshData();
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshData();
    }

    public void refreshData() {
        if (!isAdded() || adapter == null) {
            return;
        }
        SharedPreferences prefs = requireContext().getSharedPreferences("SConnectPrefs", Context.MODE_PRIVATE);
        int currentOdometer = prefs.getInt("last_odometer", 0);
        tvOdoDisplay.setText(String.format(Locale.US, "Current ODO: %,d km", currentOdometer));

        List<ServiceReminder> reminders = Collections.emptyList();
        try (Realm realm = Realm.getDefaultInstance()) {
            RealmResults<ServiceReminder> results = realm.where(ServiceReminder.class).findAll();
            reminders = realm.copyFromRealm(results);
        }
        adapter.updateData(reminders, currentOdometer);

        int dueCount = ServiceReminderManager.getDueRemindersCount(currentOdometer);
        if (dueCount > 0) {
            tvHealthStatus.setText(dueCount + " tasks need attention");
            ivHealthIndicator.setImageResource(R.drawable.ic_warning);
            ivHealthIndicator.setColorFilter(Color.parseColor("#EF4444"));
        } else {
            tvHealthStatus.setText("Everything looks healthy");
            ivHealthIndicator.setImageResource(R.drawable.ic_check_circle);
            ivHealthIndicator.setColorFilter(Color.parseColor("#10B981"));
        }
    }
}
