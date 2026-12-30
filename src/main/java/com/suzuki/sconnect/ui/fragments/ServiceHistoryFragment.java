package com.suzuki.sconnect.ui.fragments;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.ServiceBillRepository;
import com.suzuki.sconnect.data.model.ServiceBillRecord;
import com.suzuki.sconnect.ui.activities.ServiceBillDetailActivity;
import com.suzuki.sconnect.ui.adapters.ServiceBillAdapter;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class ServiceHistoryFragment extends Fragment {

    private RecyclerView rvBills;
    private LinearLayout layoutEmpty;
    private TextView tvTotalSpend, tvTotalCount, tvLastOdo;
    private ServiceBillAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_service_history, container, false);
        rvBills = view.findViewById(R.id.rv_service_bills);
        layoutEmpty = view.findViewById(R.id.layout_empty_bills);
        tvTotalSpend = view.findViewById(R.id.tv_total_service_spend);
        tvTotalCount = view.findViewById(R.id.tv_total_service_count);
        tvLastOdo = view.findViewById(R.id.tv_last_service_odo);

        rvBills.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new ServiceBillAdapter(Collections.emptyList(), record -> {
            Intent intent = new Intent(requireContext(), ServiceBillDetailActivity.class);
            intent.putExtra(ServiceBillDetailActivity.EXTRA_BILL_ID, record.getId());
            startActivity(intent);
        });
        rvBills.setAdapter(adapter);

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
        List<ServiceBillRecord> bills = ServiceBillRepository.getAllBills();
        float totalSpend = 0f;
        int lastOdo = 0;
        for (ServiceBillRecord b : bills) {
            totalSpend += b.getNetTotalAmount();
            if (b.getOdometerKm() > lastOdo) {
                lastOdo = b.getOdometerKm();
            }
        }
        tvTotalSpend.setText(String.format(Locale.US, "₹%,.0f", totalSpend));
        tvTotalCount.setText(String.valueOf(bills.size()));
        tvLastOdo.setText(lastOdo > 0 ? String.format(Locale.US, "%,d km", lastOdo) : "--");

        if (bills.isEmpty()) {
            layoutEmpty.setVisibility(View.VISIBLE);
            rvBills.setVisibility(View.GONE);
            adapter.updateData(Collections.emptyList());
        } else {
            layoutEmpty.setVisibility(View.GONE);
            rvBills.setVisibility(View.VISIBLE);
            adapter.updateData(bills);
        }
    }
}
