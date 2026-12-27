package dev.comfyfluffy.caustica.compat.sodium;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** The empty-task contract is internal to this Sodium build. The menu uses its public API independently. */
public final class SodiumMixinPlugin implements IMixinConfigPlugin {
    @Override public boolean shouldApplyMixin(String target, String mixin) {
        return Boolean.parseBoolean(System.getProperty("caustica.sodium.skipRaster", "true"))
                && FabricLoader.getInstance().getModContainer("sodium")
                        .map(mod -> mod.getMetadata().getVersion().getFriendlyString())
                        .filter("0.9.4+mc26.3"::equals).isPresent();
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> mine, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
