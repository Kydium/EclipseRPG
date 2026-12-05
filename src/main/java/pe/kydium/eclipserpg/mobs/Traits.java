package pe.kydium.eclipserpg.mobs;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Keys;
import pe.kydium.eclipserpg.util.Txt;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Rasgos de los enemigos: así dos zombis no son iguales. Un enemigo puede salir Veloz, Vampírico,
 * Explosivo, Invocador… y a veces sale un ÉLITE con nombre propio y 2 o 3 rasgos (mejor botín).
 * config.yml &gt; rasgos
 */
public final class Traits implements Listener {

    /** Cada rasgo: id, nombre (masc./fem.), color y partícula que lo delata. */
    public enum Trait {
        VELOZ("Veloz", "Veloz", "aqua", Particle.CLOUD),
        VAMPIRICO("Vampírico", "Vampírica", "dark_red", Particle.DAMAGE_INDICATOR),
        EXPLOSIVO("Explosivo", "Explosiva", "red", Particle.SMOKE),
        INVOCADOR("Invocador", "Invocadora", "dark_purple", Particle.WITCH),
        ESCUDADO("Escudado", "Escudada", "blue", Particle.ENCHANT),
        VENENOSO("Venenoso", "Venenosa", "dark_green", Particle.ITEM_SLIME),
        GELIDO("Gélido", "Gélida", "aqua", Particle.SNOWFLAKE),
        IGNEO("Ígneo", "Ígnea", "gold", Particle.FLAME),
        TELEPORTADOR("Errante", "Errante", "light_purple", Particle.PORTAL),
        ESPINOSO("Espinoso", "Espinosa", "green", Particle.CRIT),
        FURIOSO("Furioso", "Furiosa", "red", Particle.ANGRY_VILLAGER),
        GIGANTE("Gigante", "Gigante", "gold", Particle.CRIT),
        SOMBRIO("Sombrío", "Sombría", "dark_gray", Particle.SQUID_INK),
        REGENERADOR("Regenerador", "Regeneradora", "light_purple", Particle.HEART),
        SALTARIN("Saltarín", "Saltarina", "yellow", Particle.POOF),
        MAGNETICO("Magnético", "Magnética", "gray", Particle.REVERSE_PORTAL);

        public final String male, female, color;
        public final Particle particle;

        Trait(String male, String female, String color, Particle particle) {
            this.male = male;
            this.female = female;
            this.color = color;
            this.particle = particle;
        }

        public String word(boolean fem) { return fem ? female : male; }

        public static Trait of(String s) {
            try {
                return valueOf(s.toUpperCase(Locale.ROOT));
            } catch (Exception e) {
                return null;
            }
        }
    }

    private static final String[] ELITE_NAMES = {"Gorgo", "Mordra", "Skaal", "Vesk", "Ulmar", "Grisa", "Torvak", "Nhalia", "Brakka", "Ossian",
            "Zerev", "Kalda", "Murgh", "Ysolde", "Drask", "Fenwa", "Ruk", "Velka", "Horn", "Sabra", "Tarrok", "Ilse la Gris", "Quorr", "Ebba"};
    private static final String[] ELITE_TITLES = {"el Hambriento", "el Despellejador", "la Sombra", "el Insomne", "Dientes Rotos", "el Que No Cae",
            "Tres Cicatrices", "el Profanador", "la Viuda", "el Coleccionista de Cráneos", "el Último", "Ojos de Ceniza", "el Tozudo",
            "Rompehuesos", "el Paciente", "la Risa del Pozo", "el Olvidado", "Mil Picaduras"};

    /** Rasgos que no tienen sentido para algunos mobs. */
    private static final Set<EntityType> NO_TRAITS = EnumSet.of(EntityType.CREEPER, EntityType.ENDER_DRAGON, EntityType.WITHER,
            EntityType.WARDEN, EntityType.ELDER_GUARDIAN, EntityType.GHAST, EntityType.SHULKER, EntityType.ENDERMITE, EntityType.SILVERFISH);

    private final EclipseRPG plugin;
    private final NamespacedKey key, shieldKey;
    private final Map<UUID, Long> tracked = new HashMap<>();      // mob con rasgos → último golpe recibido (ms)
    private final Map<UUID, Integer> minions = new HashMap<>();
    private int tick;

    public Traits(EclipseRPG plugin) {
        this.plugin = plugin;
        this.key = Keys.k("rasgos");
        this.shieldKey = Keys.k("escudo");
    }

    public void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 10L);
    }

    // ---------------------------------------------------------------- dar rasgos

    public List<Trait> of(Entity e) {
        List<Trait> out = new ArrayList<>();
        if (!(e instanceof LivingEntity le)) return out;
        String s = le.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (s == null || s.isEmpty()) return out;
        for (String p : s.split(",")) {
            Trait t = Trait.of(p);
            if (t != null) out.add(t);
        }
        return out;
    }

    public boolean has(Entity e, Trait t) {
        return of(e).contains(t);
    }

    public boolean isElite(Entity e) {
        return e.getScoreboardTags().contains("eclipse_elite");
    }

    private boolean testMode() {
        return Boolean.getBoolean("eclipse.prueba");
    }

    /** Tira los dados: nada, un rasgo, o élite. Lo llaman los spawns del plugin y los naturales. */
    public void roll(LivingEntity le, boolean storyMob) {
        if (testMode() || !plugin.getConfig().getBoolean("rasgos.activo", true)) return;
        if (NO_TRAITS.contains(le.getType()) || plugin.mobs().isBoss(le)) return;
        var c = plugin.getConfig();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (r.nextDouble() < c.getDouble("rasgos.probabilidad-elite", 0.035)) {
            makeElite(le, 2 + r.nextInt(2));
            return;
        }
        if (r.nextDouble() < c.getDouble(storyMob ? "rasgos.probabilidad-historia" : "rasgos.probabilidad", 0.22)) {
            give(le, List.of(random(le, List.of())));
        }
    }

    private Trait random(LivingEntity le, List<Trait> not) {
        List<Trait> pool = new ArrayList<>(List.of(Trait.values()));
        pool.removeAll(not);
        if (le.getType() == EntityType.SKELETON || le.getType() == EntityType.STRAY || le.getType() == EntityType.BOGGED
                || le.getType() == EntityType.PILLAGER || le.getType() == EntityType.BLAZE) {
            pool.remove(Trait.VAMPIRICO);   // pegan de lejos
            pool.remove(Trait.SALTARIN);
        }
        if (le.getType() == EntityType.SLIME || le.getType() == EntityType.MAGMA_CUBE) pool.remove(Trait.INVOCADOR);
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    /** Pone estos rasgos (y su nombre) al mob. */
    public void give(LivingEntity le, List<Trait> traits) {
        if (traits.isEmpty()) return;
        List<Trait> all = new ArrayList<>(of(le));
        for (Trait t : traits) if (!all.contains(t)) all.add(t);
        List<String> ids = new ArrayList<>();
        for (Trait t : all) ids.add(t.name());
        le.getPersistentDataContainer().set(key, PersistentDataType.STRING, String.join(",", ids));
        for (Trait t : traits) applyStatic(le, t);
        tracked.put(le.getUniqueId(), 0L);
        if (!isElite(le)) rename(le, all);
    }

    private void applyStatic(LivingEntity le, Trait t) {
        switch (t) {
            case VELOZ -> mult(le, Attribute.MOVEMENT_SPEED, 1.4);
            case GIGANTE -> {
                mult(le, Attribute.SCALE, 1.45);
                mult(le, Attribute.MAX_HEALTH, 1.7);
                mult(le, Attribute.ATTACK_DAMAGE, 1.3);
                mult(le, Attribute.MOVEMENT_SPEED, 0.9);
                mult(le, Attribute.KNOCKBACK_RESISTANCE, 1);
                AttributeInstance kb = le.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
                if (kb != null) kb.setBaseValue(Math.max(kb.getBaseValue(), 0.6));
                le.setHealth(MobManager.maxHealth(le));
            }
            case IGNEO -> le.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, PotionEffect.INFINITE_DURATION, 0, false, false));
            case ESCUDADO -> le.getPersistentDataContainer().set(shieldKey, PersistentDataType.DOUBLE, MobManager.maxHealth(le) * 0.5);
            default -> { }
        }
    }

    private static void mult(LivingEntity le, Attribute a, double m) {
        AttributeInstance ai = le.getAttribute(a);
        if (ai != null) ai.setBaseValue(ai.getBaseValue() * m);
    }

    private void rename(LivingEntity le, List<Trait> all) {
        Component cur = le.customName();
        String base = cur == null ? plugin.mobs().baseName(le) : Txt.plain(cur);
        // quitar adjetivos de rasgos que ya tuviera
        for (Trait t : Trait.values()) base = base.replace(" " + t.male, "").replace(" " + t.female, "");
        String colorPrefix = cur == null ? "<white>" : "";
        String raw = cur == null ? colorPrefix + base : Txt.toMini(cur);
        for (Trait t : Trait.values()) raw = raw.replace(" " + t.male, "").replace(" " + t.female, "");
        boolean fem = base.split(" ")[base.startsWith("☩") || base.startsWith("☠") ? Math.min(1, base.split(" ").length - 1) : 0].endsWith("a");
        StringBuilder sb = new StringBuilder(raw);
        for (Trait t : all) sb.append(" <").append(t.color).append(">").append(t.word(fem));
        le.customName(Txt.mm(sb.toString()));
    }

    /** Élite: nombre propio, 2-3 rasgos, más vida y daño, brilla, y suelta botín de élite. */
    public void makeElite(LivingEntity le, int n) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (!le.getPersistentDataContainer().has(Keys.MOB, PersistentDataType.STRING)) {
            // para que pague como enemigo del plugin (soles, esencias, corazón)
            Player near = null;
            for (Player p : le.getWorld().getPlayers()) if (near == null || p.getLocation().distanceSquared(le.getLocation()) < near.getLocation().distanceSquared(le.getLocation())) near = p;
            plugin.mobs().corrupt(le, near == null ? 2 : plugin.levels().tier(near));
        }
        le.addScoreboardTag("eclipse_elite");
        List<Trait> ts = new ArrayList<>();
        for (int i = 0; i < n; i++) ts.add(random(le, ts));
        give(le, ts);
        mult(le, Attribute.MAX_HEALTH, 2.5);
        mult(le, Attribute.ATTACK_DAMAGE, 1.35);
        le.setHealth(MobManager.maxHealth(le));
        String who = ELITE_NAMES[r.nextInt(ELITE_NAMES.length)] + " " + ELITE_TITLES[r.nextInt(ELITE_TITLES.length)];
        StringBuilder tags = new StringBuilder();
        for (Trait t : of(le)) tags.append(tags.isEmpty() ? "" : " <dark_gray>·</dark_gray> ").append("<").append(t.color).append(">").append(t.male);
        le.customName(Txt.mm("<gold><bold>★ " + who + "</bold> <gray>(" + plugin.mobs().baseName(le) + ") " + tags));
        le.setCustomNameVisible(true);
        le.setGlowing(true);
        le.setRemoveWhenFarAway(false);
        for (Player p : le.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(le.getLocation()) < 40 * 40) {
                Txt.actionbar(p, "<gold>★ Un élite anda cerca: <white>" + who);
                Txt.sound(p, "entity.elder_guardian.curse", 0.4f, 1.4f);
            }
        }
    }

    // ---------------------------------------------------------------- spawns naturales

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        var why = e.getSpawnReason();
        if (why != CreatureSpawnEvent.SpawnReason.NATURAL && why != CreatureSpawnEvent.SpawnReason.SPAWNER_EGG
                && why != CreatureSpawnEvent.SpawnReason.REINFORCEMENTS && why != CreatureSpawnEvent.SpawnReason.PATROL) return;
        if (!(e.getEntity() instanceof Enemy) || why == CreatureSpawnEvent.SpawnReason.SPAWNER_EGG && !e.getEntity().getWorld().getPlayers().isEmpty() && false) return;
        LivingEntity le = e.getEntity();
        // solo cerca de jugadores (no gastar en mobs que nadie verá)
        boolean near = false;
        for (Player p : le.getWorld().getPlayers()) if (p.getLocation().distanceSquared(le.getLocation()) < 72 * 72) { near = true; break; }
        if (!near) return;
        Bukkit.getScheduler().runTask(plugin, () -> { if (le.isValid()) roll(le, false); });
    }

    // ---------------------------------------------------------------- en combate

    private LivingEntity attackerOf(Entity damager) {
        if (damager instanceof LivingEntity l) return l;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof LivingEntity l) return l;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        // el mob con rasgos pega
        LivingEntity atk = attackerOf(e.getDamager());
        if (atk != null && e.getEntity() instanceof LivingEntity victim && !(atk instanceof Player)) {
            for (Trait t : of(atk)) {
                switch (t) {
                    case VAMPIRICO -> {
                        atk.setHealth(Math.min(MobManager.maxHealth(atk), atk.getHealth() + e.getDamage() * 0.5));
                        atk.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, atk.getLocation().add(0, 1, 0), 4, 0.3, 0.4, 0.3, 0);
                    }
                    case VENENOSO -> victim.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 80, 0));
                    case GELIDO -> {
                        victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1));
                        victim.setFreezeTicks(Math.min(victim.getMaxFreezeTicks() + 40, victim.getFreezeTicks() + 80));
                    }
                    case IGNEO -> victim.setFireTicks(Math.max(victim.getFireTicks(), 60));
                    case SOMBRIO -> victim.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0));
                    default -> { }
                }
            }
        }
        // al mob con rasgos le pegan
        if (!(e.getEntity() instanceof LivingEntity me) || !tracked.containsKey(me.getUniqueId())) return;
        tracked.put(me.getUniqueId(), System.currentTimeMillis());
        List<Trait> ts = of(me);
        if (ts.contains(Trait.ESCUDADO)) {
            Double sh = me.getPersistentDataContainer().get(shieldKey, PersistentDataType.DOUBLE);
            if (sh != null && sh > 0) {
                double absorbed = Math.min(sh, e.getDamage() * 0.75);
                e.setDamage(e.getDamage() - absorbed);
                sh -= absorbed;
                me.getPersistentDataContainer().set(shieldKey, PersistentDataType.DOUBLE, sh);
                me.getWorld().spawnParticle(Particle.ENCHANT, me.getLocation().add(0, 1, 0), 12, 0.4, 0.6, 0.4, 0.5);
                if (sh <= 0) {
                    me.getWorld().playSound(me.getLocation(), Sound.BLOCK_GLASS_BREAK, 1f, 0.8f);
                    me.getWorld().spawnParticle(Particle.BLOCK, me.getLocation().add(0, 1, 0), 30, 0.4, 0.6, 0.4,
                            org.bukkit.Material.LIGHT_BLUE_STAINED_GLASS.createBlockData());
                    if (atk instanceof Player p) Txt.actionbar(p, "<aqua>¡Rompiste su escudo!");
                } else me.getWorld().playSound(me.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.7f, 1.2f);
            }
        }
        if (ts.contains(Trait.ESPINOSO) && atk != null && e.getDamager() instanceof LivingEntity && !(atk.equals(me))
                && !pe.kydium.eclipserpg.items.Powers.isReflected(e)) {
            double back = Math.min(8, e.getDamage() * 0.25);
            pe.kydium.eclipserpg.items.Powers.reflecting = true;
            try {
                atk.damage(back, me);
            } finally {
                pe.kydium.eclipserpg.items.Powers.reflecting = false;
            }
        }
        if (ts.contains(Trait.FURIOSO) && !me.getScoreboardTags().contains("eclipse_furia")) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!me.isValid() || me.getHealth() > MobManager.maxHealth(me) * 0.4) return;
                me.addScoreboardTag("eclipse_furia");
                me.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, PotionEffect.INFINITE_DURATION, 1, false, true));
                me.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 1, false, true));
                me.getWorld().playSound(me.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.8f, 1.4f);
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        LivingEntity le = e.getEntity();
        if (!tracked.containsKey(le.getUniqueId())) return;
        tracked.remove(le.getUniqueId());
        minions.remove(le.getUniqueId());
        if (has(le, Trait.EXPLOSIVO)) {
            Location at = le.getLocation();
            at.getWorld().playSound(at, Sound.ENTITY_CREEPER_PRIMED, 1f, 0.8f);
            for (int i = 0; i < 3; i++) {
                int d = i;
                Bukkit.getScheduler().runTaskLater(plugin, () -> at.getWorld().spawnParticle(Particle.FLAME, at.clone().add(0, 0.5, 0), 20 + d * 10, 1.2, 0.3, 1.2, 0.02), i * 8L);
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> at.getWorld().createExplosion(at, 2.6f, false, false), 30L);
        }
        if (isElite(le)) {
            Player k = le.getKiller();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            // botín de élite: un objeto especial al azar de la tienda o un fragmento
            String[] loot = {"fragmento_mejora", "fragmento_mejora", "fragmento_mejora_superior"};
            var it = plugin.items().create(loot[r.nextInt(loot.length)], 1);
            if (it != null) e.getDrops().add(it);
            if (k != null) Bukkit.broadcast(Txt.mm("<gold>★ " + k.getName() + " <gray>derrotó a <gold>" + Txt.plain(le.customName()).replaceAll(" \\(.*", "")));
        }
    }

    // ---------------------------------------------------------------- cada medio segundo

    private void tick() {
        tick++;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (UUID id : new ArrayList<>(tracked.keySet())) {
            Entity ent = Bukkit.getEntity(id);
            if (!(ent instanceof LivingEntity le) || !le.isValid()) {
                if (ent == null || !ent.isValid()) tracked.remove(id);
                continue;
            }
            List<Trait> ts = of(le);
            // partículas: se nota que es especial (y de qué)
            if (tick % 2 == 0) for (Trait t : ts) le.getWorld().spawnParticle(t.particle, le.getLocation().add(0, le.getHeight() * 0.6, 0), 2, 0.3, 0.4, 0.3, 0.01);
            LivingEntity target = le instanceof Mob m ? m.getTarget() : null;
            for (Trait t : ts) {
                switch (t) {
                    case REGENERADOR -> {
                        if (tick % 2 == 0 && System.currentTimeMillis() - tracked.getOrDefault(id, 0L) > 4000)
                            le.setHealth(Math.min(MobManager.maxHealth(le), le.getHealth() + MobManager.maxHealth(le) * 0.03));
                    }
                    case INVOCADOR -> {
                        if (target != null && tick % 24 == 0 && minions.getOrDefault(id, 0) < 4) summon(le);
                    }
                    case TELEPORTADOR -> {
                        if (target != null && tick % 14 == 0 && target.getLocation().distanceSquared(le.getLocation()) > 36 && r.nextBoolean()) blink(le, target);
                    }
                    case SALTARIN -> {
                        if (target != null && tick % 10 == 0 && le.isOnGround()) {
                            double d = target.getLocation().distance(le.getLocation());
                            if (d > 3 && d < 14) {
                                Vector v = target.getLocation().toVector().subtract(le.getLocation().toVector()).normalize().multiply(Math.min(1.4, d * 0.12)).setY(0.55);
                                le.setVelocity(v);
                                le.getWorld().playSound(le.getLocation(), Sound.ENTITY_GOAT_LONG_JUMP, 0.8f, 1f);
                            }
                        }
                    }
                    case MAGNETICO -> {
                        if (target instanceof Player p && tick % 16 == 0) {
                            double d = p.getLocation().distance(le.getLocation());
                            if (d > 4 && d < 14) {
                                Vector v = le.getLocation().toVector().subtract(p.getLocation().toVector()).normalize().multiply(0.9).setY(0.25);
                                p.setVelocity(v);
                                p.getWorld().spawnParticle(Particle.REVERSE_PORTAL, p.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.05);
                                Txt.actionbar(p, "<gray>¡Te jala hacia él!");
                            }
                        }
                    }
                    default -> { }
                }
            }
        }
    }

    private void summon(LivingEntity le) {
        EntityType type = switch (le.getType()) {
            case SKELETON, STRAY, BOGGED, WITHER_SKELETON -> EntityType.SKELETON;
            case SPIDER, CAVE_SPIDER -> EntityType.CAVE_SPIDER;
            case EVOKER, WITCH, ILLUSIONER, PILLAGER, VINDICATOR -> EntityType.VEX;
            case BLAZE, MAGMA_CUBE -> EntityType.MAGMA_CUBE;
            case DROWNED -> EntityType.DROWNED;
            case HUSK -> EntityType.HUSK;
            default -> EntityType.ZOMBIE;
        };
        Location at = le.getLocation();
        at.getWorld().playSound(at, Sound.ENTITY_EVOKER_PREPARE_SUMMON, 0.8f, 1.2f);
        for (int i = 0; i < 2; i++) {
            Location l = plugin.mobs().spawnSpot(at, 3);
            if (l == null) l = at;
            at.getWorld().spawnParticle(Particle.WITCH, l.clone().add(0, 0.5, 0), 20, 0.3, 0.5, 0.3, 0);
            Entity m = at.getWorld().spawnEntity(l, type);
            if (m instanceof LivingEntity ml) {
                if (ml instanceof org.bukkit.entity.Ageable ag) ag.setBaby();
                if (ml instanceof org.bukkit.entity.Slime sl) sl.setSize(1);
                AttributeInstance hp = ml.getAttribute(Attribute.MAX_HEALTH);
                if (hp != null) { hp.setBaseValue(Math.max(4, hp.getBaseValue() * 0.5)); ml.setHealth(hp.getBaseValue()); }
                ml.customName(Txt.mm("<dark_purple>Esbirro"));
                ml.setRemoveWhenFarAway(true);
                if (ml instanceof Mob mm && le instanceof Mob boss && boss.getTarget() != null) mm.setTarget(boss.getTarget());
                ml.getPersistentDataContainer().set(Keys.MOB, PersistentDataType.STRING, "esbirro");
            }
        }
        minions.merge(le.getUniqueId(), 2, Integer::sum);
    }

    private void blink(LivingEntity le, LivingEntity target) {
        Vector back = target.getLocation().getDirection().setY(0).normalize().multiply(-2.5);
        Location to = target.getLocation().clone().add(back);
        to.setY(to.getWorld().getHighestBlockYAt(to) + 1);
        if (Math.abs(to.getY() - target.getLocation().getY()) > 4) return;
        le.getWorld().spawnParticle(Particle.PORTAL, le.getLocation().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.4);
        le.teleport(to.setDirection(target.getLocation().toVector().subtract(to.toVector())));
        le.getWorld().spawnParticle(Particle.PORTAL, to.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.4);
        le.getWorld().playSound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.1f);
    }
}
