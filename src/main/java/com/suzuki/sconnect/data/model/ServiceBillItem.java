package com.suzuki.sconnect.data.model;

import io.realm.RealmObject;

/**
 * Realm model representing a single part or labour line item from a service bill.
 */
public class ServiceBillItem extends RealmObject {

    public static final String CATEGORY_PART = "PART";
    public static final String CATEGORY_LABOUR = "LABOUR";

    private String category;
    private String partNumber;
    private String description;
    private String hsnSac;
    private float taxPercent;
    private float quantity;
    private float rate;
    private float taxableAmount;
    private float taxAmount;

    public ServiceBillItem() {
    }

    public ServiceBillItem(String category, String partNumber, String description, String hsnSac,
            float taxPercent, float quantity, float rate, float taxableAmount, float taxAmount) {
        this.category = category;
        this.partNumber = partNumber;
        this.description = description;
        this.hsnSac = hsnSac;
        this.taxPercent = taxPercent;
        this.quantity = quantity;
        this.rate = rate;
        this.taxableAmount = taxableAmount;
        this.taxAmount = taxAmount;
    }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getPartNumber() { return partNumber; }
    public void setPartNumber(String partNumber) { this.partNumber = partNumber; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getHsnSac() { return hsnSac; }
    public void setHsnSac(String hsnSac) { this.hsnSac = hsnSac; }

    public float getTaxPercent() { return taxPercent; }
    public void setTaxPercent(float taxPercent) { this.taxPercent = taxPercent; }

    public float getQuantity() { return quantity; }
    public void setQuantity(float quantity) { this.quantity = quantity; }

    public float getRate() { return rate; }
    public void setRate(float rate) { this.rate = rate; }

    public float getTaxableAmount() { return taxableAmount; }
    public void setTaxableAmount(float taxableAmount) { this.taxableAmount = taxableAmount; }

    public float getTaxAmount() { return taxAmount; }
    public void setTaxAmount(float taxAmount) { this.taxAmount = taxAmount; }
}
