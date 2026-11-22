package dev.comfyfluffy.caustica.compat.dh;

import dev.comfyfluffy.caustica.CausticaMod;
import net.fabricmc.loader.api.FabricLoader;

/** Optional-mod linkage stays behind the exact version gate. Render-thread entry points. */
public final class DistantLodBridge {
    private static LodMeshSource source;
    private static boolean checked,failed;
    private DistantLodBridge() {}
    public static void setEnabled(boolean enabled) {
        if (failed) return;
        try {
            if(enabled && !checked) {
                checked=true;
                var mod=FabricLoader.getInstance().getModContainer("distanthorizons");
                if(mod.isEmpty() || !DistantHorizonsCompat.SUPPORTED_VERSION.equals(mod.get().getMetadata().getVersion().getFriendlyString()))return;
                source=(LodMeshSource)Class.forName("dev.comfyfluffy.caustica.compat.dh.DhLodMeshes").getConstructor().newInstance();
            }
            if(source!=null)source.setEnabled(enabled);
        } catch(ReflectiveOperationException|LinkageError|RuntimeException error) {
            failed=true;
            if(source!=null)source.setEnabled(false);
            CausticaMod.LOGGER.warn("[DH RT] Mesh bridge disabled after failure",error);
        }
    }
    public static LodMeshSource.Frame snapshot() {
        return snapshot(LodMeshSource.Demand.empty());
    }
    public static LodMeshSource.Frame snapshot(LodMeshSource.Demand demand) {
        if(source==null||failed)return LodMeshSource.Frame.empty(0);
        try{return source.snapshot(demand);}
        catch(LinkageError|RuntimeException error){failed=true;source.setEnabled(false);CausticaMod.LOGGER.warn("[DH RT] Mesh snapshot failed",error);return LodMeshSource.Frame.empty(0);}
    }
}
