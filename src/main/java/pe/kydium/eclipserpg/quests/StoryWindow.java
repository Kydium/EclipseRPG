package pe.kydium.eclipserpg.quests;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Bed;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.data.PlayerData;
import pe.kydium.eclipserpg.story.StoryDoc;
import pe.kydium.eclipserpg.util.Txt;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * La historia se cuenta en la misma ventana con la que hablas con los NPC, también cuando no estás delante de ellos.
 * La ventana tapa la pantalla, así que espera a que sea seguro abrirla: sin enemigos encima, sin golpes recientes,
 * con los pies en el suelo y sin otro menú abierto. Mientras tanto avisa en la barra de acción.
 */
public final class StoryWindow implements Listener {

    /** Algo que contar: solo se abre si "valid" sigue siendo cierto cuando le toca. */
    private record Scene(String speaker, List<String> lines, List<DialogUI.Button> buttons, boolean escape, BooleanSupplier valid, long from) {}

    private static final long CALM_MS = 4000;
    private static final String INTRO = "intro";

    private final EclipseRPG plugin;
    private final QuestManager qm;
    private final DialogUI ui;
    private final Map<UUID, Deque<Scene>> queue = new HashMap<>();
    private final Map<UUID, Long> fight = new HashMap<>(), joined = new HashMap<>(), reading = new HashMap<>();
    private final Set<UUID> waking = new HashSet<>();
    private int clock;

    StoryWindow(EclipseRPG plugin, QuestManager qm, DialogUI ui) {
        this.plugin = plugin;
        this.qm = qm;
        this.ui = ui;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 60L, 10L);
    }

    /** Pone una escena en la cola. Con escape = false hay que pulsar un botón. */
    void add(Player p, String speaker, List<String> lines, List<DialogUI.Button> buttons, boolean escape, BooleanSupplier valid) {
        queue.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>())
                .add(new Scene(speaker, List.copyOf(lines), List.copyOf(buttons), escape, valid, System.currentTimeMillis() + 1500));
    }

    void add(Player p, String speaker, List<String> lines) {
        add(p, speaker, lines, List.of(new DialogUI.Button("<yellow>Continuar", null, null)), true, () -> true);
    }

    /** ¿Tiene algo pendiente de leer, o una ventana delante? */
    public boolean busy(Player p) {
        Deque<Scene> q = queue.get(p.getUniqueId());
        return q != null && !q.isEmpty() || waking.contains(p.getUniqueId()) || DialogUI.open(p);
    }

    private void tick() {
        clock++;
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID u = p.getUniqueId();
            if (reading.containsKey(u) && !DialogUI.open(p)) reading.remove(u);
            if (clock % 2 == 0) intro(p, now);
            Deque<Scene> q = queue.get(u);
            if (q == null) continue;
            while (!q.isEmpty() && !q.peek().valid.getAsBoolean()) q.poll();
            if (q.isEmpty()) {
                queue.remove(u);
                continue;
            }
            Scene s = q.peek();
            if (now < s.from || DialogUI.open(p)) continue;
            if (!calm(p, now)) {
                if (clock % 4 == 0 && now > s.from + 2500) Txt.actionbar(p, "<yellow>💬 " + s.speaker.replaceAll(" <dark_gray>·.*", "")
                        + " <gray>· lo lees cuando estés a salvo");
                continue;
            }
            q.poll();
            reading.put(u, now);
            ui.show(p, s.speaker, s.lines, s.buttons, s.escape);
            Txt.sound(p, "item.book.page_turn", 0.8f, 1.1f);
        }
    }

    private boolean calm(Player p, long now) {
        if (p.isDead() || p.isSleeping() || p.isGliding() || p.getFallDistance() > 2) return false;
        if (now - fight.getOrDefault(p.getUniqueId(), 0L) < CALM_MS) return false;
        InventoryType top = p.getOpenInventory().getType();
        if (top != InventoryType.CRAFTING && top != InventoryType.CREATIVE) return false;
        for (Entity e : p.getNearbyEntities(12, 6, 12)) if (e instanceof Mob m && p.equals(m.getTarget())) return false;
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        // mientras lee una escena que se abrió sola, nadie le pega (30 s como mucho)
        if (e.getEntity() instanceof Player p && reading.containsKey(p.getUniqueId()) && DialogUI.open(p)
                && System.currentTimeMillis() - reading.get(p.getUniqueId()) < 30_000) e.setCancelled(true);
        else if (e.getDamager() instanceof Player p && e.getEntity() instanceof Enemy) fight.put(p.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) fight.put(p.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        joined.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        queue.remove(u);
        fight.remove(u);
        joined.remove(u);
        reading.remove(u);
        waking.remove(u);
        DialogUI.closed(u);
    }

    // ================================================================ INTRODUCCIÓN

    /** Jugador nuevo: despierta en una cama de la aldea y le cuentan cómo llegó. */
    private void intro(Player p, long now) {
        List<StoryDoc.Page> pages = plugin.story().doc() == null ? List.of() : plugin.story().doc().intro;
        if (pages.isEmpty() || !ui.enabled() || waking.contains(p.getUniqueId()) || p.isDead()) return;
        PlayerData d = plugin.data().get(p);
        Quest q = qm.current(p);
        if (q == null || d.questIndex != 0 || d.questAccepted || d.flags.contains(INTRO)) return;
        Long since = joined.get(p.getUniqueId());
        if (since == null || now - since < 4000) return;
        // el aviso del paquete de texturas también es una pantalla: primero que lo conteste
        if (!plugin.resourcePack().answered(p) && now - since < 45_000) return;
        if (plugin.village().building() || plugin.village().center() == null) return;
        Location bed = bed(q.npc);
        if (bed == null) return;
        waking.add(p.getUniqueId());
        PotionEffectType blind = PotionEffectType.BLINDNESS;
        p.addPotionEffect(new PotionEffect(blind, 90, 0, false, false));
        p.teleport(bed);
        p.showTitle(Title.title(Txt.mm("<gray>…"), Txt.mm("<dark_gray>Una campana, muy lejos."),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(2600), Duration.ofMillis(900))));
        Txt.sound(p, "block.bell.resonate", 0.6f, 0.6f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> page(p, q, pages, 0), 65L);
    }

    private void page(Player p, Quest q, List<StoryDoc.Page> pages, int i) {
        if (!p.isOnline() || !waking.contains(p.getUniqueId())) return;
        if (i >= pages.size()) {
            PlayerData d = plugin.data().get(p);
            d.flags.add(INTRO);
            d.dirty = true;
            waking.remove(p.getUniqueId());
            if (q.equals(qm.current(p)) && !d.questAccepted) qm.talk(p, q.npc);
            return;
        }
        StoryDoc.Page g = pages.get(i);
        ui.show(p, plugin.npcs().name(g.npc), g.lines, List.of(new DialogUI.Button("<green>➜ <white>" + g.reply, null, () -> page(p, q, pages, i + 1))), false);
        Txt.sound(p, "entity.villager.ambient", 0.5f, 0.8f);
        // si la ventana se pierde (otro plugin, recarga…) se vuelve a mostrar
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && waking.contains(p.getUniqueId()) && !DialogUI.open(p)) waking.remove(p.getUniqueId());
        }, 20L * 125);
    }

    /** Encima de la cama más cercana a ese NPC; si no hay ninguna, a su lado. */
    public Location bed(String npc) {
        Location c = plugin.npcEntities().spotOf(npc);
        if (c == null) return null;
        Location best = null;
        double near = Double.MAX_VALUE;
        Block o = c.getBlock();
        for (int x = -24; x <= 24; x++) for (int z = -24; z <= 24; z++) for (int y = -4; y <= 8; y++) {
            Block b = o.getRelative(x, y, z);
            if (!Tag.BEDS.isTagged(b.getType()) || !(b.getBlockData() instanceof Bed bd) || bd.getPart() != Bed.Part.HEAD) continue;
            if (!b.getRelative(0, 1, 0).isPassable() || !b.getRelative(0, 2, 0).isPassable()) continue;
            double dist = x * x + z * z + y * y * 4;
            if (dist >= near) continue;
            near = dist;
            best = b.getLocation().add(0.5, 0.6, 0.5);
            best.setDirection(bd.getFacing().getOppositeFace().getDirection());
            best.setPitch(-35);   // mirando al techo
        }
        return best != null ? best : plugin.mobs().spawnSpot(c, 2);
    }
}
