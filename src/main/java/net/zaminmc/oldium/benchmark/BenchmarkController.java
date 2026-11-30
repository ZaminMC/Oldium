package net.zaminmc.oldium.benchmark;

import net.minecraft.block.Block;
import net.minecraft.block.BlockChest;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraft.world.WorldType;
import net.zaminmc.oldium.culling.EntityOcclusion;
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
import java.util.Collections;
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

    // The bench entity floats inside the shared empty chunk (0, 0) - the
    // only chunk that exists client-side in this scenario - in the band the
    // pinned camera still sees.
    private static final double STAND_X = 12.5D;
    private static final double STAND_Y = 30.0D;
    private static final double STAND_Z = 12.5D;
    private static final int STAND_XI = 12;
    private static final int STAND_YI = 30;
    private static final int STAND_ZI = 12;

    private static final BenchmarkController INSTANCE = new BenchmarkController();

    public static BenchmarkController get() {
        return INSTANCE;
    }

    private enum Phase { WAIT_MENU, LOADING, SETTLE, MEASURE, COVERED, REPORT }

    private final AtomicBoolean launched = new AtomicBoolean();
    private Phase phase = Phase.WAIT_MENU;

    private final long settleMs = Long.getLong("oldium.bench.settle_ms", 20000L);
    private final int measureFrames = Integer.getInteger("oldium.bench.frames", 600);
    private final int measureSeconds = Integer.getInteger("oldium.bench.seconds", 20);

    private long phaseEnd;
    private long settleHardDeadline;
    private Minecraft mc;
    private boolean chestPlaced;
    private BlockPos chestAnchor;
    private boolean standPlaced;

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
    private long occlusionSnapshotRendered;
    private long occlusionSnapshotCulled;
    private long occlusionSnapshotEntityRendered;
    private long occlusionSnapshotEntityCulled;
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
                settleHardDeadline = phaseEnd + 15000L;
            } else if (phase == Phase.SETTLE) {
                chestPlaced = placeBenchTileEntities(mc.getIntegratedServer()) || chestPlaced;
                standPlaced = placeBenchEntity() || standPlaced;
                long now = System.currentTimeMillis();
                if (now >= settleHardDeadline) {
                    beginMeasure();
                } else if (now >= phaseEnd) {
                    if (chestPlaced && standPlaced) {
                        beginMeasure();
                    } else {
                        // Chunk streaming is still filling in the scenario
                        // pieces; give it a bounded extension before the
                        // measure window starts.
                        phaseEnd = now + 2000L;
                    }
                }
            } else if (phase == Phase.MEASURE && measureComplete()) {
                beginOcclusionCheck();
            } else if (phase == Phase.COVERED
                    && System.currentTimeMillis() >= phaseEnd) {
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
        // The client-side pin does not reach the server player, who stays at
        // the world spawn. Chunk streaming and entity tracking follow the
        // server player, so the server player is moved to the pinned camera
        // position once; after this the scenario anchors are within range.
        java.util.List<EntityPlayerMP> players = server
                .getConfigurationManager().getPlayerList();
        if (!players.isEmpty()) {
            players.get(0).setPositionAndUpdate(SPAWN_X, SPAWN_Y, SPAWN_Z);
        }
    }

    private boolean placeBenchTileEntities(IntegratedServer server) {
        // The scenario needs a tile entity in open terrain so the render loop
        // exercises the culling path; the report asserts it stays visible.
        if (chestPlaced) {
            return true;
        }
        if (chestAnchor == null) {
            // The server side is the authority; its chunks may not be loaded
            // when the world first appears, so this retries until placed.
            if (server == null || server.worldServers.length == 0) {
                return false;
            }
            WorldServer world = server.worldServers[0];
            // The pinned camera sits 35 blocks above the ground looking down
            // at 25 degrees; the visible ground band starts ~30 blocks south,
            // so the chest goes there to guarantee a tile entity in view.
            BlockPos anchor = new BlockPos(0, world.getSpawnPoint().getY() + 1, 40);
            if (!world.setBlockState(anchor, Blocks.chest.getDefaultState()
                    .withProperty(BlockChest.FACING, EnumFacing.SOUTH), 3)) {
                return false;
            }
            chestAnchor = anchor;
            System.out.println("[Oldium] bench chest placed at " + anchor
                    + ", server tile entity present: "
                    + (world.getTileEntity(anchor) != null));
        }
        // The integrated server does not reliably deliver single-block
        // updates to the client in this scenario, so the client world is set
        // directly as well; Chunk.setBlockState creates the tile entity and
        // marks the chunk region for a rebuild, which is what the render
        // path reads.
        if (mc.theWorld == null) {
            return false;
        }
        if (mc.theWorld.getBlockState(chestAnchor).getBlock() != Blocks.chest) {
            mc.theWorld.setBlockState(chestAnchor, Blocks.chest.getDefaultState()
                    .withProperty(BlockChest.FACING, EnumFacing.SOUTH), 3);
        }
        // The client defers tile entity creation through a per-chunk queue
        // whose entries only join the world list, leaving getTileEntity
        // (chunk-map backed) empty; the chunk rebuild reads the same empty
        // lookup, so the tile entity is created and registered here the way
        // the immediate path would.
        TileEntity chestTileEntity = mc.theWorld.getTileEntity(chestAnchor);
        if (chestTileEntity == null) {
            chestTileEntity = new TileEntityChest();
            chestTileEntity.setWorldObj(mc.theWorld);
            chestTileEntity.setPos(chestAnchor);
            mc.theWorld.setTileEntity(chestAnchor, chestTileEntity);
        }
        // The chunk rebuild pipeline drains slowly under software renderers
        // and can stall behind the initial load backlog, so the tile entity
        // is also added to the global render set: the vanilla path for tile
        // entities whose chunk lists are stale, which renderEntities walks
        // every frame.
        mc.renderGlobal.updateTileEntities(Collections.<TileEntity>emptyList(),
                Collections.singletonList(chestTileEntity));
        chestPlaced = true;
        return true;
    }

    // Spawns a static armor stand so the render loop exercises the entity
    // culling path with the same open terrain and enclosed correctness
    // signals as the chest. The client world in this scenario holds no
    // delivered chunks (the integrated server streams them around its own
    // player, which never moves), so every position resolves to the shared
    // empty chunk, whose coordinates are (0, 0). Chunk.addEntity rejects
    // entities outside that chunk, so the stand floats inside it, at a
    // position the pinned camera still sees.
    private boolean placeBenchEntity() {
        if (standPlaced) {
            return true;
        }
        if (mc.theWorld == null) {
            return false;
        }
        if (standInstance == null) {
            standInstance = new EntityArmorStand(mc.theWorld,
                    STAND_X, STAND_Y, STAND_Z);
            mc.theWorld.spawnEntityInWorld(standInstance);
            System.out.println("[Oldium] bench armor stand spawned at "
                    + STAND_X + ", " + STAND_Y + ", " + STAND_Z);
        }
        net.minecraft.world.chunk.Chunk chunk = mc.theWorld
                .getChunkFromBlockCoords(new BlockPos(STAND_XI, STAND_YI, STAND_ZI));
        // The render loop only calls renderEntitySimple for entities whose
        // position block is "loaded"; with no delivered chunks that check
        // consults the shared empty chunk, whose loaded flag is false. One
        // reflective flip makes the scenario's client-side state renderable.
        if (!benchChunkMarkedLoaded) {
            try {
                java.lang.reflect.Field loadedField = net.minecraft.world.chunk.Chunk.class
                        .getDeclaredField("isChunkLoaded");
                loadedField.setAccessible(true);
                loadedField.setBoolean(chunk, true);
                benchChunkMarkedLoaded = true;
            } catch (ReflectiveOperationException e) {
                System.out.println("[Oldium] chunk loaded flag flip failed: " + e);
            }
        }
        net.minecraft.util.ClassInheritanceMultiMap<Entity>[] lists =
                chunk.getEntityLists();
        int level = STAND_YI >> 4;
        if (!lists[level].contains(standInstance)) {
            chunk.addEntity(standInstance);
            return false;
        }
        standPlaced = true;
        return true;
    }

    private boolean benchChunkMarkedLoaded;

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
        ensureChestInRenderSet();
        logTileEntityChain();
    }

    // Second scenario leg: enclose the bench chest in opaque blocks so the
    // occlusion culler must drop it. The raycast reads the live client world
    // state, so no chunk rebuild is involved; the short wait only lets the
    // culler's result cache expire.
    private void beginOcclusionCheck() {
        occlusionSnapshotRendered = TileEntityOcclusion.getRenderedCount();
        occlusionSnapshotCulled = TileEntityOcclusion.getCulledCount();
        occlusionSnapshotEntityRendered = EntityOcclusion.getRenderedCount();
        occlusionSnapshotEntityCulled = EntityOcclusion.getCulledCount();
        coverBenchChest();
        phase = Phase.COVERED;
        phaseEnd = System.currentTimeMillis() + Math.min(settleMs, 2000L);
    }

    private void coverBenchChest() {
        if (mc.theWorld == null || chestAnchor == null) {
            return;
        }
        // The chest render bounding box spans the block offsets (-1, 0, -1)
        // to (2, 2, 2) from the chest position (Forge enlarges it for double
        // chests). The culler ends its rays a step before the box corners,
        // so the occluder shell extends one block past the box on every
        // side; every raycast sample then lands inside opaque stone.
        placeOccluderShell(chestAnchor, -2, 3, -1, 3, -2, 3);
        placeOccluderShell(new BlockPos(STAND_XI, STAND_YI, STAND_ZI),
                -2, 3, -1, 3, -2, 3);
    }

    private void placeOccluderShell(BlockPos center, int x0, int x1,
            int y0, int y1, int z0, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    if (x == 0 && y == 0 && z == 0) {
                        continue;
                    }
                    BlockPos cover = center.add(x, y, z);
                    if (mc.theWorld.getBlockState(cover).getBlock()
                            != Blocks.stone) {
                        mc.theWorld.setBlockState(cover,
                                Blocks.stone.getDefaultState(), 3);
                    }
                }
            }
        }
    }

    // The global render set is re-asserted at the measure start: chunk
    // rebuilds during the settle window re-populate it from their own
    // compiled lists and can drop the bench tile entity. No rebuilds run
    // during the static measure window, so the entry stays put.
    private void ensureChestInRenderSet() {
        if (mc.theWorld == null || chestAnchor == null) {
            return;
        }
        TileEntity chest = mc.theWorld.getTileEntity(chestAnchor);
        if (chest != null) {
            mc.renderGlobal.updateTileEntities(Collections.<TileEntity>emptyList(),
                    Collections.singletonList(chest));
        }
    }

    // Verification signal for the tile-entity culling scenario: the report
    // asserts rendered > 0, so every link between the server-side placement,
    // the client world state and the render path must be observable.
    private void logTileEntityChain() {
        if (mc.theWorld == null || chestAnchor == null) {
            System.out.println("[Oldium] tile entity chain: world not loaded or chest never placed");
            return;
        }
        int clientChests = 0;
        for (TileEntity tileEntity : mc.theWorld.loadedTileEntityList) {
            if (tileEntity instanceof TileEntityChest) {
                clientChests++;
            }
        }
        IBlockState clientState = mc.theWorld.getBlockState(chestAnchor);
        Block clientBlock = clientState.getBlock();
        IntegratedServer server = mc.getIntegratedServer();
        TileEntity serverTileEntity = server != null && server.worldServers.length > 0
                ? server.worldServers[0].getTileEntity(chestAnchor) : null;
        System.out.println("[Oldium] tile entity chain: client_tile_entities="
                + mc.theWorld.loadedTileEntityList.size()
                + " client_chests=" + clientChests
                + " client_block=" + clientBlock.getLocalizedName()
                + " server_tile_entity=" + (serverTileEntity != null));
        logRenderLists();
        logEntityChain();
    }

    // Verification signal for the entity culling scenario.
    private void logEntityChain() {
        if (mc.theWorld == null) {
            return;
        }
        int size = mc.theWorld.getLoadedEntityList().size();
        boolean found = false;
        boolean dead = false;
        for (Entity entity : mc.theWorld.getLoadedEntityList()) {
            if (entity instanceof EntityArmorStand) {
                found = true;
                dead = entity.isDead;
            }
        }
        System.out.println("[Oldium] entity chain: loaded_entities=" + size
                + " armor_stand_present=" + found
                + " armor_stand_dead=" + dead);
        net.minecraft.world.chunk.Chunk chunk = mc.theWorld
                .getChunkFromChunkCoords(0, 0);
        int clientChunks = -1;
        try {
            java.lang.reflect.Field providerField = mc.theWorld.getClass()
                    .getField("chunkProvider");
            providerField.setAccessible(true);
            Object provider = providerField.get(mc.theWorld);
            java.lang.reflect.Field mappingField = provider.getClass()
                    .getDeclaredField("chunkMapping");
            mappingField.setAccessible(true);
            clientChunks = ((net.minecraft.util.LongHashMap) mappingField
                    .get(provider)).getNumHashElements();
        } catch (ReflectiveOperationException e) {
            System.out.println("[Oldium] chunk count probe failed: " + e);
        }
        System.out.println("[Oldium] entity chain: loaded_chunks=" + clientChunks
                + " chunk00=" + chunk.getClass().getSimpleName()
                + " stand_chunk_level=" + chunk.getEntityLists()[STAND_YI >> 4]
                        .size()
                + " stand_registered=" + chunk.getEntityLists()[STAND_YI >> 4]
                        .contains(standInstance));
        IntegratedServer server = mc.getIntegratedServer();
        if (server != null && server.worldServers.length > 0) {
            WorldServer serverWorld = server.worldServers[0];
            Entity player = serverWorld.playerEntities.isEmpty()
                    ? null : (Entity) serverWorld.playerEntities.get(0);
            int tracked = 0;
            boolean trackedStand = false;
            try {
                java.lang.reflect.Field entriesField = serverWorld
                        .getEntityTracker().getClass()
                        .getDeclaredField("trackedEntities");
                entriesField.setAccessible(true);
                java.util.Set<?> entries = (java.util.Set<?>) entriesField
                        .get(serverWorld.getEntityTracker());
                for (Object entry : entries) {
                    tracked++;
                    if (((net.minecraft.entity.EntityTrackerEntry) entry).trackedEntity
                            instanceof EntityArmorStand) {
                        trackedStand = true;
                    }
                }
            } catch (ReflectiveOperationException e) {
                System.out.println("[Oldium] tracker probe failed: " + e);
            }
            System.out.println("[Oldium] server chain: player_pos="
                    + (player == null ? "none"
                            : player.posX + "," + player.posY + "," + player.posZ)
                    + " tracked_entries=" + tracked
                    + " stand_tracked=" + trackedStand);
        }
        if (!found) {
            return;
        }
        // The render loop walks the per-render-chunk entity lists for chunks
        // in the visible set, so both links must be present.
        net.minecraft.util.ClassInheritanceMultiMap<Entity>[] lists =
                chunk.getEntityLists();
        System.out.println("[Oldium] entity chain: chunk_y0_entities="
                + lists[0].size()
                + " chunk_y0_has_stand=" + lists[0].contains(standInstance));
        try {
            java.lang.reflect.Field infos = mc.renderGlobal.getClass()
                    .getDeclaredField("renderInfos");
            infos.setAccessible(true);
            List<?> renderInfos = (List<?>) infos.get(mc.renderGlobal);
            int matching = 0;
            for (Object info : renderInfos) {
                RenderChunk renderChunk = renderChunkOf(info);
                if (renderChunk != null
                        && renderChunk.getPosition().getX() >> 4 == 0
                        && renderChunk.getPosition().getZ() >> 4 == 2
                        && renderChunk.getPosition().getY() == 0) {
                    matching++;
                }
            }
            System.out.println("[Oldium] entity chain: render_infos=" + renderInfos.size()
                    + " ground_chunk_in_view=" + (matching > 0));
        } catch (ReflectiveOperationException e) {
            System.out.println("[Oldium] render infos probe failed: " + e);
        }
    }


    private RenderChunk renderChunkOf(Object renderInfo) {
        try {
            for (java.lang.reflect.Field field : renderInfo.getClass()
                    .getDeclaredFields()) {
                if (RenderChunk.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    return (RenderChunk) field.get(renderInfo);
                }
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return null;
    }

    private EntityArmorStand standInstance;

    // Dumps the two render-side tile entity lists (per-chunk compiled lists
    // and the global rebuild set) so a scenario failure can be attributed to
    // the world state or to the chunk rebuild pipeline.
    private void logRenderLists() {
        TileEntity chest = mc.theWorld.getTileEntity(chestAnchor);
        try {
            java.lang.reflect.Field viewFrustumField = mc.renderGlobal.getClass()
                    .getDeclaredField("viewFrustum");
            viewFrustumField.setAccessible(true);
            Object viewFrustum = viewFrustumField.get(mc.renderGlobal);
            java.lang.reflect.Field chunksField = viewFrustum.getClass()
                    .getDeclaredField("renderChunks");
            chunksField.setAccessible(true);
            Object[] renderChunks = (Object[]) chunksField.get(viewFrustum);
            int chunkX = chestAnchor.getX() >> 4;
            int chunkZ = chestAnchor.getZ() >> 4;
            for (Object renderChunkObject : renderChunks) {
                RenderChunk renderChunk = (RenderChunk) renderChunkObject;
                BlockPos position = renderChunk.getPosition();
                if ((position.getX() >> 4) != chunkX
                        || (position.getZ() >> 4) != chunkZ) {
                    continue;
                }
                List<TileEntity> compiled = renderChunk.getCompiledChunk()
                        .getTileEntities();
                System.out.println("[Oldium] render chunk " + position
                        + ": compiled_tile_entities=" + compiled.size()
                        + " contains_chest=" + compiled.contains(chest)
                        + " needs_update=" + renderChunk.isNeedsUpdate());
            }
        } catch (ReflectiveOperationException e) {
            System.out.println("[Oldium] render list probe failed: " + e);
        }
        try {
            java.lang.reflect.Field setField = mc.renderGlobal.getClass()
                    .getDeclaredField("setTileEntities");
            setField.setAccessible(true);
            Object set = setField.get(mc.renderGlobal);
            System.out.println("[Oldium] global render tile entity set size="
                    + ((java.util.Set<?>) set).size());
        } catch (ReflectiveOperationException e) {
            System.out.println("[Oldium] global set probe failed: " + e);
        }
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
        json.append("    \"rendered\": ").append(TileEntityOcclusion.getRenderedCount())
                .append(",\n");
        json.append("    \"culled\": ").append(TileEntityOcclusion.getCulledCount())
                .append(",\n");
        json.append("    \"occlusion_check\": {\n");
        json.append("      \"open_rendered\": ")
                .append(occlusionSnapshotRendered).append(",\n");
        json.append("      \"open_culled\": ")
                .append(occlusionSnapshotCulled).append(",\n");
        json.append("      \"covered_rendered\": ")
                .append(TileEntityOcclusion.getRenderedCount()
                        - occlusionSnapshotRendered).append(",\n");
        json.append("      \"covered_culled\": ")
                .append(TileEntityOcclusion.getCulledCount()
                        - occlusionSnapshotCulled).append("\n");
        json.append("    }\n");
        json.append("  },\n");
        json.append("  \"entities\": {\n");
        json.append("    \"rendered\": ").append(EntityOcclusion.getRenderedCount())
                .append(",\n");
        json.append("    \"culled\": ").append(EntityOcclusion.getCulledCount())
                .append(",\n");
        json.append("    \"occlusion_check\": {\n");
        json.append("      \"open_rendered\": ")
                .append(occlusionSnapshotEntityRendered).append(",\n");
        json.append("      \"open_culled\": ")
                .append(occlusionSnapshotEntityCulled).append(",\n");
        json.append("      \"covered_rendered\": ")
                .append(EntityOcclusion.getRenderedCount()
                        - occlusionSnapshotEntityRendered).append(",\n");
        json.append("      \"covered_culled\": ")
                .append(EntityOcclusion.getCulledCount()
                        - occlusionSnapshotEntityCulled).append("\n");
        json.append("    }\n");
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
