package e8probe;

import dev.comfyfluffy.caustica.CausticaConfig.Rt;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StainedGlassBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Bounded camera replay in the copied OSHACRA street, with the user's resource packs. */
public final class MirrorStreetReplay implements ClientModInitializer {
    public static final boolean FAST = Boolean.getBoolean("wedge.mirrorStreetFast");
    private static final double X = -27731.409661570317;
    private static final double Y = 64.0;
    private static final double Z = 36534.4;
    private static final float YAW = FAST ? 180f : 174.896454f;
    private static final float PITCH = FAST ? -3f : 3.358081f;
    private static final int WARMUP = FAST ? 144 : 80;
    private static final boolean REFERENCE = Boolean.getBoolean("wedge.mirrorStreetReference");
    private static final int TOTAL = REFERENCE ? WARMUP + (FAST ? 22 : 12) * 16 : WARMUP + 64;
    private static final boolean NO_FG = Boolean.getBoolean("wedge.mirrorStreetNoFg");
    private static final boolean OCCLUSION = Boolean.getBoolean("wedge.mirrorStreetOcclusion");
    private static boolean ready;
    private static volatile boolean fixtureReady;
    private static int ticks;
    private static int frame = -1;
    private static long endAt;

    @Override public void onInitializeClient() {
        if (!FabricLoader.getInstance().getGameDir().getFileName().toString().startsWith("run-wedge-mirror-street-")) {
            throw new IllegalStateException("Street replay requires a disposable profile");
        }
        Rt.ENABLED.set(true);
        Rt.Fg.ENABLED.set(!NO_FG);
        Rt.Fg.MULTI_FRAME_COUNT.set(1);
        Rt.Composite.DISTANT_HORIZONS.set(false);
        Rt.Composite.DEPTH_OF_FIELD.set(false);
        Rt.Composite.MOTION_BLUR.set(false);
        Rt.DlssRr.ENABLED.set(true);
        Rt.DlssRr.MIRROR_PSR.set(true);
        Rt.DlssRr.GLASS_DISOCCLUSION_MASK.set(true);
        Rt.DlssRr.GLASS_EDGE_FALLBACK.set(false);
        ClientTickEvents.END_CLIENT_TICK.register(MirrorStreetReplay::tick);
    }

    private static void tick(Minecraft client) {
        if (endAt != 0) {
            if (System.nanoTime() >= endAt) client.stop();
            return;
        }
        if (client.player == null || client.level == null) return;
        if (client.gui.screen() != null) {
            client.gui.setScreen(null);
            return;
        }
        if (++ticks == 1) {
            client.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
            client.options.bobView().set(false);
            if (NO_FG) client.options.framerateLimit().set(30);
            var server = client.getSingleplayerServer();
            server.execute(() -> {
                var commands = server.getCommands();
                var sender = server.createCommandSourceStack();
                commands.performPrefixedCommand(sender, "gamemode spectator @a");
                commands.performPrefixedCommand(sender, "tp @a " + X + " " + Y + " " + Z + " " + YAW + " " + PITCH);
                commands.performPrefixedCommand(sender, "forceload add -27741 36520 -27724 36538");
            });
        }
        if (ticks == 110) {
            var server = client.getSingleplayerServer();
            server.execute(() -> {
                var commands = server.getCommands();
                var sender = server.createCommandSourceStack();
                var level = server.overworld();
                var lower = new BlockPos(-27741, 62, 36520);
                var upper = new BlockPos(-27724, 72, 36538);
                int removedGlass = 0;
                int removedOtherMirror = 0;
                for (BlockPos pos : BlockPos.betweenClosed(lower, upper)) {
                    BlockState state = level.getBlockState(pos);
                    if (isGlass(state) && level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())) {
                        removedGlass++;
                    } else if (state.is(Blocks.RED_NETHER_BRICKS) && pos.getZ() != 36529
                            && level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())) {
                        removedOtherMirror++;
                    }
                }
                if (FAST) {
                    // Keep the street behind the camera, clear the entire viewing corridor in the copy.
                    for (BlockPos pos : BlockPos.betweenClosed(-27739, 63, 36529, -27725, 69, 36534)) {
                        var block = pos.getZ() == 36529 ? Blocks.RED_NETHER_BRICKS : Blocks.AIR;
                        level.setBlockAndUpdate(pos, block.defaultBlockState());
                    }
                }
                int remainingGlass = 0;
                int blocked = 0;
                int mirrorBlocks = 0;
                for (BlockPos pos : BlockPos.betweenClosed(lower, upper)) {
                    BlockState state = level.getBlockState(pos);
                    if (isGlass(state)) remainingGlass++;
                    if (FAST && pos.getX() >= -27739 && pos.getX() <= -27725
                            && pos.getY() >= 63 && pos.getY() <= 69
                            && pos.getZ() >= 36529 && pos.getZ() <= 36534
                            && !(pos.getZ() == 36529 ? state.is(Blocks.RED_NETHER_BRICKS) : state.isAir())) blocked++;
                    if (state.is(Blocks.RED_NETHER_BRICKS)) mirrorBlocks++;
                }
                fixtureReady = mirrorBlocks == (FAST ? 105 : 15) && remainingGlass == 0 && blocked == 0
                        && level.getBlockState(new BlockPos(-27732, 66, 36529)).is(Blocks.RED_NETHER_BRICKS);
                if (FAST) System.out.println("[mirror-street] fast 15x7 blocked=" + blocked);
                System.out.println("[mirror-street] fixture present=" + fixtureReady);
                System.out.println("[mirror-street] mirrorBlocks=" + mirrorBlocks + " removedGlass=" + removedGlass
                        + " remainingGlass=" + remainingGlass + " removedOtherMirror=" + removedOtherMirror);
                if (OCCLUSION) {
                    commands.performPrefixedCommand(sender, "fill -27731 65 36532 -27731 67 36532 minecraft:stone");
                    commands.performPrefixedCommand(sender, "fill -27733 65 36532 -27733 67 36532 minecraft:lime_stained_glass");
                    fixtureReady &= level.getBlockState(new BlockPos(-27731,66,36532)).is(Blocks.STONE)
                            && level.getBlockState(new BlockPos(-27733,66,36532)).getBlock() instanceof StainedGlassBlock;
                    System.out.println("[mirror-street] occlusion present=" + fixtureReady);
                }
                commands.performPrefixedCommand(sender, "time set 3500");
                commands.performPrefixedCommand(sender, "time pause");
                commands.performPrefixedCommand(sender, "tick freeze");
            });
        }
        if (ticks >= 180 && fixtureReady) ready = true;
        if (ticks > 330 && !fixtureReady) {
            System.err.println("[mirror-street] fixture missing after chunk startup");
            endAt = System.nanoTime();
        }
        if (frame >= TOTAL) {
            ready = false;
            endAt = System.nanoTime() + 3_000_000_000L;
            client.disconnect(new TitleScreen(), false);
        }
    }

    private static boolean isGlass(BlockState state) {
        return state.is(Blocks.GLASS) || state.is(Blocks.GLASS_PANE) || state.is(Blocks.TINTED_GLASS)
                || state.getBlock() instanceof StainedGlassBlock || state.getBlock() instanceof StainedGlassPaneBlock;
    }

    // Two round trips across the same 2.64 blocks with abrupt reversals and stationary holds.
    private static double fastOffset(int phase) {
        if (REFERENCE) {
            int i = Math.max(0, phase) / 16;
            if (i < 12) return (i - 5.5) * 0.22;
            if (i < 20) return (i - 15.5) * 0.33;
            return i == 20 ? -1.32 : 1.32;
        }
        if (phase < 0) return -1.32;
        if (phase <= 24) return (6 - Math.abs(12 - phase)) * 0.22;
        if (phase < 29) return -1.32;
        if (phase <= 45) return (4 - Math.abs(37 - phase)) * 0.33;
        return -1.32;
    }

    public static void beforeExtract() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (!ready || player == null || ++frame >= TOTAL) return;
        int phase = frame - WARMUP;
        int step = phase >= 0 && phase < 32 ? 16 - Math.abs(16 - phase) : 0;
        int turn = phase >= 32 && phase < 56 ? 12 - Math.abs(12 - (phase - 32)) : 0;
        // Each midpoint between steps 5..16 settles for 16 rendered frames.
        double x = X + 0.055 * (REFERENCE ? 5.5 + Math.max(0, phase) / 16 : step);
        if (FAST) x = X + fastOffset(phase);
        if (REFERENCE || FAST) turn = 0;
        float yaw = YAW + 0.65f * turn;
        // Establish the mirror edges before the full-screen run, then allow 80 frames to settle.
        boolean overview = FAST && phase < -80;
        double z = overview ? 36538.8 : Z;
        if (overview) {
            x = -27728.5;
            yaw = 161f;
        }
        player.setPos(x, Y, z);
        player.xo = x;
        player.yo = Y;
        player.zo = z;
        player.setYRot(yaw);
        player.yRotO = yaw;
        player.setXRot(PITCH);
        player.xRotO = PITCH;
    }

    public static int phase() {
        return ready ? frame - WARMUP : -1;
    }

    public static void afterRender() {
        boolean overview = FAST && phase() == -84;
        if (!overview && phase() != 1) return;
        var client = Minecraft.getInstance();
        Screenshot.grab(client.gameDirectory, overview ? "mirror-overview.png" : "street-anchor.png", client.gameRenderer.mainRenderTarget(), 1,
                status -> System.out.println("[mirror-street] " + status.getString()));
    }
}
