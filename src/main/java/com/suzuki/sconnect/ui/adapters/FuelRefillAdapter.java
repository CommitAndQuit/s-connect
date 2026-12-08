package com.suzuki.sconnect.ui.adapters;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.FuelEconomyCalculator;
import com.suzuki.sconnect.data.model.FuelRefillRecord;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class FuelRefillAdapter extends RecyclerView.Adapter<FuelRefillAdapter.ViewHolder> {

    public interface OnRefillClickListener {
        void onRefillClick(FuelRefillRecord record);
    }

    private List<FuelRefillRecord> items;
    private Map<String, FuelEconomyCalculator.EntryMetrics> metricsById;
    private final OnRefillClickListener listener;
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("dd MMM yyyy • HH:mm", Locale.US);

    public FuelRefillAdapter(
            List<FuelRefillRecord> items,
            Map<String, FuelEconomyCalculator.EntryMetrics> metricsById,
            OnRefillClickListener listener) {
        this.items = items != null ? items : Collections.emptyList();
        this.metricsById = metricsById != null ? metricsById : Collections.emptyMap();
        this.listener = listener;
    }

    public void updateData(
            List<FuelRefillRecord> items,
            Map<String, FuelEconomyCalculator.EntryMetrics> metricsById) {
        this.items = items != null ? items : Collections.emptyList();
        this.metricsById = metricsById != null ? metricsById : Collections.emptyMap();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_fuel_refill, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        FuelRefillRecord record = items.get(position);
        holder.tvDate.setText(dateFormat.format(new Date(record.getTimestampMs())));

        boolean isHpPay = FuelRefillRecord.SOURCE_HP_PAY.equals(record.getSource());
        holder.tvBadgeSource.setText(isHpPay ? "HP PAY" : "MANUAL");
        holder.tvBadgeFullTank.setVisibility(record.isFullTank() ? View.VISIBLE : View.GONE);
        holder.tvBadgeConfirmOdo.setVisibility(record.isNeedsOdoConfirmation() ? View.VISIBLE : View.GONE);

        holder.tvLitres.setText(String.format(Locale.US, "%.2f L", record.getLitres()));
        holder.tvOdo.setText(record.getOdometerKm() > 0
                ? String.format(Locale.US, "%,d km", record.getOdometerKm())
                : "-- km");

        FuelEconomyCalculator.EntryMetrics metrics = metricsById.get(record.getId());
        if (metrics != null && metrics.cycleMileageKmL > 0f) {
            holder.tvExtraLabel.setText("Cycle Eff.");
            holder.tvExtraValue.setText(String.format(Locale.US, "%.1f km/L", metrics.cycleMileageKmL));
        } else if (metrics != null && metrics.distanceDeltaKm > 0) {
            holder.tvExtraLabel.setText("Distance");
            holder.tvExtraValue.setText(String.format(Locale.US, "+%,d km", metrics.distanceDeltaKm));
        } else {
            holder.tvExtraLabel.setText("Distance");
            holder.tvExtraValue.setText("--");
        }

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onRefillClick(record);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvDate;
        final TextView tvBadgeSource;
        final TextView tvBadgeFullTank;
        final TextView tvBadgeConfirmOdo;
        final TextView tvLitres;
        final TextView tvOdo;
        final TextView tvExtraLabel;
        final TextView tvExtraValue;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvDate = itemView.findViewById(R.id.tv_refill_date);
            tvBadgeSource = itemView.findViewById(R.id.tv_badge_source);
            tvBadgeFullTank = itemView.findViewById(R.id.tv_badge_full_tank);
            tvBadgeConfirmOdo = itemView.findViewById(R.id.tv_badge_confirm_odo);
            tvLitres = itemView.findViewById(R.id.tv_refill_litres);
            tvOdo = itemView.findViewById(R.id.tv_refill_odo);
            tvExtraLabel = itemView.findViewById(R.id.tv_refill_extra_label);
            tvExtraValue = itemView.findViewById(R.id.tv_refill_extra_value);
        }
    }
}
