package dev.comfyfluffy.caustica.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.CausticaMod;
import java.util.Locale;
import org.lwjgl.sdl.SDLHints;
import org.lwjgl.sdl.SDLVideo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Selects the native Wayland window system for Linux HDR before RenderPearl initializes SDL. */
@Mixin(RenderSystem.class)
public abstract class SdlInitMixin {
    @Inject(method = "initBackendSystem", at = @At(value = "INVOKE", target = "Lorg/lwjgl/sdl/SDLInit;SDL_Init(I)Z"))
    private static void caustica$preferWaylandForHdr(CallbackInfoReturnable<?> cir) {
        if (!caustica$linuxHdr()) return;
        String display = System.getenv("WAYLAND_DISPLAY");
        String session = System.getenv("XDG_SESSION_TYPE");
        if ((display == null || display.isBlank()) && !"wayland".equalsIgnoreCase(session)) {
            CausticaMod.LOGGER.warn("HDR: Linux HDR requires a native Wayland session");
            return;
        }
        for (int i = 0; i < SDLVideo.SDL_GetNumVideoDrivers(); i++) {
            if ("wayland".equals(SDLVideo.SDL_GetVideoDriver(i))
                    && SDLHints.SDL_SetHint(SDLHints.SDL_HINT_VIDEO_DRIVER, "wayland")) {
                return;
            }
        }
        CausticaMod.LOGGER.warn("HDR: SDL could not select its Wayland video driver");
    }

    @Inject(method = "initBackendSystem", at = @At("RETURN"))
    private static void caustica$logHdrWindowSystem(CallbackInfoReturnable<?> cir) {
        if (caustica$linuxHdr()) {
            CausticaMod.LOGGER.info("HDR: SDL video driver {}", SDLVideo.SDL_GetCurrentVideoDriver());
        }
    }

    @Unique
    private static boolean caustica$linuxHdr() {
        return CausticaConfig.Rt.Hdr.enabled()
                && System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux");
    }
}
