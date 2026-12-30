package com.suzuki.sconnect.data;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.suzuki.sconnect.data.model.ServiceBillItem;
import com.suzuki.sconnect.data.model.ServiceBillRecord;
import com.suzuki.sconnect.data.model.ServiceReminder;
import com.suzuki.sconnect.utils.DebugLogger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import io.realm.Realm;
import io.realm.RealmList;
import io.realm.RealmResults;
import io.realm.Sort;

/**
 * Repository for persisting {@link ServiceBillRecord} entries in Realm and syncing
 * matching periodic {@link ServiceReminder} entries when a bill is logged.
 */
public final class ServiceBillRepository {

    public static final String ACTION_BILL_UPDATED = "com.suzuki.sconnect.ACTION_BILL_UPDATED";
    private static final String TAG = "ServiceBillRepo";
    private static final String PREFS_NAME = "SConnectPrefs";
    private static final String KEY_LAST_ODOMETER = "last_odometer";

    private ServiceBillRepository() {
    }

    public static List<ServiceBillRecord> getAllBills() {
        try (Realm realm = Realm.getDefaultInstance()) {
            RealmResults<ServiceBillRecord> results = realm.where(ServiceBillRecord.class)
                    .sort(new String[]{"serviceDateMs", "odometerKm"},
                            new Sort[]{Sort.DESCENDING, Sort.DESCENDING})
                    .findAll();
            return realm.copyFromRealm(results);
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to load service bills", e);
            return Collections.emptyList();
        }
    }

    public static ServiceBillRecord getBillById(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        try (Realm realm = Realm.getDefaultInstance()) {
            ServiceBillRecord found = realm.where(ServiceBillRecord.class)
                    .equalTo("id", id)
                    .findFirst();
            return found != null ? realm.copyFromRealm(found) : null;
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to fetch service bill " + id, e);
            return null;
        }
    }

    public static float getTotalSpend() {
        float total = 0f;
        for (ServiceBillRecord b : getAllBills()) {
            total += b.getNetTotalAmount();
        }
        return total;
    }

    public static int getLatestBillOdometer() {
        int maxOdo = 0;
        for (ServiceBillRecord b : getAllBills()) {
            if (b.getOdometerKm() > maxOdo) {
                maxOdo = b.getOdometerKm();
            }
        }
        return maxOdo;
    }

    /**
     * Saves or updates a bill record and optionally updates matching service reminders.
     *
     * @return list of reminder names that were updated (empty if none or sync disabled).
     */
    public static List<String> saveBill(Context context, ServiceBillRecord bill, boolean syncReminders) {
        if (bill == null) {
            return Collections.emptyList();
        }
        if (bill.getId() == null || bill.getId().isEmpty()) {
            bill.setId(UUID.randomUUID().toString());
        }
        if (bill.getCreatedAtMs() == 0L) {
            bill.setCreatedAtMs(System.currentTimeMillis());
        }

        List<String> updatedReminders = new ArrayList<>();
        try (Realm realm = Realm.getDefaultInstance()) {
            realm.executeTransaction(r -> {
                ServiceBillRecord existing = r.where(ServiceBillRecord.class)
                        .equalTo("id", bill.getId())
                        .findFirst();
                if (existing != null && existing.getItems() != null) {
                    existing.getItems().deleteAllFromRealm();
                }

                ServiceBillRecord target = existing != null
                        ? existing
                        : r.createObject(ServiceBillRecord.class, bill.getId());

                target.setServiceDateMs(bill.getServiceDateMs());
                target.setOdometerKm(bill.getOdometerKm());
                target.setServiceType(bill.getServiceType());
                target.setNextServiceDue(bill.getNextServiceDue());
                target.setDealerName(bill.getDealerName());
                target.setDealerGstin(bill.getDealerGstin());
                target.setInvoiceNumber(bill.getInvoiceNumber());
                target.setJobCardNumber(bill.getJobCardNumber());
                target.setModelName(bill.getModelName());
                target.setRegistrationNumber(bill.getRegistrationNumber());
                target.setServiceAdvisorName(bill.getServiceAdvisorName());
                target.setPartsSubtotal(bill.getPartsSubtotal());
                target.setLabourSubtotal(bill.getLabourSubtotal());
                target.setTaxTotal(bill.getTaxTotal());
                target.setNetTotalAmount(bill.getNetTotalAmount());
                target.setRecommendations(bill.getRecommendations());
                target.setNotes(bill.getNotes());
                target.setPhotoPath(bill.getPhotoPath());
                target.setRawOcrText(bill.getRawOcrText());
                target.setSource(bill.getSource());
                target.setCreatedAtMs(bill.getCreatedAtMs());

                RealmList<ServiceBillItem> managedItems = new RealmList<>();
                if (bill.getItems() != null) {
                    for (ServiceBillItem src : bill.getItems()) {
                        ServiceBillItem managed = r.createObject(ServiceBillItem.class);
                        managed.setCategory(src.getCategory());
                        managed.setPartNumber(src.getPartNumber());
                        managed.setDescription(src.getDescription());
                        managed.setHsnSac(src.getHsnSac());
                        managed.setTaxPercent(src.getTaxPercent());
                        managed.setQuantity(src.getQuantity());
                        managed.setRate(src.getRate());
                        managed.setTaxableAmount(src.getTaxableAmount());
                        managed.setTaxAmount(src.getTaxAmount());
                        managedItems.add(managed);
                    }
                }
                target.setItems(managedItems);

                if (syncReminders) {
                    syncRemindersInTransaction(r, bill, updatedReminders);
                }
            });

            if (context != null) {
                SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                int lastOdo = prefs.getInt(KEY_LAST_ODOMETER, 0);
                if (bill.getOdometerKm() > lastOdo) {
                    prefs.edit().putInt(KEY_LAST_ODOMETER, bill.getOdometerKm()).apply();
                }
                Intent broadcast = new Intent(ACTION_BILL_UPDATED);
                broadcast.setPackage(context.getPackageName());
                context.sendBroadcast(broadcast);
            }
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to save service bill", e);
        }
        return updatedReminders;
    }

    public static void deleteBill(Context context, String id) {
        if (id == null || id.isEmpty()) {
            return;
        }
        String photoToDelete = null;
        try (Realm realm = Realm.getDefaultInstance()) {
            ServiceBillRecord existing = realm.where(ServiceBillRecord.class)
                    .equalTo("id", id)
                    .findFirst();
            if (existing != null) {
                photoToDelete = existing.getPhotoPath();
                realm.executeTransaction(r -> {
                    ServiceBillRecord target = r.where(ServiceBillRecord.class)
                            .equalTo("id", id)
                            .findFirst();
                    if (target != null) {
                        if (target.getItems() != null) {
                            target.getItems().deleteAllFromRealm();
                        }
                        target.deleteFromRealm();
                    }
                });
            }
            if (photoToDelete != null) {
                ServiceBillPhotoStore.deletePhoto(photoToDelete);
            }
            if (context != null) {
                Intent broadcast = new Intent(ACTION_BILL_UPDATED);
                broadcast.setPackage(context.getPackageName());
                context.sendBroadcast(broadcast);
            }
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to delete service bill " + id, e);
        }
    }

    private static void syncRemindersInTransaction(
            Realm r, ServiceBillRecord bill, List<String> updatedNames) {
        long billDate = bill.getServiceDateMs();
        int billOdo = bill.getOdometerKm();

        // Always update Periodic Service if this bill is at least as recent.
        updateReminderIfNewer(r, "periodic_service", billDate, billOdo, updatedNames);

        // Scan item descriptions and service type for task-specific replacements.
        StringBuilder corpus = new StringBuilder();
        if (bill.getServiceType() != null) {
            corpus.append(bill.getServiceType().toLowerCase(Locale.US)).append(' ');
        }
        if (bill.getItems() != null) {
            for (ServiceBillItem item : bill.getItems()) {
                if (item.getDescription() != null) {
                    corpus.append(item.getDescription().toLowerCase(Locale.US)).append(' ');
                }
            }
        }
        String text = corpus.toString();

        if (containsAny(text, "air filter", "cleaner, air", "element, air", "air cleaner")) {
            updateReminderIfNewer(r, "air_filter", billDate, billOdo, updatedNames);
        }
        if (containsAny(text, "spark plug", "plug, spark")) {
            updateReminderIfNewer(r, "spark_plug", billDate, billOdo, updatedNames);
        }
        if (containsAny(text, "brake oil", "brake fluid", "dot 3", "dot 4", "dot3", "dot4")) {
            updateReminderIfNewer(r, "brake_oil", billDate, billOdo, updatedNames);
        }
        if (containsAny(text, "battery")) {
            updateReminderIfNewer(r, "battery_check", billDate, billOdo, updatedNames);
        }
    }

    private static void updateReminderIfNewer(
            Realm r, String reminderId, long billDate, int billOdo, List<String> updatedNames) {
        ServiceReminder reminder = r.where(ServiceReminder.class)
                .equalTo("id", reminderId)
                .findFirst();
        if (reminder == null) {
            return;
        }
        boolean isNewer = reminder.getLastServiceOdometer() == 0
                || billDate >= reminder.getLastServiceDate()
                || billOdo >= reminder.getLastServiceOdometer();
        if (!isNewer) {
            return;
        }
        if (billDate > 0L) {
            reminder.setLastServiceDate(billDate);
        }
        if (billOdo > 0) {
            reminder.setLastServiceOdometer(billOdo);
        }
        updatedNames.add(reminder.getName());
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
