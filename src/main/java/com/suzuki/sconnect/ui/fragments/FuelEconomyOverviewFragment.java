package com.suzuki.sconnect.ui.fragments;

import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.github.mikephil.charting.charts.BarChart;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.components.YAxis;
import com.github.mikephil.charting.data.BarData;
import com.github.mikephil.charting.data.BarDataSet;
import com.github.mikephil.charting.data.BarEntry;
import com.github.mikephil.charting.formatter.ValueFormatter;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.FuelEconomyCalculator;
import com.suzuki.sconnect.data.FuelRefillRepository;
import com.suzuki.sconnect.data.model.FuelRefillRecord;
import com.suzuki.sconnect.ui.activities.FuelEconomyActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class FuelEconomyOverviewFragment extends Fragment {

    private enum ChartMode {
        EFFICIENCY,
        MONTHLY_FUEL
    }

    private MaterialCardView cardPendingBanner;
    private TextView tvPendingBannerText;
    private MaterialButton btnReviewPending;
    private TextView tvAvgMileage, tvEfficiencyBadge, tvOpenCycleNote;
    private TextView tvLatestMileage, tvTotalDistance, tvTotalFuel;
    private MaterialButton btnModeEfficiency, btnModeMonthly;
    private BarChart barChart;
    private LinearLayout layoutEmpty;
    private TextView tvEmptyTitle, tvEmptySubtitle;

    private ChartMode chartMode = ChartMode.EFFICIENCY;
    private FuelEconomyCalculator.Summary latestSummary;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_fuel_economy_overview, container, false);

        cardPendingBanner = view.findViewById(R.id.card_pending_banner);
        tvPendingBannerText = view.findViewById(R.id.tv_pending_banner_text);
        btnReviewPending = view.findViewById(R.id.btn_review_pending);
        tvAvgMileage = view.findViewById(R.id.tv_avg_mileage);
        tvEfficiencyBadge = view.findViewById(R.id.tv_efficiency_badge);
        tvOpenCycleNote = view.findViewById(R.id.tv_open_cycle_note);
        tvLatestMileage = view.findViewById(R.id.tv_latest_mileage);
        tvTotalDistance = view.findViewById(R.id.tv_total_distance);
        tvTotalFuel = view.findViewById(R.id.tv_total_fuel);
        btnModeEfficiency = view.findViewById(R.id.btn_mode_efficiency);
        btnModeMonthly = view.findViewById(R.id.btn_mode_monthly);
        barChart = view.findViewById(R.id.fuel_bar_chart);
        layoutEmpty = view.findViewById(R.id.layout_empty_charts);
        tvEmptyTitle = view.findViewById(R.id.tv_empty_chart_title);
        tvEmptySubtitle = view.findViewById(R.id.tv_empty_chart_subtitle);

        setupChart();
        btnModeEfficiency.setOnClickListener(v -> {
            chartMode = ChartMode.EFFICIENCY;
            updateChartModeButtons();
            renderChart();
        });
        btnModeMonthly.setOnClickListener(v -> {
            chartMode = ChartMode.MONTHLY_FUEL;
            updateChartModeButtons();
            renderChart();
        });
        btnReviewPending.setOnClickListener(v -> {
            if (getActivity() instanceof FuelEconomyActivity) {
                ((FuelEconomyActivity) getActivity()).openFirstPendingRefill();
            }
        });

        updateChartModeButtons();
        refreshData();
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshData();
    }

    public void refreshData() {
        if (!isAdded()) {
            return;
        }
        List<FuelRefillRecord> records = FuelRefillRepository.getAllRefills();
        int pendingCount = 0;
        for (FuelRefillRecord r : records) {
            if (r.isNeedsOdoConfirmation()) {
                pendingCount++;
            }
        }

        if (pendingCount > 0) {
            cardPendingBanner.setVisibility(View.VISIBLE);
            tvPendingBannerText.setText(String.format(Locale.US,
                    "%d HP Pay %s need odometer confirmation",
                    pendingCount, pendingCount == 1 ? "refuel" : "refuels"));
        } else {
            cardPendingBanner.setVisibility(View.GONE);
        }

        latestSummary = FuelEconomyCalculator.compute(FuelEconomyCalculator.fromRecords(records));
        bindSummary(latestSummary);
        renderChart();
    }

    private void bindSummary(FuelEconomyCalculator.Summary summary) {
        if (summary.avgMileageKmL > 0f) {
            tvAvgMileage.setText(String.format(Locale.US, "%.1f km/L", summary.avgMileageKmL));
            tvEfficiencyBadge.setVisibility(View.VISIBLE);
            if (summary.isEstimated) {
                tvEfficiencyBadge.setText("ESTIMATED");
                tvEfficiencyBadge.setTextColor(Color.parseColor("#F59E0B"));
            } else {
                tvEfficiencyBadge.setText("EXACT");
                tvEfficiencyBadge.setTextColor(Color.parseColor("#10B981"));
            }
        } else {
            tvAvgMileage.setText("-- km/L");
            tvEfficiencyBadge.setVisibility(View.GONE);
        }

        if (summary.openCycleDistanceKm > 0 || summary.openCycleFuelLitres > 0f) {
            tvOpenCycleNote.setVisibility(View.VISIBLE);
            tvOpenCycleNote.setText(String.format(Locale.US,
                    "Since last full tank: %,d km • %.2f L partial added",
                    summary.openCycleDistanceKm, summary.openCycleFuelLitres));
        } else if (summary.isEstimated) {
            tvOpenCycleNote.setVisibility(View.VISIBLE);
            tvOpenCycleNote.setText("Mark 2 full-tank refills for exact tank-to-tank efficiency");
        } else {
            tvOpenCycleNote.setVisibility(View.GONE);
        }

        tvLatestMileage.setText(summary.latestCycleMileageKmL > 0f
                ? String.format(Locale.US, "%.1f km/L", summary.latestCycleMileageKmL)
                : "-- km/L");
        tvTotalDistance.setText(String.format(Locale.US, "%,d km", summary.trackedDistanceKm));
        tvTotalFuel.setText(String.format(Locale.US, "%.2f L", summary.totalFuelLitres));
    }

    private void updateChartModeButtons() {
        boolean isEff = chartMode == ChartMode.EFFICIENCY;
        btnModeEfficiency.setTextColor(isEff ? Color.WHITE : Color.parseColor("#8B949E"));
        btnModeEfficiency.setBackgroundColor(isEff ? Color.parseColor("#0056B3") : Color.TRANSPARENT);
        btnModeMonthly.setTextColor(!isEff ? Color.WHITE : Color.parseColor("#8B949E"));
        btnModeMonthly.setBackgroundColor(!isEff ? Color.parseColor("#0056B3") : Color.TRANSPARENT);
    }

    private void setupChart() {
        barChart.getDescription().setEnabled(false);
        barChart.setDrawGridBackground(false);
        barChart.setDrawBarShadow(false);
        barChart.setHighlightFullBarEnabled(false);
        barChart.setPinchZoom(false);
        barChart.setDoubleTapToZoomEnabled(false);
        barChart.setScaleEnabled(false);
        barChart.getLegend().setEnabled(false);

        XAxis xAxis = barChart.getXAxis();
        xAxis.setPosition(XAxis.XAxisPosition.BOTTOM);
        xAxis.setDrawGridLines(false);
        xAxis.setTextColor(Color.parseColor("#8B949E"));
        xAxis.setGranularity(1f);

        YAxis leftAxis = barChart.getAxisLeft();
        leftAxis.setDrawGridLines(true);
        leftAxis.setGridColor(Color.parseColor("#30363D"));
        leftAxis.setTextColor(Color.parseColor("#8B949E"));
        leftAxis.setAxisMinimum(0f);

        barChart.getAxisRight().setEnabled(false);
    }

    private void renderChart() {
        if (latestSummary == null || latestSummary.refillCount == 0) {
            showEmptyChart("No refill data yet",
                    "Tap + to log a refill or enable Notification Access for HP Pay auto-logs");
            return;
        }

        List<BarEntry> entries = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        String unitLabel;

        if (chartMode == ChartMode.EFFICIENCY) {
            unitLabel = "km/L";
            List<FuelEconomyCalculator.CyclePoint> cycles = latestSummary.cyclePoints;
            if (cycles.isEmpty()) {
                showEmptyChart("Need 2 full-tank refills for cycle chart",
                        "Toggle Full Tank on two refills to plot exact km/L per cycle");
                return;
            }
            for (int i = 0; i < cycles.size(); i++) {
                entries.add(new BarEntry(i, cycles.get(i).mileageKmL));
                labels.add(cycles.get(i).label);
            }
        } else {
            unitLabel = "L";
            List<FuelEconomyCalculator.MonthlyBucket> months = latestSummary.monthlyBuckets;
            if (months.isEmpty()) {
                showEmptyChart("No monthly fuel data", "Log refills to track monthly usage");
                return;
            }
            for (int i = 0; i < months.size(); i++) {
                entries.add(new BarEntry(i, months.get(i).fuelLitres));
                labels.add(months.get(i).label);
            }
        }

        layoutEmpty.setVisibility(View.GONE);
        barChart.setVisibility(View.VISIBLE);

        BarDataSet dataSet = new BarDataSet(entries, unitLabel);
        dataSet.setColor(Color.parseColor(chartMode == ChartMode.EFFICIENCY ? "#0066CC" : "#10B981"));
        dataSet.setDrawValues(true);
        dataSet.setValueTextColor(Color.WHITE);
        dataSet.setValueTextSize(10f);
        dataSet.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                return String.format(Locale.US, "%.1f", value);
            }
        });

        BarData barData = new BarData(dataSet);
        barData.setBarWidth(0.55f);

        barChart.getXAxis().setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                int idx = (int) value;
                return (idx >= 0 && idx < labels.size()) ? labels.get(idx) : "";
            }
        });

        barChart.setData(barData);
        barChart.animateY(600);
        barChart.invalidate();
    }

    private void showEmptyChart(String title, String subtitle) {
        layoutEmpty.setVisibility(View.VISIBLE);
        barChart.setVisibility(View.GONE);
        tvEmptyTitle.setText(title);
        tvEmptySubtitle.setText(subtitle);
    }
}
