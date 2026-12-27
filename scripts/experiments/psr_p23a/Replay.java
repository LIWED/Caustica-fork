package e8probe;

import dev.comfyfluffy.caustica.CausticaConfig.Rt;
import dev.comfyfluffy.caustica.rt.RtTirAudit;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssRr;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;

public final class Replay implements ClientModInitializer {
    private static final boolean MIXED = Boolean.getBoolean("wedge.mixed");
    private static final boolean MAPPED = Boolean.getBoolean("wedge.mapped");
    private static final boolean MAP_EXIT = Boolean.getBoolean("wedge.mapExit");
    private static final boolean MAP_EXIT_ROUND = Boolean.getBoolean("wedge.mapExitRound");
    private static final boolean MAP_EXIT_BOUNDS = Boolean.getBoolean("wedge.mapExitBounds");
    private static final boolean MAP_EXIT_HEMI = Boolean.getBoolean("wedge.mapExitHemi");
    private static final boolean MAP_EXIT_REFLECT = Boolean.getBoolean("wedge.mapExitReflect");
    private static final boolean MAP_EXIT_REFLECT_ORIGIN = Boolean.getBoolean("wedge.mapExitReflectOrigin");
    private static final boolean MAP_HISTORY = Boolean.getBoolean("wedge.mapHistory");
    private static final boolean MAP_HISTORY_MOTION = Boolean.getBoolean("wedge.mapHistoryMotion");
    private static final boolean ACCEPT = Boolean.getBoolean("wedge.accept");
    private static final boolean ACCEPT_MOTION = Boolean.getBoolean("wedge.acceptMotion");
    private static final boolean PROJECTION_COMPARE = Boolean.getBoolean("wedge.projectionCompare");
    private static final boolean PROJECTION_IMAGES = Boolean.getBoolean("wedge.projectionImages");
    private static final boolean PROJECTION_RESET = Boolean.getBoolean("wedge.projectionReset");
    private static final boolean PROJECTION_SYNC = Boolean.getBoolean("wedge.projectionSync");
    private static final boolean PROJECTION_ANCHORED = Boolean.getBoolean("wedge.projectionAnchored");
    private static final boolean PROJECTION_FEATURE = Boolean.getBoolean("wedge.projectionFeature");
    private static final boolean PROJECTION_PHYSICAL = Boolean.getBoolean("wedge.projectionPhysical");
    private static final boolean PROJECTION_PHYSICAL_FG = Boolean.getBoolean("wedge.projectionPhysicalFg");
    private static final boolean TWO_PANE = Boolean.getBoolean("wedge.twoPane");
    private static final boolean TWO_PANE_FACETS = Boolean.getBoolean("wedge.twoPaneFacets");
    private static final boolean TWO_PANE_GUIDE = Boolean.getBoolean("wedge.twoPaneGuide");
    private static final boolean COMPARE = MIXED || Boolean.getBoolean("wedge.compare");
    private static final double X = -27743.5;
    private static final double Y = MIXED || TWO_PANE ? 279.93 : 278.83; // Player feet, with the camera higher by 1.62 blocks.
    private static final double Z = MIXED || TWO_PANE ? 36562.4 : 36568.2;
    private static final String[] ARMS = PROJECTION_PHYSICAL
            ? new String[]{"guarded-map-plain","guarded-map-guides","guarded-map-repeat",
                           "guarded-flat-plain","guarded-flat-guides","guarded-flat-repeat"}
            : PROJECTION_FEATURE
            ? new String[]{"guarded-map-plain","guarded-map-idle","guarded-map-fresh",
                           "guarded-flat-plain","guarded-flat-idle","guarded-flat-fresh"}
            : PROJECTION_ANCHORED ? new String[]{"guarded-map-plain","guarded-flat-plain"}
            : PROJECTION_SYNC
            ? new String[]{"guarded-map-plain","guarded-map-barrier","guarded-map-before",
                           "guarded-flat-plain","guarded-flat-barrier","guarded-flat-before"}
            : PROJECTION_COMPARE ? new String[]{"guarded-map","guarded-flat"}
            : TWO_PANE_GUIDE ? new String[]{"pane-a","pane-b","pane-c"}
            : TWO_PANE_FACETS ? new String[]{"two-pane-gap"}
            : TWO_PANE ? new String[]{"two-pane-base","two-pane-packed","two-pane-gap"}
            : ACCEPT_MOTION ? new String[]{"slow-legacy","slow-entry","fast-legacy","fast-entry","occlusion-legacy","occlusion-entry"}
            : ACCEPT ? new String[]{"legacy-map","guarded-map","legacy-flat","guarded-flat"}
            : MAP_HISTORY_MOTION ? new String[]{"history-legacy","history-entry"}
            : MAP_EXIT_REFLECT_ORIGIN ? new String[]{"reflect-direction", "reflect-origin"}
            : MAP_EXIT_REFLECT ? new String[]{"reflect-reference", "reflect-direction", "reflect-bias"}
            : MAP_EXIT_HEMI ? new String[]{"exit-reference","exit-bias","exit-hemi","exit-both"}
            : MAP_EXIT_BOUNDS ? new String[]{"mapped-rounded","mapped-second-zero"}
            : MAP_EXIT_ROUND ? new String[]{"mapped","mapped-packed","mapped-rounded"}
            : MAP_EXIT ? new String[]{"mapped","mapped-packed"}
            : MAPPED ? new String[]{"flat","mapped","mapped-reset"} : MIXED
            ? new String[]{"legacy-wedge","aligned-wedge","legacy-tir","aligned-tir","depth-tir"}
            : COMPARE ? new String[]{"legacy-wedge","aligned-wedge","legacy-tir","aligned-tir"}
            : new String[]{"direct", "wedge", "wedge-tir"};
    private static final int WARMUP = 192, ARM = 96, AFTER_ARMS = WARMUP + ARMS.length * ARM;
    private static final int REFERENCE = 32, TOTAL = MAP_HISTORY ? WARMUP + 3 * 40
            : AFTER_ARMS + (TWO_PANE_GUIDE ? 4 : ACCEPT_MOTION ? 12 : ACCEPT || TWO_PANE ? 0 : MAP_HISTORY_MOTION ? 3 : MAP_EXIT_REFLECT ? ARMS.length * 3 : MAP_EXIT ? 0 : MAPPED ? 6 : 3) * REFERENCE;
    private static final boolean PREFLIGHT = Boolean.getBoolean("wedge.preflight");
    private static final boolean INTERACTIVE = Boolean.getBoolean("wedge.interactive");
    private static int ticks;
    private static volatile boolean sceneReady;
    private static boolean ready;
    private static int frame = -1;
    private static long exitAt;

    private static int reflectionMode(int group) {
        int mode = 35; // Existing entry direction, exit precision and transmission-side checks.
        if (MAP_HISTORY_MOTION) return mode | 64 | 8 | (group == 1 ? 128 : 0);
        if (MAP_EXIT_REFLECT_ORIGIN) return mode | 64 | (group == 1 ? 8 : 0);
        if (group >= 1) mode |= 64;
        if (group >= 2) mode |= 128;
        return mode;
    }

    private static double motionX(int trajectory, int step) {
        return step * (trajectory == 0 ? 0.012 : trajectory == 1 ? 0.045 : -0.035);
    }

    private static double motionZ(int trajectory, int step) {
        return trajectory == 2 ? step * 0.026 : 0.0;
    }

    @Override public void onInitializeClient() {
        if (!FabricLoader.getInstance().getGameDir().getFileName().toString().startsWith("run-wedge-")) {
            throw new IllegalStateException("Requires a disposable wedge test profile");
        }
        Rt.ENABLED.set(true);
        Rt.Composite.DISTANT_HORIZONS.set(false);
        Rt.Composite.DISTANT_RAY_TRACING.set(false);
        Rt.Composite.AIR_FOG.set(false);
        Rt.Composite.WATER_FOG.set(false);
        Rt.Composite.WATER_WAVES.set(false);
        Rt.Composite.DEPTH_OF_FIELD.set(false);
        Rt.Composite.MOTION_BLUR.set(false);
        Rt.Composite.PLANAR_CLOUDS.set(false);
        Rt.Composite.DEBUG_VIEW.set(0);
        Rt.Composite.MAX_BOUNCES.set(8);
        Rt.Composite.SPP.set(1);
        Rt.Hdr.ENABLED.set(false);
        Rt.Fg.ENABLED.set(false);
        Rt.Reflex.ENABLED.set(false);
        Rt.DlssRr.ENABLED.set(true);
        Rt.DlssRr.QUALITY.set(1);
        Rt.DlssRr.PRESET.set(0);
        Rt.DlssRr.DIRECT_GLASS_PSR.set(true);
        Rt.DlssRr.FLAT_GLASS_OPTICS.set(true);
        Rt.DlssRr.MIRROR_PSR.set(MIXED);
        Rt.DlssRr.TRANSMITTED_MIRROR_PSR.set(MIXED);
        Rt.DlssRr.GLASS_TIR_PSR.set(INTERACTIVE);
        Rt.DlssRr.GLASS_WEDGE_PSR.set(PREFLIGHT || INTERACTIVE);
        Rt.DlssRr.GLASS_EDGE_FALLBACK.set(false);
        Rt.DlssRr.GLASS_DISOCCLUSION_MASK.set(INTERACTIVE);
        Rt.DlssRr.RESET_HISTORY_EVERY_FRAME.set(PROJECTION_RESET);
        Rt.Exposure.MODE.set("manual");
        Rt.Exposure.MANUAL_EV.set(0.3f);
        ClientTickEvents.END_CLIENT_TICK.register(Replay::tick);
    }

    private static void tick(Minecraft client) {
        if (exitAt != 0) {
            if (System.nanoTime() >= exitAt) {
                RtTirAudit.end();
                client.stop();
            }
            return;
        }
        if (client.player == null || client.level == null) return;
        if (!INTERACTIVE && client.gui.screen() != null) {
            client.gui.setScreen(null);
            return;
        }
        if (++ticks == 1) {
            client.options.enableVsync().set(false);
            client.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
            client.options.renderDistance().set(8);
            client.options.fov().set(57);
            client.options.bobView().set(false);
            var server = client.getSingleplayerServer();
            server.execute(() -> {
                var commands = server.getCommands();
                var sender = server.createCommandSourceStack();
                for (String cmd : new String[]{"gamemode spectator @a", "forceload add -27748 36565 -27742 36578",
                        "time set 3500", "time pause", "weather clear 240s",
                        "fill -27750 276 36564 -27739 285 36581 air",
                        "setblock -27744 280 36570 glass",
                        "setblock -27744 280 36572 gray_concrete",
                        "fill -27749 280 36576 -27742 280 36576 white_concrete",
                        "tp @a " + X + " " + Y + " " + Z + " 0 0"}) {
                    commands.performPrefixedCommand(sender, cmd);
                }
                if (MIXED) {
                    for (String cmd : new String[]{
                            "setblock -27746 280 36570 glass", "setblock -27742 280 36570 glass",
                            "setblock -27746 282 36570 glass", "setblock -27744 282 36570 glass", "setblock -27742 282 36570 glass",
                            "setblock -27744 282 36573 iron_block", "setblock -27742 282 36571 gray_concrete",
                            "setblock -27746 280 36572 gray_concrete", "fill -27749 281 36576 -27741 282 36576 white_concrete"}) {
                        commands.performPrefixedCommand(sender, cmd);
                    }
                }
                if (ACCEPT) {
                    for (String cmd : new String[]{"setblock -27744 280 36570 white_stained_glass",
                            "setblock -27742 280 36570 light_gray_stained_glass",
                            "setblock -27746 282 36570 light_gray_stained_glass",
                            "setblock -27744 281 36570 gray_stained_glass",
                            "setblock -27744 282 36570 white_stained_glass"}) {
                        commands.performPrefixedCommand(sender,cmd);
                    }
                }
                if (TWO_PANE) {
                    for (String cmd : new String[]{
                            "fill -27746 279 36570 -27742 283 36570 glass",
                            "fill -27745 279 36573 -27742 283 36573 glass",
                            "setblock -27745 281 36572 gray_concrete",
                            "setblock -27743 282 36572 gray_concrete",
                            "fill -27748 278 36578 -27740 281 36578 white_concrete"}) {
                        commands.performPrefixedCommand(sender,cmd);
                    }
                }
                if (INTERACTIVE) {
                    commands.performPrefixedCommand(sender,"tick unfreeze");
                    commands.performPrefixedCommand(sender,"tellraw @a {\"text\":\"P2.3b glass test — strafe or turn to compare the checkerboards through glass.\"}");
                } else {
                    commands.performPrefixedCommand(sender,"tick freeze");
                }
                sceneReady = true;
                System.out.println("[p23a] isolated wedge scene commands applied");
            });
        }
        if (INTERACTIVE) return;
        if (sceneReady && ticks > 160) ready = true;
        if (frame >= (PREFLIGHT ? WARMUP + 6 : TOTAL)) {
            ready = false;
            exitAt = System.nanoTime() + 4_000_000_000L;
            client.disconnect(new TitleScreen(), false);
        }
    }

    public static void beforeExtract() {
        var client = Minecraft.getInstance();
        LocalPlayer p = client.player;
        if (!ready || p == null) return;
        int n = ++frame;
        RtTirAudit.setArm(null);
        if (n >= TOTAL) return;
        double x = X;
        double z = Z;
        float yaw = 0.0f;
        String arm = null;
        if (MAP_HISTORY && n >= WARMUP) {
            int eye = (n - WARMUP) / 40;
            int local = (n - WARMUP) % 40;
            x += 0.216 + eye * 0.012;
            Rt.DlssRr.FLAT_GLASS_OPTICS.set(false);
            RtTirAudit.setOwnerMode((256 + 32*eye + Math.max(0, local-8)) | reflectionMode(1) << 16);
            if (local >= 8) arm = "history-eye-" + eye;
        } else if (PREFLIGHT && n >= WARMUP && n < WARMUP + 6) {
            arm = "preflight";
            RtTirAudit.setOwnerMode(n - WARMUP);
        } else if (!PREFLIGHT && n >= WARMUP && n < AFTER_ARMS) {
            int group = (n - WARMUP) / ARM;
            int local = (n - WARMUP) % ARM;
            int mode = PROJECTION_COMPARE ? 1 : TWO_PANE_GUIDE ? group << 3 : TWO_PANE_FACETS ? 3 : TWO_PANE ? (1 << group) - 1 : ACCEPT_MOTION ? (1 | (group & 1) << 1) : ACCEPT ? (group & 1) : MAP_EXIT_REFLECT ? reflectionMode(group)
                    : MAP_EXIT_HEMI ? (3 | group << 4) : MAP_EXIT_BOUNDS ? (group == 0 ? 3 : 11)
                    : MAP_EXIT ? (group == 2 ? 3 : group) : COMPARE ? (group == 4 ? 3 : group == 1 || group == 3 ? 1 : 0) : 0;
            RtTirAudit.setOwnerMode(local | mode << 16);
            if (local == 0) {
                Rt.DlssRr.GLASS_WEDGE_PSR.set(!TWO_PANE && !MAPPED && (COMPARE || group != 0));
                Rt.DlssRr.GLASS_TIR_PSR.set(!TWO_PANE && !MAPPED && (COMPARE ? group >= 2 : group == 2));
                if (MAPPED) {
                    Rt.DlssRr.FLAT_GLASS_OPTICS.set(!MAP_EXIT && group == 0);
                    Rt.DlssRr.RESET_HISTORY_EVERY_FRAME.set(!MAP_EXIT && group == 2);
                }
                if (MIXED) {
                    Rt.DlssRr.GLASS_DISOCCLUSION_MASK.set(group >= 2);
                }
                if (ACCEPT) {
                    int firstFlat = PROJECTION_FEATURE || PROJECTION_PHYSICAL ? 3
                            : PROJECTION_SYNC && !PROJECTION_ANCHORED ? 3 : PROJECTION_COMPARE ? 1 : 2;
                    boolean flat = !ACCEPT_MOTION && group >= firstFlat;
                    Rt.DlssRr.FLAT_GLASS_OPTICS.set(flat);
                    Rt.DlssRr.GLASS_TIR_PSR.set(flat);
                    Rt.DlssRr.GLASS_DISOCCLUSION_MASK.set(flat);
                    Rt.DlssRr.GLASS_WEDGE_PSR.set(flat);
                }
                RtDlssRr.INSTANCE.requestHistoryReset();
            }
            if (PROJECTION_PHYSICAL) {
                if (local == 0 || local == 44) Rt.DlssRr.QUALITY.set(1);
                if (local == 30) Rt.DlssRr.QUALITY.set(2);
                if (PROJECTION_PHYSICAL_FG && local == 0) Rt.Fg.ENABLED.set(group % 3 == 1);
                if (local == 60) org.lwjgl.sdl.SDLVideo.SDL_SetWindowSize(client.getWindow().handle(),896,504);
                if (local == 80) org.lwjgl.sdl.SDLVideo.SDL_SetWindowSize(client.getWindow().handle(),960,544);
            }
            if (PROJECTION_ANCHORED && (local == 39 || local == 48 || local == 56
                    || local == 63 || local == 70 || local == 77 || local == 88)) {
                RtDlssRr.INSTANCE.requestHistoryReset();
            }
            String prefix = ARMS[group] + "-";
            if (local >= 44 && local < 48) arm = prefix + "hold";
            if (local >= 48 && local < 68) {
                int k = 10 - Math.abs(10 - (local - 47));
                if (TWO_PANE_GUIDE) {
                    boolean fast = local >= 58;
                    k = 5 - Math.abs(5 - (local - (fast ? 57 : 47)));
                    x = X + (fast ? -0.09 : 0.024) * k;
                } else {
                    x = X + (ACCEPT_MOTION ? motionX(group / 2,k) : 0.024 * k);
                }
                if (ACCEPT_MOTION) z += motionZ(group / 2,k);
                arm = prefix + "translate";
            }
            if (local >= 68 && local < 80) {
                int k = 6 - Math.abs(6 - (local - 67));
                yaw = (ACCEPT_MOTION && group / 2 == 2 ? -1.0f : 1.0f) * k;
                arm = prefix + "rotate";
            }
            if (local >= 80 && local < 88) arm = prefix + "settle";
            if (PROJECTION_IMAGES) arm = prefix + "images";
        } else if (!PREFLIGHT && n >= AFTER_ARMS) {
            if (n == AFTER_ARMS) {
                Rt.DlssRr.ENABLED.set(false);
                Rt.DlssRr.RESET_HISTORY_EVERY_FRAME.set(false);
                Rt.Composite.SPP.set(8);
            }
            int ref = (n - AFTER_ARMS) / REFERENCE;
            int local = (n - AFTER_ARMS) % REFERENCE;
            if (MAPPED && local == 0) Rt.DlssRr.FLAT_GLASS_OPTICS.set(!MAP_EXIT_REFLECT && ref < 3);
            int anchors = ACCEPT_MOTION ? 4 : 3;
            int pose = ref % anchors;
            if (TWO_PANE_GUIDE) {
                if (ref == 1) x += 0.024 * 5;
                if (ref == 2) x -= 0.09 * 5;
                if (ref == 3) yaw = 6.0f;
            } else if (ACCEPT_MOTION && (pose == 1 || pose == 3)) {
                int step = pose == 1 ? 10 : 5;
                x += motionX(ref / anchors,step);
                z += motionZ(ref / anchors,step);
            } else if (pose == 1) {
                x += 0.24;
            }
            if (!TWO_PANE_GUIDE && pose == 2) yaw = ACCEPT_MOTION && ref / anchors == 2 ? -6.0f : 6.0f;
            int referenceMode = ACCEPT_MOTION ? 1 : MAP_EXIT_REFLECT ? reflectionMode(ref / 3) : 0;
            RtTirAudit.setOwnerMode((128 + ref * REFERENCE + local) | referenceMode << 16);
            if (local >= 8) {
                if (TWO_PANE_GUIDE) arm = "reference-pane-" + ref;
                else if (ACCEPT_MOTION) arm = "reference-motion-" + ref;
                else if (MAP_EXIT_REFLECT) arm = "reference-" + ARMS[ref / 3] + "-" + ref % 3;
                else arm = "reference-" + (MAPPED ? (ref < 3 ? "flat-" : "mapped-") + ref % 3 : ref);
            }
        }
        p.setPos(x, Y, z);
        p.xo = x; p.yo = Y; p.zo = z;
        p.setYRot(yaw); p.yRotO = yaw;
        p.setXRot(0); p.xRotO = 0;
        if (arm != null) RtTirAudit.setArm(arm);
    }

    public static void afterRender() {
        if (!ready || (frame != WARMUP + 1 && frame != WARMUP + 45)) return;
        var client = Minecraft.getInstance();
        Screenshot.grab(client.gameDirectory, "wedge-" + frame + ".png",
                client.gameRenderer.mainRenderTarget(), 1,
                text -> System.out.println("[p23a] " + text.getString()));
    }
}
