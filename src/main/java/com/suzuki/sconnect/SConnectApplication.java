package com.suzuki.sconnect;

import android.app.Application;
import com.mappls.sdk.maps.Mappls;
import com.mappls.sdk.services.account.MapplsAccountManager;
import io.realm.FieldAttribute;
import io.realm.Realm;
import io.realm.RealmConfiguration;
import io.realm.RealmMigration;
import io.realm.RealmSchema;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import com.suzuki.sconnect.notifications.ServiceReminderWorker;
import java.util.concurrent.TimeUnit;

/**
 * Custom Application class.
 */
public class SConnectApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();

        // Initialize Mappls SDK here for global context
        MapplsAccountManager.getInstance().setRestAPIKey(BuildConfig.MAPPLS_REST_API_KEY);
        MapplsAccountManager.getInstance().setMapSDKKey(BuildConfig.MAPPLS_MAP_SDK_KEY);
        MapplsAccountManager.getInstance().setAtlasClientId(BuildConfig.MAPPLS_CLIENT_ID);
        MapplsAccountManager.getInstance().setAtlasClientSecret(BuildConfig.MAPPLS_CLIENT_SECRET);
        Mappls.getInstance(this);

        // Initialize Realm (P2 — Trip Recording)
        // Must be done before any Realm.getDefaultInstance() call.
        Realm.init(this);
        RealmMigration migration = (realm, oldVersion, newVersion) -> {
            RealmSchema schema = realm.getSchema();
            if (oldVersion < 2) {
                if (!schema.contains("FuelRefillRecord")) {
                    schema.create("FuelRefillRecord")
                            .addField("id", String.class, FieldAttribute.PRIMARY_KEY)
                            .addField("timestampMs", long.class)
                            .addField("odometerKm", int.class)
                            .addField("litres", float.class)
                            .addField("isFullTank", boolean.class)
                            .addField("source", String.class)
                            .addField("needsOdoConfirmation", boolean.class)
                            .addField("rawMessageHash", String.class);
                }
                oldVersion++;
            }
            if (oldVersion < 3) {
                if (!schema.contains("ServiceBillItem")) {
                    schema.create("ServiceBillItem")
                            .addField("category", String.class)
                            .addField("partNumber", String.class)
                            .addField("description", String.class)
                            .addField("hsnSac", String.class)
                            .addField("taxPercent", float.class)
                            .addField("quantity", float.class)
                            .addField("rate", float.class)
                            .addField("taxableAmount", float.class)
                            .addField("taxAmount", float.class);
                }
                if (!schema.contains("ServiceBillRecord")) {
                    schema.create("ServiceBillRecord")
                            .addField("id", String.class, FieldAttribute.PRIMARY_KEY)
                            .addField("serviceDateMs", long.class)
                            .addField("odometerKm", int.class)
                            .addField("serviceType", String.class)
                            .addField("nextServiceDue", String.class)
                            .addField("dealerName", String.class)
                            .addField("dealerGstin", String.class)
                            .addField("invoiceNumber", String.class)
                            .addField("jobCardNumber", String.class)
                            .addField("modelName", String.class)
                            .addField("registrationNumber", String.class)
                            .addField("serviceAdvisorName", String.class)
                            .addField("partsSubtotal", float.class)
                            .addField("labourSubtotal", float.class)
                            .addField("taxTotal", float.class)
                            .addField("netTotalAmount", float.class)
                            .addField("recommendations", String.class)
                            .addField("notes", String.class)
                            .addField("photoPath", String.class)
                            .addField("rawOcrText", String.class)
                            .addField("source", String.class)
                            .addField("createdAtMs", long.class)
                            .addRealmListField("items", schema.get("ServiceBillItem"));
                }
                oldVersion++;
            }
        };

        RealmConfiguration config = new RealmConfiguration.Builder()
                .name("sconnect.realm")
                .schemaVersion(3)
                .allowWritesOnUiThread(true)   // Needed for executeTransactionAsync callbacks
                .migration(migration)
                .build();
        Realm.setDefaultConfiguration(config);

        // Initialize default service reminders off the main thread (P7 — Service Reminders)
        java.util.concurrent.Executors.newSingleThreadExecutor()
                .execute(com.suzuki.sconnect.data.ServiceReminderManager::initDefaultReminders);

        // Schedule periodic maintenance checks (once every 24 hours)
        scheduleServiceChecks();
    }

    private void scheduleServiceChecks() {
        PeriodicWorkRequest serviceCheckRequest = new PeriodicWorkRequest.Builder(
                ServiceReminderWorker.class, 24, TimeUnit.HOURS)
                .addTag("SERVICE_CHECK")
                .build();

        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                "ServiceReminderWork",
                androidx.work.ExistingPeriodicWorkPolicy.KEEP,
                serviceCheckRequest);
    }
}
