package com.suzuki.sconnect.ui.activities;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.suzuki.sconnect.R;
import com.suzuki.sconnect.data.FuelRefillRepository;
import com.suzuki.sconnect.data.ServiceBillPhotoStore;
import com.suzuki.sconnect.data.ServiceBillRepository;
import com.suzuki.sconnect.data.ServiceBillScanner;
import com.suzuki.sconnect.data.SuzukiServiceBillParser;
import com.suzuki.sconnect.data.model.ServiceBillItem;
import com.suzuki.sconnect.data.model.ServiceBillRecord;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import io.realm.RealmList;

/**
 * Lets the user review, edit, and save a service bill extracted by on-device ML Kit OCR
 * (or enter/edit a bill manually).
 */
public class ServiceBillReviewActivity extends AppCompatActivity {

    public static final String EXTRA_IMAGE_URI = "extra_image_uri";
    public static final String EXTRA_BILL_ID = "extra_bill_id";

    private MaterialCardView cardPhotoPreview;
    private ImageView ivPhotoThumb;
    private TextView tvOcrStatusTitle, tvOcrStatusSubtitle, tvItemsHeader, tvNoItemsHint;
    private LinearLayout containerItems, layoutOcrLoading;
    private TextInputEditText etServiceType, etServiceDate, etOdo, etDealerName;
    private TextInputEditText etInvoiceNo, etJobCardNo, etNextService, etSaName;
    private TextInputEditText etPartsSubtotal, etLabourSubtotal, etTaxTotal, etNetTotal, etNotes;
    private SwitchMaterial switchSyncReminders;
    private MaterialButton btnSave;

    private final SimpleDateFormat dateFmt = new SimpleDateFormat("dd MMM yyyy", Locale.US);
    private final Calendar serviceDateCal = Calendar.getInstance();
    private final List<ServiceBillItem> lineItems = new ArrayList<>();

    private String editingBillId;
    private Uri sourceImageUri;
    private String existingPhotoPath;
    private String dealerGstin = "";
    private String modelName = "";
    private String registrationNumber = "";
    private String rawOcrText = "";
    private String source = ServiceBillRecord.SOURCE_MANUAL;
    private long createdAtMs = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_service_bill_review);

        Toolbar toolbar = findViewById(R.id.toolbar_bill_review);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        bindViews();
        wireActions();

        editingBillId = getIntent().getStringExtra(EXTRA_BILL_ID);
        String imageUriStr = getIntent().getStringExtra(EXTRA_IMAGE_URI);

        if (editingBillId != null && !editingBillId.isEmpty()) {
            if (getSupportActionBar() != null) {
                getSupportActionBar().setTitle("Edit Service Bill");
            }
            loadExistingBill(editingBillId);
        } else if (imageUriStr != null && !imageUriStr.isEmpty()) {
            sourceImageUri = Uri.parse(imageUriStr);
            source = ServiceBillRecord.SOURCE_OCR;
            showPhotoPreviewFromUri(sourceImageUri);
            runOcrScan(sourceImageUri);
        } else {
            if (getSupportActionBar() != null) {
                getSupportActionBar().setTitle("Add Service Bill");
            }
            etServiceDate.setText(dateFmt.format(serviceDateCal.getTime()));
            int bleOdo = FuelRefillRepository.getPreferredOdometer(this);
            if (bleOdo > 0) {
                etOdo.setText(String.valueOf(bleOdo));
            }
            renderLineItems();
        }
    }

    private void bindViews() {
        cardPhotoPreview = findViewById(R.id.card_bill_photo_preview);
        ivPhotoThumb = findViewById(R.id.iv_bill_photo_thumb);
        tvOcrStatusTitle = findViewById(R.id.tv_ocr_status_title);
        tvOcrStatusSubtitle = findViewById(R.id.tv_ocr_status_subtitle);
        tvItemsHeader = findViewById(R.id.tv_items_header);
        tvNoItemsHint = findViewById(R.id.tv_no_items_hint);
        containerItems = findViewById(R.id.container_review_items);
        layoutOcrLoading = findViewById(R.id.layout_ocr_loading);

        etServiceType = findViewById(R.id.et_service_type);
        etServiceDate = findViewById(R.id.et_service_date);
        etOdo = findViewById(R.id.et_bill_odo);
        etDealerName = findViewById(R.id.et_dealer_name);
        etInvoiceNo = findViewById(R.id.et_invoice_no);
        etJobCardNo = findViewById(R.id.et_job_card_no);
        etNextService = findViewById(R.id.et_next_service);
        etSaName = findViewById(R.id.et_sa_name);
        etPartsSubtotal = findViewById(R.id.et_parts_subtotal);
        etLabourSubtotal = findViewById(R.id.et_labour_subtotal);
        etTaxTotal = findViewById(R.id.et_tax_total);
        etNetTotal = findViewById(R.id.et_net_total);
        etNotes = findViewById(R.id.et_bill_notes);
        switchSyncReminders = findViewById(R.id.switch_sync_reminders);
        btnSave = findViewById(R.id.btn_save_bill);
    }

    private void wireActions() {
        etServiceDate.setOnClickListener(v -> new DatePickerDialog(
                this,
                (view, year, month, dayOfMonth) -> {
                    serviceDateCal.set(Calendar.YEAR, year);
                    serviceDateCal.set(Calendar.MONTH, month);
                    serviceDateCal.set(Calendar.DAY_OF_MONTH, dayOfMonth);
                    etServiceDate.setText(dateFmt.format(serviceDateCal.getTime()));
                },
                serviceDateCal.get(Calendar.YEAR),
                serviceDateCal.get(Calendar.MONTH),
                serviceDateCal.get(Calendar.DAY_OF_MONTH)).show());

        findViewById(R.id.btn_add_line_item).setOnClickListener(v -> showItemEditorDialog(-1));
        ivPhotoThumb.setOnClickListener(v -> showFullScreenPhoto());
        btnSave.setOnClickListener(v -> saveBill());
    }

    private void loadExistingBill(String billId) {
        ServiceBillRecord record = ServiceBillRepository.getBillById(billId);
        if (record == null) {
            Toast.makeText(this, "Service bill not found", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        source = record.getSource() != null ? record.getSource() : ServiceBillRecord.SOURCE_MANUAL;
        dealerGstin = safe(record.getDealerGstin());
        modelName = safe(record.getModelName());
        registrationNumber = safe(record.getRegistrationNumber());
        rawOcrText = safe(record.getRawOcrText());
        createdAtMs = record.getCreatedAtMs();
        existingPhotoPath = record.getPhotoPath();

        if (record.getServiceDateMs() > 0L) {
            serviceDateCal.setTimeInMillis(record.getServiceDateMs());
        }
        etServiceDate.setText(dateFmt.format(serviceDateCal.getTime()));
        etServiceType.setText(safe(record.getServiceType()));
        if (record.getOdometerKm() > 0) {
            etOdo.setText(String.valueOf(record.getOdometerKm()));
        }
        etDealerName.setText(safe(record.getDealerName()));
        etInvoiceNo.setText(safe(record.getInvoiceNumber()));
        etJobCardNo.setText(safe(record.getJobCardNumber()));
        etNextService.setText(safe(record.getNextServiceDue()));
        etSaName.setText(safe(record.getServiceAdvisorName()));
        setAmountField(etPartsSubtotal, record.getPartsSubtotal());
        setAmountField(etLabourSubtotal, record.getLabourSubtotal());
        setAmountField(etTaxTotal, record.getTaxTotal());
        setAmountField(etNetTotal, record.getNetTotalAmount());

        String combinedNotes = !safe(record.getNotes()).isEmpty()
                ? safe(record.getNotes())
                : safe(record.getRecommendations());
        etNotes.setText(combinedNotes);
        switchSyncReminders.setChecked(false);

        lineItems.clear();
        if (record.getItems() != null) {
            lineItems.addAll(record.getItems());
        }
        renderLineItems();

        if (!TextUtils.isEmpty(existingPhotoPath) && new File(existingPhotoPath).exists()) {
            cardPhotoPreview.setVisibility(View.VISIBLE);
            Bitmap thumb = BitmapFactory.decodeFile(existingPhotoPath);
            if (thumb != null) {
                ivPhotoThumb.setImageBitmap(thumb);
            }
            tvOcrStatusTitle.setText("Saved Bill Photo");
            tvOcrStatusSubtitle.setText("Tap thumbnail to inspect full bill");
            tvOcrStatusSubtitle.setTextColor(Color.parseColor("#3399FF"));
        }
    }

    private void showPhotoPreviewFromUri(Uri uri) {
        cardPhotoPreview.setVisibility(View.VISIBLE);
        tvOcrStatusTitle.setText("Scanning Bill...");
        tvOcrStatusSubtitle.setText("Running on-device OCR");
        tvOcrStatusSubtitle.setTextColor(Color.parseColor("#F59E0B"));
        new Thread(() -> {
            Bitmap thumb = ServiceBillPhotoStore.loadOrientedBitmap(this, uri, 400);
            if (thumb != null) {
                runOnUiThread(() -> ivPhotoThumb.setImageBitmap(thumb));
            }
        }).start();
    }

    private void runOcrScan(Uri uri) {
        layoutOcrLoading.setVisibility(View.VISIBLE);
        etServiceDate.setText(dateFmt.format(serviceDateCal.getTime()));
        ServiceBillScanner.scanFromUri(this, uri, new ServiceBillScanner.ScanCallback() {
            @Override
            public void onSuccess(SuzukiServiceBillParser.ParsedBill bill) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                layoutOcrLoading.setVisibility(View.GONE);
                populateFromParsedBill(bill);
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                layoutOcrLoading.setVisibility(View.GONE);
                tvOcrStatusTitle.setText("OCR Could Not Read Bill");
                tvOcrStatusSubtitle.setText(message + " — fill in details manually");
                tvOcrStatusSubtitle.setTextColor(Color.parseColor("#EF4444"));
                Toast.makeText(ServiceBillReviewActivity.this, message, Toast.LENGTH_LONG).show();
                renderLineItems();
            }
        });
    }

    private void populateFromParsedBill(SuzukiServiceBillParser.ParsedBill parsed) {
        rawOcrText = safe(parsed.rawText);
        dealerGstin = safe(parsed.dealerGstin);
        modelName = safe(parsed.modelName);
        registrationNumber = safe(parsed.registrationNumber);

        if (parsed.serviceDateMs > 0L) {
            serviceDateCal.setTimeInMillis(parsed.serviceDateMs);
        }
        etServiceDate.setText(dateFmt.format(serviceDateCal.getTime()));
        etServiceType.setText(safe(parsed.serviceType));
        if (parsed.odometerKm > 0) {
            etOdo.setText(String.valueOf(parsed.odometerKm));
        } else {
            int bleOdo = FuelRefillRepository.getPreferredOdometer(this);
            if (bleOdo > 0) {
                etOdo.setText(String.valueOf(bleOdo));
            }
        }
        etDealerName.setText(safe(parsed.dealerName));
        etInvoiceNo.setText(safe(parsed.invoiceNumber));
        etJobCardNo.setText(safe(parsed.jobCardNumber));
        etNextService.setText(safe(parsed.nextServiceDue));
        etSaName.setText(safe(parsed.serviceAdvisorName));
        setAmountField(etPartsSubtotal, parsed.partsSubtotal);
        setAmountField(etLabourSubtotal, parsed.labourSubtotal);
        setAmountField(etTaxTotal, parsed.taxTotal);
        setAmountField(etNetTotal, parsed.netTotalAmount);
        etNotes.setText(safe(parsed.recommendations));

        lineItems.clear();
        for (SuzukiServiceBillParser.ParsedItem p : parsed.items) {
            lineItems.add(new ServiceBillItem(
                    p.category,
                    p.partNumber,
                    p.description,
                    p.hsnSac,
                    p.taxPercent,
                    p.quantity,
                    p.rate,
                    p.taxableAmount,
                    p.taxAmount));
        }
        renderLineItems();

        int parts = parsed.countByCategory(ServiceBillItem.CATEGORY_PART);
        int labour = parsed.countByCategory(ServiceBillItem.CATEGORY_LABOUR);
        if (parts > 0 || labour > 0 || parsed.netTotalAmount > 0f) {
            tvOcrStatusTitle.setText("Bill Extracted — Review & Save");
            tvOcrStatusSubtitle.setText(String.format(Locale.US,
                    "Found %d parts, %d labour · Verify numbers before saving", parts, labour));
            tvOcrStatusSubtitle.setTextColor(Color.parseColor("#10B981"));
        } else {
            tvOcrStatusTitle.setText("Partial Text Found");
            tvOcrStatusSubtitle.setText("Could not detect line items — edit manually or retake photo");
            tvOcrStatusSubtitle.setTextColor(Color.parseColor("#F59E0B"));
        }
    }

    private void renderLineItems() {
        containerItems.removeAllViews();
        tvItemsHeader.setText(String.format(Locale.US, "PARTS & LABOUR (%d)", lineItems.size()));
        tvNoItemsHint.setVisibility(lineItems.isEmpty() ? View.VISIBLE : View.GONE);

        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < lineItems.size(); i++) {
            final int index = i;
            ServiceBillItem item = lineItems.get(i);
            View row = inflater.inflate(R.layout.item_bill_line, containerItems, false);

            TextView tvCategory = row.findViewById(R.id.tv_item_category);
            TextView tvPartNo = row.findViewById(R.id.tv_item_part_no);
            TextView tvDesc = row.findViewById(R.id.tv_item_desc);
            TextView tvMeta = row.findViewById(R.id.tv_item_meta);
            TextView tvAmount = row.findViewById(R.id.tv_item_amount);
            ImageButton btnDelete = row.findViewById(R.id.btn_item_delete);

            boolean isLabour = ServiceBillItem.CATEGORY_LABOUR.equals(item.getCategory());
            tvCategory.setText(isLabour ? "LABOUR" : "PART");
            tvCategory.setTextColor(Color.parseColor(isLabour ? "#F59E0B" : "#3399FF"));
            tvPartNo.setText(safe(item.getPartNumber()));
            tvDesc.setText(!safe(item.getDescription()).isEmpty() ? item.getDescription() : "(No description)");

            if (isLabour) {
                tvMeta.setText(!safe(item.getHsnSac()).isEmpty() ? "SAC " + item.getHsnSac() : "Labour charge");
            } else {
                tvMeta.setText(String.format(Locale.US, "Qty %.2f × ₹%.2f · GST %.0f%%",
                        item.getQuantity(), item.getRate(), item.getTaxPercent()));
            }
            tvAmount.setText(String.format(Locale.US, "₹%.2f", item.getTaxableAmount()));

            btnDelete.setVisibility(View.VISIBLE);
            btnDelete.setOnClickListener(v -> {
                lineItems.remove(index);
                renderLineItems();
                recalculateTotalsFromItems();
            });
            row.setOnClickListener(v -> showItemEditorDialog(index));

            containerItems.addView(row);
        }
    }

    private void showItemEditorDialog(int editIndex) {
        boolean isNew = editIndex < 0;
        ServiceBillItem existing = isNew ? null : lineItems.get(editIndex);

        View view = getLayoutInflater().inflate(R.layout.dialog_edit_bill_item, null);
        RadioButton rbPart = view.findViewById(R.id.rb_item_part);
        RadioButton rbLabour = view.findViewById(R.id.rb_item_labour);
        TextInputEditText etDesc = view.findViewById(R.id.et_item_desc);
        TextInputEditText etPartNo = view.findViewById(R.id.et_item_part_no);
        TextInputEditText etQty = view.findViewById(R.id.et_item_qty);
        TextInputEditText etRate = view.findViewById(R.id.et_item_rate);
        TextInputEditText etTaxPct = view.findViewById(R.id.et_item_tax_pct);
        TextInputEditText etAmount = view.findViewById(R.id.et_item_amount);

        if (existing != null) {
            if (ServiceBillItem.CATEGORY_LABOUR.equals(existing.getCategory())) {
                rbLabour.setChecked(true);
            } else {
                rbPart.setChecked(true);
            }
            etDesc.setText(safe(existing.getDescription()));
            etPartNo.setText(safe(existing.getPartNumber()));
            etQty.setText(String.format(Locale.US, "%.2f", existing.getQuantity()));
            etRate.setText(String.format(Locale.US, "%.2f", existing.getRate()));
            etTaxPct.setText(String.format(Locale.US, "%.0f", existing.getTaxPercent()));
            etAmount.setText(String.format(Locale.US, "%.2f", existing.getTaxableAmount()));
        } else {
            etQty.setText("1");
            etTaxPct.setText("18");
        }

        new AlertDialog.Builder(this)
                .setTitle(isNew ? "Add Line Item" : "Edit Line Item")
                .setView(view)
                .setPositiveButton("Save", (dialog, which) -> {
                    String desc = textOf(etDesc);
                    if (desc.isEmpty()) {
                        Toast.makeText(this, "Description required", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String cat = rbLabour.isChecked()
                            ? ServiceBillItem.CATEGORY_LABOUR : ServiceBillItem.CATEGORY_PART;
                    float qty = Math.max(0.01f, parseFloat(textOf(etQty), 1f));
                    float rate = parseFloat(textOf(etRate), 0f);
                    float taxPct = parseFloat(textOf(etTaxPct), 18f);
                    float amount = parseFloat(textOf(etAmount), 0f);
                    if (amount == 0f && rate > 0f) {
                        amount = qty * rate;
                    } else if (rate == 0f && amount > 0f) {
                        rate = amount / qty;
                    }
                    float taxAmt = Math.round(amount * (taxPct / 100f) * 100f) / 100f;

                    ServiceBillItem updated = new ServiceBillItem(
                            cat,
                            textOf(etPartNo),
                            desc,
                            existing != null ? safe(existing.getHsnSac()) : "",
                            taxPct,
                            qty,
                            rate,
                            amount,
                            taxAmt);
                    if (isNew) {
                        lineItems.add(updated);
                    } else {
                        lineItems.set(editIndex, updated);
                    }
                    renderLineItems();
                    recalculateTotalsFromItems();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void recalculateTotalsFromItems() {
        float parts = 0f;
        float labour = 0f;
        float tax = 0f;
        for (ServiceBillItem item : lineItems) {
            if (ServiceBillItem.CATEGORY_LABOUR.equals(item.getCategory())) {
                labour += item.getTaxableAmount();
            } else {
                parts += item.getTaxableAmount();
            }
            tax += item.getTaxAmount();
        }
        setAmountField(etPartsSubtotal, parts);
        setAmountField(etLabourSubtotal, labour);
        setAmountField(etTaxTotal, tax);
        setAmountField(etNetTotal, Math.round(parts + labour + tax));
    }

    private void saveBill() {
        btnSave.setEnabled(false);
        final String recordId = (editingBillId != null && !editingBillId.isEmpty())
                ? editingBillId : UUID.randomUUID().toString();

        final ServiceBillRecord record = new ServiceBillRecord();
        record.setId(recordId);
        record.setServiceDateMs(serviceDateCal.getTimeInMillis());
        record.setOdometerKm(parseInt(textOf(etOdo), 0));
        record.setServiceType(textOf(etServiceType).isEmpty() ? "Periodic Service" : textOf(etServiceType));
        record.setDealerName(textOf(etDealerName));
        record.setDealerGstin(dealerGstin);
        record.setInvoiceNumber(textOf(etInvoiceNo));
        record.setJobCardNumber(textOf(etJobCardNo));
        record.setNextServiceDue(textOf(etNextService));
        record.setServiceAdvisorName(textOf(etSaName));
        record.setModelName(modelName);
        record.setRegistrationNumber(registrationNumber);
        record.setPartsSubtotal(parseFloat(textOf(etPartsSubtotal), 0f));
        record.setLabourSubtotal(parseFloat(textOf(etLabourSubtotal), 0f));
        record.setTaxTotal(parseFloat(textOf(etTaxTotal), 0f));
        record.setNetTotalAmount(parseFloat(textOf(etNetTotal), 0f));
        record.setNotes(textOf(etNotes));
        record.setRawOcrText(rawOcrText);
        record.setSource(source);
        record.setCreatedAtMs(createdAtMs > 0L ? createdAtMs : System.currentTimeMillis());

        RealmList<ServiceBillItem> realmItems = new RealmList<>();
        realmItems.addAll(lineItems);
        record.setItems(realmItems);

        final boolean syncReminders = switchSyncReminders.isChecked();
        final Uri uriToPersist = sourceImageUri;
        final String keptPhotoPath = existingPhotoPath;

        new Thread(() -> {
            String finalPhotoPath = keptPhotoPath;
            if (uriToPersist != null) {
                String savedPath = ServiceBillPhotoStore.saveCompressedCopy(
                        getApplicationContext(), uriToPersist, recordId);
                if (savedPath != null) {
                    finalPhotoPath = savedPath;
                }
            }
            record.setPhotoPath(finalPhotoPath);
            List<String> updatedReminders = ServiceBillRepository.saveBill(
                    getApplicationContext(), record, syncReminders);

            runOnUiThread(() -> {
                if (!updatedReminders.isEmpty()) {
                    Toast.makeText(this,
                            "Saved bill · Updated: " + TextUtils.join(", ", updatedReminders),
                            Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "Service bill saved", Toast.LENGTH_SHORT).show();
                }
                finish();
            });
        }).start();
    }

    private void showFullScreenPhoto() {
        Bitmap bitmap = null;
        if (sourceImageUri != null) {
            bitmap = ServiceBillPhotoStore.loadOrientedBitmap(this, sourceImageUri, 1800);
        } else if (!TextUtils.isEmpty(existingPhotoPath) && new File(existingPhotoPath).exists()) {
            bitmap = BitmapFactory.decodeFile(existingPhotoPath);
        }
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

    private static String safe(String s) {
        return s != null ? s : "";
    }

    private static String textOf(TextInputEditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }

    private static void setAmountField(TextInputEditText et, float value) {
        if (value > 0f) {
            et.setText(String.format(Locale.US, "%.2f", value));
        } else {
            et.setText("");
        }
    }

    private static float parseFloat(String raw, float fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Float.parseFloat(raw.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int parseInt(String raw, int fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
