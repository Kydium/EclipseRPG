package pe.kydium.eclipserpg.mobs;

import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.BetterModelPlatform;
import kr.toxicity.model.api.animation.AnimationIterator;
import kr.toxicity.model.api.animation.AnimationModifier;
import kr.toxicity.model.api.bukkit.BetterModelBukkit;
import kr.toxicity.model.api.bukkit.platform.BukkitAdapter;
import kr.toxicity.model.api.event.PluginEndReloadEvent;
import kr.toxicity.model.api.tracker.EntityTracker;
import kr.toxicity.model.api.tracker.ModelScaler;
import kr.toxicity.model.api.tracker.TrackerModifier;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.plugin.Plugin;

import java.io.File;

/** Única clase que toca BetterModel. Solo se carga si ese plugin está instalado (ver BossModels). */
final class BetterModelEngine implements BossModels.Engine {

    private final Plugin plugin;

    private BetterModelEngine(Plugin plugin) {
        this.plugin = plugin;
    }

    static BossModels.Engine create(Plugin plugin, Runnable reloaded) {
        BetterModelBukkit.platform().eventBus().subscribe(plugin, PluginEndReloadEvent.class, e -> {
            if (e.result() instanceof BetterModelPlatform.ReloadResult.Success) reloaded.run();
        });
        return new BetterModelEngine(plugin);
    }

    @Override
    public boolean has(String model) {
        return BetterModel.modelOrNull(model) != null;
    }

    @Override
    public boolean attach(LivingEntity le, String model) {
        var renderer = BetterModel.modelOrNull(model);
        if (renderer == null) return false;
        // el tamaño del modelo sigue a "escala:" (atributo SCALE); por defecto BetterModel no lo hace
        renderer.getOrCreate(BukkitAdapter.adapt((Entity) le), TrackerModifier.DEFAULT, t -> t.scaler(ModelScaler.entity()));
        return true;
    }

    private static EntityTracker tracker(Entity e, String model) {
        var reg = BetterModel.registryOrNull(e.getUniqueId());
        return reg == null ? null : reg.tracker(model);
    }

    @Override
    public double length(String model, String animation) {
        var renderer = BetterModel.modelOrNull(model);
        if (renderer == null) return 0;
        var a = renderer.animations().get(animation);
        return a == null ? 0 : a.length();
    }

    @Override
    public boolean play(Entity e, String model, String animation, float speed) {
        EntityTracker t = tracker(e, model);
        if (t == null) return false;
        return t.animate(animation, AnimationModifier.builder().start(2).end(4).speed(speed)
                .type(AnimationIterator.Type.PLAY_ONCE).build());
    }

    @Override
    public void reload() {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            var r = BetterModel.platform().reload();
            if (r instanceof BetterModelPlatform.ReloadResult.OnReload && plugin.isEnabled())
                Bukkit.getScheduler().runTaskLater(plugin, this::reload, 40L);   // ya estaba leyendo: se intenta luego
            else if (r instanceof BetterModelPlatform.ReloadResult.Failure f)
                plugin.getLogger().warning("Modelos 3D: BetterModel no pudo leer los modelos: " + f.throwable());
        });
    }

    @Override
    public File modelsFolder() {
        return new File(BetterModel.platform().dataFolder(), "models");
    }

    @Override
    public File pack() {
        return new File(BetterModel.platform().dataFolder().getParentFile(),
                BetterModel.config().buildFolderLocation() + ".zip");
    }
}
