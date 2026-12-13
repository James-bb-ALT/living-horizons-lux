package dev.lhlux.coloredlight;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlockUpdateBacklogTest {
    @Test
    void overloadRetainsOneInvalidationPerAffectedChunk() {
        BlockUpdateBacklog queue = new BlockUpdateBacklog(2);
        queue.add(1, 0);
        queue.add(2, 0);
        queue.add(2, 0);
        assertFalse(queue.hasInvalidChunks());
        queue.add(3, 0);
        queue.add(4, 0);
        queue.add(5, 1);
        assertEquals(1L, queue.takeUpdate());
        assertEquals(2L, queue.takeUpdate());
        assertFalse(queue.hasUpdates());
        assertEquals(0L, queue.takeInvalidChunk());
        assertEquals(1L, queue.takeInvalidChunk());
        assertFalse(queue.hasInvalidChunks());
    }

    @Test
    void unloadAndResetCannotReplayInvalidationsFromOldChunks() {
        BlockUpdateBacklog queue = new BlockUpdateBacklog(1);
        queue.add(1, 1);
        queue.add(2, 2);
        queue.forgetChunk(2);
        assertFalse(queue.hasInvalidChunks());
        queue.add(3, 3);
        queue.clear();
        assertFalse(queue.hasUpdates());
        assertFalse(queue.hasInvalidChunks());
        queue.add(1, 1);
        assertEquals(1L, queue.takeUpdate());
    }
}
