package pe.kydium.eclipserpg.world;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.util.Vector;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.mobs.Traits;
import pe.kydium.eclipserpg.util.Txt;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Cosas que pasan solas por el mundo, cerca de los jugadores (config.yml &gt; eventos-mundo):
 * <ul>
 *   <li><b>Caravana atacada</b>: mercaderes rodeados de enemigos. Sálvalos y te pagan (y venden barato un rato).</li>
 *   <li><b>Lluvia de estrellas</b>: cae un meteorito; en el cráter hay un cofre… y algo que lo cuida.</li>
 *   <li><b>Grieta del Velo</b>: un portal que escupe enemigos. Rompe su núcleo para cerrarlo.</li>
 *   <li><b>Cofre maldito</b>: un cofre solo en medio de la nada. Al abrirlo, sale su dueño.</li>
 *   <li><b>Cazador errante</b>: un élite enorme con 4 rasgos ronda la zona. Gran botín.</li>
 * </ul>
 */
public final class WorldEvents implements Listener {

    enum Kind { CARAVANA, METEORITO, GRIETA, COFRE, CAZADOR }

    private final class Ev {
        Kind kind;
        Location at;
        long until;
        final Set<UUID> ents = new HashSet<>();      // todo lo que hay que borrar al final
        final Set<UUID> foes = new HashSet<>();      // enemigos que hay que vencer
        final Set<UUID> friends = new HashSet<>();   // los que hay que salvar
        UUID core;
        Block chest;
        boolean won, opened;
        BossBar bar;
        int waves, clock;
        final Set<UUID> viewers = new HashSet<>();
    }

    private final EclipseRPG plugin;
    private final List<Ev> active = new ArrayList<>();
    private int nextIn;

    public WorldEvents(EclipseRPG plugin) {
        this.plugin = plugin;
    }

    public void start() {
        nextIn = 60 * 2 * 3;   // el primero a los ~3 minutos
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 200L, 10L);
    }

    private boolean on() {
        return plugin.getConfig().getBoolean("eventos-mundo.activo", true) && !Boolean.getBoolean("eclipse.prueba");
    }

    // ---------------------------------------------------------------- elegir y lanzar

    private void tick() {
        for (Ev e : new ArrayList<>(active)) step(e);
        if (!on()) return;
        if (--nextIn > 0) return;
        int min = plugin.getConfig().getInt("eventos-mundo.cada-minutos-min", 6), max = plugin.getConfig().getInt("eventos-mundo.cada-minutos-max", 11);
        nextIn = (min + ThreadLocalRandom.current().nextInt(Math.max(1, max - min + 1))) * 60 * 2;
        if (active.size() >= plugin.getConfig().getInt("eventos-mundo.maximo-a-la-vez", 2)) return;
        List<Player> ps = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) if (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) ps.add(p);
        if (ps.isEmpty()) return;
        Player p = ps.get(ThreadLocalRandom.current().nextInt(ps.size()));
        Kind[] all = Kind.values();
        launch(all[ThreadLocalRandom.current().nextInt(all.length)], p);
    }

    /** Lanza un evento cerca de un jugador (también lo usa /eclipse evento). */
    public boolean launch(Kind k, Player p) {
        Location at = spot(p.getLocation());
        if (at == null) return false;
        Ev e = new Ev();
        e.kind = k;
        e.at = at;
        e.until = System.currentTimeMillis() + 5 * 60_000L;
        switch (k) {
            case CARAVANA -> caravan(e);
            case METEORITO -> meteor(e);
            case GRIETA -> rift(e);
            case COFRE -> cursedChest(e);
            case CAZADOR -> hunter(e, p);
        }
        active.add(e);
        String what = switch (k) {
            case CARAVANA -> "<gold>⚑ ¡Atacan una caravana de mercaderes!";
            case METEORITO -> "<aqua>☄ ¡Cayó una estrella del cielo!";
            case GRIETA -> "<dark_purple>🌀 ¡Se abrió una grieta del Velo!";
            case COFRE -> "<yellow>📦 Alguien vio un cofre solitario…";
            case CAZADOR -> "<red>☠ Un cazador enorme ronda la zona.";
        };
        for (Player q : at.getWorld().getPlayers()) {
            if (q.getLocation().distanceSquared(at) > 400 * 400) continue;
            Txt.send(q, what + " <gray>A <white>" + (int) q.getLocation().distance(at) + "</white> bloques al <white>"
                    + pe.kydium.eclipserpg.mobs.Raids.direction(q.getLocation(), at) + "<gray>. ¡Ve!");
            Txt.sound(q, "block.bell.use", 0.8f, 0.7f);
        }
        return true;
    }

    public boolean launch(String name, Player p) {
        for (Kind k : Kind.values()) if (k.name().equalsIgnoreCase(name)) return launch(k, p);
        return false;
    }

    private Location spot(Location base) {
        World w = base.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location vc = plugin.village().center();
        for (int t = 0; t < 30; t++) {
            double ang = r.nextDouble() * Math.PI * 2, d = 90 + r.nextDouble() * 110;
            int x = base.getBlockX() + (int) (Math.cos(ang) * d), z = base.getBlockZ() + (int) (Math.sin(ang) * d);
            if (!w.isChunkGenerated(x >> 4, z >> 4)) continue;
            int y = w.getHighestBlockYAt(x, z);
            Block top = w.getBlockAt(x, y, z);
            if (top.isLiquid() || !top.getType().isSolid() || top.getType().name().contains("LEAVES")) continue;
            Location l = new Location(w, x + 0.5, y + 1, z + 0.5);
            if (vc != null && vc.getWorld() == w && vc.distanceSquared(l) < 90 * 90) continue;
            if (plugin.cities() != null && plugin.cities().inside(l, 20)) continue;
            return l;
        }
        return null;
    }

    private Location around(Location c, double min, double max) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int t = 0; t < 10; t++) {
            double ang = r.nextDouble() * Math.PI * 2, d = min + r.nextDouble() * (max - min);
            Location l = c.clone().add(Math.cos(ang) * d, 0, Math.sin(ang) * d);
            l.setY(l.getWorld().getHighestBlockYAt(l) + 1);
            if (Math.abs(l.getY() - c.getY()) < 6) return l;
        }
        return c.clone();
    }

    private LivingEntity foe(Ev e, Location l, int tier) {
        EntityType[] pool = {EntityType.ZOMBIE, EntityType.SKELETON, EntityType.SPIDER, EntityType.PILLAGER, EntityType.VINDICATOR, EntityType.HUSK, EntityType.STRAY};
        Entity ent = l.getWorld().spawnEntity(l, pool[ThreadLocalRandom.current().nextInt(pool.length)]);
        if (!(ent instanceof LivingEntity le)) return null;
        le.setRemoveWhenFarAway(false);
        le.setPersistent(false);
        e.ents.add(le.getUniqueId());
        e.foes.add(le.getUniqueId());
        Traits tr = plugin.traits();
        if (tr != null && ThreadLocalRandom.current().nextDouble() < 0.5) tr.give(le, List.of(Traits.Trait.values()[ThreadLocalRandom.current().nextInt(Traits.Trait.values().length)]));
        return le;
    }

    // ---------------------------------------------------------------- los eventos

    private void caravan(Ev e) {
        World w = e.at.getWorld();
        for (int i = 0; i < 2; i++) {
            WanderingTrader t = (WanderingTrader) w.spawnEntity(around(e.at, 0, 2), EntityType.WANDERING_TRADER);
            t.customName(Txt.mm("<gold>Mercader de caravana"));
            t.setCustomNameVisible(true);
            t.setDespawnDelay(0);
            t.setGlowing(true);
            t.setAware(false);
            e.ents.add(t.getUniqueId());
            e.friends.add(t.getUniqueId());
            Entity llama = w.spawnEntity(around(e.at, 1, 3), EntityType.TRADER_LLAMA);
            e.ents.add(llama.getUniqueId());
        }
        w.getBlockAt(e.at).setType(Material.CAMPFIRE, false);
        for (int i = 0; i < 5 + ThreadLocalRandom.current().nextInt(3); i++) {
            LivingEntity m = foe(e, around(e.at, 6, 11), 2);
            if (m instanceof Mob mob && !e.friends.isEmpty()) mob.setTarget((LivingEntity) Bukkit.getEntity(e.friends.iterator().next()));
        }
    }

    private void meteor(Ev e) {
        World w = e.at.getWorld();
        Location sky = e.at.clone().add(30, 60, 10);
        int[] t = {0};
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            double f = t[0] / 30.0;
            Location l = sky.clone().add(e.at.clone().subtract(sky).toVector().multiply(f));
            w.spawnParticle(Particle.FLAME, l, 30, 0.6, 0.6, 0.6, 0.05);
            w.spawnParticle(Particle.LARGE_SMOKE, l, 10, 0.4, 0.4, 0.4, 0.02);
            if (t[0]++ < 30) return;
            task.cancel();
            w.createExplosion(e.at, 3.5f, false, false);
            w.playSound(e.at, Sound.ENTITY_GENERIC_EXPLODE, 4f, 0.5f);
            // cráter
            int cx = e.at.getBlockX(), cy = e.at.getBlockY() - 1, cz = e.at.getBlockZ();
            for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                if (x * x + z * z > 10) continue;
                Block b = w.getBlockAt(cx + x, cy, cz + z);
                if (b.getType().isSolid()) b.setType(ThreadLocalRandom.current().nextInt(4) == 0 ? Material.MAGMA_BLOCK : Material.BLACKSTONE, false);
                w.getBlockAt(cx + x, cy + 1, cz + z).setType(Material.AIR, false);
            }
            w.getBlockAt(cx, cy, cz).setType(Material.CRYING_OBSIDIAN, false);
            Block chest = w.getBlockAt(cx, cy + 1, cz);
            chest.setType(Material.CHEST, false);
            if (chest.getState() instanceof Chest ch) {
                ch.customName(Txt.mm("<aqua>Corazón de la estrella"));
                ch.getInventory().clear();
                plugin.structures().fillTable(ch.getInventory(), pe.kydium.eclipserpg.structure.StructureManager.LOOT_TREASURE, 4, 6);
                ItemStack frag = plugin.items().create("fragmento_mejora_superior", 1);
                if (frag != null) ch.getInventory().addItem(frag);
                ch.update(true, false);
            }
            e.chest = chest;
            // el guardián que vino con la estrella
            LivingEntity g = foe(e, around(e.at, 2, 4), 3);
            if (g != null && plugin.traits() != null) plugin.traits().makeElite(g, 2);
        }, 0L, 1L);
    }

    private void rift(Ev e) {
        World w = e.at.getWorld();
        int cx = e.at.getBlockX(), cy = e.at.getBlockY(), cz = e.at.getBlockZ();
        for (int k = 0; k < 12; k++) {
            double ang = Math.PI * 2 * k / 12;
            w.getBlockAt(cx + (int) Math.round(Math.cos(ang) * 4), cy - 1, cz + (int) Math.round(Math.sin(ang) * 4)).setType(Material.CRYING_OBSIDIAN, false);
        }
        Entity c = w.spawnEntity(e.at.clone().add(0, 1.5, 0), EntityType.END_CRYSTAL);
        if (c instanceof EnderCrystal ec) {
            ec.setShowingBottom(true);
            ec.addScoreboardTag("eclipse_grieta");
            ec.setPersistent(false);
        }
        e.core = c.getUniqueId();
        e.ents.add(c.getUniqueId());
        e.waves = 0;
        for (int i = 0; i < 4; i++) foe(e, around(e.at, 3, 6), 2);
    }

    private void cursedChest(Ev e) {
        Block chest = e.at.getBlock();
        chest.setType(Material.CHEST, false);
        if (chest.getState() instanceof Chest ch) {
            ch.customName(Txt.mm("<dark_red>Cofre… extraño"));
            ch.getInventory().clear();
            plugin.structures().fillTable(ch.getInventory(), pe.kydium.eclipserpg.structure.StructureManager.LOOT_TREASURE, 4, 5);
            ch.update(true, false);
        }
        e.chest = chest;
    }

    private void hunter(Ev e, Player p) {
        LivingEntity h = foe(e, e.at, 4);
        if (h == null) return;
        if (plugin.traits() != null) plugin.traits().makeElite(h, 4);
        var sc = h.getAttribute(org.bukkit.attribute.Attribute.SCALE);
        if (sc != null) sc.setBaseValue(Math.max(sc.getBaseValue(), 1.8));
        var hp = h.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        if (hp != null) { hp.setBaseValue(Math.min(1024, hp.getBaseValue() * 2)); h.setHealth(hp.getBaseValue()); }
    }

    // ---------------------------------------------------------------- cada medio segundo

    private void step(Ev e) {
        e.clock++;
        World w = e.at.getWorld();
        // faro: una columna de luz para encontrarlo de lejos
        if (!e.won && e.clock % 2 == 0) {
            Color col = switch (e.kind) {
                case CARAVANA -> Color.ORANGE;
                case METEORITO -> Color.AQUA;
                case GRIETA -> Color.PURPLE;
                case COFRE -> Color.YELLOW;
                case CAZADOR -> Color.RED;
            };
            Particle.DustOptions dust = new Particle.DustOptions(col, 2.0f);
            for (int y = 2; y < 40; y += 3) w.spawnParticle(Particle.DUST, e.at.clone().add(0, y, 0), 1, 0.1, 0.5, 0.1, 0, dust);
        }
        e.foes.removeIf(u -> {
            Entity x = Bukkit.getEntity(u);
            return x == null || x.isDead() || !x.isValid();
        });
        e.friends.removeIf(u -> {
            Entity x = Bukkit.getEntity(u);
            return x == null || x.isDead() || !x.isValid();
        });
        List<Player> near = new ArrayList<>();
        for (Player p : w.getPlayers()) if (p.getLocation().distanceSquared(e.at) < 40 * 40) near.add(p);
        for (Player p : near) e.viewers.add(p.getUniqueId());
        if (!e.won) {
            switch (e.kind) {
                case CARAVANA -> {
                    if (e.friends.isEmpty()) { end(e, "<red>La caravana cayó…"); return; }
                    if (e.foes.isEmpty()) { winCaravan(e, near); return; }
                    showBar(e, near, "<gold>⚑ Salva la caravana <gray>· quedan <white>" + e.foes.size() + " <gray>enemigos", 1f - e.foes.size() / 8f);
                    // los atacantes siguen yendo por los mercaderes
                    if (e.clock % 6 == 0) for (UUID u : e.foes) if (Bukkit.getEntity(u) instanceof Mob m && m.getTarget() == null && !e.friends.isEmpty())
                        m.setTarget((LivingEntity) Bukkit.getEntity(e.friends.iterator().next()));
                }
                case GRIETA -> {
                    Entity core = e.core == null ? null : Bukkit.getEntity(e.core);
                    if (core == null || !core.isValid()) { win(e, near, "<dark_purple>🌀 ¡Cerraste la grieta!"); return; }
                    w.spawnParticle(Particle.PORTAL, e.at.clone().add(0, 1.5, 0), 40, 2, 1.5, 2, 0.6);
                    if (!near.isEmpty() && e.clock % 30 == 0 && e.foes.size() < 10) {
                        e.waves++;
                        for (int i = 0; i < 2 + e.waves; i++) foe(e, around(e.at, 3, 6), 2);
                        w.playSound(e.at, Sound.BLOCK_PORTAL_TRIGGER, 0.6f, 1.5f);
                    }
                    showBar(e, near, "<dark_purple>🌀 Grieta del Velo <gray>· rompe el <white>núcleo <gray>(el cristal)", 0.5f);
                }
                case METEORITO -> {
                    if (e.chest != null && e.opened) { win(e, near, "<aqua>☄ ¡El corazón de la estrella es tuyo!"); return; }
                    if (e.chest != null) w.spawnParticle(Particle.END_ROD, e.chest.getLocation().add(0.5, 1.2, 0.5), 4, 0.3, 0.3, 0.3, 0.02);
                }
                case COFRE -> {
                    if (e.opened && e.foes.isEmpty()) { win(e, near, "<yellow>📦 El dueño del cofre ya no lo reclama."); return; }
                }
                case CAZADOR -> {
                    if (e.foes.isEmpty()) { win(e, near, "<red>☠ ¡Cayó el cazador!"); return; }
                    // ronda hacia el jugador más cercano
                    if (e.clock % 10 == 0) for (UUID u : e.foes) if (Bukkit.getEntity(u) instanceof Mob m && !near.isEmpty()) m.setTarget(near.get(0));
                }
            }
        }
        if (System.currentTimeMillis() > e.until) end(e, e.won ? null : "<gray>El evento terminó.");
    }

    private void showBar(Ev e, List<Player> near, String text, float prog) {
        if (e.bar == null) e.bar = BossBar.bossBar(Txt.mm(text), 0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        e.bar.name(Txt.mm(text));
        e.bar.progress(Math.max(0, Math.min(1, prog)));
        for (Player p : near) p.showBossBar(e.bar);
        for (UUID u : e.viewers) {
            Player p = Bukkit.getPlayer(u);
            if (p != null && !near.contains(p)) p.hideBossBar(e.bar);
        }
    }

    private void winCaravan(Ev e, List<Player> near) {
        e.won = true;
        for (UUID u : e.friends) {
            if (Bukkit.getEntity(u) instanceof WanderingTrader t) {
                t.setAware(true);
                List<MerchantRecipe> rs = new ArrayList<>();
                rs.add(recipe(new ItemStack(Material.EMERALD, 2), new ItemStack(Material.GOLDEN_APPLE, 2)));
                rs.add(recipe(new ItemStack(Material.EMERALD, 4), new ItemStack(Material.DIAMOND, 1)));
                rs.add(recipe(new ItemStack(Material.EMERALD, 6), new ItemStack(Material.EXPERIENCE_BOTTLE, 16)));
                ItemStack frag = plugin.items().create("fragmento_mejora", 1);
                if (frag != null) rs.add(recipe(new ItemStack(Material.EMERALD, 3), frag));
                t.setRecipes(rs);
                t.setDespawnDelay(20 * 60 * 5);
                t.customName(Txt.mm("<gold>Mercader agradecido <gray>(vende barato)"));
            }
        }
        win(e, near, "<gold>⚑ ¡Salvaste la caravana! <gray>Los mercaderes te venden barato un rato.");
    }

    private static MerchantRecipe recipe(ItemStack cost, ItemStack result) {
        MerchantRecipe r = new MerchantRecipe(result, 3);
        r.addIngredient(cost);
        return r;
    }

    private void win(Ev e, List<Player> near, String msg) {
        e.won = true;
        long soles = 150 + ThreadLocalRandom.current().nextInt(150);
        for (Player p : near) {
            Txt.send(p, msg + " <yellow>+" + soles + " ☀");
            plugin.levels().addSoles(p, soles);
            plugin.levels().addXp(p, 300);
            Txt.sound(p, "ui.toast.challenge_complete", 0.8f, 1.1f);
        }
        if (e.bar != null) for (UUID u : e.viewers) { Player p = Bukkit.getPlayer(u); if (p != null) p.hideBossBar(e.bar); }
        // lo bueno se queda un rato (mercaderes); lo demás se limpia en 1 minuto
        e.until = System.currentTimeMillis() + (e.kind == Kind.CARAVANA ? 5 * 60_000L : 60_000L);
    }

    private void end(Ev e, String msg) {
        active.remove(e);
        if (e.bar != null) for (UUID u : e.viewers) { Player p = Bukkit.getPlayer(u); if (p != null) p.hideBossBar(e.bar); }
        if (msg != null) for (UUID u : e.viewers) { Player p = Bukkit.getPlayer(u); if (p != null) Txt.send(p, msg); }
        for (UUID u : e.ents) {
            Entity x = Bukkit.getEntity(u);
            if (x != null && x.isValid() && !(x instanceof Player)) {
                x.getWorld().spawnParticle(Particle.POOF, x.getLocation(), 10, 0.3, 0.5, 0.3, 0.02);
                x.remove();
            }
        }
    }

    public int activeCount() { return active.size(); }

    // ---------------------------------------------------------------- eventos de Bukkit

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        for (Ev ev : active) {
            if (ev.chest == null || !ev.chest.equals(e.getClickedBlock()) || ev.opened) continue;
            ev.opened = true;
            if (ev.kind == Kind.COFRE) {
                // ¡sale el dueño!
                Location l = ev.chest.getLocation().add(0.5, 1, 0.5);
                l.getWorld().playSound(l, Sound.ENTITY_WITCH_CELEBRATE, 1f, 0.6f);
                l.getWorld().spawnParticle(Particle.SQUID_INK, l, 40, 0.5, 0.5, 0.5, 0.05);
                Txt.actionbar(e.getPlayer(), "<dark_red>¡El dueño del cofre!");
                LivingEntity m = foe(ev, around(l, 2, 3), 3);
                if (m != null && plugin.traits() != null) plugin.traits().makeElite(m, 3);
                if (m instanceof Mob mob) mob.setTarget(e.getPlayer());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCoreHit(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof EnderCrystal ec) || !ec.getScoreboardTags().contains("eclipse_grieta")) return;
        e.setCancelled(true);
        if (!(e instanceof EntityDamageByEntityEvent)) return;
        for (Ev ev : active) {
            if (!ec.getUniqueId().equals(ev.core)) continue;
            if (!ev.foes.isEmpty()) {
                if (e instanceof EntityDamageByEntityEvent ed && ed.getDamager() instanceof Player p)
                    Txt.actionbar(p, "<dark_purple>El núcleo resiste mientras queden enemigos (" + ev.foes.size() + ")");
                return;
            }
            ec.getWorld().createExplosion(ec.getLocation(), 0f, false, false);
            ec.getWorld().spawnParticle(Particle.REVERSE_PORTAL, ec.getLocation(), 80, 1, 1, 1, 0.3);
            ec.remove();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCoreExplode(EntityExplodeEvent e) {
        if (e.getEntity().getScoreboardTags().contains("eclipse_grieta")) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        for (Ev ev : active) {
            if (!ev.foes.contains(e.getEntity().getUniqueId())) continue;
            if (ThreadLocalRandom.current().nextInt(3) == 0) e.getDrops().add(new ItemStack(Material.EMERALD, 1 + ThreadLocalRandom.current().nextInt(2)));
        }
    }
}
