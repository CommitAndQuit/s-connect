package com.suzuki.sconnect.ui.fragments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.FuelEconomyCalculator;
import com.suzuki.sconnect.data.FuelRefillRepository;
import com.suzuki.sconnect.data.model.FuelRefillRecord;
import com.suzuki.sconnect.ui.activities.FuelEconomyActivity;
import com.suzuki.sconnect.ui.adapters.FuelRefillAdapter;

import java.util.Collections;
import java.util.List;

public class FuelRefillHistoryFragment extends Fragment {

    private RecyclerView rvRefills;
    private LinearLayout layoutEmpty;
    private FuelRefillAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_fuel_refill_history, container, false);
        rvRefills = view.findViewById(R.id.rv_refills);
        layoutEmpty = view.findViewById(R.id.layout_empty_refills);

        rvRefills.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new FuelRefillAdapter(Collections.emptyList(), Collections.emptyMap(), record -> {
            if (getActivity() instanceof FuelEconomyActivity) {
                ((FuelEconomyActivity) getActivity()).openEditRefillSheet(record);
            }
        });
        rvRefills.setAdapter(adapter);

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
        List<FuelRefillRecord> records = FuelRefillRepository.getAllRefills();
        if (records.isEmpty()) {
            layoutEmpty.setVisibility(View.VISIBLE);
            rvRefills.setVisibility(View.GONE);
            adapter.updateData(Collections.emptyList(), Collections.emptyMap());
            return;
        }

        layoutEmpty.setVisibility(View.GONE);
        rvRefills.setVisibility(View.VISIBLE);
        FuelEconomyCalculator.Summary summary =
                FuelEconomyCalculator.compute(FuelEconomyCalculator.fromRecords(records));
        adapter.updateData(records, summary.metricsById);
    }
}
