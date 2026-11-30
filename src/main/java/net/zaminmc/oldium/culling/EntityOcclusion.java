package net.zaminmc.oldium.culling;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Occlusion test for entities.
 *
 * The test mirrors the tile entity test: rays are cast from the view
 * entity's eye to sample points across the entity's bounding box and the
 * entity is culled only when every sample is blocked by an opaque full cube.
 * Non-opaque blocks (glass, leaves, water, partial cubes) never occlude, so
 * entities seen through transparency always render.
 *
 * Entities embedded in opaque blocks, invisible entities and the render
 * view entity itself always render: their geometry or name tags can be
 * visible even when the block test says they are covered.
 *
 * Results are cached per entity id for a short time to bound the raycast
 * cost; the cache is invalidated when the camera crosses a block boundary
 * or the world changes.
 */
public final class EntityOcclusion {
    private static final long CACHE_TTL_NANOS = 500000000L;
    private static final int MAX_CACHE_ENTRIES = 4096;
    private static final double MAX_BOX_EXTENT = 64.0D;

    private static final Map<Integer, CachedResult> cache = new HashMap<>();
    private static World cachedWorld;
    private static BlockPos cachedCameraBlock;

    private static final AtomicLong rendered = new AtomicLong();
    private static final AtomicLong culled = new AtomicLong();

    private EntityOcclusion() {
    }

    public static long getRenderedCount() {
        return rendered.get();
    }

    public static long getCulledCount() {
        return culled.get();
    }

    public static boolean canRender(Entity entity) {
        Entity view = Minecraft.getMinecraft().getRenderViewEntity();
        if (entity == view || entity.isInvisible()) {
            return countAndReturn(true);
        }
        World world = entity.worldObj;
        if (world == null || view == null) {
            return countAndReturn(true);
        }

        Vec3 eye = new Vec3(view.posX, view.posY + view.getEyeHeight(), view.posZ);
        BlockPos cameraBlock = new BlockPos(eye);
        AxisAlignedBB box = entity.getEntityBoundingBox();

        if (world.getBlockState(cameraBlock).getBlock().isOpaqueCube()
                || world.getBlockState(new BlockPos(entity.posX, entity.posY,
                        entity.posZ)).getBlock().isOpaqueCube()) {
            // Enclosed in solid geometry; keep rendering, the raycast result
            // would be meaningless and vanilla behavior is the safe choice.
            return countAndReturn(true);
        }

        CachedResult result = lookup(world, cameraBlock, entity.getEntityId());
        if (result == null) {
            result = new CachedResult(isOccluded(world, eye, entity, box));
            store(world, cameraBlock, entity.getEntityId(), result);
        }
        return countAndReturn(!result.occluded);
    }

    private static boolean isOccluded(World world, Vec3 eye, Entity entity,
            AxisAlignedBB box) {
        if (!isFiniteBox(box)) {
            return false;
        }
        if (box.isVecInside(eye)) {
            return false;
        }

        Vec3[] samples = sampleBox(box);
        BlockPos selfPos = new BlockPos(entity.posX, entity.posY, entity.posZ);
        for (Vec3 sample : samples) {
            if (!isBlocked(world, eye, sample, selfPos)) {
                return false;
            }
        }
        return true;
    }

    private static Vec3[] sampleBox(AxisAlignedBB box) {
        double midX = (box.minX + box.maxX) / 2.0D;
        double midY = (box.minY + box.maxY) / 2.0D;
        double midZ = (box.minZ + box.maxZ) / 2.0D;
        return new Vec3[] {
                new Vec3(box.minX, box.minY, box.minZ),
                new Vec3(box.maxX, box.minY, box.minZ),
                new Vec3(box.minX, box.maxY, box.minZ),
                new Vec3(box.maxX, box.maxY, box.minZ),
                new Vec3(box.minX, box.minY, box.maxZ),
                new Vec3(box.maxX, box.minY, box.maxZ),
                new Vec3(box.minX, box.maxY, box.maxZ),
                new Vec3(box.maxX, box.maxY, box.maxZ),
                new Vec3(midX, midY, midZ),
        };
    }

    private static boolean isBlocked(World world, Vec3 eye, Vec3 target,
            BlockPos selfPos) {
        // End the ray a step before the sample so blocks behind the sample
        // point cannot occlude it.
        Vec3 direction = target.subtract(eye);
        double length = direction.lengthVector();
        if (length < 1.0E-4D) {
            return false;
        }
        Vec3 end = eye.addVector(direction.xCoord / length * (length - 0.05D),
                direction.yCoord / length * (length - 0.05D),
                direction.zCoord / length * (length - 0.05D));

        MovingObjectPosition hit = world.rayTraceBlocks(eye, end, false, true, false);
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) {
            return false;
        }
        BlockPos hitPos = hit.getBlockPos();
        if (hitPos.equals(selfPos)) {
            return false;
        }
        Block block = world.getBlockState(hitPos).getBlock();
        return block.isOpaqueCube();
    }

    private static boolean isFiniteBox(AxisAlignedBB box) {
        double extentX = box.maxX - box.minX;
        double extentY = box.maxY - box.minY;
        double extentZ = box.maxZ - box.minZ;
        return Double.isFinite(extentX) && Double.isFinite(extentY)
                && Double.isFinite(extentZ)
                && extentX <= MAX_BOX_EXTENT && extentY <= MAX_BOX_EXTENT
                && extentZ <= MAX_BOX_EXTENT;
    }

    private static CachedResult lookup(World world, BlockPos cameraBlock,
            int entityId) {
        if (cachedWorld != world || !cameraBlock.equals(cachedCameraBlock)
                || cache.size() > MAX_CACHE_ENTRIES) {
            cache.clear();
            cachedWorld = world;
            cachedCameraBlock = cameraBlock;
            return null;
        }
        CachedResult result = cache.get(entityId);
        if (result != null && System.nanoTime() - result.createdAt > CACHE_TTL_NANOS) {
            return null;
        }
        return result;
    }

    private static void store(World world, BlockPos cameraBlock, int entityId,
            CachedResult result) {
        cachedWorld = world;
        cachedCameraBlock = cameraBlock;
        cache.put(entityId, result);
    }

    private static boolean countAndReturn(boolean visible) {
        if (visible) {
            rendered.incrementAndGet();
        } else {
            culled.incrementAndGet();
        }
        return visible;
    }

    private static final class CachedResult {
        private final boolean occluded;
        private final long createdAt = System.nanoTime();

        private CachedResult(boolean occluded) {
            this.occluded = occluded;
        }
    }
}
