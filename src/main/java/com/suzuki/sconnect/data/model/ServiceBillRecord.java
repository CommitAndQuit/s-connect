package com.suzuki.sconnect.data.model;

import io.realm.RealmList;
import io.realm.RealmObject;
import io.realm.annotations.PrimaryKey;

/**
 * Realm model representing a complete motorcycle service center bill / invoice.
 */
public class ServiceBillRecord extends RealmObject {

    public static final String SOURCE_OCR = "OCR_SCAN";
    public static final String SOURCE_MANUAL = "MANUAL";

    @PrimaryKey
    private String id;
    private long serviceDateMs;
    private int odometerKm;
    private String serviceType;
    private String nextServiceDue;
    private String dealerName;
    private String dealerGstin;
    private String invoiceNumber;
    private String jobCardNumber;
    private String modelName;
    private String registrationNumber;
    private String serviceAdvisorName;
    private float partsSubtotal;
    private float labourSubtotal;
    private float taxTotal;
    private float netTotalAmount;
    private String recommendations;
    private String notes;
    private String photoPath;
    private String rawOcrText;
    private String source;
    private long createdAtMs;
    private RealmList<ServiceBillItem> items = new RealmList<>();

    public ServiceBillRecord() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public long getServiceDateMs() { return serviceDateMs; }
    public void setServiceDateMs(long serviceDateMs) { this.serviceDateMs = serviceDateMs; }

    public int getOdometerKm() { return odometerKm; }
    public void setOdometerKm(int odometerKm) { this.odometerKm = odometerKm; }

    public String getServiceType() { return serviceType; }
    public void setServiceType(String serviceType) { this.serviceType = serviceType; }

    public String getNextServiceDue() { return nextServiceDue; }
    public void setNextServiceDue(String nextServiceDue) { this.nextServiceDue = nextServiceDue; }

    public String getDealerName() { return dealerName; }
    public void setDealerName(String dealerName) { this.dealerName = dealerName; }

    public String getDealerGstin() { return dealerGstin; }
    public void setDealerGstin(String dealerGstin) { this.dealerGstin = dealerGstin; }

    public String getInvoiceNumber() { return invoiceNumber; }
    public void setInvoiceNumber(String invoiceNumber) { this.invoiceNumber = invoiceNumber; }

    public String getJobCardNumber() { return jobCardNumber; }
    public void setJobCardNumber(String jobCardNumber) { this.jobCardNumber = jobCardNumber; }

    public String getModelName() { return modelName; }
    public void setModelName(String modelName) { this.modelName = modelName; }

    public String getRegistrationNumber() { return registrationNumber; }
    public void setRegistrationNumber(String registrationNumber) { this.registrationNumber = registrationNumber; }

    public String getServiceAdvisorName() { return serviceAdvisorName; }
    public void setServiceAdvisorName(String serviceAdvisorName) { this.serviceAdvisorName = serviceAdvisorName; }

    public float getPartsSubtotal() { return partsSubtotal; }
    public void setPartsSubtotal(float partsSubtotal) { this.partsSubtotal = partsSubtotal; }

    public float getLabourSubtotal() { return labourSubtotal; }
    public void setLabourSubtotal(float labourSubtotal) { this.labourSubtotal = labourSubtotal; }

    public float getTaxTotal() { return taxTotal; }
    public void setTaxTotal(float taxTotal) { this.taxTotal = taxTotal; }

    public float getNetTotalAmount() { return netTotalAmount; }
    public void setNetTotalAmount(float netTotalAmount) { this.netTotalAmount = netTotalAmount; }

    public String getRecommendations() { return recommendations; }
    public void setRecommendations(String recommendations) { this.recommendations = recommendations; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getPhotoPath() { return photoPath; }
    public void setPhotoPath(String photoPath) { this.photoPath = photoPath; }

    public String getRawOcrText() { return rawOcrText; }
    public void setRawOcrText(String rawOcrText) { this.rawOcrText = rawOcrText; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public long getCreatedAtMs() { return createdAtMs; }
    public void setCreatedAtMs(long createdAtMs) { this.createdAtMs = createdAtMs; }

    public RealmList<ServiceBillItem> getItems() { return items; }
    public void setItems(RealmList<ServiceBillItem> items) { this.items = items; }
}
