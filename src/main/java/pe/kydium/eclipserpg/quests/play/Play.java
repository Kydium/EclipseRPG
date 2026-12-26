package pe.kydium.eclipserpg.quests.play;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEvent;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.quests.Quest;
import pe.kydium.eclipserpg.util.Txt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Una mecánica de misión en marcha. Cada mecánica de la historia es una clase propia; {@link Plays} las arma y les da reloj. */
public abstract class Play {
    protected final EclipseRPG plugin;
    protected final Quest quest;
    protected final Quest.Objective obj;
    protected final Set<UUID> who = new LinkedHashSet<>();
    protected final List<UUID> ents = new ArrayList<>();
    private final Map<UUID, BossBar> bars = new HashMap<>();
    /** Ticks desde que empezó. */
    protected int t;
    boolean over;

    protected Play(EclipseRPG plugin, Quest quest, Quest.Objective obj) {
        this.plugin = plugin;
        this.quest = quest;
        this.obj = obj;
    }

    /** Arma la mecánica. false = todavía no se puede (se vuelve a intentar enseguida). */
    protected abstract boolean begin(Location at);

    /** Cada tick. */
    protected abstract void tick();

    /** ¿Los amigos con la misma misión que estén cerca juegan la misma partida? */
    protected boolean shared() {
        return true;
    }

    /** Punto dorado del HUD. */
    protected Location target(Player p) {
        return null;
    }

    /** Clic derecho. Devuelve true si la mecánica lo usó (se cancela el clic). */
    protected boolean use(Player p, PlayerInteractEvent e) {
        return false;
    }

    /** Clic izquierdo (golpe al aire o a lo que sea). */
    protected void swing(Player p) {
    }

    protected void stop() {
    }

    protected List<Player> players() {
        List<Player> out = new ArrayList<>();
        for (UUID u : who) {
            Player p = Bukkit.getPlayer(u);
            if (p != null && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR) out.add(p);
        }
        return out;
    }

    protected <E extends Entity> E keep(E e) {
        ents.add(e.getUniqueId());
        e.setPersistent(false);
        e.addScoreboardTag("eclipse_actividad");
        return e;
    }

    protected void bar(Player p, String text, double progress, BossBar.Color color) {
        float f = (float) Math.max(0, Math.min(1, progress));
        BossBar b = bars.get(p.getUniqueId());
        if (b == null) {
            b = BossBar.bossBar(Txt.mm(text), f, color, BossBar.Overlay.PROGRESS);
            bars.put(p.getUniqueId(), b);
            p.showBossBar(b);
        } else {
            b.name(Txt.mm(text));
            b.progress(f);
            b.color(color);
        }
    }

    protected void win(String msg) {
        if (over) return;
        over = true;
        for (Player p : players()) {
            p.showTitle(Title.title(Txt.mm("<green>¡Logrado!"), Txt.mm("<gray>" + msg)));
            Txt.sound(p, "ui.toast.challenge_complete", 0.8f, 1.2f);
            plugin.quests().addProgress(p, obj.type, null, obj.amount, false);
        }
    }

    protected void lose(String why) {
        if (over) return;
        over = true;
        for (Player p : players()) {
            p.showTitle(Title.title(Txt.mm("<red>Otra vez"), Txt.mm("<gray>" + why)));
            Txt.send(p, "<red>✖ " + why + " <gray>Vuelve a empezar en unos segundos.");
            Txt.sound(p, "entity.villager.no", 1f, 0.8f);
        }
    }

    void leave(UUID u) {
        who.remove(u);
        BossBar b = bars.remove(u);
        Player p = Bukkit.getPlayer(u);
        if (b != null && p != null) p.hideBossBar(b);
    }

    void dispose() {
        stop();
        for (UUID u : new ArrayList<>(who)) leave(u);
        for (UUID u : ents) {
            Entity e = Bukkit.getEntity(u);
            if (e != null) e.remove();
        }
        ents.clear();
    }

    /** Distancia sin contar la altura; infinita si es otro mundo. */
    protected static double flat(Location a, Location b) {
        if (a.getWorld() != b.getWorld()) return Double.MAX_VALUE;
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }
}
