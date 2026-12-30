package com.suzuki.sconnect.ui.adapters;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.model.ServiceBillItem;
import com.suzuki.sconnect.data.model.ServiceBillRecord;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class ServiceBillAdapter extends RecyclerView.Adapter<ServiceBillAdapter.ViewHolder> {

    public interface OnBillClickListener {
        void onBillClick(ServiceBillRecord record);
    }

    private List<ServiceBillRecord> bills;
    private final OnBillClickListener listener;
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("dd MMM yyyy", Locale.US);

    public ServiceBillAdapter(List<ServiceBillRecord> bills, OnBillClickListener listener) {
        this.bills = bills;
        this.listener = listener;
    }

    public void updateData(List<ServiceBillRecord> bills) {
        this.bills = bills;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_service_bill, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        ServiceBillRecord bill = bills.get(position);
        long ts = bill.getServiceDateMs() > 0 ? bill.getServiceDateMs() : bill.getCreatedAtMs();
        holder.tvDate.setText(dateFmt.format(new Date(ts)));

        String serviceType = bill.getServiceType();
        holder.tvServiceType.setText(
                (serviceType != null && !serviceType.trim().isEmpty()) ? serviceType : "Service Visit");

        String dealer = bill.getDealerName();
        holder.tvDealer.setText(
                (dealer != null && !dealer.trim().isEmpty()) ? dealer : "Service Center");

        holder.tvAmount.setText(String.format(Locale.US, "₹%,.0f", bill.getNetTotalAmount()));
        holder.tvOdo.setText(bill.getOdometerKm() > 0
                ? String.format(Locale.US, "%,d km", bill.getOdometerKm())
                : "ODO --");

        int partsCount = 0;
        int labourCount = 0;
        if (bill.getItems() != null) {
            for (ServiceBillItem item : bill.getItems()) {
                if (ServiceBillItem.CATEGORY_LABOUR.equals(item.getCategory())) {
                    labourCount++;
                } else {
                    partsCount++;
                }
            }
        }
        if (partsCount > 0 || labourCount > 0) {
            holder.tvItemsSummary.setText(String.format(Locale.US,
                    "%d parts · %d labour", partsCount, labourCount));
        } else {
            holder.tvItemsSummary.setText(bill.getInvoiceNumber() != null && !bill.getInvoiceNumber().isEmpty()
                    ? "Inv: " + bill.getInvoiceNumber()
                    : "No itemized lines");
        }

        boolean isOcr = ServiceBillRecord.SOURCE_OCR.equals(bill.getSource());
        holder.tvBadgeSource.setText(isOcr ? "OCR" : "MANUAL");
        holder.tvBadgePhoto.setVisibility(
                bill.getPhotoPath() != null && !bill.getPhotoPath().isEmpty() ? View.VISIBLE : View.GONE);

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onBillClick(bill);
            }
        });
    }

    @Override
    public int getItemCount() {
        return bills != null ? bills.size() : 0;
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        TextView tvDate, tvBadgeSource, tvBadgePhoto, tvServiceType, tvDealer, tvAmount, tvOdo, tvItemsSummary;

        ViewHolder(View itemView) {
            super(itemView);
            tvDate = itemView.findViewById(R.id.tv_bill_date);
            tvBadgeSource = itemView.findViewById(R.id.tv_bill_badge_source);
            tvBadgePhoto = itemView.findViewById(R.id.tv_bill_badge_photo);
            tvServiceType = itemView.findViewById(R.id.tv_bill_service_type);
            tvDealer = itemView.findViewById(R.id.tv_bill_dealer);
            tvAmount = itemView.findViewById(R.id.tv_bill_amount);
            tvOdo = itemView.findViewById(R.id.tv_bill_odo);
            tvItemsSummary = itemView.findViewById(R.id.tv_bill_items_summary);
        }
    }
}
