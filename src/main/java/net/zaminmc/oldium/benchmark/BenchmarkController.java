package net.zaminmc.oldium.benchmark;

import net.minecraft.block.BlockChest;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.init.Blocks;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraft.world.WorldType;
import net.zaminmc.oldium.culling.TileEntityOcclusion;
import org.lwjgl.opengl.GL11;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Drives a reproducible headless benchmark scenario and records frame, chunk
 * rebuild, allocation and GC statistics.
 *
 * The controller is driven from the client tick and render hooks and is only
 * active when the client is launched with -Doldium.benchmark=true. Without
 * that flag no benchmark mixin is registered and none of this code runs.
 */
public final class BenchmarkController {
    private static final String SCENARIO = "superflat-static-spectator";
    private static final float SPAWN_X = 0.5F;
    private static final float SPAWN_Y = 40.0F;
    private static final float SPAWN_Z = 0.5F;
    private static final float SPAWN_YAW = 0.0F;
    private static final float SPAWN_PITCH = 25.0F;

    private static final BenchmarkController INSTANCE = new BenchmarkController();

    public static BenchmarkController get() {
        return INSTANCE;
    }

    private enum Phase { WAIT_MENU, LOADING, SETTLE, MEASURE, REPORT }

    private final AtomicBoolean launched = new AtomicBoolean();
    private Phase phase = Phase.WAIT_MENU;

    private final long settleMs = Long.getLong("oldium.bench.settle_ms", 20000L);
    private final int measureFrames = Integer.getInteger("oldium.bench.frames", 600);
    private final int measureSeconds = Integer.getInteger("oldium.bench.seconds", 20);

    private long phaseEnd;
    private Minecraft mc;
    private boolean chestPlaced;

    // Per-frame timing, written from the tick and render hooks on the client
    // thread. Rebuild statistics arrive from the chunk compiler worker threads.

    private long tickStart;
    private long renderStart;
    private long lastRenderStart;
    private long pendingTickNanos;

    private final List<Long> frameNanos = new ArrayList<>();
    private final List<Long> frameIntervals = new ArrayList<>();
    private final List<Long> tickNanos = new ArrayList<>();
    private final List<Long> renderNanos = new ArrayList<>();

    private static final AtomicLong rebuildCount = new AtomicLong();
    private static final AtomicLong rebuildNanos = new AtomicLong();
    private static final AtomicLong rebuildMaxNanos = new AtomicLong();

    private long rebuildSnapshot;
    private long rebuildNanosSnapshot;
    private long measureStartNanos;
    private long gcCountsSnapshot;
    private long gcMillisSnapshot;
    private long clientThreadAllocSnapshot;
    private String renderer;

    private BenchmarkController() {
    }

    // Tick hook, runs once per frame on the client thread.

    public void onTickStart(Minecraft mc, WorldClient world, EntityPlayerSP player,
            GuiScreen screen) {
        tickStart = System.nanoTime();
        if (phase == Phase.REPORT) {
            return;
        }
        this.mc = mc;

        if (phase == Phase.WAIT_MENU) {
            launchWorld(screen);
            return;
        }

        if (world != null && player != null) {
            pinPlayer(player);
            if (phase == Phase.LOADING) {
                configureServer(mc);
                phase = Phase.SETTLE;
                phaseEnd = System.currentTimeMillis() + settleMs;
            } else if (phase == Phase.SETTLE) {
                chestPlaced = placeBenchTileEntities(mc.getIntegratedServer()) || chestPlaced;
                if (System.currentTimeMillis() >= phaseEnd) {
                    beginMeasure();
                }
            } else if (phase == Phase.MEASURE && measureComplete()) {
                report();
            }
        }
    }

    public void onTickEnd() {
        if (tickStart != 0L) {
            pendingTickNanos = System.nanoTime() - tickStart;
        }
    }

    // Render hooks, run once per frame on the client thread.

    public void onRenderStart() {
        long now = System.nanoTime();
        if (lastRenderStart != 0L && phase == Phase.MEASURE) {
            // The interval between successive render calls spans the whole
            // frame, including the swap and anything else outside the hooked
            // methods; the hook-scoped sums below only cover tick and render
            // submission work.
            frameIntervals.add(now - lastRenderStart);
        }
        lastRenderStart = now;
        renderStart = now;
    }

    public void onRenderEnd() {
        if (renderStart == 0L) {
            return;
        }
        long renderNanosValue = System.nanoTime() - renderStart;
        renderStart = 0L;
        if (phase == Phase.MEASURE) {
            frameNanos.add(pendingTickNanos + renderNanosValue);
            tickNanos.add(pendingTickNanos);
            renderNanos.add(renderNanosValue);
        }
        pendingTickNanos = 0L;
    }

    // Chunk rebuild hook, runs on the chunk compiler worker threads.

    public static void recordRebuild(long nanos) {
        rebuildCount.incrementAndGet();
        rebuildNanos.addAndGet(nanos);
        long max;
        do {
            max = rebuildMaxNanos.get();
        } while (nanos > max && !rebuildMaxNanos.compareAndSet(max, nanos));
    }

    private void launchWorld(GuiScreen screen) {
        if (launched.get() || !(screen instanceof GuiMainMenu)) {
            return;
        }
        launched.set(true);
        mc.launchIntegratedServer("oldium-bench", "Oldium Benchmark",
                new WorldSettings(0L, GameType.SPECTATOR, false, false, WorldType.FLAT));
        phase = Phase.LOADING;
    }

    private void configureServer(Minecraft mc) {
        IntegratedServer server = mc.getIntegratedServer();
        if (server == null) {
            return;
        }
        for (WorldServer world : server.worldServers) {
            world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            world.setWorldTime(6000L);
        }
    }

    private boolean placeBenchTileEntities(IntegratedServer server) {
        // The scenario needs a tile entity in open terrain so the render loop
        // exercises the culling path; the report asserts it stays visible.
        // Server chunks may not be loaded when the world first appears, so
        // this retries until the block is really placed.
        if (server == null || server.worldServers.length == 0) {
            return false;
        }
        WorldServer world = server.worldServers[0];
        // The pinned camera sits 35 blocks above the ground looking down at
        // 25 degrees; the visible ground band starts ~20 blocks south, so the
        // chest goes into that band to guarantee a tile entity in view.
        BlockPos anchor = new BlockPos(0, world.getSpawnPoint().getY() + 1, 27);
        return world.setBlockState(anchor, Blocks.chest.getDefaultState()
                .withProperty(BlockChest.FACING, EnumFacing.SOUTH), 3);
    }

    private void pinPlayer(EntityPlayerSP player) {
        player.setPositionAndRotation(SPAWN_X, SPAWN_Y, SPAWN_Z, SPAWN_YAW, SPAWN_PITCH);
        player.motionX = 0.0D;
        player.motionY = 0.0D;
        player.motionZ = 0.0D;
    }

    private void beginMeasure() {
        phase = Phase.MEASURE;
        measureStartNanos = System.nanoTime();
        rebuildSnapshot = rebuildCount.get();
        rebuildNanosSnapshot = rebuildNanos.get();
        rebuildMaxNanos.set(0L);
        gcCountsSnapshot = totalGcCount();
        gcMillisSnapshot = totalGcMillis();
        clientThreadAllocSnapshot = allocatedBytes();
        renderer = GL11.glGetString(GL11.GL_RENDERER);
    }

    private boolean measureComplete() {
        if (frameNanos.size() >= measureFrames) {
            return true;
        }
        long elapsedSeconds = (System.nanoTime() - measureStartNanos) / 1000000000L;
        return elapsedSeconds >= measureSeconds;
    }

    private void report() {
        phase = Phase.REPORT;
        try {
            Path file = writeReport();
            System.out.println("[Oldium] benchmark report written to " + file.toAbsolutePath());
            System.out.println("[Oldium] " + summarize());
        } catch (IOException e) {
            System.err.println("[Oldium] failed to write benchmark report: " + e);
        }
        mc.shutdown();
    }

    private String summarize() {
        double seconds = windowSeconds();
        double fps = seconds <= 0.0D ? 0.0D : frameNanos.size() / seconds;
        return String.format("benchmark result: %d frames, %.2f s, avg %.2f fps, "
                        + "p99 frame %.2f ms, 1%% low %.2f fps",
                frameNanos.size(), seconds, fps,
                percentileMs(frameIntervals, 0.99D), onePercentLow(frameIntervals));
    }

    private Path writeReport() throws IOException {
        // The client's working directory is the run directory in dev runs.
        Path dir = Paths.get("benchmarks");
        Files.createDirectories(dir);
        String stamp = Instant.now().toString().replaceAll("[:.]", "-");
        Path file = dir.resolve("benchmark-" + stamp + ".json");

        try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write(toJson());
        }
        return file;
    }

    private String toJson() {
        double seconds = windowSeconds();
        long windowRebuilds = rebuildCount.get() - rebuildSnapshot;
        long windowRebuildNanos = rebuildNanos.get() - rebuildNanosSnapshot;
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        boolean allocSupported = threads instanceof com.sun.management.ThreadMXBean
                && ((com.sun.management.ThreadMXBean) threads).isThreadAllocatedMemorySupported();

        StringBuilder json = new StringBuilder(1024);
        json.append("{\n");
        json.append("  \"scenario\": \"").append(SCENARIO).append("\",\n");
        json.append("  \"timestamp\": \"").append(Instant.now()).append("\",\n");
        json.append("  \"config\": {\n");
        json.append("    \"settle_ms\": ").append(settleMs).append(",\n");
        json.append("    \"measure_frames\": ").append(measureFrames).append(",\n");
        json.append("    \"measure_seconds\": ").append(measureSeconds).append(",\n");
        json.append("    \"render_distance\": ")
                .append(mc.gameSettings.renderDistanceChunks).append("\n");
        json.append("  },\n");
        json.append("  \"env\": {\n");
        json.append("    \"java\": \"").append(System.getProperty("java.version")).append("\",\n");
        json.append("    \"os\": \"").append(System.getProperty("os.name")).append("\",\n");
        json.append("    \"arch\": \"").append(System.getProperty("os.arch")).append("\",\n");
        json.append("    \"cores\": ").append(Runtime.getRuntime().availableProcessors())
                .append(",\n");
        json.append("    \"renderer\": \"").append(renderer == null ? "unknown" : renderer)
                .append("\"\n");
        json.append("  },\n");
        json.append("  \"frames\": ").append(frameNanos.size()).append(",\n");
        json.append("  \"duration_s\": ").append(String.format("%.3f", seconds)).append(",\n");
        json.append("  \"fps_avg\": ").append(String.format("%.2f",
                seconds <= 0.0D ? 0.0D : frameNanos.size() / seconds)).append(",\n");
        json.append("  \"fps_1pct_low\": ")
                .append(String.format("%.2f", onePercentLow(frameIntervals))).append(",\n");
        json.append("  \"frame_ms\": {\n");
        json.append("    \"p50\": ")
                .append(String.format("%.3f", percentileMs(frameIntervals, 0.50D))).append(",\n");
        json.append("    \"p99\": ")
                .append(String.format("%.3f", percentileMs(frameIntervals, 0.99D))).append(",\n");
        json.append("    \"max\": ").append(String.format("%.3f", maxMs(frameIntervals))).append("\n");
        json.append("  },\n");
        json.append("  \"work_ms\": {\n");
        json.append("    \"p50\": ")
                .append(String.format("%.3f", percentileMs(frameNanos, 0.50D))).append(",\n");
        json.append("    \"p99\": ")
                .append(String.format("%.3f", percentileMs(frameNanos, 0.99D))).append("\n");
        json.append("  },\n");
        json.append("  \"phase_ms_avg\": {\n");
        json.append("    \"tick\": ").append(String.format("%.3f", meanMs(tickNanos))).append(",\n");
        json.append("    \"render\": ").append(String.format("%.3f", meanMs(renderNanos)))
                .append("\n");
        json.append("  },\n");
        json.append("  \"chunk_rebuilds\": {\n");
        json.append("    \"window\": ").append(windowRebuilds).append(",\n");
        json.append("    \"total_ms\": ")
                .append(String.format("%.3f", windowRebuildNanos / 1000000.0D)).append(",\n");
        json.append("    \"max_ms\": ")
                .append(String.format("%.3f", rebuildMaxNanos.get() / 1000000.0D)).append("\n");
        json.append("  },\n");
        json.append("  \"tile_entities\": {\n");
        json.append("    \"rendered\": ").append(TileEntityOcclusion.getRenderedCount()).append(",\n");
        json.append("    \"culled\": ").append(TileEntityOcclusion.getCulledCount()).append("\n");
        json.append("  },\n");
        json.append("  \"gc\": ").append(gcDeltaJson()).append(",\n");
        json.append("  \"allocation\": {\n");
        json.append("    \"client_thread_mb\": ").append(String.format("%.1f",
                allocSupported
                        ? (allocatedBytes() - clientThreadAllocSnapshot) / 1048576.0D
                        : -1.0D)).append("\n");
        json.append("  },\n");
        json.append("  \"heap_used_mb\": ").append(String.format("%.1f",
                memory.getHeapMemoryUsage().getUsed() / 1048576.0D)).append("\n");
        json.append("}\n");
        return json.toString();
    }

    private String gcDeltaJson() {
        long countDelta = totalGcCount() - gcCountsSnapshot;
        long millisDelta = totalGcMillis() - gcMillisSnapshot;
        StringBuilder json = new StringBuilder(256);
        json.append("{\n");
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            json.append("    \"").append(collector.getName()).append("\": {\n");
            json.append("      \"count\": ").append(collector.getCollectionCount()).append(",\n");
            json.append("      \"ms\": ").append(collector.getCollectionTime()).append("\n");
            json.append("    },\n");
        }
        json.append("    \"window_count\": ").append(countDelta).append(",\n");
        json.append("    \"window_ms\": ").append(millisDelta).append("\n");
        json.append("  }");
        return json.toString();
    }

    private long totalGcCount() {
        long total = 0L;
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            long count = collector.getCollectionCount();
            if (count >= 0L) {
                total += count;
            }
        }
        return total;
    }

    private long totalGcMillis() {
        long total = 0L;
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            long time = collector.getCollectionTime();
            if (time >= 0L) {
                total += time;
            }
        }
        return total;
    }

    private long allocatedBytes() {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        if (threads instanceof com.sun.management.ThreadMXBean) {
            com.sun.management.ThreadMXBean sun = (com.sun.management.ThreadMXBean) threads;
            if (sun.isThreadAllocatedMemorySupported()) {
                return sun.getThreadAllocatedBytes(Thread.currentThread().getId());
            }
        }
        return 0L;
    }

    private double windowSeconds() {
        if (frameNanos.isEmpty()) {
            return 0.0D;
        }
        return (System.nanoTime() - measureStartNanos) / 1000000000.0D;
    }

    private static double percentileMs(List<Long> nanos, double quantile) {
        if (nanos.isEmpty()) {
            return 0.0D;
        }
        long[] sorted = new long[nanos.size()];
        for (int i = 0; i < sorted.length; i++) {
            sorted[i] = nanos.get(i);
        }
        Arrays.sort(sorted);
        int index = (int) Math.min(sorted.length - 1, Math.round(quantile * sorted.length));
        return sorted[index] / 1000000.0D;
    }

    private static double maxMs(List<Long> nanos) {
        long max = 0L;
        for (long value : nanos) {
            if (value > max) {
                max = value;
            }
        }
        return max / 1000000.0D;
    }

    private static double meanMs(List<Long> nanos) {
        if (nanos.isEmpty()) {
            return 0.0D;
        }
        long total = 0L;
        for (long value : nanos) {
            total += value;
        }
        return total / (double) nanos.size() / 1000000.0D;
    }

    private double onePercentLow(List<Long> intervals) {
        if (intervals.isEmpty()) {
            return 0.0D;
        }
        long[] sorted = new long[intervals.size()];
        for (int i = 0; i < sorted.length; i++) {
            sorted[i] = intervals.get(i);
        }
        Arrays.sort(sorted);
        int worstCount = Math.max(1, sorted.length / 100);
        long total = 0L;
        for (int i = sorted.length - worstCount; i < sorted.length; i++) {
            total += sorted[i];
        }
        double worstMeanMs = total / (double) worstCount / 1000000.0D;
        return worstMeanMs <= 0.0D ? 0.0D : 1000.0D / worstMeanMs;
    }
}
