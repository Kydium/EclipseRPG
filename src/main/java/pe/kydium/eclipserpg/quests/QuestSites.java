package pe.kydium.eclipserpg.quests;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.AbstractSkeleton;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.loot.Lootable;
import org.bukkit.persistence.PersistentDataType;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.data.PlayerData;
import pe.kydium.eclipserpg.mobs.Raids;
import pe.kydium.eclipserpg.util.AsyncChunks;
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
import java.util.function.Consumer;

/**
 * Los lugares de las misiones: nada aparece por aceptar.
 * - "aparecen:" sin estructura: una guarida lejos del pueblo; los enemigos ya están allí cuando llegas.
 * - "resiste…": un puesto que defender fuera del pueblo; la horda llega cuando tú llegas.
 * - Los cofres de tesoros, estructuras y mazmorras traen parte de lo que pide tu misión.
 */
public final class QuestSites implements Listener {

    /** Qué tan cerca hay que estar para empezar a defender, y cuánto se puede uno alejar. */
    static final int ARRIVE = 12, STAY = 30;
    private static final int SEE = 48;

    private final EclipseRPG plugin;
    private final QuestManager qm;
    private final NamespacedKey searched, placed;
    private final Set<String> searching = new HashSet<>();
    /** jugador;misión → enemigos de su guarida */
    private final Map<String, Set<UUID>> lairs = new HashMap<>();
    private final Map<String, Integer> refill = new HashMap<>();
    private final Set<String> greeted = new HashSet<>();

    QuestSites(EclipseRPG plugin, QuestManager qm) {
        this.plugin = plugin;
        this.qm = qm;
        this.searched = new NamespacedKey(plugin, "cofre_buscado");
        this.placed = new NamespacedKey(plugin, "cofre_puesto");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 70L, 20L);
    }

    // ---------------------------------------------------------------- qué misiones tienen lugar

    static boolean hold(Quest q) {
        for (Quest.Objective o : q.objectives) if (o.type == Quest.Type.SOBREVIVIR) return true;
        return false;
    }

    static boolean lair(Quest q) {
        return q.structure == null && !q.spawns.isEmpty();
    }

    static boolean needsSite(Quest q) {
        return q.structure == null && (hold(q) || lair(q));
    }

    /** El lugar de la misión, o null si todavía no se ha elegido. */
    public Location of(Player p, Quest q) {
        if (q.structure != null) {
            if (!hold(q)) return null;
            var i = plugin.structures().nearest(q.structure, p.getLocation());
            World w = i == null ? null : Bukkit.getWorld(i.world);
            return w == null ? null : new Location(w, i.x + 0.5, i.y + 1, i.z + 0.5);
        }
        return QuestExtras.readSpot(plugin.data().get(p), key(q));
    }

    /** Hasta dónde se puede uno alejar mientras defiende. */
    int stay(Player p, Quest q) {
        if (q.structure == null) return STAY;
        var i = plugin.structures().nearest(q.structure, p.getLocation());
        return i == null ? STAY : Math.max(STAY, Math.max(i.rx, i.rz) + 14);
    }

    int arrive(Player p, Quest q) {
        return q.structure == null ? ARRIVE : stay(p, q) - 8;
    }

    private static String key(Quest q) {
        return "lugar:" + q.id + ":";
    }

    void clear(Player p, Quest q) {
        QuestExtras.put(plugin.data().get(p), key(q), null);
        forget(p.getUniqueId() + ";" + q.id);
    }

    // ---------------------------------------------------------------- elegir el lugar

    void ensure(Player p, Quest q) {
        if (!needsSite(q) || of(p, q) != null) return;
        // si un amigo tiene la misma misión, se va al mismo sitio
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o == p || !q.equals(qm.current(o)) || !plugin.data().get(o).questAccepted) continue;
            Location l = of(o, q);
            if (l != null) {
                save(p, q, l);
                return;
            }
        }
        String k = p.getUniqueId() + ";" + q.id;
        if (!searching.add(k)) return;
        Location npc = q.npc == null ? null : plugin.npcEntities().spotOf(q.npc);
        Location from = npc != null ? npc : p.getLocation();
        Location center = from;
        int r = 0;
        Location v = plugin.village().center();
        if (v != null && v.getWorld() == from.getWorld() && flat(v, from) < plugin.village().radius() + 12) {
            center = v;
            r = plugin.village().radius();
        } else for (var i : plugin.structures().instances()) {
            if (!i.id.startsWith(pe.kydium.eclipserpg.city.CityManager.PREFIX) || !i.world.equals(from.getWorld().getName())) continue;
            Location c = new Location(from.getWorld(), i.x + 0.5, i.y, i.z + 0.5);
            int cr = Math.max(i.rx, i.rz);
            if (flat(c, from) < cr + 12) {
                center = c;
                r = cr;
                break;
            }
        }
        boolean lair = lair(q);
        int min = r + (lair ? cfg("misiones.guarida.distancia-min", 100) : r == 0 ? 40 : 14);
        int max = r + (lair ? cfg("misiones.guarida.distancia-max", 260) : r == 0 ? 90 : 34);
        UUID who = p.getUniqueId();
        find(center, min, Math.max(min + 10, max), null, 0, l -> {
            searching.remove(k);
            Player pl = Bukkit.getPlayer(who);
            if (l == null || pl == null || !q.equals(qm.current(pl)) || !plugin.data().get(pl).questAccepted) return;
            if (lair) decorate(l);
            save(pl, q, l);
        });
    }

    private void save(Player p, Quest q, Location l) {
        QuestExtras.writeSpot(plugin.data().get(p), key(q), l);
        boolean same = l.getWorld() == p.getWorld();
        String where = same ? " a <white>" + (int) flat(l, p.getLocation()) + " bloques</white> al " + Raids.direction(p.getLocation(), l) : "";
        Txt.send(p, lair(q) ? "<red>☠ Su guarida está" + where + ". <gray>Sigue el <gold>punto dorado</gold>: te esperan allí."
                : "<gold>🛡 Hay que defender un puesto" + where + ". <gray>Sigue el <gold>punto dorado</gold>: la horda llega cuando tú llegues.");
    }

    private int cfg(String path, int def) {
        return plugin.getConfig().getInt(path, def);
    }

    static double flat(Location a, Location b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    /**
     * Un sitio seco y parejo en la superficie, entre min y max bloques de un punto, fuera de pueblos y estructuras.
     * Los chunks se cargan en otro hilo: no congela el servidor. Da null si no encontró.
     */
    private int dodged;   // puntos en el agua seguidos (siempre en el hilo del servidor)

    public void find(Location center, int min, int max, Location awayFrom, int tries, Consumer<Location> done) {
        if (tries >= 40) {
            done.accept(null);
            return;
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        World w = center.getWorld();
        double a = r.nextDouble() * Math.PI * 2, d = min + r.nextDouble() * (max - min);
        int x = center.getBlockX() + (int) Math.round(Math.cos(a) * d), z = center.getBlockZ() + (int) Math.round(Math.sin(a) * d);
        Location at = new Location(w, x + 0.5, 0, z + 0.5);
        if (!w.getWorldBorder().isInside(at) || awayFrom != null && awayFrom.getWorld() == w && flat(awayFrom, at) < min / 2.0 && tries < 30) {
            find(center, min, max, awayFrom, tries + 1, done);
            return;
        }
        // mar o río: se descarta sin generar el terreno (en costas y océanos ahorra muchísimo)
        String biome = w.getComputedBiome(x, w.getSeaLevel(), z).getKey().getKey();
        if (w.getEnvironment() == World.Environment.NORMAL && dodged < 60 && (biome.contains("ocean") || biome.contains("river"))) {
            dodged++;
            find(center, min, max, awayFrom, tries, done);
            return;
        }
        dodged = 0;
        AsyncChunks.load(w, AsyncChunks.area(x - 4, z - 4, x + 4, z + 4)).whenComplete((v, err) -> {
            Runnable next = () -> {
                Location l = err != null ? null : surface(w, x, z);
                if (l != null) done.accept(l);
                else find(center, min, max, awayFrom, tries + 1, done);
            };
            if (Bukkit.isPrimaryThread() && tries % 8 != 7) next.run();
            else Bukkit.getScheduler().runTask(plugin, next);
        });
    }

    private Location surface(World w, int x, int z) {
        if (w.getEnvironment() != World.Environment.NORMAL) {
            Location c = plugin.mobs().spawnSpot(new Location(w, x + 0.5, 64, z + 0.5), 4);
            return c.getBlock().isPassable() && c.getBlock().getRelative(0, -1, 0).getType().isSolid() ? c : null;
        }
        int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES), lo = y, hi = y;
        for (int[] o : new int[][]{{4, 0}, {-4, 0}, {0, 4}, {0, -4}}) {
            int yy = w.getHighestBlockYAt(x + o[0], z + o[1], HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (w.getBlockAt(x + o[0], yy, z + o[1]).isLiquid()) return null;
            lo = Math.min(lo, yy);
            hi = Math.max(hi, yy);
        }
        Block ground = w.getBlockAt(x, y, z);
        if (hi - lo > 5 || !ground.getType().isSolid() || ground.getType().name().endsWith("_LOG") || y < w.getSeaLevel() - 4) return null;
        Location l = new Location(w, x + 0.5, y + 1, z + 0.5);
        Location v = plugin.village().center();
        if (v != null && v.getWorld() == w && flat(v, l) < plugin.village().radius() + 8 || plugin.cities().inside(l, 8)
                || plugin.structures().at(l, 6) != null) return null;
        return l;
    }

    /** Aire, hierba, nieve fina… algo que se puede quitar. */
    private static boolean clear(Block b) {
        return b.isReplaceable() && !b.isLiquid();
    }

    /** Señales de que algo vive ahí: fogata de almas, huesos y telarañas. */
    void decorate(Location l) {
        World w = l.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (clear(l.getBlock())) l.getBlock().setType(Material.SOUL_CAMPFIRE, false);
        Material[] things = {Material.BONE_BLOCK, Material.COBWEB, Material.BONE_BLOCK, Material.SKELETON_SKULL, Material.COBWEB, Material.BONE_BLOCK, Material.SKELETON_SKULL};
        for (Material m : things) {
            double a = r.nextDouble() * Math.PI * 2, d = 2.5 + r.nextDouble() * 3.5;
            int x = l.getBlockX() + (int) Math.round(Math.cos(a) * d), z = l.getBlockZ() + (int) Math.round(Math.sin(a) * d);
            int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Block b = w.getBlockAt(x, y + 1, z);
            if (Math.abs(y + 1 - l.getBlockY()) <= 3 && w.getBlockAt(x, y, z).getType().isSolid() && clear(b)) b.setType(m, false);
        }
    }

    // ---------------------------------------------------------------- guaridas

    private void tick() {
        Set<String> alive = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Quest q = qm.current(p);
            if (q == null || !plugin.data().get(p).questAccepted || !needsSite(q) || qm.isComplete(p, q)) continue;
            String k = p.getUniqueId() + ";" + q.id;
            alive.add(k);
            Location l = of(p, q);
            if (l == null) {
                ensure(p, q);
                continue;
            }
            if (!lair(q)) continue;
            double d = l.getWorld() == p.getWorld() ? flat(l, p.getLocation()) : 9999;
            Set<UUID> group = lairs.get(k);
            if (group == null) {
                if (d <= SEE && !p.isDead()) lairs.put(k, populate(l, q));
                continue;
            }
            if (d > SEE * 2.5) {      // se fue: se guardan hasta que vuelva
                forget(k);
                continue;
            }
            if (d <= 20 && greeted.add(k)) {
                p.showTitle(Title.title(Txt.mm("<red>⚔"), Txt.mm("<gray>¡La guarida!"),
                        Title.Times.times(Duration.ofMillis(150), Duration.ofSeconds(2), Duration.ofMillis(400))));
                Txt.sound(p, "entity.evoker.prepare_attack", 1f, 0.8f);
            }
            group.removeIf(u -> !(Bukkit.getEntity(u) instanceof LivingEntity le) || le.isDead());
            // si la misión pide más de los que había, salen más mientras sigas ahí
            if (group.isEmpty() && d <= SEE && !p.isDead() && killsLeft(p, q)) {
                int c = refill.merge(k, 1, Integer::sum);
                if (c >= 8) {
                    refill.remove(k);
                    lairs.put(k, populate(l, q));
                    p.sendActionBar(Txt.mm("<red>☠ ¡Salen más de la guarida!"));
                }
            }
        }
        for (String k : new ArrayList<>(lairs.keySet())) if (!alive.contains(k)) forget(k);
    }

    private boolean killsLeft(Player p, Quest q) {
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            if ((o.type == Quest.Type.MATAR || o.type == Quest.Type.MOB) && qm.progressOf(p, q, i) < o.amount) return true;
        }
        return false;
    }

    /** Pone a los enemigos alrededor de la fogata, tranquilos hasta que te vean. */
    Set<UUID> populate(Location l, Quest q) {
        Set<UUID> out = new HashSet<>();
        for (Quest.Spawn sp : q.spawns)
            for (int i = 0; i < sp.amount(); i++) {
                LivingEntity le = plugin.mobs().spawn(sp.mob(), plugin.mobs().spawnSpot(l, 6));
                if (le == null) continue;
                le.setRemoveWhenFarAway(false);
                if (le instanceof Zombie z) z.setShouldBurnInDay(false);
                if (le instanceof AbstractSkeleton s) s.setShouldBurnInDay(false);
                out.add(le.getUniqueId());
            }
        return out;
    }

    private void forget(String k) {
        greeted.remove(k);
        refill.remove(k);
        Set<UUID> g = lairs.remove(k);
        if (g == null) return;
        for (UUID u : g) {
            Entity e = Bukkit.getEntity(u);
            if (!(e instanceof LivingEntity le)) continue;
            le.setRemoveWhenFarAway(true);
            boolean seen = false;
            for (Player o : le.getWorld().getPlayers()) if (o.getLocation().distanceSquared(le.getLocation()) < SEE * SEE) seen = true;
            if (!seen) le.remove();
        }
    }

    /** Círculo de luz alrededor del puesto que hay que defender. */
    static void ring(Player p, Location c, int r) {
        for (int i = 0; i < 40; i++) {
            double a = Math.PI * 2 * i / 40;
            int x = (int) Math.floor(c.getX() + Math.cos(a) * r), z = (int) Math.floor(c.getZ() + Math.sin(a) * r);
            if (!c.getWorld().isChunkLoaded(x >> 4, z >> 4)) continue;
            double y = c.getWorld().getEnvironment() == World.Environment.NORMAL ? c.getWorld().getHighestBlockYAt(x, z) + 1.2 : c.getY() + 0.3;
            p.spawnParticle(Particle.FLAME, x + 0.5, y, z + 0.5, 1, 0, 0, 0, 0);
        }
    }

    // ---------------------------------------------------------------- cofres con lo que buscas

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (e.getBlockPlaced().getState() instanceof Container c) {   // los cofres de los jugadores no dan nada
            c.getPersistentDataContainer().set(placed, PersistentDataType.BYTE, (byte) 1);
            c.update(true, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onOpen(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || b == null || e.getHand() != EquipmentSlot.HAND || e.useInteractedBlock() == Event.Result.DENY) return;
        if (b.getType() != Material.CHEST && b.getType() != Material.TRAPPED_CHEST && b.getType() != Material.BARREL) return;
        Player p = e.getPlayer();
        Quest q = qm.current(p);
        PlayerData d = plugin.data().get(p);
        if (q == null || !d.questAccepted || !(b.getState() instanceof Container st)) return;
        Location t = qm.extras().treasureOf(p, q);
        boolean treasure = t != null && t.getBlock().equals(b);
        if (!treasure && !storyChest(b, st)) return;
        String mark = p.getUniqueId() + ":" + q.id + ";";
        String seen = st.getPersistentDataContainer().getOrDefault(searched, PersistentDataType.STRING, "");
        if (seen.contains(mark)) return;
        List<ItemStack> give = wanted(p, q, treasure);
        if (give == null) return;
        st.getPersistentDataContainer().set(searched, PersistentDataType.STRING, seen + mark);
        st.update(true, false);
        if (give.isEmpty()) return;
        put(b, give);
        List<String> names = new ArrayList<>();
        for (ItemStack it : give) names.add(it.getAmount() + " × " + Txt.plain(it.effectiveName()));
        Txt.send(p, "<gold>✦ Aquí hay algo que buscabas: <white>" + String.join(", ", names));
        Txt.sound(p, "entity.experience_orb.pickup", 0.8f, 0.8f);
    }

    /** ¿Es un cofre del mundo (mazmorra, estructura o de Minecraft sin abrir) y no uno puesto por un jugador? */
    private boolean storyChest(Block b, Container st) {
        if (st.getPersistentDataContainer().has(placed)) return false;
        if (st instanceof Lootable lt && lt.hasLootTable()) return true;
        Location l = b.getLocation();
        if (plugin.dungeons().actAt(l) > 0) return true;
        var i = plugin.structures().at(l, 0);
        return i != null && !i.id.startsWith(pe.kydium.eclipserpg.city.CityManager.PREFIX);
    }

    /** Lo que le falta para esta misión (y la etapa siguiente). null = no le falta ningún objeto. */
    private List<ItemStack> wanted(Player p, Quest q, boolean treasure) {
        List<ItemStack> out = new ArrayList<>();
        boolean any = false;
        List<Quest> qs = new ArrayList<>(List.of(q));
        Quest n = qm.byNumber(q.number + 1);
        if (n != null && n.stage == q.stage + 1 && n.name.equals(q.name)) qs.add(n);
        java.util.Map<List<String>, Integer> asked = new java.util.HashMap<>();   // lo mismo en dos etapas cuenta una vez
        for (Quest x : qs)
            for (int i = 0; i < x.objectives.size(); i++) {
                Quest.Objective o = x.objectives.get(i);
                if (!o.isInventory()) continue;
                int miss = x == q && o.type == Quest.Type.TENER && qm.progressOf(p, q, i) >= o.amount ? 0 : o.amount - qm.countItems(p, o);
                miss -= asked.getOrDefault(o.targets, 0);
                if (miss <= 0) continue;
                asked.merge(o.targets, miss, Integer::sum);
                any = true;
                out.addAll(share(o, miss, treasure));
            }
        return any ? out : null;
    }

    /** Un tesoro trae todo lo que falta; los demás cofres, una tercera parte (lo que es único, la mitad de las veces). */
    List<ItemStack> share(Quest.Objective o, int miss, boolean all) {
        List<ItemStack> out = new ArrayList<>();
        ItemStack base = sample(o);
        if (base == null || !all && miss == 1 && ThreadLocalRandom.current().nextBoolean()) return out;
        int n = all ? miss : (miss + 2) / 3, max = Math.max(1, base.getMaxStackSize());
        for (int g = 0; n > 0 && g < 9; g++) {
            ItemStack it = base.clone();
            it.setAmount(Math.min(max, n));
            n -= it.getAmount();
            out.add(it);
        }
        return out;
    }

    private ItemStack sample(Quest.Objective o) {
        for (String t : o.targets) {
            if (t.equals("*") || t.contains("potion")) continue;
            if (!t.startsWith("custom:") && Material.matchMaterial(t) == null) continue;
            ItemStack it = plugin.shops().buildSpec(t.startsWith("custom:") ? t : "material:" + t.toUpperCase(java.util.Locale.ROOT), 1);
            if (it != null && !it.getType().isAir()) return it;
        }
        return null;
    }

    static void put(Block b, List<ItemStack> items) {
        if (!(b.getState(false) instanceof Container c)) return;
        Inventory inv = c.getInventory();
        for (ItemStack it : items)
            for (ItemStack left : inv.addItem(it).values()) b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 1.1, 0.5), left);
    }

    // ---------------------------------------------------------------- prueba automática

    public void selfTest(Location l, java.util.function.BiConsumer<Boolean, String> check) {
        Quest q = new Quest();
        q.id = "prueba_guarida";
        q.name = "Prueba";
        q.spawns.add(new Quest.Spawn("esqueleto_corrompido", 3));
        check.accept(needsSite(q) && lair(q) && !hold(q), "«aparecen» sin estructura espera en una guarida");
        l.getChunk().load();
        decorate(l);
        Set<UUID> g = populate(l, q);
        check.accept(g.size() == 3 && l.getBlock().getType() == Material.SOUL_CAMPFIRE, "la guarida tiene su fogata y sus enemigos (" + g.size() + "/3)");
        for (UUID u : g) if (Bukkit.getEntity(u) != null) Bukkit.getEntity(u).remove();
        Quest.Objective o = new Quest.Objective();
        o.type = Quest.Type.ENTREGAR;
        o.targets.add("ink_sac");
        o.amount = 16;
        Block b = qm.extras().bury(l.clone().add(3, 0, 0)).getBlock();
        put(b, share(o, 16, true));
        int n = 0;
        if (b.getState(false) instanceof Container c) for (ItemStack it : c.getInventory().getContents()) if (it != null && it.getType() == Material.INK_SAC) n += it.getAmount();
        check.accept(n >= 16, "el cofre del tesoro trae lo que pide la misión (" + n + "/16 sacos de tinta)");
        int third = 0;
        for (ItemStack it : share(o, 16, false)) third += it.getAmount();
        check.accept(third == 6, "los demás cofres traen un tercio (" + third + "/16)");
    }
}
