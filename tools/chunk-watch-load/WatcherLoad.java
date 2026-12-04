package net.minecraft.server.v1_8_R3;

import com.google.common.base.Predicate;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.util.Collection;
import sun.misc.Unsafe;

public class WatcherLoad {
    private static volatile long sink;

    public static void main(String[] args) throws Exception {
        DispenserRegistry.c();
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Unsafe unsafe = (Unsafe) unsafeField.get(null);
        Field id = Entity.class.getDeclaredField("id");
        id.setAccessible(true);
        Field interactManager = EntityPlayer.class.getDeclaredField("playerInteractManager");
        interactManager.setAccessible(true);
        Field members = PlayerChunkMap.PlayerChunk.class.getDeclaredField("b");
        members.setAccessible(true);
        Field pending = PlayerChunkMap.PlayerChunk.class.getDeclaredField("loadedRunnable");
        pending.setAccessible(true);
        Field predicateField = PlayerChunkMap.class.getDeclaredField("NON_SPECTATOR_PREDICATE");
        predicateField.setAccessible(true);
        Predicate<EntityPlayer> predicate = (Predicate<EntityPlayer>) predicateField.get(null);
        com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        for (int count : new int[]{1, 100}) {
            for (boolean churn : new boolean[]{false, true}) {
                PlayerChunkMap map = (PlayerChunkMap) unsafe.allocateInstance(PlayerChunkMap.class);
                PlayerChunkMap.PlayerChunk chunk = map.new PlayerChunk(0, 0);
                pending.set(chunk, (Runnable) () -> {});
                EntityPlayer last = null;
                for (int index = 0; index < count; index++) {
                    EntityPlayer player = (EntityPlayer) unsafe.allocateInstance(EntityPlayer.class);
                    id.setInt(player, index + 1);
                    interactManager.set(player, new PlayerInteractManager(null));
                    player.locX = 1000;
                    player.locZ = 8;
                    ((Collection<EntityPlayer>) members.get(chunk)).add(player);
                    last = player;
                }
                if (churn && count == 1) continue;
                exercise(chunk, last, predicate, churn, 1_000_000);
                long cpu = bean.getCurrentThreadCpuTime();
                long bytes = bean.getThreadAllocatedBytes(thread);
                long started = System.nanoTime();
                long result = exercise(chunk, last, predicate, churn, 5_000_000);
                long elapsed = System.nanoTime() - started;
                cpu = bean.getCurrentThreadCpuTime() - cpu;
                bytes = bean.getThreadAllocatedBytes(thread) - bytes;
                if (result != 2_500_032) throw new AssertionError("Unexpected live-position selection count: " + result);
                System.out.printf("RESULT watchers=%d churn=%s queries=5000000 cpuNsPerQuery=%.4f wallNsPerQuery=%.4f bytesPerQuery=%.4f checksum=%d%n", count, churn, cpu / 5_000_000.0, elapsed / 5_000_000.0, bytes / 5_000_000.0, result);
            }
        }
    }

    private static long exercise(PlayerChunkMap.PlayerChunk chunk, EntityPlayer last, Predicate<EntityPlayer> predicate, boolean churn, int queries) {
        long matches = 0;
        for (int query = 0; query < queries; query++) {
            last.locX = (query & 64) == 0 ? 8 : 1000;
            if (churn && (query & 1023) == 0) {
                chunk.b(last);
                chunk.a(last);
            }
            if (chunk.hasPlayerMatching(16, predicate)) matches++;
        }
        sink = matches;
        return matches;
    }
}
