package dev.comfyfluffy.caustica.rt.entity;

import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.DynamicLight;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;
import dev.comfyfluffy.caustica.rt.material.RtMaterialDesc;
import dev.comfyfluffy.caustica.rt.material.RtMaterialRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Analytical NEE dynamic handheld light source resolved from the player's main hand and offhand.
 * Produces a stable, zero-firefly sphere light matching the held block's compiled emissive color
 * and strength (or a built-in table for non-block emissive items).
 */
public final class RtHandLight {
    public static final RtHandLight INSTANCE = new RtHandLight();

    static final float BASE_EMISSIVE_STRENGTH = 5.0f;
    static final float HAND_INTENSITY_FACTOR = 0.55f;
    static final float SOFT_SHADOW_RADIUS = 0.08f;
    static final float DROPPED_RELATIVE_INTENSITY = 0.75f;
    static final float DROPPED_RANGE_SCALE = 0.85f;
    static final float DROPPED_SOFT_SHADOW_RADIUS = 0.10f;
    static final float DROPPED_MAX_CLUSTER_RADIUS = 0.22f;
    static final float DROPPED_CLUSTER_DIST_SQ = 0.45f * 0.45f;
    static final float DROPPED_CLUSTER_LUM_CAP_RATIO = 2.2f;
    static final double DROPPED_SCAN_RANGE_SQ = 48.0 * 48.0;
    static final double DROPPED_CENTER_Y_OFFSET = 0.22;

    private static final Direction[] DIRECTIONS = Direction.values();

    public record Sample(Float4 pos, Float4 color) {
        public static final Sample OFF = new Sample(new Float4(0f, 0f, 0f, 0f), new Float4(0f, 0f, 0f, 0f));
    }

    public record DroppedLights(int count, DynamicLight[] lights) {
        public static final DroppedLights EMPTY = new DroppedLights(0, new DynamicLight[0]);
    }

    record DroppedCandidate(double x, double y, double z, float r, float g, float b,
                            float maxRange, float radius, float luminance) {
        static DroppedCandidate of(double x, double y, double z, float r, float g, float b,
                                   float maxRange, float radius) {
            return new DroppedCandidate(x, y, z, r, g, b, maxRange, radius, luminanceOf(r, g, b));
        }
    }

    record HandEmission(float r, float g, float b, float maxRange, float luminance) {
        static final HandEmission NONE = new HandEmission(0f, 0f, 0f, 0f, 0f);

        static HandEmission of(float r, float g, float b, float maxRange) {
            float lum = luminanceOf(r, g, b);
            return lum <= 0f || maxRange <= 0f ? NONE : new HandEmission(r, g, b, maxRange, lum);
        }
    }

    private record NonBlockEntry(float r, float g, float b, int lightLevel) {
    }

    private static final Map<Item, NonBlockEntry> NON_BLOCK_EMITTERS = Map.ofEntries(
            Map.entry(Items.LAVA_BUCKET, new NonBlockEntry(1.0f, 0.36f, 0.06f, 15)),
            Map.entry(Items.NETHER_STAR, new NonBlockEntry(0.92f, 0.88f, 1.0f, 14)),
            Map.entry(Items.END_CRYSTAL, new NonBlockEntry(0.92f, 0.88f, 1.0f, 14)),
            Map.entry(Items.BLAZE_ROD, new NonBlockEntry(1.0f, 0.58f, 0.14f, 11)),
            Map.entry(Items.GLOW_BERRIES, new NonBlockEntry(1.0f, 0.70f, 0.24f, 10)),
            Map.entry(Items.BLAZE_POWDER, new NonBlockEntry(1.0f, 0.70f, 0.24f, 10)),
            Map.entry(Items.GLOWSTONE_DUST, new NonBlockEntry(1.0f, 0.76f, 0.32f, 9)),
            Map.entry(Items.GLOW_INK_SAC, new NonBlockEntry(0.28f, 0.92f, 0.88f, 8)),
            Map.entry(Items.GLOW_ITEM_FRAME, new NonBlockEntry(0.28f, 0.92f, 0.88f, 8)),
            Map.entry(Items.SPECTRAL_ARROW, new NonBlockEntry(1.0f, 0.52f, 0.12f, 8)),
            Map.entry(Items.FIRE_CHARGE, new NonBlockEntry(1.0f, 0.52f, 0.12f, 8)),
            Map.entry(Items.MAGMA_CREAM, new NonBlockEntry(1.0f, 0.52f, 0.12f, 8))
    );

    private long cachedEpoch = -1L;
    private final Map<BlockState, HandEmission> blockCache = new HashMap<>();

    private RtHandLight() {
    }

    static float luminanceOf(float r, float g, float b) {
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    static float intensityScale(float materialStrength, int lightLevel) {
        int clamped = Math.clamp(lightLevel, 0, 15);
        if (clamped <= 0 || materialStrength <= 0f) {
            return 0f;
        }
        return materialStrength * HAND_INTENSITY_FACTOR * (float) Math.pow(clamped / 15.0, 1.5);
    }

    static float maxRangeForLevel(int lightLevel) {
        int clamped = Math.clamp(lightLevel, 0, 15);
        return clamped <= 0 ? 0f : 6.0f + 16.0f * (clamped / 15.0f);
    }

    static float droppedStackScale(int stackCount) {
        if (stackCount <= 1) {
            return 1.0f;
        }
        int clamped = Math.min(stackCount, 64);
        float log2 = (float) (Math.log(clamped) / Math.log(2.0));
        return Math.min(1.6f, 1.0f + 0.10f * log2);
    }

    private void ensureCacheEpoch() {
        long epoch = RtMaterialRegistry.INSTANCE.epoch();
        if (epoch != cachedEpoch) {
            blockCache.clear();
            cachedEpoch = epoch;
        }
    }

    public boolean isEmissiveStack(Minecraft mc, ItemStack stack) {
        if (mc == null || stack == null || stack.isEmpty()) {
            return false;
        }
        ensureCacheEpoch();
        HandEmission emission = resolveStack(mc, stack);
        return emission.luminance() > 0f && emission.maxRange() > 0f;
    }

    public DroppedLights sampleDroppedLights(Minecraft mc,
                                             double camX, double camY, double camZ,
                                             int rbx, int rby, int rbz) {
        if (mc == null || mc.level == null) {
            return DroppedLights.EMPTY;
        }
        ensureCacheEpoch();
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        List<DroppedCandidate> candidates = null;
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof ItemEntity itemEntity) || itemEntity.isInvisible()) {
                continue;
            }
            ItemStack stack = itemEntity.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            double dx = itemEntity.getX() - camX;
            double dy = itemEntity.getY() - camY;
            double dz = itemEntity.getZ() - camZ;
            if (dx * dx + dy * dy + dz * dz > DROPPED_SCAN_RANGE_SQ) {
                continue;
            }
            HandEmission emission = resolveStack(mc, stack);
            if (emission.luminance() <= 0f || emission.maxRange() <= 0f) {
                continue;
            }
            float scale = DROPPED_RELATIVE_INTENSITY * droppedStackScale(stack.getCount());
            float range = emission.maxRange() * DROPPED_RANGE_SCALE;
            if (scale <= 0f || range <= 0f) {
                continue;
            }
            Vec3 pos = itemEntity.getPosition(partial);
            if (candidates == null) {
                candidates = new ArrayList<>();
            }
            candidates.add(DroppedCandidate.of(
                    pos.x, pos.y + DROPPED_CENTER_Y_OFFSET, pos.z,
                    emission.r() * scale, emission.g() * scale, emission.b() * scale,
                    range, DROPPED_SOFT_SHADOW_RADIUS));
        }
        if (candidates == null || candidates.isEmpty()) {
            return DroppedLights.EMPTY;
        }
        return buildDroppedLights(candidates, camX, camY, camZ, rbx, rby, rbz);
    }

    private static final class LightCluster {
        double wx;
        double wy;
        double wz;
        double weightSum;
        float r;
        float g;
        float b;
        float maxMemberLum;
        float maxRange;
        float radius;
        double priority;

        LightCluster(DroppedCandidate c) {
            double w = Math.max(c.luminance(), 1.0e-5f);
            this.wx = c.x() * w;
            this.wy = c.y() * w;
            this.wz = c.z() * w;
            this.weightSum = w;
            this.r = c.r();
            this.g = c.g();
            this.b = c.b();
            this.maxMemberLum = c.luminance();
            this.maxRange = c.maxRange();
            this.radius = c.radius();
        }

        double cx() {
            return wx / weightSum;
        }

        double cy() {
            return wy / weightSum;
        }

        double cz() {
            return wz / weightSum;
        }

        void merge(DroppedCandidate c) {
            double w = Math.max(c.luminance(), 1.0e-5f);
            wx += c.x() * w;
            wy += c.y() * w;
            wz += c.z() * w;
            weightSum += w;
            r += c.r();
            g += c.g();
            b += c.b();
            maxMemberLum = Math.max(maxMemberLum, c.luminance());
            float curLum = luminanceOf(r, g, b);
            float maxLum = maxMemberLum * DROPPED_CLUSTER_LUM_CAP_RATIO;
            if (curLum > maxLum && curLum > 1.0e-6f) {
                float s = maxLum / curLum;
                r *= s;
                g *= s;
                b *= s;
            }
            maxRange = Math.max(maxRange, c.maxRange());
            radius = Math.min(DROPPED_MAX_CLUSTER_RADIUS, Math.max(radius, c.radius()) + 0.025f);
        }
    }

    static DroppedLights buildDroppedLights(List<DroppedCandidate> candidates,
                                            double camX, double camY, double camZ,
                                            int rbx, int rby, int rbz) {
        if (candidates == null || candidates.isEmpty()) {
            return DroppedLights.EMPTY;
        }
        List<LightCluster> clusters = new ArrayList<>();
        for (DroppedCandidate c : candidates) {
            if (c.luminance() <= 0f || c.maxRange() <= 0f) {
                continue;
            }
            LightCluster merged = null;
            for (LightCluster existing : clusters) {
                double dx = c.x() - existing.cx();
                double dy = c.y() - existing.cy();
                double dz = c.z() - existing.cz();
                if (dx * dx + dy * dy + dz * dz <= DROPPED_CLUSTER_DIST_SQ) {
                    merged = existing;
                    break;
                }
            }
            if (merged != null) {
                merged.merge(c);
            } else {
                clusters.add(new LightCluster(c));
            }
        }
        if (clusters.isEmpty()) {
            return DroppedLights.EMPTY;
        }
        for (LightCluster cluster : clusters) {
            double dx = cluster.cx() - camX;
            double dy = cluster.cy() - camY;
            double dz = cluster.cz() - camZ;
            double dist2 = dx * dx + dy * dy + dz * dz;
            cluster.priority = luminanceOf(cluster.r, cluster.g, cluster.b) / (dist2 + 4.0);
        }
        clusters.sort((a, b) -> Double.compare(b.priority, a.priority));
        int count = Math.min(clusters.size(), WorldPushData.DYNAMIC_LIGHTS_CAPACITY);
        DynamicLight[] out = new DynamicLight[count];
        for (int i = 0; i < count; i++) {
            LightCluster cluster = clusters.get(i);
            out[i] = new DynamicLight(
                    new Float4((float) (cluster.cx() - rbx), (float) (cluster.cy() - rby),
                            (float) (cluster.cz() - rbz), cluster.maxRange),
                    new Float4(cluster.r, cluster.g, cluster.b, cluster.radius));
        }
        return new DroppedLights(count, out);
    }

    static Vector3f computeHandOffset(Matrix4fc viewRotation, float sideSign,
                                      boolean firstPerson, Vector3fc thirdPersonLook) {
        if (firstPerson) {
            Vector3f right = viewRotation.positiveX(new Vector3f());
            Vector3f up = viewRotation.positiveY(new Vector3f());
            Vector3f forward = viewRotation.positiveZ(new Vector3f()).negate();
            return forward.mul(0.18f)
                    .fma(sideSign * 0.16f, right)
                    .fma(-0.12f, up);
        }
        Vector3f forward = new Vector3f(thirdPersonLook);
        if (forward.lengthSquared() <= 1.0e-8f) {
            forward.set(0f, 0f, -1f);
        } else {
            forward.normalize();
        }
        Vector3f right = new Vector3f(forward).cross(0f, 1f, 0f);
        if (right.lengthSquared() <= 1.0e-6f) {
            right.set(1f, 0f, 0f);
        } else {
            right.normalize();
        }
        Vector3f up = new Vector3f(right).cross(forward);
        return forward.mul(0.22f)
                .fma(sideSign * 0.22f, right)
                .fma(-0.24f, up);
    }

    static HandEmission combineHands(HandEmission main, HandEmission off,
                                     float mainSign, float[] outCombinedSign) {
        boolean hasMain = main != null && main.luminance() > 0f && main.maxRange() > 0f;
        boolean hasOff = off != null && off.luminance() > 0f && off.maxRange() > 0f;
        if (!hasMain && !hasOff) {
            outCombinedSign[0] = mainSign;
            return HandEmission.NONE;
        }
        if (hasMain && !hasOff) {
            outCombinedSign[0] = mainSign;
            return main;
        }
        if (!hasMain) {
            outCombinedSign[0] = -mainSign;
            return off;
        }
        float sumLum = Math.max(main.luminance() + off.luminance(), 1.0e-5f);
        outCombinedSign[0] = mainSign * (main.luminance() - off.luminance()) / sumLum;
        return HandEmission.of(
                main.r() + off.r(),
                main.g() + off.g(),
                main.b() + off.b(),
                Math.max(main.maxRange(), off.maxRange()));
    }

    public Sample sample(Minecraft mc, Matrix4fc viewRotation,
                         double camX, double camY, double camZ,
                         int rbx, int rby, int rbz) {
        if (!CausticaConfig.Rt.Lights.HANDHELD_LIGHT.value()
                || mc == null || mc.player == null || mc.level == null || mc.player.isSpectator()) {
            return Sample.OFF;
        }
        ensureCacheEpoch();
        HandEmission main = resolveStack(mc, mc.player.getMainHandItem());
        HandEmission off = resolveStack(mc, mc.player.getOffhandItem());
        float mainSign = mc.player.getMainArm() == HumanoidArm.RIGHT ? 1f : -1f;
        float[] combinedSign = new float[1];
        HandEmission combined = combineHands(main, off, mainSign, combinedSign);
        if (combined.luminance() <= 0f || combined.maxRange() <= 0f) {
            return Sample.OFF;
        }

        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 anchor = firstPerson ? new Vec3(camX, camY, camZ) : mc.player.getEyePosition(partial);
        Vec3 viewVec = firstPerson ? Vec3.ZERO : mc.player.getViewVector(partial);
        Vector3f thirdLook = new Vector3f((float) viewVec.x, (float) viewVec.y, (float) viewVec.z);
        Vector3f offset = computeHandOffset(viewRotation, combinedSign[0], firstPerson, thirdLook);
        Vec3 target = new Vec3(anchor.x + offset.x, anchor.y + offset.y, anchor.z + offset.z);

        HitResult hit = mc.level.clip(new ClipContext(
                anchor, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (hit.getType() != HitResult.Type.MISS) {
            target = anchor.lerp(hit.getLocation(), 0.80);
        }

        return new Sample(
                new Float4((float) (target.x - rbx), (float) (target.y - rby), (float) (target.z - rbz),
                        combined.maxRange()),
                new Float4(combined.r(), combined.g(), combined.b(), SOFT_SHADOW_RADIUS));
    }

    private HandEmission resolveStack(Minecraft mc, ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return HandEmission.NONE;
        }
        Item item = stack.getItem();
        if (item instanceof BlockItem blockItem) {
            BlockState state = blockItem.getBlock().defaultBlockState();
            state = stack.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY).apply(state);
            return resolveBlockState(mc, state);
        }
        NonBlockEntry entry = NON_BLOCK_EMITTERS.get(item);
        if (entry == null) {
            return HandEmission.NONE;
        }
        float scale = intensityScale(BASE_EMISSIVE_STRENGTH, entry.lightLevel());
        return HandEmission.of(entry.r() * scale, entry.g() * scale, entry.b() * scale,
                maxRangeForLevel(entry.lightLevel()));
    }

    private HandEmission resolveBlockState(Minecraft mc, BlockState state) {
        HandEmission cached = blockCache.get(state);
        if (cached != null) {
            return cached;
        }
        HandEmission computed = computeBlockEmission(mc, state);
        blockCache.put(state, computed);
        return computed;
    }

    private HandEmission computeBlockEmission(Minecraft mc, BlockState state) {
        int lightLevel = state.getLightEmission();
        if (lightLevel <= 0) {
            return HandEmission.NONE;
        }
        float range = maxRangeForLevel(lightLevel);
        float rSum = 0f;
        float gSum = 0f;
        float bSum = 0f;
        float strengthSum = 0f;
        float wSum = 0f;

        if (state.getRenderShape() == RenderShape.MODEL && RtMaterialRegistry.INSTANCE.isReady()) {
            RtMaterialRegistry.Snapshot snap = RtMaterialRegistry.INSTANCE.requireSnapshot();
            BlockStateModel model = mc.getModelManager().getBlockStateModelSet().get(state);
            if (model != null) {
                List<BlockStateModelPart> parts = new ArrayList<>();
                model.collectParts(RandomSource.create(42L), parts);
                for (BlockStateModelPart part : parts) {
                    float[] acc = {rSum, gSum, bSum, strengthSum, wSum};
                    accumulateQuads(part.getQuads(null), state, snap, acc);
                    for (Direction direction : DIRECTIONS) {
                        accumulateQuads(part.getQuads(direction), state, snap, acc);
                    }
                    rSum = acc[0];
                    gSum = acc[1];
                    bSum = acc[2];
                    strengthSum = acc[3];
                    wSum = acc[4];
                }
            }
        }

        if (wSum > 0f) {
            float invW = 1f / wSum;
            float r = rSum * invW;
            float g = gSum * invW;
            float b = bSum * invW;
            float strength = strengthSum * invW;
            float lum = luminanceOf(r, g, b);
            if (lum < 0.25f && lum > 1.0e-4f) {
                float lift = 0.25f / lum;
                r = Math.min(r * lift, 1.0f);
                g = Math.min(g * lift, 1.0f);
                b = Math.min(b * lift, 1.0f);
            }
            float scale = intensityScale(strength, lightLevel);
            return HandEmission.of(r * scale, g * scale, b * scale, range);
        }

        float scale = intensityScale(BASE_EMISSIVE_STRENGTH, lightLevel);
        if (state.is(Blocks.CONDUIT)) {
            return HandEmission.of(0.45f * scale, 0.90f * scale, 0.88f * scale, range);
        }
        return HandEmission.of(1.0f * scale, 0.88f * scale, 0.72f * scale, range);
    }

    private static void accumulateQuads(List<? extends BakedQuad> quads, BlockState state,
                                        RtMaterialRegistry.Snapshot snap, float[] acc) {
        for (BakedQuad quad : quads) {
            TextureAtlasSprite sprite = quad.materialInfo().sprite();
            if (sprite == null) {
                continue;
            }
            int matId = snap.resolve(sprite, state, false);
            RtMaterialDesc desc = snap.material(matId);
            RtMaterialDesc.EmissionSummary sum = desc.emissionSummary();
            if (desc.emissionSource() == RtMaterialDesc.EmissionSource.NONE || !sum.emissive()) {
                continue;
            }
            float cov = Math.max(sum.coverage(), 1.0e-4f);
            float cr = Math.clamp(sum.averageR() / cov, 0f, 1f);
            float cg = Math.clamp(sum.averageG() / cov, 0f, 1f);
            float cb = Math.clamp(sum.averageB() / cov, 0f, 1f);
            float w = sum.coverage();
            acc[0] += cr * w;
            acc[1] += cg * w;
            acc[2] += cb * w;
            acc[3] += desc.emissionStrength() * w;
            acc[4] += w;
        }
    }
}
