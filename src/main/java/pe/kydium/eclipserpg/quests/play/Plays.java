package pe.kydium.eclipserpg.quests.play;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.data.PlayerData;
import pe.kydium.eclipserpg.quests.Quest;
import pe.kydium.eclipserpg.quests.QuestManager;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Mecánicas propias de las misiones principales: cada una se usa UNA vez en la historia.
 * Se arman solas al aceptar (o al volver a entrar) y se repiten si se falla.
 */
public final class Plays implements Listener {

    public static final Set<Quest.Type> TYPES = Set.of(Quest.Type.INCENDIO, Quest.Type.FORJAR, Quest.Type.RASTRO);

    private final EclipseRPG plugin;
    private final QuestManager qm;
    private final Map<UUID, Play> plays = new HashMap<>();
    private final Map<UUID, Integer> wait = new HashMap<>();   // jugador → tick en el que puede volver a intentarlo
    private int clock;

    public Plays(EclipseRPG plugin, QuestManager qm) {
        this.plugin = plugin;
        this.qm = qm;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 1L);
    }

    public static Play create(EclipseRPG plugin, Quest q, Quest.Objective o) {
        return switch (o.type) {
            case INCENDIO -> new Incendio(plugin, q, o);
            case FORJAR -> new Forja(plugin, q, o);
            case RASTRO -> new Rastro(plugin, q, o);
            default -> null;
        };
    }

    private Quest.Objective pending(Player p, Quest q) {
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            if (TYPES.contains(o.type) && qm.progressOf(p, q, i) < o.amount) return o;
        }
        return null;
    }

    private void tick() {
        clock++;
        if (clock % 10 == 0) for (Player p : Bukkit.getOnlinePlayers()) check(p);
        for (Play y : new LinkedHashSet<>(plays.values())) {
            if (!y.over) {
                try {
                    y.t++;
                    y.tick();
                } catch (RuntimeException ex) {
                    plugin.getLogger().log(java.util.logging.Level.WARNING, "Falló la mecánica " + y.obj.type + "; se vuelve a armar", ex);
                    y.over = true;
                }
            }
            if (y.over) {
                for (UUID u : y.who) wait.put(u, clock + 100);
                plays.values().removeIf(x -> x == y);
                y.dispose();
            }
        }
    }

    private void check(Player p) {
        UUID id = p.getUniqueId();
        Quest q = qm.current(p);
        PlayerData d = plugin.data().get(p);
        Quest.Objective o = q == null || !d.questAccepted ? null : pending(p, q);
        Play y = plays.get(id);
        if (y != null && (o == null || o.type != y.obj.type || !q.id.equals(y.quest.id))) {
            clear(p);
            y = null;
        }
        if (o == null || y != null || p.isDead() || wait.getOrDefault(id, 0) > clock) return;
        // un amigo cerca con la misma misión: la misma partida
        for (Player f : p.getWorld().getPlayers()) {
            Play fy = f == p ? null : plays.get(f.getUniqueId());
            if (fy != null && !fy.over && fy.shared() && fy.quest.id.equals(q.id) && fy.obj.type == o.type
                    && f.getLocation().distanceSquared(p.getLocation()) < 96 * 96) {
                fy.who.add(id);
                plays.put(id, fy);
                return;
            }
        }
        Play n = create(plugin, q, o);
        if (n == null) return;
        n.who.add(id);
        boolean ok = false;
        try {
            ok = n.begin(p.getLocation());
        } catch (RuntimeException ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "No se pudo armar la mecánica " + o.type, ex);
        }
        if (ok) plays.put(id, n);
        else {
            n.dispose();
            wait.put(id, clock + 40);
        }
    }

    public boolean playing(Player p, Quest.Type type) {
        Play y = plays.get(p.getUniqueId());
        return y != null && !y.over && y.obj.type == type;
    }

    public void clear(Player p) {
        Play y = plays.remove(p.getUniqueId());
        if (y == null) return;
        y.leave(p.getUniqueId());
        if (y.who.isEmpty()) y.dispose();
    }

    /** Punto dorado: el de la partida, o el sitio donde empieza. */
    public Location target(Player p, Quest q, Quest.Objective o) {
        Play y = plays.get(p.getUniqueId());
        if (y != null) return y.target(p);
        return switch (o.type) {
            case INCENDIO -> plugin.village().center();
            case FORJAR -> plugin.npcEntities().spotOf(q.npc);
            default -> null;
        };
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        Play y = plays.get(e.getPlayer().getUniqueId());
        if (y != null && !y.over && y.use(e.getPlayer(), e)) e.setCancelled(true);
    }

    @EventHandler
    public void onSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        Play y = plays.get(e.getPlayer().getUniqueId());
        if (y != null && !y.over) y.swing(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        clear(e.getPlayer());
        wait.remove(e.getPlayer().getUniqueId());
    }
}
