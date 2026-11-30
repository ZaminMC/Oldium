package net.zaminmc.oldium.culling;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Occlusion test for tile entities.
 *
 * A tile entity whose render bounding box is entirely hidden behind opaque
 * full-cube blocks does not need to be rendered. The test casts rays from the
 * view entity's eye to sample points across the bounding box and culls the
 * tile entity only when every sample is blocked. Non-opaque blocks (glass,
 * leaves, water, partial cubes) never occlude, and a hit on the tile entity's
 * own block is ignored, so transparency and embedded geometry stay visible.
 *
 * Results are cached per tile entity position for a short time to bound the
 * raycast cost; the cache is invalidated when the camera crosses a block
 * boundary or the world changes.
 */
public final class TileEntityOcclusion {
    private static final long CACHE_TTL_NANOS = 500000000L;
    private static final int MAX_CACHE_ENTRIES = 4096;
    private static final double MAX_BOX_EXTENT = 64.0D;

    private static final Map<BlockPos, CachedResult> cache = new HashMap<>();
    private static World cachedWorld;
    private static BlockPos cachedCameraBlock;

    private static final AtomicLong rendered = new AtomicLong();
    private static final AtomicLong culled = new AtomicLong();

    private TileEntityOcclusion() {
    }

    public static long getRenderedCount() {
        return rendered.get();
    }

    public static long getCulledCount() {
        return culled.get();
    }

    public static boolean canRender(TileEntity tileEntity) {
        World world = tileEntity.getWorld();
        Entity view = Minecraft.getMinecraft().getRenderViewEntity();
        if (world == null || view == null) {
            return countAndReturn(true);
        }

        Vec3 eye = new Vec3(view.posX, view.posY + view.getEyeHeight(), view.posZ);
        BlockPos cameraBlock = new BlockPos(eye);
        AxisAlignedBB box = tileEntity.getRenderBoundingBox();

        if (world.getBlockState(cameraBlock).getBlock().isOpaqueCube()) {
            // Enclosed in solid geometry; keep rendering, the raycast result
            // would be meaningless and vanilla behavior is the safe choice.
            return countAndReturn(true);
        }

        CachedResult result = lookup(world, cameraBlock, tileEntity.getPos());
        if (result == null) {
            result = new CachedResult(isOccluded(world, eye, tileEntity, box));
            store(world, cameraBlock, tileEntity.getPos(), result);
        }
        return countAndReturn(!result.occluded);
    }

    private static boolean isOccluded(World world, Vec3 eye, TileEntity tileEntity,
            AxisAlignedBB box) {
        if (!isFiniteBox(box)) {
            return false;
        }
        if (box.isVecInside(eye)) {
            return false;
        }

        Vec3[] samples = sampleBox(box);
        for (Vec3 sample : samples) {
            if (!isBlocked(world, eye, sample, tileEntity.getPos())) {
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

    private static boolean isBlocked(World world, Vec3 eye, Vec3 target, BlockPos selfPos) {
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
        return Double.isFinite(extentX) && Double.isFinite(extentY) && Double.isFinite(extentZ)
                && extentX <= MAX_BOX_EXTENT && extentY <= MAX_BOX_EXTENT
                && extentZ <= MAX_BOX_EXTENT;
    }

    private static CachedResult lookup(World world, BlockPos cameraBlock, BlockPos pos) {
        if (cachedWorld != world || !cameraBlock.equals(cachedCameraBlock)
                || cache.size() > MAX_CACHE_ENTRIES) {
            cache.clear();
            cachedWorld = world;
            cachedCameraBlock = cameraBlock;
            return null;
        }
        CachedResult result = cache.get(pos);
        if (result != null && System.nanoTime() - result.createdAt > CACHE_TTL_NANOS) {
            return null;
        }
        return result;
    }

    private static void store(World world, BlockPos cameraBlock, BlockPos pos,
            CachedResult result) {
        cachedWorld = world;
        cachedCameraBlock = cameraBlock;
        cache.put(pos, result);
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
