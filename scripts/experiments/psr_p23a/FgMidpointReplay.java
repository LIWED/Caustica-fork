package e8probe;

import dev.comfyfluffy.caustica.rt.RtTirAudit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;

/** Poses and high-sample reference captures for the isolated P3.1b fixture. */
final class FgMidpointReplay {
    static final boolean REFERENCE = Boolean.getBoolean("wedge.fgMidpointReference");
    private static final int[] PHASES = {44, 52, 56, 62, 72, 76, 88};
    static final int REFERENCE_SPP = 8;
    private static final int FRAMES_PER_VIEW = 12;
    private static final int DISCARD = 4;
    static final int REFERENCE_FRAMES = 2 * 2 * PHASES.length * FRAMES_PER_VIEW;
    private static final double X = -27743.5;
    private static final double Y = 279.93;
    private static final double Z = 36562.4;

    record Pose(double x, float yaw) {
        Pose midpoint(Pose other) {
            return new Pose((x + other.x) * 0.5, (yaw + other.yaw) * 0.5f);
        }
    }

    static Pose pose(int phase) {
        if (phase >= 48 && phase < 68) {
            int step = 10 - Math.abs(10 - (phase - 47));
            return new Pose(X - 0.09 * step, 0);
        }
        if (phase >= 68 && phase < 80) {
            int step = 6 - Math.abs(6 - (phase - 67));
            return new Pose(X, -3 * step);
        }
        return new Pose(X, 0);
    }

    static boolean flatReference(int frame) {
        return frame >= REFERENCE_FRAMES / 2;
    }

    static void referencePose(LocalPlayer player, int frame) {
        if (frame < 0) return;
        int view = frame / FRAMES_PER_VIEW;
        int phase = PHASES[(view / 2) % PHASES.length];
        // The audit phase belongs to extraction. The displayed frame uses the previous extracted pose.
        Pose current = pose(phase - 1);
        Pose reference = (view & 1) != 0 ? current.midpoint(pose(phase - 2)) : current;
        player.setPos(reference.x(), Y, Z);
        player.xo = reference.x();
        player.yo = Y;
        player.zo = Z;
        player.setYRot(reference.yaw());
        player.yRotO = reference.yaw();
        player.setXRot(0);
        player.xRotO = 0;
        // Independent sample phase on every held view. No RR jitter or history is used.
        RtTirAudit.setOwnerMode(512 + frame);
    }

    static void captureReference(int frame) {
        if (frame < 0 || frame >= REFERENCE_FRAMES || frame % FRAMES_PER_VIEW < DISCARD) return;
        int view = frame / FRAMES_PER_VIEW;
        int phase = PHASES[(view / 2) % PHASES.length];
        String material = flatReference(frame) ? "flat" : "map";
        String pose = (view & 1) != 0 ? "mid" : "endpoint";
        String name = "ref-" + material + "-" + phase + "-" + pose + "-" + frame % FRAMES_PER_VIEW + ".png";
        var client = Minecraft.getInstance();
        var camera = client.gameRenderer.mainCamera();
        var position = camera.position();
        System.out.println("[p31b-pose] " + name + " " + position.x + " " + position.y + " " + position.z
                + " " + camera.yRot());
        Screenshot.grab(client.gameDirectory, name, client.gameRenderer.mainRenderTarget(), 1,
                status -> System.out.println("[p31b] " + status.getString()));
    }
}
