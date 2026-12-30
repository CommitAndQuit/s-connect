package com.suzuki.sconnect.ui.activities;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.google.android.material.card.MaterialCardView;
import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.ServiceBillRepository;
import com.suzuki.sconnect.data.model.ServiceBillItem;
import com.suzuki.sconnect.data.model.ServiceBillRecord;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Displays a saved service bill with its metadata, itemized parts & labour,
 * cost breakdown, and full-screen stored bill photo preview.
 */
public class ServiceBillDetailActivity extends AppCompatActivity {

    public static final String EXTRA_BILL_ID = "extra_bill_id";

    private final SimpleDateFormat dateFmt = new SimpleDateFormat("dd MMM yyyy", Locale.US);
    private String billId;
    private ServiceBillRecord currentRecord;

    private TextView tvDate, tvServiceType, tvDealer, tvTotal, tvOdo;
    private TextView tvMetaBlock, tvItemsHeader, tvCostBlock, tvNotes;
    private MaterialCardView cardPhoto, cardItems, cardNotes;
    private ImageView ivPhoto;
    private LinearLayout containerItems;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_service_bill_detail);

        Toolbar toolbar = findViewById(R.id.toolbar_bill_detail);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Service Bill");
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        tvDate = findViewById(R.id.tv_detail_date);
        tvServiceType = findViewById(R.id.tv_detail_service_type);
        tvDealer = findViewById(R.id.tv_detail_dealer);
        tvTotal = findViewById(R.id.tv_detail_total);
        tvOdo = findViewById(R.id.tv_detail_odo);
        tvMetaBlock = findViewById(R.id.tv_detail_meta_block);
        tvItemsHeader = findViewById(R.id.tv_detail_items_header);
        tvCostBlock = findViewById(R.id.tv_detail_cost_block);
        tvNotes = findViewById(R.id.tv_detail_notes);
        cardPhoto = findViewById(R.id.card_detail_photo);
        cardItems = findViewById(R.id.card_detail_items);
        cardNotes = findViewById(R.id.card_detail_notes);
        ivPhoto = findViewById(R.id.iv_detail_photo);
        containerItems = findViewById(R.id.container_detail_items);

        billId = getIntent().getStringExtra(EXTRA_BILL_ID);
        if (billId == null || billId.isEmpty()) {
            finish();
            return;
        }

        cardPhoto.setOnClickListener(v -> showFullScreenPhoto());
        findViewById(R.id.btn_edit_bill).setOnClickListener(v -> {
            Intent intent = new Intent(this, ServiceBillReviewActivity.class);
            intent.putExtra(ServiceBillReviewActivity.EXTRA_BILL_ID, billId);
            startActivity(intent);
        });
        findViewById(R.id.btn_delete_bill).setOnClickListener(v -> confirmDelete());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadBill();
    }

    private void loadBill() {
        currentRecord = ServiceBillRepository.getBillById(billId);
        if (currentRecord == null) {
            finish();
            return;
        }

        long ts = currentRecord.getServiceDateMs() > 0
                ? currentRecord.getServiceDateMs() : currentRecord.getCreatedAtMs();
        tvDate.setText(dateFmt.format(new Date(ts)));
        tvServiceType.setText(!isEmpty(currentRecord.getServiceType())
                ? currentRecord.getServiceType() : "Service Visit");
        tvDealer.setText(!isEmpty(currentRecord.getDealerName())
                ? currentRecord.getDealerName() : "Service Center");
        tvTotal.setText(String.format(Locale.US, "₹%,.2f", currentRecord.getNetTotalAmount()));
        tvOdo.setText(currentRecord.getOdometerKm() > 0
                ? String.format(Locale.US, "%,d km", currentRecord.getOdometerKm())
                : "--");

        StringBuilder meta = new StringBuilder();
        appendMeta(meta, "Invoice No.", currentRecord.getInvoiceNumber());
        appendMeta(meta, "Job Card No.", currentRecord.getJobCardNumber());
        appendMeta(meta, "Model", currentRecord.getModelName());
        appendMeta(meta, "Reg. No.", currentRecord.getRegistrationNumber());
        appendMeta(meta, "Dealer GSTIN", currentRecord.getDealerGstin());
        appendMeta(meta, "Service Advisor", currentRecord.getServiceAdvisorName());
        appendMeta(meta, "Next Service Due", currentRecord.getNextServiceDue());
        tvMetaBlock.setText(meta.length() > 0 ? meta.toString().trim() : "No invoice metadata recorded.");

        // Photo preview
        String path = currentRecord.getPhotoPath();
        if (!isEmpty(path) && new File(path).exists()) {
            Bitmap bmp = BitmapFactory.decodeFile(path);
            if (bmp != null) {
                ivPhoto.setImageBitmap(bmp);
                cardPhoto.setVisibility(View.VISIBLE);
            } else {
                cardPhoto.setVisibility(View.GONE);
            }
        } else {
            cardPhoto.setVisibility(View.GONE);
        }

        // Line items
        containerItems.removeAllViews();
        if (currentRecord.getItems() != null && !currentRecord.getItems().isEmpty()) {
            cardItems.setVisibility(View.VISIBLE);
            tvItemsHeader.setText(String.format(Locale.US,
                    "PARTS & LABOUR (%d)", currentRecord.getItems().size()));
            LayoutInflater inflater = LayoutInflater.from(this);
            for (ServiceBillItem item : currentRecord.getItems()) {
                View row = inflater.inflate(R.layout.item_bill_line, containerItems, false);
                TextView tvCat = row.findViewById(R.id.tv_item_category);
                TextView tvPartNo = row.findViewById(R.id.tv_item_part_no);
                TextView tvDesc = row.findViewById(R.id.tv_item_desc);
                TextView tvMeta = row.findViewById(R.id.tv_item_meta);
                TextView tvAmt = row.findViewById(R.id.tv_item_amount);

                boolean isLabour = ServiceBillItem.CATEGORY_LABOUR.equals(item.getCategory());
                tvCat.setText(isLabour ? "LABOUR" : "PART");
                tvCat.setTextColor(Color.parseColor(isLabour ? "#F59E0B" : "#3399FF"));
                tvPartNo.setText(item.getPartNumber() != null ? item.getPartNumber() : "");
                tvDesc.setText(item.getDescription() != null ? item.getDescription() : "");
                if (isLabour) {
                    tvMeta.setText(!isEmpty(item.getHsnSac()) ? "SAC " + item.getHsnSac() : "Labour charge");
                } else {
                    tvMeta.setText(String.format(Locale.US, "Qty %.2f × ₹%.2f · GST %.0f%%",
                            item.getQuantity(), item.getRate(), item.getTaxPercent()));
                }
                tvAmt.setText(String.format(Locale.US, "₹%.2f", item.getTaxableAmount()));
                containerItems.addView(row);
            }
        } else {
            cardItems.setVisibility(View.GONE);
        }

        StringBuilder cost = new StringBuilder();
        cost.append(String.format(Locale.US, "Parts Subtotal:  ₹%,.2f\n", currentRecord.getPartsSubtotal()));
        cost.append(String.format(Locale.US, "Labour Subtotal:  ₹%,.2f\n", currentRecord.getLabourSubtotal()));
        cost.append(String.format(Locale.US, "GST / Taxes:  ₹%,.2f\n", currentRecord.getTaxTotal()));
        cost.append(String.format(Locale.US, "Net Bill Total:  ₹%,.2f", currentRecord.getNetTotalAmount()));
        tvCostBlock.setText(cost.toString());

        String notes = !isEmpty(currentRecord.getNotes())
                ? currentRecord.getNotes() : currentRecord.getRecommendations();
        if (!isEmpty(notes)) {
            cardNotes.setVisibility(View.VISIBLE);
            tvNotes.setText(notes);
        } else {
            cardNotes.setVisibility(View.GONE);
        }
    }

    private void showFullScreenPhoto() {
        if (currentRecord == null || isEmpty(currentRecord.getPhotoPath())) {
            return;
        }
        File file = new File(currentRecord.getPhotoPath());
        if (!file.exists()) {
            Toast.makeText(this, "Stored bill photo not found", Toast.LENGTH_SHORT).show();
            return;
        }
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (bitmap == null) {
            return;
        }
        Dialog dialog = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ImageView fullView = new ImageView(this);
        fullView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fullView.setBackgroundColor(Color.BLACK);
        fullView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        fullView.setImageBitmap(bitmap);
        fullView.setOnClickListener(v -> dialog.dismiss());
        dialog.setContentView(fullView);
        dialog.show();
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle("Delete Service Bill?")
                .setMessage("This removes the bill record and its stored photo from your phone.")
                .setPositiveButton("Delete", (d, w) -> {
                    ServiceBillRepository.deleteBill(getApplicationContext(), billId);
                    Toast.makeText(this, "Service bill deleted", Toast.LENGTH_SHORT).show();
                    finish();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void appendMeta(StringBuilder sb, String label, String value) {
        if (!isEmpty(value)) {
            sb.append(label).append(":  ").append(value).append('\n');
        }
    }

    private static boolean isEmpty(String s) {
        return TextUtils.isEmpty(s) || s.trim().isEmpty();
    }
}
