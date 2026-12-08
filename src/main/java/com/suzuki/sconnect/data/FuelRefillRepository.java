package com.suzuki.sconnect.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.suzuki.sconnect.data.model.FuelRefillRecord;
import com.suzuki.sconnect.utils.DebugLogger;
import com.suzuki.sconnect.utils.VehicleStateHolder;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import io.realm.Realm;
import io.realm.RealmResults;
import io.realm.Sort;

/**
 * Repository for reading, saving, confirming, and deduplicating {@link FuelRefillRecord} entries.
 */
public final class FuelRefillRepository {

    public static final String ACTION_REFILL_UPDATED = "com.suzuki.sconnect.ACTION_REFILL_UPDATED";

    private static final String TAG = "FuelRefillRepo";
    private static final String PREFS_NAME = "SConnectPrefs";
    private static final String KEY_LAST_ODOMETER = "last_odometer";
    private static final String KEY_LAST_PAYMENT_HASH = "hp_pay_last_payment_hash";
    private static final String KEY_LAST_PAYMENT_TIME = "hp_pay_last_payment_time";
    private static final long DEDUP_WINDOW_MS = 10 * 60_000L;

    private FuelRefillRepository() {
    }

    public static List<FuelRefillRecord> getAllRefills() {
        try (Realm realm = Realm.getDefaultInstance()) {
            RealmResults<FuelRefillRecord> results = realm.where(FuelRefillRecord.class)
                    .sort(new String[]{"timestampMs", "odometerKm"},
                            new Sort[]{Sort.DESCENDING, Sort.DESCENDING})
                    .findAll();
            return realm.copyFromRealm(results);
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to load fuel refills", e);
            return Collections.emptyList();
        }
    }

    public static FuelRefillRecord getRefillById(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        try (Realm realm = Realm.getDefaultInstance()) {
            FuelRefillRecord found = realm.where(FuelRefillRecord.class)
                    .equalTo("id", id)
                    .findFirst();
            return found != null ? realm.copyFromRealm(found) : null;
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to fetch refill " + id, e);
            return null;
        }
    }

    public static int getPendingConfirmationCount() {
        try (Realm realm = Realm.getDefaultInstance()) {
            return (int) realm.where(FuelRefillRecord.class)
                    .equalTo("needsOdoConfirmation", true)
                    .count();
        } catch (Exception e) {
            return 0;
        }
    }

    public static String saveManualRefill(
            String existingId, long timestampMs, int odometerKm, float litres, boolean isFullTank) {
        final String id = (existingId != null && !existingId.isEmpty())
                ? existingId
                : UUID.randomUUID().toString();

        try (Realm realm = Realm.getDefaultInstance()) {
            realm.executeTransaction(r -> {
                FuelRefillRecord record = r.where(FuelRefillRecord.class)
                        .equalTo("id", id)
                        .findFirst();
                if (record == null) {
                    record = r.createObject(FuelRefillRecord.class, id);
                    record.setSource(FuelRefillRecord.SOURCE_MANUAL);
                }
                record.setTimestampMs(timestampMs);
                record.setOdometerKm(odometerKm);
                record.setLitres(litres);
                record.setFullTank(isFullTank);
                record.setNeedsOdoConfirmation(false);
            });
            return id;
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to save manual refill", e);
            return null;
        }
    }

    /**
     * Inserts an auto-parsed HP Pay refill unless an identical dedup key or nearby duplicate exists.
     *
     * @return newly created record ID, or {@code null} if skipped as duplicate or failed.
     */
    public static String saveAutoHpPayRefill(
            long timestampMs, int odometerKm, float litres, String dedupKey) {
        final String id = UUID.randomUUID().toString();
        final boolean[] inserted = {false};

        try (Realm realm = Realm.getDefaultInstance()) {
            realm.executeTransaction(r -> {
                if (dedupKey != null && !dedupKey.isEmpty()) {
                    FuelRefillRecord existingByKey = r.where(FuelRefillRecord.class)
                            .equalTo("rawMessageHash", dedupKey)
                            .findFirst();
                    if (existingByKey != null) {
                        return;
                    }
                }

                long windowStart = timestampMs - DEDUP_WINDOW_MS;
                long windowEnd = timestampMs + DEDUP_WINDOW_MS;
                RealmResults<FuelRefillRecord> nearby = r.where(FuelRefillRecord.class)
                        .equalTo("source", FuelRefillRecord.SOURCE_HP_PAY)
                        .between("timestampMs", windowStart, windowEnd)
                        .findAll();
                for (FuelRefillRecord candidate : nearby) {
                    if (Math.abs(candidate.getLitres() - litres) < 0.01f) {
                        return;
                    }
                }

                FuelRefillRecord record = r.createObject(FuelRefillRecord.class, id);
                record.setTimestampMs(timestampMs);
                record.setOdometerKm(odometerKm);
                record.setLitres(litres);
                record.setFullTank(false);
                record.setSource(FuelRefillRecord.SOURCE_HP_PAY);
                record.setNeedsOdoConfirmation(true);
                record.setRawMessageHash(dedupKey);
                inserted[0] = true;
            });
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to save auto HP Pay refill", e);
            return null;
        }

        return inserted[0] ? id : null;
    }

    public static void deleteRefill(String id) {
        if (id == null || id.isEmpty()) {
            return;
        }
        try (Realm realm = Realm.getDefaultInstance()) {
            realm.executeTransaction(r -> {
                FuelRefillRecord record = r.where(FuelRefillRecord.class)
                        .equalTo("id", id)
                        .findFirst();
                if (record != null) {
                    record.deleteFromRealm();
                }
            });
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to delete refill " + id, e);
        }
    }

    /**
     * Deduplicates amount-only HP Pay payment notifications so shade re-posts do not re-notify.
     */
    public static boolean shouldNotifyPaymentOnly(Context context, String dedupKey, long nowMs) {
        if (context == null || dedupKey == null || dedupKey.isEmpty()) {
            return false;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String lastHash = prefs.getString(KEY_LAST_PAYMENT_HASH, "");
        long lastTime = prefs.getLong(KEY_LAST_PAYMENT_TIME, 0L);
        if (dedupKey.equals(lastHash) && Math.abs(nowMs - lastTime) < DEDUP_WINDOW_MS) {
            return false;
        }
        prefs.edit()
                .putString(KEY_LAST_PAYMENT_HASH, dedupKey)
                .putLong(KEY_LAST_PAYMENT_TIME, nowMs)
                .apply();
        return true;
    }

    /**
     * Returns the best known odometer reading from synced BLE prefs, live state, or past refills.
     */
    public static int getPreferredOdometer(Context context) {
        if (context != null) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            int lastOdo = prefs.getInt(KEY_LAST_ODOMETER, 0);
            if (lastOdo > 0) {
                return lastOdo;
            }
        }
        int liveOdo = VehicleStateHolder.getInstance().getOdometer();
        if (liveOdo > 0) {
            return liveOdo;
        }
        try (Realm realm = Realm.getDefaultInstance()) {
            FuelRefillRecord latest = realm.where(FuelRefillRecord.class)
                    .greaterThan("odometerKm", 0)
                    .sort("odometerKm", Sort.DESCENDING)
                    .findFirst();
            return latest != null ? latest.getOdometerKm() : 0;
        } catch (Exception e) {
            return 0;
        }
    }
}
