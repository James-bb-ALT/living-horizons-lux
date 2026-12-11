package dev.lhlux.coloredlight;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Caller serializes access with the engine's pending-work lock. */
final class BlockUpdateBacklog {
    private final LongArrayFIFOQueue positions = new LongArrayFIFOQueue(256);
    private final LongOpenHashSet queued = new LongOpenHashSet();
    private final LongLinkedOpenHashSet invalidChunks = new LongLinkedOpenHashSet();
    private final int limit;

    BlockUpdateBacklog(int limit) {
        this.limit = limit;
    }

    void add(long position, long chunk) {
        if (queued.contains(position) || invalidChunks.contains(chunk)) {
            return;
        }
        if (positions.size() < limit) {
            queued.add(position);
            positions.enqueue(position);
        } else {
            // Reconstruct the chunk from current block states, including removals that a
            // scan which merely adds new emitters would otherwise fail to repair.
            invalidChunks.add(chunk);
        }
    }

    boolean hasUpdates() { return !positions.isEmpty(); }
    boolean hasInvalidChunks() { return !invalidChunks.isEmpty(); }
    long takeInvalidChunk() { return invalidChunks.removeFirstLong(); }
    void forgetChunk(long chunk) { invalidChunks.remove(chunk); }

    long takeUpdate() {
        long position = positions.dequeueLong();
        queued.remove(position);
        return position;
    }

    void clear() {
        positions.clear();
        queued.clear();
        invalidChunks.clear();
    }
}
