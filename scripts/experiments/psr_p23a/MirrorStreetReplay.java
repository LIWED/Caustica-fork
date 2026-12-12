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

/** Bounded camera replay in the copied OSHACRA street, with the user's resource packs. */
public final class MirrorStreetReplay implements ClientModInitializer {
    private static final double X = -27731.409661570317;
    private static final double Y = 64.0;
    private static final double Z = 36531.75418295483;
    private static final float YAW = -5.103546f;
    private static final float PITCH = 3.358081f;
    private static final int WARMUP = 80;
    private static final int TOTAL = 144;
    private static final boolean NO_FG = Boolean.getBoolean("wedge.mirrorStreetNoFg");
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
        Rt.Composite.DISTANT_HORIZONS.set(false);
        Rt.Composite.DEPTH_OF_FIELD.set(false);
        Rt.Composite.MOTION_BLUR.set(false);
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
                commands.performPrefixedCommand(sender, "forceload add -27734 36534 -27728 36537");
            });
        }
        if (ticks == 110) {
            var server = client.getSingleplayerServer();
            server.execute(() -> {
                var commands = server.getCommands();
                var sender = server.createCommandSourceStack();
                commands.performPrefixedCommand(sender, "fill -27734 64 36537 -27730 67 36537 minecraft:red_nether_bricks");
                commands.performPrefixedCommand(sender, "fill -27730 65 36534 -27729 67 36534 minecraft:oak_leaves[persistent=true]");
                fixtureReady = server.overworld().getBlockState(new BlockPos(-27732,65,36537)).is(Blocks.RED_NETHER_BRICKS)
                        && server.overworld().getBlockState(new BlockPos(-27729,66,36534)).is(Blocks.OAK_LEAVES);
                System.out.println("[mirror-street] fixture present=" + fixtureReady);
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

    public static void beforeExtract() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (!ready || player == null || ++frame >= TOTAL) return;
        int phase = frame - WARMUP;
        int step = phase >= 0 && phase < 32 ? 16 - Math.abs(16 - phase) : 0;
        int turn = phase >= 32 && phase < 56 ? 12 - Math.abs(12 - (phase - 32)) : 0;
        double x = X + 0.055 * step;
        float yaw = YAW + 0.65f * turn;
        player.setPos(x, Y, Z);
        player.xo = x;
        player.yo = Y;
        player.zo = Z;
        player.setYRot(yaw);
        player.yRotO = yaw;
        player.setXRot(PITCH);
        player.xRotO = PITCH;
    }

    public static int phase() {
        return ready ? frame - WARMUP : -1;
    }

    public static void afterRender() {
        if (phase() != 1) return;
        var client = Minecraft.getInstance();
        Screenshot.grab(client.gameDirectory, "street-anchor.png", client.gameRenderer.mainRenderTarget(), 1,
                status -> System.out.println("[mirror-street] " + status.getString()));
    }
}
