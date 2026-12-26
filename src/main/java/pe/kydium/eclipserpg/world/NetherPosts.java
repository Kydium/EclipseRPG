package pe.kydium.eclipserpg.world;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Txt;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * El Nether de la historia: puestos de ceniza (ruinas con enemigos, un capitán y cofres) en el terreno nuevo,
 * y materiales que solo salen allí. Funciona con las historias que tengan esos objetos (ceniza_viva, cristal_igneo, nucleo_brasa).
 */
public final class NetherPosts implements Listener {
    static final String CAPTAIN = "eclipse_capitan_ceniza";
    static final String[] NAMES = {"<red>Fragua abandonada", "<gray>Santuario de huesos", "<gold>Caravana perdida"};
    private static final List<String> LOOT = List.of("custom:ceniza_viva 3 0.9", "custom:cristal_igneo 1 0.5", "GOLD_INGOT 6 0.8", "BLAZE_ROD 1 0.3",
            "NETHER_WART 4 0.5", "OBSIDIAN 4 0.5", "pocion:fire_resistance 1 0.5", "custom:fragmento_mejora 1 0.3", "MAGMA_CREAM 3 0.4",
            "ENDER_PEARL 2 0.3", "GOLDEN_APPLE 1 0.2", "custom:brasa_retorno 1 0.25", "NETHERITE_SCRAP 1 0.06", "EXPERIENCE_BOTTLE 6 0.5");

    static final class Post {
        String world;
        int x, y, z, type;
        long cleared;
        final List<UUID> mobs = new ArrayList<>();
        boolean active;
    }

    private final EclipseRPG plugin;
    private final List<Post> posts = new ArrayList<>();
    private final File file;

    public NetherPosts(EclipseRPG plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "datos-nether.yml");
        var y = YamlConfiguration.loadConfiguration(file);
        for (var m : y.getMapList("puestos")) {
            Post p = new Post();
            p.world = String.valueOf(m.get("mundo"));
            p.x = ((Number) m.get("x")).intValue();
            p.y = ((Number) m.get("y")).intValue();
            p.z = ((Number) m.get("z")).intValue();
            p.type = ((Number) m.get("tipo")).intValue();
            p.cleared = ((Number) m.get("limpio")).longValue();
            posts.add(p);
        }
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 100L, 20L);
    }

    public int count() {
        return posts.size();
    }

    private void save() {
        var y = new YamlConfiguration();
        List<java.util.Map<String, Object>> l = new ArrayList<>();
        for (Post p : posts) l.add(java.util.Map.of("mundo", p.world, "x", p.x, "y", p.y, "z", p.z, "tipo", p.type, "limpio", p.cleared));
        y.set("puestos", l);
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar datos-nether.yml: " + e.getMessage());
        }
    }

    /** ¿La historia activa tiene los materiales del Nether? */
    private boolean on() {
        return plugin.items().def("ceniza_viva") != null && plugin.getConfig().getBoolean("mundo.nether.activo", true);
    }

    // ---------------------------------------------------------------- terreno

    @EventHandler
    public void onChunk(ChunkLoadEvent e) {
        World w = e.getWorld();
        if (!e.isNewChunk() || w.getEnvironment() != World.Environment.NETHER || !on()) return;
        int one = Math.max(5, plugin.getConfig().getInt("mundo.nether.puesto-cada-chunks", 45));
        if (ThreadLocalRandom.current().nextInt(one) != 0) return;
        int cx = e.getChunk().getX(), cz = e.getChunk().getZ();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (w.isChunkLoaded(cx, cz)) tryBuild(w, (cx << 4) + 8, (cz << 4) + 8, ThreadLocalRandom.current().nextInt(NAMES.length));
        }, 3L);
    }

    /** Construye un puesto en esa columna si hay un suelo parejo con aire encima. */
    public Location tryBuild(World w, int x, int z, int type) {
        for (Post p : posts) if (p.world.equals(w.getName()) && Math.hypot(p.x - x, p.z - z) < 110) return null;
        for (int y = 34; y < 100; y++) if (fits(w, x, y, z)) {
            build(w, x, y, z, type, new Random(x * 341873128712L + z * 132897987541L));
            Post p = new Post();
            p.world = w.getName();
            p.x = x;
            p.y = y;
            p.z = z;
            p.type = type;
            posts.add(p);
            save();
            return new Location(w, x + 0.5, y, z + 0.5);
        }
        return null;
    }

    private static boolean fits(World w, int x, int y, int z) {
        for (int dy = 0; dy < 6; dy++) if (!w.getBlockAt(x, y + dy, z).isEmpty()) return false;
        if (!w.getBlockAt(x, y - 1, z).getType().isSolid()) return false;
        int ok = 0;
        for (int[] o : new int[][]{{4, 0}, {-4, 0}, {0, 4}, {0, -4}, {3, 3}, {-3, 3}, {3, -3}, {-3, -3}}) {
            boolean floor = false;
            for (int d = -3; d <= 1; d++) floor |= w.getBlockAt(x + o[0], y + d, z + o[1]).getType().isSolid();
            if (floor && w.getBlockAt(x + o[0], y + 3, z + o[1]).isEmpty()) ok++;
        }
        return ok >= 6;
    }

    private static void set(World w, int x, int y, int z, Material m) {
        w.getBlockAt(x, y, z).setType(m, false);
    }

    /** Todo cabe en 11x11: no toca los chunks de al lado. */
    void build(World w, int x, int y, int z, int type, Random r) {
        Material[] floor = switch (type) {
            case 1 -> new Material[]{Material.SOUL_SOIL, Material.BONE_BLOCK, Material.SOUL_SOIL, Material.POLISHED_BLACKSTONE};
            case 2 -> new Material[]{Material.CRIMSON_PLANKS, Material.CRIMSON_PLANKS, Material.BLACKSTONE, Material.NETHER_BRICKS};
            default -> new Material[]{Material.POLISHED_BLACKSTONE_BRICKS, Material.CRACKED_POLISHED_BLACKSTONE_BRICKS, Material.BLACKSTONE, Material.GILDED_BLACKSTONE};
        };
        for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++) {
            double d = Math.hypot(dx, dz);
            if (d > 5.3 || d > 4.4 && r.nextInt(3) == 0) continue;
            for (int k = 0; k < 6; k++) set(w, x + dx, y + k, z + dz, Material.AIR);
            set(w, x + dx, y - 1, z + dz, floor[r.nextInt(floor.length)]);
            for (int k = 2; k < 7 && !w.getBlockAt(x + dx, y - k, z + dz).getType().isSolid(); k++) set(w, x + dx, y - k, z + dz, Material.BLACKSTONE);
        }
        Material post = type == 1 ? Material.BONE_BLOCK : type == 2 ? Material.CRIMSON_STEM : Material.POLISHED_BLACKSTONE_BRICKS;
        for (int[] c : new int[][]{{3, 3}, {-3, 3}, {3, -3}, {-3, -3}}) {
            int h = 2 + r.nextInt(3);
            for (int k = 0; k < h; k++) set(w, x + c[0], y + k, z + c[1], post);
            set(w, x + c[0], y + h, z + c[1], type == 1 ? (r.nextBoolean() ? Material.SKELETON_SKULL : Material.WITHER_SKELETON_SKULL) : type == 2 ? Material.SHROOMLIGHT : Material.LANTERN);
        }
        List<Block> boxes = new ArrayList<>();
        switch (type) {
            case 1 -> {
                set(w, x, y - 1, z, Material.SOUL_SAND);
                set(w, x, y, z, Material.SOUL_CAMPFIRE);
                for (int[] c : new int[][]{{2, 0}, {-2, 0}, {0, 2}, {0, -2}}) set(w, x + c[0], y, z + c[1], Material.CANDLE);
                for (int k = 0; k < 3; k++) for (int dx = -1; dx <= 1; dx++) if (k < 2 || dx == 0) set(w, x + dx, y + k, z - 4, Material.BONE_BLOCK);
                boxes.add(w.getBlockAt(x, y, z - 3));
            }
            case 2 -> {
                set(w, x, y, z, Material.CAMPFIRE);
                for (int[] c : new int[][]{{-3, 0}, {-3, 1}, {2, -3}}) set(w, x + c[0], y, z + c[1], Material.HAY_BLOCK);
                for (int dx = -1; dx <= 1; dx++) {
                    set(w, x + dx, y, z + 3, Material.CRIMSON_SLAB);
                    set(w, x + dx, y + 3, z + 3, dx == 0 ? Material.RED_WOOL : Material.YELLOW_WOOL);
                    set(w, x + dx, y + 3, z + 4, dx == 0 ? Material.YELLOW_WOOL : Material.RED_WOOL);
                }
                boxes.add(w.getBlockAt(x + 3, y, z));
                boxes.add(w.getBlockAt(x - 2, y, z - 3));
            }
            default -> {
                set(w, x, y, z - 3, Material.BLAST_FURNACE);
                set(w, x + 1, y, z - 3, Material.BLAST_FURNACE);
                set(w, x - 1, y, z - 3, Material.POLISHED_BLACKSTONE_BRICKS);
                set(w, x, y + 1, z - 3, Material.POLISHED_BLACKSTONE_BRICK_WALL);
                set(w, x, y, z, Material.DAMAGED_ANVIL);
                set(w, x - 3, y, z, Material.LAVA_CAULDRON);
                set(w, x + 2, y - 1, z + 2, Material.MAGMA_BLOCK);
                boxes.add(w.getBlockAt(x + 3, y, z));
            }
        }
        for (Block b : boxes) {
            b.setType(type == 2 ? Material.BARREL : Material.CHEST, false);
            if (b.getState(false) instanceof Container c) plugin.structures().fillTable(c.getInventory(), LOOT, 2, 3);
        }
    }

    // ---------------------------------------------------------------- enemigos

    private void tick() {
        if (posts.isEmpty() || !on()) return;
        long now = System.currentTimeMillis(), again = Math.max(5, plugin.getConfig().getInt("mundo.nether.puesto-minutos", 45)) * 60_000L;
        for (Post p : posts) {
            World w = Bukkit.getWorld(p.world);
            if (w == null || !w.isChunkLoaded(p.x >> 4, p.z >> 4)) continue;
            Location c = new Location(w, p.x + 0.5, p.y, p.z + 0.5);
            List<Player> near = new ArrayList<>();
            boolean far = true;
            for (Player pl : w.getPlayers()) {
                double d = pl.getLocation().distance(c);
                far &= d > 80;
                if (d < 26 && !pl.isDead() && (pl.getGameMode() == GameMode.SURVIVAL || pl.getGameMode() == GameMode.ADVENTURE)) near.add(pl);
            }
            if (p.active) {
                p.mobs.removeIf(u -> !(Bukkit.getEntity(u) instanceof LivingEntity le) || le.isDead());
                if (p.mobs.isEmpty()) {
                    p.active = false;
                    p.cleared = now;
                    save();
                    for (Player pl : near) {
                        Txt.send(pl, "<gold>Puesto limpio. <gray>El cofre es tuyo.");
                        Txt.sound(pl, "ui.toast.challenge_complete", 0.8f, 1f);
                        plugin.levels().reward(pl, 150, 40);
                    }
                } else if (far) {
                    for (UUID u : p.mobs) if (Bukkit.getEntity(u) != null) Bukkit.getEntity(u).remove();
                    p.mobs.clear();
                    p.active = false;
                }
            } else if (!near.isEmpty() && now - p.cleared > again && w.getDifficulty() != org.bukkit.Difficulty.PEACEFUL) guard(p, c, near);
        }
    }

    void guard(Post p, Location c, List<Player> near) {
        p.active = true;
        EntityType[] kinds = p.type == 2 ? new EntityType[]{EntityType.PIGLIN_BRUTE, EntityType.WITHER_SKELETON} : p.type == 1
                ? new EntityType[]{EntityType.WITHER_SKELETON, EntityType.SKELETON} : new EntityType[]{EntityType.BLAZE, EntityType.WITHER_SKELETON};
        int tier = 1;
        for (Player pl : near) tier = Math.max(tier, plugin.levels().tier(pl));
        int n = 3 + Math.min(4, near.size());
        for (int i = 0; i < n; i++) {
            Location at = plugin.mobs().spawnSpot(c, 4);
            if (!(c.getWorld().spawnEntity(at, i == 0 ? EntityType.WITHER_SKELETON : kinds[i % kinds.length]) instanceof LivingEntity le)) continue;
            le.setPersistent(false);
            le.setRemoveWhenFarAway(false);
            if (le instanceof org.bukkit.entity.PiglinAbstract pg) pg.setImmuneToZombification(true);
            if (i == 0) {
                plugin.mobs().corrupt(le, tier);
                plugin.traits().makeElite(le, 2);
                le.addScoreboardTag(CAPTAIN);
            }
            p.mobs.add(le.getUniqueId());
        }
        for (Player pl : near) {
            pl.showTitle(net.kyori.adventure.title.Title.title(Txt.mm(NAMES[p.type]), Txt.mm("<gray>Puesto de ceniza · vence a su capitán")));
            Txt.sound(pl, "entity.wither_skeleton.ambient", 1f, 0.6f);
        }
    }

    // ---------------------------------------------------------------- materiales

    private void drop(Location l, String id, int n) {
        ItemStack it = plugin.items().create(id, n);
        if (it != null) l.getWorld().dropItemNaturally(l, it);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent e) {
        LivingEntity le = e.getEntity();
        if (le.getScoreboardTags().contains(CAPTAIN) && on()) {
            drop(le.getLocation(), "nucleo_brasa", 1);
            drop(le.getLocation(), "ceniza_viva", 2);
            return;
        }
        if (le.getKiller() == null || !(le instanceof Enemy) || le.getWorld().getEnvironment() != World.Environment.NETHER || !on()) return;
        double ch = le.getType() == EntityType.MAGMA_CUBE ? 0.08 : 0.28;   // los cubos se parten: menos cada uno
        if (ThreadLocalRandom.current().nextDouble() < ch * plugin.levels().lootMultiplier(le.getKiller())) drop(le.getLocation(), "ceniza_viva", 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMine(BlockBreakEvent e) {
        Material m = e.getBlock().getType();
        if (m != Material.NETHER_QUARTZ_ORE && m != Material.NETHER_GOLD_ORE && m != Material.ANCIENT_DEBRIS) return;
        Player p = e.getPlayer();
        // con toque de seda la mena se podría poner y picar sin fin
        if (p.getGameMode() == GameMode.CREATIVE || p.getInventory().getItemInMainHand().containsEnchantment(Enchantment.SILK_TOUCH) || !on()) return;
        if (e.getBlock().getDrops(p.getInventory().getItemInMainHand(), p).isEmpty() || m == Material.ANCIENT_DEBRIS) return;
        if (ThreadLocalRandom.current().nextDouble() < 0.09) {
            drop(e.getBlock().getLocation().add(0.5, 0.5, 0.5), "cristal_igneo", 1);
            Txt.sound(p, "block.amethyst_block.break", 1f, 1.4f);
        }
    }

    // ---------------------------------------------------------------- prueba automática

    /** Construye los tres puestos en el Nether y saca a sus enemigos. null = todo bien. */
    public String selfTest(World w) {
        StringBuilder bad = new StringBuilder();
        for (int t = 0; t < NAMES.length; t++) {
            int x = 8 + t * 16, z = 8, y = 60;
            w.getChunkAt(x >> 4, z >> 4).load(true);
            build(w, x, y, z, t, new Random(t));
            int boxes = 0, items = 0;
            for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++)
                if (w.getBlockAt(x + dx, y, z + dz).getState(false) instanceof Container c && !(c instanceof org.bukkit.block.Furnace)) {
                    boxes++;
                    for (ItemStack it : c.getInventory().getContents()) if (it != null) items++;
                }
            if (boxes < 1 || items < 3) bad.append(t).append(": ").append(boxes).append(" cofres con ").append(items).append(" cosas; ");
            Post p = new Post();
            p.type = t;
            guard(p, new Location(w, x + 0.5, y, z + 0.5), List.of());
            int cap = 0;
            for (UUID u : p.mobs) if (Bukkit.getEntity(u) != null) {
                if (Bukkit.getEntity(u).getScoreboardTags().contains(CAPTAIN)) cap++;
                Bukkit.getEntity(u).remove();
            }
            if (p.mobs.size() != 3 || cap != 1) bad.append(t).append(": ").append(p.mobs.size()).append(" enemigos, ").append(cap).append(" capitán; ");
        }
        return bad.isEmpty() ? null : bad.toString();
    }
}
