package pe.kydium.eclipserpg.quests;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.data.PlayerData;
import pe.kydium.eclipserpg.util.Txt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Misiones que se JUEGAN, no solo "ve y trae":
 * <ul>
 *   <li><b>escolta a X [hasta la ciudad Y]</b>: alguien te sigue; por el camino hay emboscadas. Si muere, se repite.</li>
 *   <li><b>persigue al ladrón</b>: huye rápido y se cansa a ratos; alcánzalo y recupera lo robado.</li>
 *   <li><b>infíltrate en el campamento</b>: guardias con linterna giran; si te ven mucho rato, alarma. Roba el cofre sin que te vean.</li>
 *   <li><b>resuelve el mecanismo</b>: un santuario con 4 pilares de colores que se encienden en orden; repítelo (3 rondas).</li>
 *   <li><b>investiga</b> (con sospechosos/culpable/pistas): encuentra las pistas por la aldea y acusa al culpable.</li>
 *   <li><b>carrera de N puntos</b>: anillos de luz uno tras otro; llega a cada uno antes de que se acabe el tiempo.</li>
 * </ul>
 * Cada actividad se arma sola cuando hace falta (al aceptar, al volver a entrar, tras fallar).
 */
public final class QuestActivities implements Listener {

    private static final Set<Quest.Type> TYPES = Set.of(Quest.Type.ESCOLTA, Quest.Type.PERSEGUIR, Quest.Type.SIGILO,
            Quest.Type.SECUENCIA, Quest.Type.INVESTIGAR, Quest.Type.CARRERA);

    /** Lo que está pasando ahora para un jugador. */
    private static final class Act {
        Quest.Type type;
        String quest;
        Location dest;
        final List<UUID> ents = new ArrayList<>();
        BossBar bar;
        int clock, nextAmbush = 50;
        int cooldown;               // ticks de espera antes de rearmar (tras fallar)
        // sigilo
        double suspicion;
        boolean alarm;
        Location chest;
        // secuencia
        final List<Location> pillars = new ArrayList<>();
        Location bell;
        final List<Integer> seq = new ArrayList<>();
        int round = 0, input = 0;
        boolean showing;
        // investigar
        final Set<Integer> found = new HashSet<>();
        long accuseWait;
        // carrera
        final List<Location> points = new ArrayList<>();
        int point, secs;
    }

    private static final Material[] PILLARS = {Material.RED_CONCRETE, Material.BLUE_CONCRETE, Material.YELLOW_CONCRETE, Material.LIME_CONCRETE};
    private static final String[] PILLAR_NAMES = {"<red>rojo", "<blue>azul", "<yellow>amarillo", "<green>verde"};
    private static final float[] PITCH = {0.6f, 0.8f, 1.0f, 1.3f};

    private final EclipseRPG plugin;
    private final QuestManager qm;
    private final Map<UUID, Act> acts = new HashMap<>();
    private final Map<UUID, UUID> owner = new HashMap<>();   // entidad de una actividad → jugador

    QuestActivities(EclipseRPG plugin, QuestManager qm) {
        this.plugin = plugin;
        this.qm = qm;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 10L);
    }

    // ---------------------------------------------------------------- utilidades

    private int objIndex(Player p, Quest q, Quest.Type t) {
        for (int i = 0; i < q.objectives.size(); i++)
            if (q.objectives.get(i).type == t && qm.progressOf(p, q, i) < q.objectives.get(i).amount) return i;
        return -1;
    }

    private Quest.Objective pending(Player p, Quest q) {
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            if (TYPES.contains(o.type) && qm.progressOf(p, q, i) < o.amount) return o;
        }
        return null;
    }

    /** Punto para el HUD (punto dorado / barra de localización). */
    public Location target(Player p) {
        Act a = acts.get(p.getUniqueId());
        if (a == null) return null;
        return switch (a.type) {
            case ESCOLTA, SIGILO -> a.dest;
            case PERSEGUIR -> a.ents.isEmpty() || Bukkit.getEntity(a.ents.get(0)) == null ? null : Bukkit.getEntity(a.ents.get(0)).getLocation();
            case SECUENCIA -> a.bell;
            case CARRERA -> a.point < a.points.size() ? a.points.get(a.point) : null;
            case INVESTIGAR -> {
                for (int i = 0; i < a.ents.size(); i++) {
                    if (a.found.contains(i)) continue;
                    Entity e = Bukkit.getEntity(a.ents.get(i));
                    if (e != null) yield e.getLocation();
                }
                yield null;
            }
            default -> null;
        };
    }

    public void clear(Player p) {
        Act a = acts.remove(p.getUniqueId());
        if (a != null) dispose(p, a);
    }

    private void dispose(Player p, Act a) {
        for (UUID u : a.ents) {
            owner.remove(u);
            Entity e = Bukkit.getEntity(u);
            if (e != null) e.remove();
        }
        a.ents.clear();
        if (a.bar != null && p != null) p.hideBossBar(a.bar);
    }

    private Location surface(Location base, double minDist, double maxDist) {
        World w = base.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int t = 0; t < 40; t++) {
            double ang = r.nextDouble() * Math.PI * 2, d = minDist + r.nextDouble() * (maxDist - minDist);
            int x = base.getBlockX() + (int) (Math.cos(ang) * d), z = base.getBlockZ() + (int) (Math.sin(ang) * d);
            if (!w.isChunkGenerated(x >> 4, z >> 4) && t < 30) continue;
            int y = w.getHighestBlockYAt(x, z);
            Block top = w.getBlockAt(x, y, z);
            if (top.isLiquid() || top.getType().name().contains("LEAVES") || !top.getType().isSolid()) continue;
            if (plugin.village().center() != null && plugin.village().center().getWorld() == w
                    && plugin.village().center().distanceSquared(new Location(w, x, y, z)) < 70 * 70 && minDist > 60) continue;
            return new Location(w, x + 0.5, y + 1, z + 0.5);
        }
        return null;
    }

    private static List<Player> near(Location l, double r) {
        List<Player> out = new ArrayList<>();
        for (Player p : l.getWorld().getPlayers()) if (p.getGameMode() != GameMode.SPECTATOR && p.getLocation().distanceSquared(l) <= r * r) out.add(p);
        return out;
    }

    private void bar(Player p, Act a, String text, float progress, BossBar.Color color) {
        {
            if (a.bar == null) {
                a.bar = BossBar.bossBar(Txt.mm(text), Math.max(0, Math.min(1, progress)), color, BossBar.Overlay.PROGRESS);
                p.showBossBar(a.bar);
            } else {
                a.bar.name(Txt.mm(text));
                a.bar.progress(Math.max(0, Math.min(1, progress)));
                a.bar.color(color);
            }
        }
    }

    private void track(Player p, Act a, Entity e) {
        a.ents.add(e.getUniqueId());
        owner.put(e.getUniqueId(), p.getUniqueId());
        e.setPersistent(false);
        e.addScoreboardTag("eclipse_actividad");
    }

    /** Falla: se desarma y se vuelve a armar en unos segundos. */
    private void fail(Player p, Act a, String why) {
        p.showTitle(net.kyori.adventure.title.Title.title(Txt.mm("<red>Fallaste"), Txt.mm("<gray>" + why)));
        Txt.sound(p, "entity.villager.no", 1f, 0.8f);
        dispose(p, a);
        acts.remove(p.getUniqueId());
        Act wait = new Act();
        wait.type = null;
        wait.cooldown = 10;   // 5 s
        acts.put(p.getUniqueId(), wait);
    }

    private void done(Player p, Act a, String msg) {
        p.showTitle(net.kyori.adventure.title.Title.title(Txt.mm("<green>¡Logrado!"), Txt.mm("<gray>" + msg)));
        Txt.sound(p, "ui.toast.challenge_complete", 0.8f, 1.2f);
        Quest.Type t = a.type;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            dispose(p, a);
            acts.remove(p.getUniqueId());
        }, 40L);
        qm.addProgress(p, t, null, 1, false);
    }

    // ---------------------------------------------------------------- reloj (cada medio segundo)

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Quest q = qm.current(p);
            PlayerData d = plugin.data().get(p);
            Act a = acts.get(p.getUniqueId());
            Quest.Objective o = q == null || !d.questAccepted ? null : pending(p, q);
            if (o == null) {
                if (a != null && a.type != null && !a.ents.isEmpty() && (q == null || !q.id.equals(a.quest) || !d.questAccepted)) clear(p);
                else if (a != null && a.type == null) acts.remove(p.getUniqueId());
                continue;
            }
            if (a != null && a.type == null) {           // esperando para rearmar
                if (--a.cooldown <= 0) acts.remove(p.getUniqueId());
                continue;
            }
            if (a == null || a.type != o.type || !q.id.equals(a.quest)) {
                if (a != null) clear(p);
                try {
                    a = start(p, q, o);
                } catch (Exception ex) {
                    plugin.getLogger().warning("No se pudo armar la actividad " + o.type + ": " + ex.getMessage());
                    a = null;
                }
                if (a == null) continue;
                acts.put(p.getUniqueId(), a);
            }
            try {
                run(p, q, o, a);
            } catch (Exception ex) {
                plugin.getLogger().warning("Actividad " + o.type + " de " + p.getName() + ": " + ex.getMessage());
            }
        }
    }

    private Act start(Player p, Quest q, Quest.Objective o) {
        Act a = new Act();
        a.type = o.type;
        a.quest = q.id;
        switch (o.type) {
            case ESCOLTA -> startEscort(p, q, o, a);
            case PERSEGUIR -> startChase(p, o, a);
            case SIGILO -> startStealth(p, q, a);
            case SECUENCIA -> startSequence(p, a);
            case INVESTIGAR -> startInvestigation(p, q, a);
            case CARRERA -> startRace(p, o, a);
            default -> { return null; }
        }
        return a.type == null ? null : a;
    }

    private void run(Player p, Quest q, Quest.Objective o, Act a) {
        a.clock++;
        switch (a.type) {
            case ESCOLTA -> runEscort(p, q, a);
            case PERSEGUIR -> runChase(p, a);
            case SIGILO -> runStealth(p, a);
            case SECUENCIA -> runSequence(p, a);
            case INVESTIGAR -> runInvestigation(p, q, a);
            case CARRERA -> runRace(p, o, a);
            default -> { }
        }
    }

    // ================================================================ ESCOLTA

    private void startEscort(Player p, Quest q, Quest.Objective o, Act a) {
        String who = o.targets.isEmpty() ? "viajero" : o.targets.get(0);
        String dest = o.targets.size() > 1 ? o.targets.get(1) : null;
        if (dest != null && dest.startsWith("ciudad_")) {
            String cid = dest.substring(7);
            plugin.cities().ensure(cid, p, false);
            var ci = plugin.cities().instance(cid);
            if (ci != null && Bukkit.getWorld(ci.world) != null) a.dest = new Location(Bukkit.getWorld(ci.world), ci.x + 0.5, ci.y + 1, ci.z + 0.5);
        } else if ("aldea".equals(dest) && plugin.village().center() != null) a.dest = plugin.village().center().clone();
        if (a.dest == null) a.dest = surface(p.getLocation(), 150, 230);
        if (a.dest == null) { a.type = null; return; }
        Location at = p.getLocation().clone().add(p.getLocation().getDirection().setY(0).normalize().multiply(-2));
        Villager v = (Villager) p.getWorld().spawnEntity(at, EntityType.VILLAGER);
        String name = plugin.npcs().exists(who) ? plugin.npcs().name(who) : "<yellow>" + Txt.pretty(who.toUpperCase().replace(' ', '_'));
        v.customName(Txt.mm(name + " <gray>(escolta)"));
        v.setCustomNameVisible(true);
        v.setProfession(Villager.Profession.CARTOGRAPHER);
        v.setGlowing(true);
        v.setRemoveWhenFarAway(false);
        var hp = v.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) { hp.setBaseValue(60); v.setHealth(60); }
        var sp = v.getAttribute(Attribute.MOVEMENT_SPEED);
        if (sp != null) sp.setBaseValue(0.62);
        track(p, a, v);
        Txt.send(p, "<gold>🛡 Escolta a " + name + " <gold>hasta el punto dorado (" + (int) a.dest.distance(p.getLocation()) + " bloques). <gray>Te sigue a ti. ¡Cuidado con las emboscadas!");
    }

    private void runEscort(Player p, Quest q, Act a) {
        Entity e = a.ents.isEmpty() ? null : Bukkit.getEntity(a.ents.get(0));
        if (!(e instanceof Villager v) || v.isDead()) {
            fail(p, a, "Tu escolta cayó. Volverá a intentarlo contigo en unos segundos.");
            return;
        }
        double dist = v.getLocation().distance(p.getLocation());
        if (dist > 40 || v.getWorld() != p.getWorld()) v.teleport(p.getLocation());
        else if (dist > 3.5) v.getPathfinder().moveTo(p.getLocation(), 1.0);
        double left = v.getLocation().distance(a.dest);
        bar(p, a, "<gold>🛡 Escolta <white>" + (int) v.getHealth() + "♥ <gray>· faltan <white>" + (int) left + " <gray>bloques",
                (float) (v.getHealth() / MobManagerHp(v)), BossBar.Color.YELLOW);
        // anillo en el destino
        if (a.clock % 2 == 0) ring(a.dest, 4, Color.fromRGB(255, 200, 40));
        if (left < 8) {
            v.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, v.getLocation().add(0, 1.5, 0), 20, 0.5, 0.5, 0.5, 0);
            qm.scene(p, "<green>" + Txt.plain(v.customName()).replace(" (escolta)", ""), List.of("¡Llegamos! Gracias, de verdad."));
            done(p, a, "Llegaron sanos y salvos");
            return;
        }
        // emboscadas
        if (--a.nextAmbush <= 0) {
            a.nextAmbush = 60 + ThreadLocalRandom.current().nextInt(30);
            ambush(p, q, v);
        }
    }

    private static double MobManagerHp(LivingEntity le) {
        var a = le.getAttribute(Attribute.MAX_HEALTH);
        return a == null ? 20 : a.getValue();
    }

    private void ambush(Player p, Quest q, LivingEntity victim) {
        List<String> pool = new ArrayList<>();
        for (Quest.Spawn s : q.waves) pool.add(s.mob());
        for (Quest.Spawn s : q.spawns) pool.add(s.mob());
        int n = 2 + ThreadLocalRandom.current().nextInt(2) + Math.min(2, near(p.getLocation(), 30).size() - 1);
        Location c = victim.getLocation();
        Txt.actionbar(p, "<red>⚔ ¡Emboscada! Protege a tu escolta");
        Txt.sound(p, "event.raid.horn", 0.6f, 1.3f);
        for (int i = 0; i < n; i++) {
            Location l = surface(c, 12, 18);
            if (l == null) continue;
            LivingEntity m;
            if (!pool.isEmpty() && plugin.mobs().def(pool.get(i % pool.size())) != null) m = plugin.mobs().spawn(pool.get(i % pool.size()), l);
            else {
                EntityType[] vanilla = {EntityType.ZOMBIE, EntityType.SKELETON, EntityType.SPIDER, EntityType.PILLAGER, EntityType.VINDICATOR};
                Entity ent = l.getWorld().spawnEntity(l, vanilla[ThreadLocalRandom.current().nextInt(vanilla.length)]);
                m = ent instanceof LivingEntity le ? le : null;
                if (m != null && plugin.traits() != null) plugin.traits().roll(m, true);
            }
            if (m instanceof Mob mob) {
                mob.setTarget(ThreadLocalRandom.current().nextInt(3) == 0 ? p : victim);
                mob.addScoreboardTag("eclipse_emboscada");
            }
        }
    }

    // ================================================================ PERSEGUIR

    private void startChase(Player p, Quest.Objective o, Act a) {
        String who = o.targets.isEmpty() ? "ladrón" : o.targets.get(0);
        Vector dir = p.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.01) dir = new Vector(1, 0, 0);
        Location at = p.getLocation().clone().add(dir.normalize().multiply(14));
        at.setY(at.getWorld().getHighestBlockYAt(at) + 1);
        Villager v = (Villager) p.getWorld().spawnEntity(at, EntityType.VILLAGER);
        v.setProfession(Villager.Profession.NITWIT);
        v.customName(Txt.mm("<red>🏃 " + Txt.pretty(who.toUpperCase().replace(' ', '_'))));
        v.setCustomNameVisible(true);
        v.setGlowing(true);
        var hp = v.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) { hp.setBaseValue(30); v.setHealth(30); }
        var sp = v.getAttribute(Attribute.MOVEMENT_SPEED);
        if (sp != null) sp.setBaseValue(0.42);
        track(p, a, v);
        a.dest = at;
        Txt.send(p, "<red>🏃 ¡Ahí va! <white>Alcánzalo y golpéalo hasta que suelte lo robado. <gray>(Se cansa a ratos; si se aleja mucho, se escapa.)");
        Txt.sound(p, "entity.villager.hurt", 1f, 1.4f);
    }

    private void runChase(Player p, Act a) {
        Entity e = a.ents.isEmpty() ? null : Bukkit.getEntity(a.ents.get(0));
        if (!(e instanceof Villager v) || v.isDead()) return;   // la muerte la cuenta onDeath
        double d = v.getLocation().distance(p.getLocation());
        bar(p, a, "<red>🏃 Persecución <gray>· a <white>" + (int) d + " <gray>bloques", (float) Math.max(0, 1 - d / 60), d > 40 ? BossBar.Color.RED : BossBar.Color.YELLOW);
        if (d > 60 || v.getWorld() != p.getWorld()) {
            fail(p, a, "Se te escapó. Lo verás de nuevo en un momento…");
            return;
        }
        boolean tired = a.clock % 22 >= 18;            // cada ~11 s descansa 2 s
        if (tired) {
            v.getPathfinder().stopPathfinding();
            v.getWorld().spawnParticle(Particle.SPLASH, v.getLocation().add(0, 2, 0), 4, 0.2, 0.1, 0.2, 0);
            if (a.clock % 22 == 18) Txt.actionbar(p, "<yellow>¡Se cansó! <white>Ahora");
            return;
        }
        Vector away = v.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
        if (away.lengthSquared() < 0.01) away = new Vector(1, 0, 0);
        away.normalize().rotateAroundY(ThreadLocalRandom.current().nextDouble(-0.6, 0.6)).multiply(10);
        Location to = v.getLocation().clone().add(away);
        to.setY(to.getWorld().getHighestBlockYAt(to) + 1);
        v.getPathfinder().moveTo(to, d < 6 ? 1.5 : 1.15);
        if (a.clock % 6 == 0) v.getWorld().playSound(v.getLocation(), Sound.ENTITY_VILLAGER_AMBIENT, 0.8f, 1.6f);
    }

    // ================================================================ SIGILO

    private void startStealth(Player p, Quest q, Act a) {
        PlayerData d = plugin.data().get(p);
        String saved = null;
        for (String f : d.flags) if (f.startsWith("campamento:" + q.id + ":")) saved = f.substring(("campamento:" + q.id + ":").length());
        Location c = null;
        if (saved != null) {
            String[] s = saved.split(";");
            World w = Bukkit.getWorld(s[0]);
            if (w != null) c = new Location(w, Integer.parseInt(s[1]) + 0.5, Integer.parseInt(s[2]), Integer.parseInt(s[3]) + 0.5);
        }
        if (c == null) {
            c = surface(p.getLocation(), 110, 170);
            if (c == null) { a.type = null; return; }
            buildCamp(c);
            d.flags.add("campamento:" + q.id + ":" + c.getWorld().getName() + ";" + c.getBlockX() + ";" + c.getBlockY() + ";" + c.getBlockZ());
            d.dirty = true;
            Txt.send(p, "<dark_aqua>👁 Hay un campamento a " + (int) c.distance(p.getLocation()) + " bloques (punto dorado). "
                    + "<white>Entra y abre el cofre del centro <u>sin que te vean</u>. <gray>Agáchate (Shift) y quédate fuera de sus linternas; de noche ven menos.");
        }
        a.dest = c.clone();
        a.chest = c.clone().add(0, 0, 0).getBlock().getLocation();
        // guardias: quietos, girando con su linterna
        int n = 4 + ThreadLocalRandom.current().nextInt(2);
        for (int i = 0; i < n; i++) {
            double ang = Math.PI * 2 * i / n;
            Location gl = c.clone().add(Math.cos(ang) * 6, 0, Math.sin(ang) * 6);
            gl.setY(gl.getWorld().getHighestBlockYAt(gl) + 1);
            gl.setYaw((float) Math.toDegrees(ang) + 90);
            Entity g = c.getWorld().spawnEntity(gl, EntityType.PILLAGER);
            if (g instanceof Mob m) {
                m.setAware(false);
                m.customName(Txt.mm("<dark_aqua>Centinela"));
                m.setRemoveWhenFarAway(false);
                track(p, a, m);
            }
        }
    }

    private void buildCamp(Location c) {
        World w = c.getWorld();
        int cx = c.getBlockX(), cy = c.getBlockY(), cz = c.getBlockZ();
        // suelo y cofre
        for (int x = -7; x <= 7; x++) for (int z = -7; z <= 7; z++) {
            if (x * x + z * z > 49) continue;
            Block b = w.getBlockAt(cx + x, cy - 1, cz + z);
            if (b.getType().isSolid() && ThreadLocalRandom.current().nextInt(3) == 0) b.setType(Material.COARSE_DIRT, false);
            for (int y = 0; y < 4; y++) {
                Block air = w.getBlockAt(cx + x, cy + y, cz + z);
                if (!air.getType().isAir() && !air.getType().isSolid()) air.setType(Material.AIR, false);
            }
        }
        Block chest = w.getBlockAt(cx, cy, cz);
        chest.setType(Material.CHEST, false);
        if (chest.getState() instanceof Chest ch) {
            ch.customName(Txt.mm("<dark_aqua>Cofre del campamento"));
            ch.getInventory().clear();
            plugin.structures().fillTable(ch.getInventory(), pe.kydium.eclipserpg.structure.StructureManager.LOOT_TREASURE, 3, 4);
            ch.update(true, false);
        }
        w.getBlockAt(cx + 2, cy, cz).setType(Material.CAMPFIRE, false);
        // tres tiendas
        int[][] tents = {{-4, -3}, {4, -3}, {0, 5}};
        Material[] wool = {Material.BROWN_WOOL, Material.GRAY_WOOL, Material.WHITE_WOOL};
        for (int t = 0; t < tents.length; t++) {
            int tx = cx + tents[t][0], tz = cz + tents[t][1];
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    int h = 2 - Math.abs(dx);
                    for (int y = 0; y <= h; y++) {
                        boolean wall = y == h || Math.abs(dx) == 2 - y;
                        if (wall) w.getBlockAt(tx + dx, cy + y, tz + dz).setType(wool[t], false);
                    }
                }
            }
        }
        // antorchas y vallas
        for (int k = 0; k < 8; k++) {
            double ang = Math.PI * 2 * k / 8;
            int x = cx + (int) Math.round(Math.cos(ang) * 8), z = cz + (int) Math.round(Math.sin(ang) * 8);
            int y = w.getHighestBlockYAt(x, z) + 1;
            w.getBlockAt(x, y, z).setType(Material.SPRUCE_FENCE, false);
            w.getBlockAt(x, y + 1, z).setType(k % 2 == 0 ? Material.TORCH : Material.SPRUCE_FENCE, false);
        }
    }

    private void runStealth(Player p, Act a) {
        if (a.alarm) {
            if (p.getLocation().distance(a.dest) > 45) {
                fail(p, a, "Te descubrieron. El campamento se calma… vuelve a intentarlo sin que te vean.");
            } else bar(p, a, "<red><bold>¡ALARMA! <gray>Aléjate para que se calmen", 1f, BossBar.Color.RED);
            return;
        }
        double dc = p.getLocation().distance(a.dest);
        boolean night = p.getWorld().getTime() > 13000 && p.getWorld().getTime() < 23000;
        double gain = 0;
        for (UUID u : a.ents) {
            if (!(Bukkit.getEntity(u) instanceof Mob g) || g.isDead()) continue;
            // gira su linterna
            Location gl = g.getLocation();
            float yaw = gl.getYaw() + 9f;
            g.setRotation(yaw, 10);
            Vector look = new Vector(-Math.sin(Math.toRadians(yaw)), 0, Math.cos(Math.toRadians(yaw)));
            if (dc < 40) {
                Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(255, 230, 120), 1.0f);
                for (int k = 2; k <= 9; k += 2) {
                    Vector side = new Vector(-look.getZ(), 0, look.getX()).multiply(k * 0.45);
                    Location b = gl.clone().add(0, 1.4, 0).add(look.clone().multiply(k));
                    g.getWorld().spawnParticle(Particle.DUST, b.clone().add(side), 1, 0, 0, 0, 0, dust);
                    g.getWorld().spawnParticle(Particle.DUST, b.clone().subtract(side), 1, 0, 0, 0, 0, dust);
                }
            }
            double range = (p.isSneaking() ? 6 : 12) * (night ? 0.7 : 1.0);
            double dist = gl.distance(p.getLocation());
            if (dist > range) continue;
            Vector to = p.getLocation().toVector().subtract(gl.toVector()).setY(0);
            if (to.lengthSquared() < 0.01) { gain += 40; continue; }
            double angle = Math.toDegrees(look.angle(to.normalize()));
            if (angle > 55 || !g.hasLineOfSight(p)) continue;
            gain += 8 + (range - dist) / range * 22;
            g.getWorld().spawnParticle(Particle.NOTE, gl.clone().add(0, 2.4, 0), 1, 0, 0, 0, 0);
        }
        a.suspicion = gain > 0 ? Math.min(100, a.suspicion + gain) : Math.max(0, a.suspicion - 4);
        if (dc < 30) bar(p, a, "<dark_aqua>👁 Sospecha " + (int) a.suspicion + "%", (float) (a.suspicion / 100),
                a.suspicion > 60 ? BossBar.Color.RED : a.suspicion > 25 ? BossBar.Color.YELLOW : BossBar.Color.GREEN);
        else if (a.bar != null) { p.hideBossBar(a.bar); a.bar = null; }
        if (a.suspicion >= 100) {
            a.alarm = true;
            p.getWorld().playSound(a.dest, Sound.EVENT_RAID_HORN, 3f, 1f);
            p.showTitle(net.kyori.adventure.title.Title.title(Txt.mm("<red>¡Te vieron!"), Txt.mm("<gray>Huye o pelea")));
            for (UUID u : a.ents) if (Bukkit.getEntity(u) instanceof Mob g) { g.setAware(true); g.setTarget(p); }
        }
    }

    // ================================================================ SECUENCIA (santuario de colores)

    private void startSequence(Player p, Act a) {
        Location c = surface(p.getLocation(), 14, 22);
        if (c == null) c = p.getLocation().clone();
        World w = c.getWorld();
        int cx = c.getBlockX(), cy = c.getBlockY(), cz = c.getBlockZ();
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
            w.getBlockAt(cx + x, cy - 1, cz + z).setType((x + z) % 2 == 0 ? Material.POLISHED_ANDESITE : Material.CHISELED_STONE_BRICKS, false);
            for (int y = 0; y < 4; y++) w.getBlockAt(cx + x, cy + y, cz + z).setType(Material.AIR, false);
        }
        int[][] pos = {{0, -3}, {3, 0}, {0, 3}, {-3, 0}};
        BlockFace[] face = {BlockFace.SOUTH, BlockFace.WEST, BlockFace.NORTH, BlockFace.EAST};
        for (int i = 0; i < 4; i++) {
            int x = cx + pos[i][0], z = cz + pos[i][1];
            w.getBlockAt(x, cy, z).setType(PILLARS[i], false);
            w.getBlockAt(x, cy + 1, z).setType(PILLARS[i], false);
            Block btn = w.getBlockAt(x, cy + 1, z).getRelative(face[i]);
            btn.setType(Material.POLISHED_BLACKSTONE_BUTTON, false);
            if (btn.getBlockData() instanceof Switch sw) {
                sw.setFacing(face[i]);
                sw.setAttachedFace(org.bukkit.block.data.FaceAttachable.AttachedFace.WALL);
                btn.setBlockData(sw, false);
            }
            a.pillars.add(new Location(w, x, cy + 1, z));
        }
        Block bell = w.getBlockAt(cx, cy, cz);
        bell.setType(Material.BELL, false);
        a.bell = bell.getLocation();
        Txt.send(p, "<light_purple>🔔 Apareció un santuario cerca (punto dorado). <white>Toca la campana: los pilares se encienden en orden. "
                + "<gray>Repite el orden con los botones. Son 3 rondas.");
    }

    private void runSequence(Player p, Act a) {
        if (a.clock % 4 == 0) a.bell.getWorld().spawnParticle(Particle.END_ROD, a.bell.clone().add(0.5, 1.4, 0.5), 3, 0.2, 0.2, 0.2, 0.01);
        bar(p, a, "<light_purple>🔔 Santuario <gray>· ronda <white>" + (a.round + 1) + "/3", a.round / 3f, BossBar.Color.PURPLE);
    }

    private void playSequence(Player p, Act a) {
        a.showing = true;
        a.input = 0;
        int len = 3 + a.round;
        while (a.seq.size() < len) a.seq.add(ThreadLocalRandom.current().nextInt(4));
        for (int i = 0; i < len; i++) {
            int idx = a.seq.get(i);
            int last = i;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                flash(a, idx);
                if (last == len - 1) a.showing = false;
            }, 20L + i * 16L);
        }
        Txt.actionbar(p, "<light_purple>Mira bien…");
    }

    private void flash(Act a, int idx) {
        Location l = a.pillars.get(idx);
        Block top = l.getBlock();
        top.setType(Material.SEA_LANTERN, false);
        l.getWorld().playSound(l, Sound.BLOCK_NOTE_BLOCK_BELL, 1.2f, PITCH[idx]);
        l.getWorld().spawnParticle(Particle.END_ROD, l.clone().add(0.5, 1.2, 0.5), 15, 0.2, 0.3, 0.2, 0.02);
        Bukkit.getScheduler().runTaskLater(plugin, () -> top.setType(PILLARS[idx], false), 10L);
    }

    // ================================================================ INVESTIGAR

    private void startInvestigation(Player p, Quest q, Act a) {
        Location vc = plugin.village().center();
        // en la aldea si estás cerca de ella; si no (en otra ciudad), alrededor tuyo
        Location base = vc != null && vc.getWorld() == p.getWorld() && vc.distanceSquared(p.getLocation()) < 150 * 150 ? vc : p.getLocation();
        List<String> clues = q.clues.isEmpty() ? List.of("Huellas de barro que van hacia el norte.", "Un trozo de tela rasgada.", "Alguien oyó pasos de noche.") : q.clues;
        for (int i = 0; i < clues.size(); i++) {
            Location l = surface(base, 12, 45);
            if (l == null) continue;
            ArmorStand as = (ArmorStand) l.getWorld().spawnEntity(l, EntityType.ARMOR_STAND);
            as.setInvisible(true);
            as.setSmall(true);
            as.setGravity(false);
            as.setInvulnerable(true);
            as.setGlowing(true);
            as.getEquipment().setHelmet(new ItemStack(i % 2 == 0 ? Material.PAPER : Material.BOOK));
            as.customName(Txt.mm("<yellow>🔍 Pista"));
            as.setCustomNameVisible(true);
            track(p, a, as);
        }
        Txt.send(p, "<yellow>🔍 Hay " + clues.size() + " pistas por la aldea (brillan). <white>Encuéntralas todas y luego di quién fue.");
    }

    private void runInvestigation(Player p, Quest q, Act a) {
        int total = a.ents.size();
        bar(p, a, "<yellow>🔍 Pistas <white>" + a.found.size() + "/" + total + (a.found.size() >= total ? " <gray>· <gold>¡acusa al culpable! <gray>(clic a una pista)" : ""),
                total == 0 ? 1f : a.found.size() / (float) total, BossBar.Color.YELLOW);
        for (UUID u : a.ents) {
            Entity e = Bukkit.getEntity(u);
            if (e != null && a.clock % 3 == 0) e.getWorld().spawnParticle(Particle.WAX_ON, e.getLocation().add(0, 1, 0), 3, 0.2, 0.3, 0.2, 0);
        }
    }

    private final class AccuseMenu implements InventoryHolder {
        final Inventory inv;
        final List<String> who = new ArrayList<>();

        AccuseMenu(Quest q) {
            inv = Bukkit.createInventory(this, 27, Txt.mm("<dark_red>¿Quién fue?"));
            int slot = 10;
            for (String s : q.suspects) {
                ItemStack it = new ItemStack(Material.PLAYER_HEAD);
                ItemMeta m = it.getItemMeta();
                m.displayName(Txt.item(plugin.npcs().exists(s) ? plugin.npcs().name(s) : "<white>" + s));
                m.lore(Txt.lore(List.of("<gray>Clic para acusar")));
                it.setItemMeta(m);
                inv.setItem(slot, it);
                who.add(s);
                slot += slot == 12 || slot == 14 ? 2 : 1;
                if (slot > 16) break;
            }
        }

        @Override
        public @NotNull Inventory getInventory() { return inv; }
    }

    private void accuse(Player p, Quest q, Act a) {
        if (q.suspects.isEmpty() || q.culprit == null) {   // sin sospechosos: basta con las pistas
            done(p, a, "Ya sabes lo que pasó");
            return;
        }
        if (System.currentTimeMillis() < a.accuseWait) {
            Txt.actionbar(p, "<gray>Piénsalo un poco más…");
            return;
        }
        if (!qm.ui().enabled()) {
            p.openInventory(new AccuseMenu(q).getInventory());
            return;
        }
        List<String> body = new ArrayList<>();
        body.add("<gray>Lo que encontraste:");
        for (String c : q.clues) body.add("<yellow>🔍 <white>" + c);
        body.add("");
        body.add("<gold>¿Quién fue?");
        List<DialogUI.Button> b = new ArrayList<>();
        for (String s : q.suspects) b.add(new DialogUI.Button(plugin.npcs().exists(s) ? plugin.npcs().name(s) : "<white>" + s, "Señalar", () -> pick(p, s)));
        b.add(new DialogUI.Button("<gray>Todavía no lo sé.", "Clic a una pista para volver a elegir", null));
        qm.ui().show(p, "<yellow>🔍 " + q.title(), body, b, true);
    }

    @EventHandler
    public void onAccuseClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof AccuseMenu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int slot = e.getRawSlot();
        int idx = -1, s = 10;
        for (int i = 0; i < m.who.size(); i++) {
            if (s == slot) { idx = i; break; }
            s += s == 12 || s == 14 ? 2 : 1;
        }
        if (idx < 0) return;
        p.closeInventory();
        pick(p, m.who.get(idx));
    }

    private void pick(Player p, String pick) {
        Quest q = qm.current(p);
        Act a = acts.get(p.getUniqueId());
        if (q == null || a == null || a.type != Quest.Type.INVESTIGAR) return;
        String name = plugin.npcs().exists(pick) ? plugin.npcs().name(pick) : pick;
        if (pick.equalsIgnoreCase(q.culprit)) {
            done(p, a, "Resolviste el misterio");
        } else {
            qm.say(p, "<yellow>🔍 " + q.title(), List.of(name + " <white>no fue. Algo no encaja.", "<gray>Vuelve a leer las pistas: podrás señalar a otro en 30 segundos."), null);
            Txt.sound(p, "entity.villager.no", 1f, 1f);
            a.accuseWait = System.currentTimeMillis() + 30_000L;
        }
    }

    // ================================================================ CARRERA

    private void startRace(Player p, Quest.Objective o, Act a) {
        int n = Math.max(3, o.amount);
        Location cur = p.getLocation().clone();
        Vector dir = p.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.01) dir = new Vector(0, 0, 1);
        dir.normalize();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < n; i++) {
            dir.rotateAroundY(r.nextDouble(-0.7, 0.7));
            Location next = cur.clone().add(dir.clone().multiply(24 + r.nextInt(14)));
            next.setY(next.getWorld().getHighestBlockYAt(next) + 1.5);
            a.points.add(next);
            cur = next;
        }
        a.point = 0;
        a.secs = 30;
        qm.setProgress(p, Quest.Type.CARRERA, 0);
        Txt.send(p, "<aqua>🏁 ¡Carrera! <white>Pasa por los " + n + " anillos de luz antes de que se acabe el tiempo de cada uno.");
        Txt.sound(p, "block.note_block.pling", 1f, 1.5f);
    }

    private void runRace(Player p, Quest.Objective o, Act a) {
        if (a.point >= a.points.size()) return;
        Location c = a.points.get(a.point);
        // anillo vertical y columna de luz
        if (a.clock % 1 == 0) {
            Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(80, 220, 255), 1.5f);
            for (int k = 0; k < 24; k++) {
                double ang = Math.PI * 2 * k / 24;
                c.getWorld().spawnParticle(Particle.DUST, c.clone().add(Math.cos(ang) * 2.2, Math.sin(ang) * 2.2 + 0.5, 0), 1, 0, 0, 0, 0, dust);
            }
            for (int y = 3; y < 20; y += 2) c.getWorld().spawnParticle(Particle.END_ROD, c.clone().add(0, y, 0), 1, 0, 0, 0, 0);
        }
        if (a.clock % 2 == 0) a.secs--;
        bar(p, a, "<aqua>🏁 Punto <white>" + (a.point + 1) + "/" + a.points.size() + " <gray>· <white>" + a.secs + " s",
                a.secs / 30f, a.secs <= 8 ? BossBar.Color.RED : BossBar.Color.BLUE);
        if (p.getLocation().distance(c) < 3.6) {
            a.point++;
            a.secs = 22;
            qm.addProgress(p, Quest.Type.CARRERA, null, 1, false);
            Txt.sound(p, "entity.experience_orb.pickup", 1f, 0.8f + a.point * 0.1f);
            c.getWorld().spawnParticle(Particle.FIREWORK, c, 30, 0.6, 0.6, 0.6, 0.1);
            if (a.point >= a.points.size()) {
                p.showTitle(net.kyori.adventure.title.Title.title(Txt.mm("<aqua>¡Meta!"), Txt.mm("<gray>Pasaste todos los puntos")));
                Bukkit.getScheduler().runTaskLater(plugin, () -> { dispose(p, a); acts.remove(p.getUniqueId()); }, 30L);
            }
            return;
        }
        if (a.secs <= 0) {
            qm.setProgress(p, Quest.Type.CARRERA, 0);
            fail(p, a, "Se acabó el tiempo. La carrera empieza de nuevo desde donde estás.");
        }
    }

    // ---------------------------------------------------------------- utilidades de dibujo

    private void ring(Location c, double r, Color col) {
        Particle.DustOptions dust = new Particle.DustOptions(col, 1.4f);
        for (int k = 0; k < 24; k++) {
            double ang = Math.PI * 2 * k / 24;
            c.getWorld().spawnParticle(Particle.DUST, c.clone().add(Math.cos(ang) * r, 0.2, Math.sin(ang) * r), 1, 0, 0, 0, 0, dust);
        }
    }

    // ================================================================ eventos

    /** Tocar la campana o un botón del santuario. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        Act a = acts.get(p.getUniqueId());
        if (a == null || a.type == null) return;
        Block b = e.getClickedBlock();
        if (a.type == Quest.Type.SIGILO && a.chest != null && b.getLocation().equals(a.chest)) {
            if (a.alarm) {
                e.setCancelled(true);
                Txt.actionbar(p, "<red>Ya te vieron: aléjate y vuelve a intentarlo");
                return;
            }
            done(p, a, "Nadie te vio");
            return;
        }
        if (a.type != Quest.Type.SECUENCIA) return;
        if (a.bell != null && b.getLocation().equals(a.bell)) {
            e.setCancelled(true);
            if (!a.showing) playSequence(p, a);
            return;
        }
        for (int i = 0; i < a.pillars.size(); i++) {
            Block pil = a.pillars.get(i).getBlock();
            boolean isButton = b.getType() == Material.POLISHED_BLACKSTONE_BUTTON && b.getBlockData() instanceof Directional dd
                    && b.getRelative(dd.getFacing().getOppositeFace()).equals(pil);
            if (!isButton) continue;
            if (a.showing || a.seq.isEmpty()) {
                Txt.actionbar(p, "<gray>Primero toca la campana");
                return;
            }
            flash(a, i);
            if (a.seq.get(a.input) != i) {
                Txt.actionbar(p, "<red>✖ Era el " + PILLAR_NAMES[a.seq.get(a.input)] + "<red>. Toca la campana para intentar otra vez");
                p.getWorld().playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.5f);
                a.seq.clear();
                a.round = 0;
                a.input = 0;
                return;
            }
            a.input++;
            if (a.input >= 3 + a.round) {
                a.round++;
                a.input = 0;
                if (a.round >= 3) {
                    a.bell.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, a.bell.clone().add(0.5, 1, 0.5), 60, 1, 1, 1, 0.3);
                    done(p, a, "El santuario se abrió");
                } else {
                    Txt.actionbar(p, "<green>✔ ¡Bien! <white>Ronda " + (a.round + 1) + " — toca la campana");
                    p.getWorld().playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
                }
            }
            return;
        }
    }

    /** Pistas: clic derecho para leerlas. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onClue(PlayerInteractAtEntityEvent e) {
        handleClue(e.getPlayer(), e.getRightClicked(), e);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClue2(PlayerInteractEntityEvent e) {
        if (e instanceof PlayerInteractAtEntityEvent) return;
        handleClue(e.getPlayer(), e.getRightClicked(), e);
    }

    private void handleClue(Player p, Entity ent, org.bukkit.event.Cancellable e) {
        UUID own = owner.get(ent.getUniqueId());
        if (own == null) return;
        e.setCancelled(true);
        if (!own.equals(p.getUniqueId())) return;
        Act a = acts.get(p.getUniqueId());
        Quest q = qm.current(p);
        if (a == null || q == null || a.type != Quest.Type.INVESTIGAR) return;
        int idx = a.ents.indexOf(ent.getUniqueId());
        if (idx < 0) return;
        List<String> clues = q.clues.isEmpty() ? List.of("Huellas de barro que van hacia el norte.", "Un trozo de tela rasgada.", "Alguien oyó pasos de noche.") : q.clues;
        if (a.found.add(idx)) {
            Txt.sound(p, "item.book.page_turn", 1f, 1f);
            ent.setGlowing(false);
            ent.customName(Txt.mm("<gray>🔍 Pista (leída)"));
        }
        boolean all = a.found.size() >= a.ents.size();
        qm.say(p, "<yellow>🔍 Pista " + a.found.size() + "/" + a.ents.size(), List.of(clues.get(Math.min(idx, clues.size() - 1))),
                all ? () -> { if (acts.get(p.getUniqueId()) == a) accuse(p, q, a); } : null);
    }

    /** Escolta y ladrón: el jugador no los mata por error (al ladrón sí se le pega). Los centinelas no se pegan entre ellos. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHurt(EntityDamageByEntityEvent e) {
        UUID own = owner.get(e.getEntity().getUniqueId());
        if (own == null) return;
        Player p = Bukkit.getPlayer(own);
        Act a = p == null ? null : acts.get(own);
        if (a == null) return;
        Entity dmg = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity s ? s : e.getDamager();
        if (a.type == Quest.Type.ESCOLTA && dmg instanceof Player) e.setCancelled(true);
        else if (a.type == Quest.Type.PERSEGUIR && e.getEntity() instanceof LivingEntity le) {
            le.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 1, false, false));
            le.getWorld().spawnParticle(Particle.ITEM, le.getLocation().add(0, 1, 0), 6, 0.2, 0.2, 0.2, 0.05, new ItemStack(Material.GOLD_NUGGET));
        } else if (a.type == Quest.Type.SIGILO && dmg instanceof Player && !a.alarm) {
            a.suspicion = 100;   // pegarle a un centinela = te descubren
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        UUID own = owner.remove(e.getEntity().getUniqueId());
        if (own == null) return;
        Player p = Bukkit.getPlayer(own);
        Act a = acts.get(own);
        if (p == null || a == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        if (a.type == Quest.Type.PERSEGUIR) {
            ItemStack bag = new ItemStack(Material.BUNDLE);
            ItemMeta m = bag.getItemMeta();
            m.displayName(Txt.item("<gold>Bolsa recuperada"));
            bag.setItemMeta(m);
            e.getDrops().add(bag);
            done(p, a, "Atrapaste al ladrón");
        }
    }

    /** Que nada ataque a los centinelas dormidos ni a la escolta por error de otros mobs del plugin. */
    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        if (e.getTarget() == null) return;
        UUID own = owner.get(e.getEntity().getUniqueId());
        if (own != null && e.getEntity() instanceof Villager) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        clear(e.getPlayer());
    }

    /** Para la prueba automática. */
    public boolean active(Player p, Quest.Type t) {
        Act a = acts.get(p.getUniqueId());
        return a != null && a.type == t;
    }
}
