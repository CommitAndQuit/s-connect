package com.suzuki.sconnect.ble;

import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;
import com.suzuki.sconnect.ble.protocol.SuzukiPacketParser;
import com.suzuki.sconnect.utils.DebugLogger;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;
import java.util.UUID;

/**
 * GATT Callback with comprehensive state machine logging
 */
public class SuzukiGattCallback extends BluetoothGattCallback {
    private static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final int MTU_SIZE = 250;
    private static final long WRITE_TIMEOUT_MS = 2500L;
    private static final int MAX_CCCD_RETRIES = 3;
    private static final long CCCD_RETRY_DELAY_MS = 300L;

    private final BleWriteQueue writeQueue = new BleWriteQueue();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile Runnable writeTimeoutRunnable;
    private volatile Runnable cccdRetryRunnable;
    private volatile BluetoothGatt activeGatt;
    private int cccdRetryCount = 0;
    private long lastWriteStartMs = 0L;

    private BluetoothGattCharacteristic writeCharacteristic;
    private BluetoothGattCharacteristic notifyCharacteristic;
    private ConnectionListener listener;
    private boolean usesInvertedChecksum;
    private String currentState = "DISCONNECTED";

    public interface ConnectionListener {
        void onConnected();

        void onDisconnected();

        void onReady(); // Called when ready to send/receive data

        void onVehicleDataReceived(SuzukiPacketParser.VehicleData data);

        void onError(String error);
    }

    public SuzukiGattCallback(ConnectionListener listener, boolean usesInvertedChecksum) {
        this.listener = listener;
        this.usesInvertedChecksum = usesInvertedChecksum;
        DebugLogger.i("GattCallback",
                "Created with checksum type: " + (usesInvertedChecksum ? "INVERTED (255-sum)" : "DIRECT (sum)"));
    }

    private void setState(String newState) {
        DebugLogger.logStateChange(currentState, newState);
        currentState = newState;
    }

    @Override
    public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
        DebugLogger.i("GATT", "=== onConnectionStateChange ===");
        DebugLogger.d("GATT", "  Status: " + status + " (" + getGattStatusName(status) + ")");
        DebugLogger.d("GATT", "  New State: " + newState + " (" + getConnectionStateName(newState) + ")");

        if (newState == BluetoothGatt.STATE_CONNECTED) {
            setState("CONNECTED");
            activeGatt = gatt;
            cccdRetryCount = 0;
            cancelPendingTimers();
            DebugLogger.i("GATT", "✓ Connected to GATT server");
            listener.onConnected();

            // Discover services
            DebugLogger.logGattOp("discoverServices", "Starting service discovery...");
            try {
                boolean result = gatt.discoverServices();
                DebugLogger.d("GATT", "  discoverServices() returned: " + result);
            } catch (SecurityException e) {
                DebugLogger.e("GATT", "Permission denied for service discovery", e);
                listener.onError("Permission denied");
            }

        } else if (newState == BluetoothGatt.STATE_DISCONNECTED) {
            setState("DISCONNECTED");
            DebugLogger.w("GATT", "Disconnected from GATT server");
            cancelPendingTimers();
            writeQueue.clear();
            writeCharacteristic = null;
            notifyCharacteristic = null;
            activeGatt = null;
            cccdRetryCount = 0;
            listener.onDisconnected();
        }
    }

    @Override
    public void onServicesDiscovered(BluetoothGatt gatt, int status) {
        DebugLogger.i("GATT", "=== onServicesDiscovered ===");
        DebugLogger.d("GATT", "  Status: " + status + " (" + getGattStatusName(status) + ")");

        if (status == BluetoothGatt.GATT_SUCCESS) {
            setState("SERVICES_DISCOVERED");

            // Log all services and characteristics
            List<BluetoothGattService> services = gatt.getServices();
            DebugLogger.i("GATT", "Found " + services.size() + " services:");

            for (int i = 0; i < services.size(); i++) {
                BluetoothGattService service = services.get(i);
                DebugLogger.d("GATT", String.format("  [%d] Service UUID: %s", i, service.getUuid()));

                List<BluetoothGattCharacteristic> characteristics = service.getCharacteristics();
                for (int j = 0; j < characteristics.size(); j++) {
                    BluetoothGattCharacteristic characteristic = characteristics.get(j);
                    DebugLogger.d("GATT", String.format("      [%d] Char UUID: %s (Properties: 0x%02X)",
                            j, characteristic.getUuid(), characteristic.getProperties()));
                }
            }

            try {
                writeCharacteristic = null;
                notifyCharacteristic = null;

                // Access Service[3] for Suzuki BLE communication
                if (services.size() <= 3) {
                    String error = "Not enough services! Expected at least 4, found " + services.size();
                    DebugLogger.e("GATT", error);
                    listener.onError(error);
                    return;
                }

                BluetoothGattService service = services.get(3);
                DebugLogger.i("GATT", "Using Service[3]: " + service.getUuid());

                List<BluetoothGattCharacteristic> chars = service.getCharacteristics();
                DebugLogger.i("GATT", "Service[3] has " + chars.size() + " characteristics");

                // Find characteristics by properties instead of hardcoded index
                for (BluetoothGattCharacteristic characteristic : chars) {
                    int properties = characteristic.getProperties();
                    String uuid = characteristic.getUuid().toString();

                    DebugLogger.d("GATT", String.format("  Characteristic %s: properties=0x%02X", uuid, properties));

                    // Check for WRITE property (0x08 = WRITE, 0x04 = WRITE_NO_RESPONSE)
                    if ((properties & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
                            (properties & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                        writeCharacteristic = characteristic;
                        DebugLogger.i("GATT", String.format(
                                "  → Found WRITE characteristic: %s (props=0x%02X, writeType=%d)",
                                uuid, properties, characteristic.getWriteType()));
                    }

                    // Check for NOTIFY property (0x10)
                    if ((properties & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                        notifyCharacteristic = characteristic;
                        DebugLogger.i("GATT", "  → Found NOTIFY characteristic: " + uuid);
                    }
                }

                // Verify we found both characteristics
                if (writeCharacteristic == null) {
                    String error = "Could not find WRITE characteristic in Service[3]";
                    DebugLogger.e("GATT", error);
                    listener.onError(error);
                    return;
                }

                if (notifyCharacteristic == null) {
                    String error = "Could not find NOTIFY characteristic in Service[3]";
                    DebugLogger.e("GATT", error);
                    listener.onError(error);
                    return;
                }

                DebugLogger.i("GATT", "✓ Found both WRITE and NOTIFY characteristics");

                // Request MTU = 250; fall back immediately if requestMtu returns false
                DebugLogger.logGattOp("requestMtu", "Requesting MTU = " + MTU_SIZE);
                boolean result = gatt.requestMtu(MTU_SIZE);
                DebugLogger.d("GATT", "  requestMtu() returned: " + result);
                if (!result) {
                    DebugLogger.w("GATT", "requestMtu() returned false; proceeding to enableNotifications()");
                    enableNotifications(gatt);
                }

            } catch (Exception e) {
                String error = "Error during service discovery: " + e.getMessage();
                DebugLogger.e("GATT", error, e);
                listener.onError(error);
            }
        } else {
            String error = "Service discovery failed with status: " + status;
            DebugLogger.e("GATT", error);
            listener.onError(error);
        }
    }

    @Override
    public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
        DebugLogger.i("GATT", "=== onMtuChanged ===");
        DebugLogger.d("GATT", "  MTU: " + mtu);
        DebugLogger.d("GATT", "  Status: " + status + " (" + getGattStatusName(status) + ")");

        if (status == BluetoothGatt.GATT_SUCCESS) {
            setState("MTU_CHANGED");
            DebugLogger.i("GATT", "✓ MTU changed to: " + mtu);
        } else {
            DebugLogger.w("GATT", "MTU change failed with status " + status
                    + "; continuing with default MTU to enable notifications");
        }
        enableNotifications(gatt);
    }

    private void enableNotifications(BluetoothGatt gatt) {
        cancelCccdRetry();

        // Check if characteristic was properly initialized
        if (notifyCharacteristic == null || gatt == null) {
            String error = "Cannot enable notifications: notifyCharacteristic or gatt is null!";
            DebugLogger.e("GATT", error);
            listener.onError(error);
            return;
        }

        DebugLogger.logGattOp("enableNotifications", "Enabling notifications on " + notifyCharacteristic.getUuid());

        try {
            // Enable local notification
            boolean result = gatt.setCharacteristicNotification(notifyCharacteristic, true);
            DebugLogger.d("GATT", "  setCharacteristicNotification() returned: " + result);

            // Write to CCCD descriptor
            BluetoothGattDescriptor descriptor = notifyCharacteristic.getDescriptor(CCCD_UUID);
            if (descriptor != null) {
                DebugLogger.d("GATT", "  Found CCCD descriptor: " + CCCD_UUID);
                descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                boolean writeResult = gatt.writeDescriptor(descriptor);
                DebugLogger.d("GATT", "  writeDescriptor() returned: " + writeResult);
                if (!writeResult) {
                    scheduleCccdRetry(gatt, "writeDescriptor returned false");
                }
            } else {
                String error = "CCCD descriptor not found!";
                DebugLogger.e("GATT", error);
                listener.onError(error);
            }
        } catch (SecurityException e) {
            DebugLogger.e("GATT", "Permission denied for enabling notifications", e);
            listener.onError("Permission denied");
        }
    }

    private void scheduleCccdRetry(BluetoothGatt gatt, String reason) {
        if (activeGatt != gatt) {
            return;
        }
        if (cccdRetryCount >= MAX_CCCD_RETRIES) {
            String error = "Failed to enable notifications after " + MAX_CCCD_RETRIES + " retries: " + reason;
            DebugLogger.e("GATT", error);
            listener.onError(error);
            return;
        }
        cccdRetryCount++;
        DebugLogger.w("GATT", "Retrying CCCD write (" + cccdRetryCount + "/" + MAX_CCCD_RETRIES
                + ") in " + CCCD_RETRY_DELAY_MS + "ms: " + reason);
        Runnable retry = () -> {
            if (activeGatt == gatt && notifyCharacteristic != null) {
                enableNotifications(gatt);
            }
        };
        cccdRetryRunnable = retry;
        mainHandler.postDelayed(retry, CCCD_RETRY_DELAY_MS);
    }

    @Override
    public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
        DebugLogger.i("GATT", "=== onDescriptorWrite ===");
        DebugLogger.d("GATT", "  Descriptor: " + descriptor.getUuid());
        DebugLogger.d("GATT", "  Status: " + status + " (" + getGattStatusName(status) + ")");

        if (status == BluetoothGatt.GATT_SUCCESS) {
            cccdRetryCount = 0;
            cancelCccdRetry();
            setState("NOTIFICATIONS_ENABLED");
            DebugLogger.i("GATT", "✓ Notifications enabled successfully");
            DebugLogger.i("GATT", "=== CONNECTION READY ===");
            listener.onReady();
        } else {
            scheduleCccdRetry(gatt, "onDescriptorWrite status=" + status);
        }
    }

    @Override
    public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
        byte[] data = characteristic.getValue();

        DebugLogger.i("GATT", "=== onCharacteristicChanged ===");
        DebugLogger.logPacket("GATT", "← Received from vehicle", data);

        // Parse vehicle data
        SuzukiPacketParser.VehicleData vehicleData = SuzukiPacketParser.parseVehicleStatusPacket(data);

        if (vehicleData.isValid) {
            // Validate checksum
            boolean checksumValid = SuzukiPacketParser.validateChecksum(data, usesInvertedChecksum);
            if (checksumValid) {
                listener.onVehicleDataReceived(vehicleData);
            } else {
                DebugLogger.w("GATT", "Received valid packet but checksum failed");
            }
        }
    }

    @Override
    public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
        cancelWriteTimeout();
        DebugLogger.i("GATT", "=== onCharacteristicWrite ===");
        DebugLogger.d("GATT", "  Characteristic: " + characteristic.getUuid());
        DebugLogger.d("GATT", "  Status: " + status + " (" + getGattStatusName(status) + ")");

        long elapsedMs = lastWriteStartMs > 0L ? (SystemClock.elapsedRealtime() - lastWriteStartMs) : -1L;
        if (status == BluetoothGatt.GATT_SUCCESS) {
            DebugLogger.i("GATT", "✓ Write successful (" + elapsedMs + "ms, queued=" + writeQueue.size() + ")");
        } else {
            DebugLogger.e("GATT", "✗ Write failed with status: " + status + " (" + elapsedMs + "ms)");
        }

        byte[] nextPacket = writeQueue.pollNext();
        if (nextPacket != null) {
            executeWrite(gatt, nextPacket);
        }
    }

    public void requestConnectionPriority(BluetoothGatt gatt, boolean highPriority) {
        if (gatt == null) {
            return;
        }
        try {
            int priority = highPriority
                    ? BluetoothGatt.CONNECTION_PRIORITY_HIGH
                    : BluetoothGatt.CONNECTION_PRIORITY_BALANCED;
            boolean ok = gatt.requestConnectionPriority(priority);
            DebugLogger.i("GATT", "requestConnectionPriority("
                    + (highPriority ? "HIGH" : "BALANCED") + ") -> " + ok);
        } catch (SecurityException e) {
            DebugLogger.e("GATT", "Permission denied for requestConnectionPriority", e);
        }
    }

    public void writePacket(BluetoothGatt gatt, byte[] packet) {
        if (packet == null) return;
        if (writeQueue.enqueue(packet)) {
            executeWrite(gatt, packet);
        }
    }

    public void cleanup() {
        cancelPendingTimers();
        writeQueue.clear();
        activeGatt = null;
        writeCharacteristic = null;
        notifyCharacteristic = null;
    }

    private void executeWrite(BluetoothGatt gatt, byte[] initialPacket) {
        byte[] packet = initialPacket;
        while (packet != null) {
            cancelWriteTimeout();
            if (writeCharacteristic == null || gatt == null) {
                DebugLogger.e("GATT", "Cannot write: writeCharacteristic or gatt is null!");
                writeQueue.markIdle();
                return;
            }
            DebugLogger.logPacket("GATT", "→ Sending to vehicle", packet);
            writeCharacteristic.setValue(packet);
            lastWriteStartMs = SystemClock.elapsedRealtime();
            final long generation = writeQueue.currentGeneration();
            try {
                boolean result = gatt.writeCharacteristic(writeCharacteristic);
                DebugLogger.d("GATT", "  writeCharacteristic() returned: " + result);
                if (result) {
                    scheduleWriteTimeout(gatt, generation);
                    return;
                }
                DebugLogger.w("GATT", "writeCharacteristic() failed synchronously; advancing queue");
                packet = writeQueue.pollNext();
            } catch (SecurityException e) {
                DebugLogger.e("GATT", "Permission denied for write", e);
                writeQueue.markIdle();
                return;
            }
        }
    }

    private void scheduleWriteTimeout(BluetoothGatt gatt, long generation) {
        Runnable timeout = () -> {
            BleWriteQueue.WriteAdvance advance = writeQueue.advanceOnTimeout(generation);
            if (!advance.matched) {
                return;
            }
            DebugLogger.w("GATT", "GATT write callback timed out after " + WRITE_TIMEOUT_MS
                    + "ms (gen=" + generation + ", remainingQueued=" + writeQueue.size() + "); recovering queue");
            if (advance.nextPacket != null && activeGatt == gatt) {
                executeWrite(gatt, advance.nextPacket);
            }
        };
        writeTimeoutRunnable = timeout;
        mainHandler.postDelayed(timeout, WRITE_TIMEOUT_MS);
    }

    private void cancelWriteTimeout() {
        Runnable r = writeTimeoutRunnable;
        if (r != null) {
            mainHandler.removeCallbacks(r);
            writeTimeoutRunnable = null;
        }
    }

    private void cancelCccdRetry() {
        Runnable r = cccdRetryRunnable;
        if (r != null) {
            mainHandler.removeCallbacks(r);
            cccdRetryRunnable = null;
        }
    }

    private void cancelPendingTimers() {
        cancelWriteTimeout();
        cancelCccdRetry();
    }

    private String getGattStatusName(int status) {
        switch (status) {
            case BluetoothGatt.GATT_SUCCESS:
                return "SUCCESS";
            case BluetoothGatt.GATT_FAILURE:
                return "FAILURE";
            case BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION:
                return "INSUFFICIENT_AUTHENTICATION";
            case BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION:
                return "INSUFFICIENT_ENCRYPTION";
            case BluetoothGatt.GATT_INVALID_OFFSET:
                return "INVALID_OFFSET";
            case BluetoothGatt.GATT_READ_NOT_PERMITTED:
                return "READ_NOT_PERMITTED";
            case BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED:
                return "REQUEST_NOT_SUPPORTED";
            case BluetoothGatt.GATT_WRITE_NOT_PERMITTED:
                return "WRITE_NOT_PERMITTED";
            default:
                return "UNKNOWN(" + status + ")";
        }
    }

    private String getConnectionStateName(int state) {
        switch (state) {
            case BluetoothGatt.STATE_CONNECTED:
                return "CONNECTED";
            case BluetoothGatt.STATE_CONNECTING:
                return "CONNECTING";
            case BluetoothGatt.STATE_DISCONNECTED:
                return "DISCONNECTED";
            case BluetoothGatt.STATE_DISCONNECTING:
                return "DISCONNECTING";
            default:
                return "UNKNOWN(" + state + ")";
        }
    }

    public String getCurrentState() {
        return currentState;
    }
}
