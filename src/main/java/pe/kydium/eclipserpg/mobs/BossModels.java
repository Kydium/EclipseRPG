package pe.kydium.eclipserpg.mobs;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntitySpellCastEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.persistence.PersistentDataType;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Keys;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Modelos 3D animados para los enemigos (mobs.yml &gt; modelo: golem_bronce).
 * <p>
 * Los dibuja el plugin gratuito BetterModel. Es OPCIONAL: si no está instalado, todo sigue igual y el
 * enemigo se ve como el mob normal de su "tipo". Los archivos .bbmodel (Blockbench) van en
 * {@code historias/<historia>/modelos/}; aquí se copian solos a la carpeta de BetterModel.
 * <p>
 * Animaciones que se usan si el modelo las trae (se buscan por nombre):
 * idle, walk, spawn, death (las pone BetterModel), attack (golpe normal), disparo (arco o ballesta), sobrecarga (cambio de fase)
 * y una por habilidad con el nombre del tipo en minúsculas: salto, onda, atraer, escudo, embestida…
 */
public final class BossModels implements Listener {

    /** Lo que se le pide al plugin de modelos. Aparte para que nada falle si no está instalado. */
    public interface Engine {
        boolean has(String model);

        boolean attach(LivingEntity le, String model);

        /** Duración en segundos de una animación, o 0 si el modelo no la trae. */
        double length(String model, String animation);

        boolean play(Entity e, String model, String animation, float speed);

        /** Vuelve a leer los modelos (en segundo plano); al terminar llama a onReloaded. */
        void reload();

        File modelsFolder();

        /** Paquete de recursos que arma BetterModel. */
        File pack();
    }

    /** Carpeta propia dentro de BetterModel/models: lo que hay aquí lo maneja este plugin. */
    private static final String FOLDER = "aventuramaker";

    /** Ticks entre el inicio de la animación y el golpe: el efecto de la habilidad espera a que se vea. */
    private static final Map<String, Integer> IMPACT = Map.of("ONDA", 16, "ATRAER", 25, "FLECHAS", 12, "CADENAS", 12, "INVOCAR", 16,
            "RAYO", 10, "EFECTO", 10, "FUEGO", 10);
    /** Habilidades en las que el jefe se mueve: no se le deja quieto. */
    private static final Set<String> MOVING = Set.of("SALTO", "EMBESTIDA", "TELEPORTE", "CLONES");

    private static final float ATTACK_SPEED = 2f;

    private final EclipseRPG plugin;
    private final NamespacedKey holdKey;
    private Engine engine;
    private final Map<UUID, Long> busyUntil = new HashMap<>();
    private final Map<UUID, Long> holdUntil = new HashMap<>();
    private final Set<String> warned = new TreeSet<>();

    public BossModels(EclipseRPG plugin) {
        this.plugin = plugin;
        this.holdKey = new NamespacedKey(plugin, "modelo_quieto");
    }

    // ---------------------------------------------------------------- arranque

    public void start() {
        if (!Bukkit.getPluginManager().isPluginEnabled("BetterModel")) {
            if (wanted()) plugin.getLogger().info("Modelos 3D: esta historia trae modelos, pero falta el plugin BetterModel. Los enemigos se verán como mobs normales.");
            return;
        }
        try {
            engine = BetterModelEngine.create(plugin, () -> {
                if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, this::onReloaded);
            });
            plugin.getLogger().info("Modelos 3D: conectado con BetterModel.");
            sync();
        } catch (Throwable t) {   // otra versión de BetterModel con clases distintas: seguimos sin modelos
            engine = null;
            plugin.getLogger().warning("Modelos 3D: esta versión de BetterModel no es compatible (" + t + "). Los enemigos se verán como mobs normales.");
        }
    }

    private boolean wanted() {
        for (String id : plugin.mobs().ids()) if (plugin.mobs().def(id).model != null) return true;
        return false;
    }

    public boolean active() {
        return engine != null;
    }

    public Engine engine() {
        return engine;
    }

    /** Paquete de recursos con los modelos, o null si no hay. */
    public File pack() {
        File f = engine == null ? null : engine.pack();
        return f != null && f.isFile() ? f : null;
    }

    /**
     * Deja en BetterModel los modelos de la historia que se está jugando (y quita los de otra).
     * Si algo cambió, le pide que los lea de nuevo.
     */
    public boolean sync() {
        if (engine == null) return false;
        warned.clear();
        Map<String, File> want = new TreeMap<>();
        File[] own = new File(plugin.story().folder(), "modelos").listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".bbmodel"));
        if (own != null) for (File f : own) want.put(f.getName().toLowerCase(Locale.ROOT), f);
        File to = new File(engine.modelsFolder(), FOLDER);
        // si alguien ya puso a mano un modelo con ese nombre en BetterModel/models, se respeta el suyo
        want.keySet().removeIf(n -> new File(engine.modelsFolder(), n).isFile());
        boolean changed = false;
        try {
            File[] have = to.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".bbmodel"));
            if (have != null) for (File f : have) {
                if (want.containsKey(f.getName())) continue;
                Files.delete(f.toPath());
                changed = true;
            }
            for (Map.Entry<String, File> e : want.entrySet()) {
                File dest = new File(to, e.getKey());
                if (dest.isFile() && Files.mismatch(e.getValue().toPath(), dest.toPath()) < 0) continue;
                Files.createDirectories(to.toPath());
                Files.copy(e.getValue().toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
                changed = true;
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Modelos 3D: no se pudieron copiar a BetterModel: " + e.getMessage());
        }
        if (changed) engine.reload();
        return changed;
    }

    /** BetterModel terminó de leer los modelos: se manda el paquete nuevo y se viste a los que ya estaban vivos. */
    private void onReloaded() {
        if (engine == null) return;
        var rp = plugin.resourcePack();
        if (rp != null) {
            String before = String.valueOf(rp.extras().modelPack());
            rp.extras().scanModels();
            if (!before.equals(String.valueOf(rp.extras().modelPack())))
                for (Player p : Bukkit.getOnlinePlayers()) rp.send(p);
        }
        for (World w : Bukkit.getWorlds())
            for (LivingEntity le : w.getLivingEntities()) {
                MobManager.MobDef d = def(le);
                if (d != null && d.model != null && !le.isDead()) attach(le, d);
            }
    }

    // ---------------------------------------------------------------- uso

    private MobManager.MobDef def(Entity e) {
        String id = e.getPersistentDataContainer().get(Keys.MOB, PersistentDataType.STRING);
        return id == null ? null : plugin.mobs().def(id);
    }

    /** Marca de un clon: con ella se sabe de qué jefe copia el aspecto. */
    static final String CLONE_OF = "eclipse_clon_de:";

    /** Como def(), pero un clon cuenta como el jefe al que imita. */
    private MobManager.MobDef look(Entity e) {
        MobManager.MobDef d = def(e);
        if (d != null) return d;
        for (String t : e.getScoreboardTags()) if (t.startsWith(CLONE_OF)) return plugin.mobs().def(t.substring(CLONE_OF.length()));
        return null;
    }

    public boolean attach(LivingEntity le, MobManager.MobDef d) {
        if (engine == null || d == null || d.model == null) return false;
        try {
            if (engine.attach(le, d.model)) return true;
            if (warned.add(d.model)) plugin.getLogger().warning("Modelos 3D: " + d.id + " pide el modelo \"" + d.model
                    + "\" y BetterModel no lo tiene (¿está en historias/" + plugin.story().id() + "/modelos/" + d.model + ".bbmodel?)");
        } catch (Throwable t) {
            if (warned.add(d.model + "!")) plugin.getLogger().warning("Modelos 3D: no se pudo poner \"" + d.model + "\": " + t);
        }
        return false;
    }

    /** Reproduce una animación. hold = el enemigo no camina mientras dura. */
    private boolean play(LivingEntity le, MobManager.MobDef d, String animation, float speed, boolean hold) {
        if (engine == null || d == null || d.model == null) return false;
        try {
            double sec = engine.length(d.model, animation);
            if (sec <= 0 || !engine.play(le, d.model, animation, speed)) return false;
            int ticks = (int) Math.ceil(sec * 20 / speed);
            busyUntil.put(le.getUniqueId(), System.currentTimeMillis() + ticks * 50L);
            if (hold) hold(le, ticks);
            return true;
        } catch (Throwable t) {
            if (warned.add(d.model + "/" + animation)) plugin.getLogger().warning("Modelos 3D: falló la animación " + animation + " de " + d.model + ": " + t);
            return false;
        }
    }

    /**
     * El jefe usa una habilidad: pone su animación si el modelo la trae.
     * @return ticks que hay que esperar para que el efecto coincida con el golpe (0 = ya)
     */
    public int cast(LivingEntity boss, MobManager.MobDef d, String ability) {
        String anim = ability.toLowerCase(Locale.ROOT);
        if (!play(boss, d, anim, 1f, !MOVING.contains(ability))) return 0;
        int wait = IMPACT.getOrDefault(ability, 0);
        return wait < engine.length(d.model, anim) * 20 ? wait : 0;
    }

    /** Cambio de fase. */
    public void phase(LivingEntity boss, MobManager.MobDef d) {
        play(boss, d, "sobrecarga", 1f, true);
    }

    private void hold(LivingEntity le, int ticks) {
        AttributeInstance sp = le.getAttribute(Attribute.MOVEMENT_SPEED);
        if (sp == null) return;
        UUID id = le.getUniqueId();
        long until = System.currentTimeMillis() + ticks * 50L;
        holdUntil.put(id, until);
        sp.removeModifier(holdKey);
        sp.addTransientModifier(new AttributeModifier(holdKey, -1, AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.ANY));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Long u = holdUntil.get(id);
            if (u != null && u > until) return;   // otra animación lo sigue sosteniendo
            holdUntil.remove(id);
            sp.removeModifier(holdKey);
        }, ticks);
    }

    /** Golpe normal cuerpo a cuerpo. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (engine == null || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK || !(e.getDamager() instanceof LivingEntity le)) return;
        MobManager.MobDef d = look(le);
        if (d == null || d.model == null) return;
        if (busyUntil.getOrDefault(le.getUniqueId(), 0L) > System.currentTimeMillis()) return;   // no corta otra animación
        if (le.getWorld() != e.getEntity().getWorld() || le.getLocation().distanceSquared(e.getEntity().getLocation()) > 36) return;
        play(le, d, "attack", ATTACK_SPEED, false);
    }

    /** Disparo con arco o ballesta (el jefe y sus clones: si solo se animara él, se sabría cuál es). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (engine == null) return;
        LivingEntity le = e.getEntity();
        MobManager.MobDef d = look(le);
        if (d == null || d.model == null) return;
        if (busyUntil.getOrDefault(le.getUniqueId(), 0L) > System.currentTimeMillis()) return;
        if (!play(le, d, "disparo", 1f, false)) play(le, d, "attack", ATTACK_SPEED, false);
    }

    /** Hechizos propios del mob (los colmillos del invocador): si no, saldrían sin ningún gesto. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpell(EntitySpellCastEvent e) {
        if (engine == null || !(e.getEntity() instanceof LivingEntity le)) return;
        MobManager.MobDef d = look(le);
        if (d == null || d.model == null) return;
        if (busyUntil.getOrDefault(le.getUniqueId(), 0L) > System.currentTimeMillis()) return;
        play(le, d, "attack", ATTACK_SPEED, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        busyUntil.remove(e.getEntity().getUniqueId());
        holdUntil.remove(e.getEntity().getUniqueId());
    }
}
