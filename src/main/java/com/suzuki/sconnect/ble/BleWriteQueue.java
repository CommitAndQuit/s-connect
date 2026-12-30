package com.suzuki.sconnect.ble;

import java.util.Iterator;
import java.util.LinkedList;

/**
 * Thread-safe BLE GATT packet queue that coalesces stale navigation (?1) and
 * heartbeat (?3) packets so real-time updates never sit behind an unbounded backlog.
 */
public final class BleWriteQueue {

    private final LinkedList<byte[]> queue = new LinkedList<>();
    private boolean writePending = false;
    private long writeGeneration = 0L;

    /**
     * Result of a timeout-driven queue advance attempt.
     */
    public static final class WriteAdvance {
        public final boolean matched;
        public final byte[] nextPacket;

        WriteAdvance(boolean matched, byte[] nextPacket) {
            this.matched = matched;
            this.nextPacket = nextPacket;
        }
    }

    /**
     * Enqueues a packet for GATT transmission.
     *
     * @return {@code true} if no write is currently in flight and the caller should
     *         immediately write this packet; {@code false} if it was queued (or coalesced).
     */
    public synchronized boolean enqueue(byte[] packet) {
        if (packet == null) {
            return false;
        }
        if (!writePending) {
            writePending = true;
            writeGeneration++;
            return true;
        }
        if (isPacketType(packet, '1')) {
            removeQueuedType('1');
            insertBeforeHeartbeat(packet);
        } else if (isPacketType(packet, '3')) {
            coalesceHeartbeat(packet);
        } else {
            queue.addLast(packet);
        }
        return false;
    }

    /**
     * Advances the queue when the active GATT write completes or fails synchronously.
     *
     * @return the next packet to write, or {@code null} if the queue is now empty.
     */
    public synchronized byte[] pollNext() {
        writeGeneration++;
        if (queue.isEmpty()) {
            writePending = false;
            return null;
        }
        return queue.removeFirst();
    }

    /**
     * Advances the queue only if the write matching {@code expectedGeneration} is still pending.
     * Prevents a late timeout runnable from clobbering a newer in-flight write.
     */
    public synchronized WriteAdvance advanceOnTimeout(long expectedGeneration) {
        if (!writePending || writeGeneration != expectedGeneration) {
            return new WriteAdvance(false, null);
        }
        return new WriteAdvance(true, pollNext());
    }

    /**
     * Returns the generation token for the currently active write.
     */
    public synchronized long currentGeneration() {
        return writeGeneration;
    }

    /**
     * Clears pending state after a fatal permission/null error on the active write.
     */
    public synchronized void markIdle() {
        writePending = false;
        writeGeneration++;
    }

    /**
     * Clears all queued packets and resets in-flight state (e.g. on disconnect).
     */
    public synchronized void clear() {
        queue.clear();
        writePending = false;
        writeGeneration++;
    }

    public synchronized int size() {
        return queue.size();
    }

    public synchronized boolean isWritePending() {
        return writePending;
    }

    private void removeQueuedType(char commandChar) {
        Iterator<byte[]> it = queue.iterator();
        while (it.hasNext()) {
            if (isPacketType(it.next(), commandChar)) {
                it.remove();
            }
        }
    }

    private void insertBeforeHeartbeat(byte[] navPacket) {
        for (int i = 0; i < queue.size(); i++) {
            if (isPacketType(queue.get(i), '3')) {
                queue.add(i, navPacket);
                return;
            }
        }
        queue.addLast(navPacket);
    }

    private void coalesceHeartbeat(byte[] newHeartbeat) {
        boolean newClearMsg = hasFlag(newHeartbeat, 14, 'Y');
        boolean newClearMissed = hasFlag(newHeartbeat, 15, 'Y');

        boolean hasRemainingHeartbeat = false;
        Iterator<byte[]> it = queue.iterator();
        while (it.hasNext()) {
            byte[] existing = it.next();
            if (!isPacketType(existing, '3')) {
                continue;
            }
            boolean oldClearMsg = hasFlag(existing, 14, 'Y');
            boolean oldClearMissed = hasFlag(existing, 15, 'Y');
            // Only evict a queued heartbeat if the new one preserves all of its 'Y' clear flags.
            if ((!oldClearMsg || newClearMsg) && (!oldClearMissed || newClearMissed)) {
                it.remove();
            } else {
                hasRemainingHeartbeat = true;
            }
        }

        if (!hasRemainingHeartbeat || newClearMsg || newClearMissed) {
            queue.addLast(newHeartbeat);
        }
    }

    private static boolean isPacketType(byte[] packet, char commandChar) {
        return packet != null && packet.length >= 2
                && packet[0] == (byte) 0xA5
                && packet[1] == (byte) commandChar;
    }

    private static boolean hasFlag(byte[] packet, int index, char expected) {
        return packet != null && packet.length > index && packet[index] == (byte) expected;
    }
}
