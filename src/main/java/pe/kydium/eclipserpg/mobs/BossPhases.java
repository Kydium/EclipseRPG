package pe.kydium.eclipserpg.mobs;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Keys;
import pe.kydium.eclipserpg.util.Txt;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Fases de los jefes (todos, sin tener que escribir nada): al 66 % y al 33 % de vida el jefe cambia.
 * Al cambiar se protege con CRISTALES que hay que romper, y gana ataques nuevos que se ven venir:
 *  - Fase 2: ZONAS MARCADAS (círculos rojos en el suelo: sal de ahí).
 *  - Fase 3: además, ONDA DE CHOQUE (golpe al suelo: ¡salta!) y va más rápido.
 * En mobs.yml se puede afinar cada jefe:  fases: {mensaje-2: "...", mensaje-3: "...", cristales: 3, desactivar: false}
 */
public final class BossPhases implements Listener {

    private static final class State {
        int phase = 1;
        final Set<UUID> crystals = new HashSet<>();
        long shieldUntil;
        int clock;
        int nextZones = 8, nextWave = 12;
    }

    private final EclipseRPG plugin;
    private final Map<UUID, State> states = new HashMap<>();
    private final Map<UUID, UUID> crystalOwner = new HashMap<>();

    public BossPhases(EclipseRPG plugin) {
        this.plugin = plugin;
    }

    public void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 10L);
    }

    public int phase(Entity boss) {
        State s = states.get(boss.getUniqueId());
        return s == null ? 1 : s.phase;
    }

    public boolean shielded(Entity boss) {
        State s = states.get(boss.getUniqueId());
        return s != null && !s.crystals.isEmpty();
    }

    private MobManager.MobDef def(LivingEntity boss) {
        String id = boss.getPersistentDataContainer().get(Keys.MOB, PersistentDataType.STRING);
        return id == null ? null : plugin.mobs().def(id);
    }

    private boolean enabled(MobManager.MobDef d) {
        return plugin.getConfig().getBoolean("jefes-fases.activo", true) && d != null && !d.phasesOff;
    }

    // ---------------------------------------------------------------- reloj

    private void tick() {
        states.keySet().removeIf(u -> {
            Entity e = Bukkit.getEntity(u);
            if (e == null || e.isDead() || !e.isValid()) {
                State s = states.get(u);
                if (s != null) breakAll(s, false);
                return true;
            }
            return false;
        });
        for (UUID id : plugin.mobs().activeBosses()) {
            Entity ent = Bukkit.getEntity(id);
            if (!(ent instanceof LivingEntity boss) || boss.isDead()) continue;
            MobManager.MobDef d = def(boss);
            if (!enabled(d) || !d.boss) continue;
            State s = states.computeIfAbsent(id, k -> new State());
            List<Player> near = players(boss.getLocation(), 32);
            if (near.isEmpty()) continue;
            double ratio = boss.getHealth() / MobManager.maxHealth(boss);
            if (s.phase == 1 && ratio <= 0.66) enter(boss, d, s, 2);
            else if (s.phase == 2 && ratio <= 0.33) enter(boss, d, s, 3);
            // cristales: rayos hacia el jefe y escudo visible
            if (!s.crystals.isEmpty()) {
                s.crystals.removeIf(c -> {
                    Entity ce = Bukkit.getEntity(c);
                    return ce == null || !ce.isValid();
                });
                if (System.currentTimeMillis() > s.shieldUntil) breakAll(s, true);
                for (UUID c : s.crystals) if (Bukkit.getEntity(c) instanceof EnderCrystal ec) ec.setBeamTarget(boss.getLocation().add(0, -1, 0));
                boss.getWorld().spawnParticle(Particle.END_ROD, boss.getLocation().add(0, boss.getHeight() / 2, 0), 10, boss.getWidth(), boss.getHeight() / 2, boss.getWidth(), 0.01);
                if (s.crystals.isEmpty()) shieldDown(boss, near);
                continue;   // mientras tiene escudo no usa los ataques de fase
            }
            s.clock++;
            int speed = s.phase >= 3 ? 2 : 1;
            if (s.phase >= 2 && (s.nextZones -= speed) <= 0) {
                s.nextZones = 18 + ThreadLocalRandom.current().nextInt(8);
                zones(boss, d, near);
            }
            if (s.phase >= 3 && (s.nextWave -= 1) <= 0) {
                s.nextWave = 22 + ThreadLocalRandom.current().nextInt(8);
                shockwave(boss, near);
            }
        }
    }

    // ---------------------------------------------------------------- cambio de fase

    private void enter(LivingEntity boss, MobManager.MobDef d, State s, int phase) {
        s.phase = phase;
        String msg = phase == 2 ? (d.phaseMsg2 != null ? d.phaseMsg2 : "¡Esto apenas empieza!") : (d.phaseMsg3 != null ? d.phaseMsg3 : "¡Ahora verás de lo que soy capaz!");
        List<Player> near = players(boss.getLocation(), 48);
        for (Player p : near) {
            p.showTitle(Title.title(Txt.mm("<red><bold>FASE " + phase), Txt.mm(d.name + " <gray>— <white>" + msg),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(2200), Duration.ofMillis(500))));
            Txt.sound(p, phase == 3 ? "entity.wither.spawn" : "entity.ender_dragon.growl", 0.8f, phase == 3 ? 0.8f : 1.1f);
        }
        if (plugin.bossModels() != null) plugin.bossModels().phase(boss, d);
        World w = boss.getWorld();
        w.spawnParticle(Particle.EXPLOSION_EMITTER, boss.getLocation().add(0, 1, 0), 1);
        // empuja a todos un poco: momento de respirar
        for (Player p : players(boss.getLocation(), 6)) {
            Vector v = p.getLocation().toVector().subtract(boss.getLocation().toVector()).setY(0);
            if (v.lengthSquared() < 0.01) v = new Vector(1, 0, 0);
            p.setVelocity(v.normalize().multiply(1.3).setY(0.5));
        }
        boss.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 40, 4, false, false));
        if (phase == 3) {
            boss.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 0, false, false));
            var dmg = boss.getAttribute(Attribute.ATTACK_DAMAGE);
            if (dmg != null) dmg.setBaseValue(dmg.getBaseValue() * 1.2);
        }
        int n = d.phaseCrystals > 0 ? d.phaseCrystals : (phase == 2 ? 3 : 4);
        if (near.size() > 1) n += 1;
        spawnCrystals(boss, s, n);
    }

    private void spawnCrystals(LivingEntity boss, State s, int n) {
        World w = boss.getWorld();
        Location c = boss.getLocation();
        for (int i = 0; i < n; i++) {
            double ang = Math.PI * 2 * i / n + ThreadLocalRandom.current().nextDouble(0.4);
            Location at = c.clone().add(Math.cos(ang) * 8, 0, Math.sin(ang) * 8);
            Location spot = plugin.mobs().spawnSpot(at, 2);
            if (spot == null) spot = at;
            spot.add(0, 1.2, 0);
            Entity e = w.spawnEntity(spot, EntityType.END_CRYSTAL);
            if (e instanceof EnderCrystal ec) {
                ec.setShowingBottom(false);
                ec.setBeamTarget(c.clone().add(0, -1, 0));
                ec.setPersistent(false);
                ec.addScoreboardTag("eclipse_cristal");
                s.crystals.add(ec.getUniqueId());
                crystalOwner.put(ec.getUniqueId(), boss.getUniqueId());
                w.spawnParticle(Particle.END_ROD, spot, 30, 0.3, 0.6, 0.3, 0.05);
            }
        }
        s.shieldUntil = System.currentTimeMillis() + 50_000L;
        for (Player p : players(c, 48)) {
            Txt.actionbar(p, "<light_purple>💎 Rompe los <white>" + n + " cristales <light_purple>para quitarle el escudo");
        }
    }

    private void shieldDown(LivingEntity boss, List<Player> near) {
        for (Player p : near) {
            Txt.actionbar(p, "<yellow>✦ ¡Escudo roto! <white>Ataca ahora");
            Txt.sound(p, "block.beacon.deactivate", 1f, 1.2f);
        }
        boss.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 2, false, true));
        boss.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 100, 0, false, true));
    }

    private void breakAll(State s, boolean timeout) {
        for (UUID c : s.crystals) {
            Entity e = Bukkit.getEntity(c);
            if (e != null) {
                e.getWorld().spawnParticle(Particle.FLASH, e.getLocation(), 1, 0, 0, 0, 0, Color.WHITE);
                e.remove();
            }
            crystalOwner.remove(c);
        }
        s.crystals.clear();
    }

    // ---------------------------------------------------------------- ataques que se ven venir

    /** Círculos en el suelo bajo cada jugador; 1,6 s después estallan. */
    private void zones(LivingEntity boss, MobManager.MobDef d, List<Player> near) {
        String element = d.aura == null ? "" : d.aura.toUpperCase();
        Color col = element.contains("SNOW") ? Color.fromRGB(150, 220, 255) : element.contains("SLIME") || element.contains("SPORE") ? Color.fromRGB(80, 200, 60)
                : element.contains("SOUL") || element.contains("PORTAL") || element.contains("WITCH") ? Color.fromRGB(160, 60, 220) : Color.fromRGB(230, 40, 30);
        Particle.DustOptions dust = new Particle.DustOptions(col, 1.6f);
        double dmg = Math.max(6, attack(boss) * 1.1);
        World w = boss.getWorld();
        List<Location> spots = new ArrayList<>();
        for (Player p : near) {
            spots.add(p.getLocation().clone());
            if (ThreadLocalRandom.current().nextBoolean())
                spots.add(p.getLocation().clone().add(ThreadLocalRandom.current().nextDouble(-5, 5), 0, ThreadLocalRandom.current().nextDouble(-5, 5)));
        }
        for (Player p : near) Txt.actionbar(p, "<red>⚠ ¡Sal de los círculos!");
        w.playSound(boss.getLocation(), Sound.ENTITY_EVOKER_PREPARE_ATTACK, 1.2f, 0.7f);
        int[] t = {0};
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            if (!boss.isValid()) { task.cancel(); return; }
            if (t[0]++ < 8) {
                double r = 2.6;
                for (Location c : spots) {
                    for (int k = 0; k < 20; k++) {
                        double ang = Math.PI * 2 * k / 20;
                        w.spawnParticle(Particle.DUST, c.clone().add(Math.cos(ang) * r, 0.15, Math.sin(ang) * r), 1, 0, 0, 0, 0, dust);
                    }
                    if (t[0] > 4) w.spawnParticle(Particle.DUST, c.clone().add(0, 0.15, 0), 8, r * 0.5, 0, r * 0.5, 0, dust);
                }
                return;
            }
            task.cancel();
            for (Location c : spots) {
                w.spawnParticle(Particle.EXPLOSION, c.clone().add(0, 0.6, 0), 2, 0.8, 0.2, 0.8, 0);
                w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.3f);
                for (Player q : players(c, 2.7)) {
                    q.damage(dmg, boss);
                    if (col.getBlue() > 200) q.setFreezeTicks(q.getMaxFreezeTicks() + 60);
                    else if (col.getGreen() > 150) q.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 80, 1));
                    else if (col.getRed() > 200 && col.getBlue() < 100) q.setFireTicks(60);
                    else q.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 60, 0));
                }
            }
        }, 0L, 4L);
    }

    /** Golpe al suelo: un anillo que sale del jefe; si estás en el suelo cerca, te lanza por los aires. */
    private void shockwave(LivingEntity boss, List<Player> near) {
        World w = boss.getWorld();
        Location c = boss.getLocation();
        for (Player p : near) Txt.actionbar(p, "<gold>⚠ ¡SALTA!");
        w.playSound(c, Sound.ENTITY_RAVAGER_ROAR, 1.2f, 0.6f);
        boss.setVelocity(new Vector(0, 0.8, 0));
        double dmg = Math.max(5, attack(boss) * 0.9);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!boss.isValid()) return;
            Location base = boss.getLocation();
            w.playSound(base, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.6f);
            int[] r = {1};
            Set<UUID> hit = new HashSet<>();
            Bukkit.getScheduler().runTaskTimer(plugin, task -> {
                if (r[0] > 9) { task.cancel(); return; }
                for (int k = 0; k < 28; k++) {
                    double ang = Math.PI * 2 * k / 28;
                    Location l = base.clone().add(Math.cos(ang) * r[0], 0.1, Math.sin(ang) * r[0]);
                    w.spawnParticle(Particle.BLOCK, l, 2, 0.1, 0.05, 0.1, 0, l.clone().add(0, -1, 0).getBlock().getBlockData());
                }
                for (Player p : players(base, r[0] + 0.6)) {
                    if (p.getLocation().distance(base) < r[0] - 1.2 || !hit.add(p.getUniqueId())) continue;
                    if (!((org.bukkit.entity.Entity) p).isOnGround()) continue;   // saltó a tiempo
                    p.damage(dmg, boss);
                    Vector v = p.getLocation().toVector().subtract(base.toVector()).setY(0);
                    if (v.lengthSquared() < 0.01) v = new Vector(0, 0, 1);
                    p.setVelocity(v.normalize().multiply(1.2).setY(0.7));
                }
                r[0]++;
            }, 0L, 2L);
        }, 22L);
    }

    private static double attack(LivingEntity boss) {
        var a = boss.getAttribute(Attribute.ATTACK_DAMAGE);
        return a == null ? 8 : a.getValue();
    }

    private List<Player> players(Location loc, double radius) {
        List<Player> out = new ArrayList<>();
        for (Player p : loc.getWorld().getPlayers()) {
            if (p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE || p.isDead()) continue;
            if (p.getLocation().distanceSquared(loc) <= radius * radius) out.add(p);
        }
        return out;
    }

    // ---------------------------------------------------------------- eventos

    /** Con cristales en pie, el jefe no recibe daño. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBossHurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof LivingEntity le) || !shielded(le)) return;
        e.setCancelled(true);
        if (e instanceof EntityDamageByEntityEvent ed) {
            Player p = ed.getDamager() instanceof Player pp ? pp
                    : ed.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Player pp2 ? pp2 : null;
            if (p != null) {
                Txt.actionbar(p, "<light_purple>💎 Tiene escudo: rompe los cristales que brillan");
                Txt.sound(p, "block.amethyst_block.hit", 1f, 0.6f);
            }
        }
    }

    /** Romper un cristal: un golpe o una flecha. Sin explosión. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onCrystalHit(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof EnderCrystal ec) || !ec.getScoreboardTags().contains("eclipse_cristal")) return;
        e.setCancelled(true);
        if (!(e instanceof EntityDamageByEntityEvent)) return;   // el fuego o las explosiones no cuentan
        UUID owner = crystalOwner.remove(ec.getUniqueId());
        Location l = ec.getLocation();
        ec.remove();
        l.getWorld().playSound(l, Sound.BLOCK_GLASS_BREAK, 1.2f, 0.6f);
        l.getWorld().spawnParticle(Particle.END_ROD, l, 40, 0.3, 0.3, 0.3, 0.15);
        State s = owner == null ? null : states.get(owner);
        if (s == null) return;
        s.crystals.remove(ec.getUniqueId());
        for (Player p : players(l, 48))
            Txt.actionbar(p, s.crystals.isEmpty() ? "<yellow>✦ ¡Último cristal!" : "<light_purple>💎 Quedan <white>" + s.crystals.size() + " <light_purple>cristales");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCrystalExplode(EntityExplodeEvent e) {
        if (e.getEntity().getScoreboardTags().contains("eclipse_cristal")) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        State s = states.remove(e.getEntity().getUniqueId());
        if (s != null) breakAll(s, false);
    }

    /** Para la prueba automática. */
    public void forcePhase(LivingEntity boss, int phase) {
        MobManager.MobDef d = def(boss);
        if (d == null) return;
        State s = states.computeIfAbsent(boss.getUniqueId(), k -> new State());
        enter(boss, d, s, phase);
    }
}
