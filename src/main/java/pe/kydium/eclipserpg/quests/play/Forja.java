package pe.kydium.eclipserpg.quests.play;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.quests.Quest;
import pe.kydium.eclipserpg.util.Txt;

import java.util.List;

/**
 * Forjar a golpes de ritmo: las chispas ● corren hacia la marca y hay que golpear (clic izquierdo) cuando la tocan.
 * Tres tandas cada vez más rápidas. Lo bien que lo hagas decide con cuántas mejoras (+0 a +3) nace el arma.
 */
public final class Forja extends Play {
    /** Golpes de cada tanda, en ticks desde que empieza. */
    static final int[][] SONG = {
            {30, 54, 78, 102, 126, 150, 174, 198},
            {24, 42, 60, 69, 78, 96, 114, 123, 132, 150, 168},
            {20, 34, 48, 55, 62, 76, 83, 90, 104, 118, 125, 132, 139, 153}};
    static final int PERFECT = 2, GOOD = 5;

    private Location anvil;
    private java.util.UUID blade;
    private int phase = -1, start;
    private boolean[] done;
    private int points, max, lastSwing = -10;

    public Forja(EclipseRPG plugin, Quest q, Quest.Objective o) {
        super(plugin, q, o);
        for (int[] s : SONG) max += s.length * 2;
    }

    @Override
    protected boolean shared() {
        return false;   // cada uno forja la suya
    }

    @Override
    protected boolean begin(Location at) {
        Location npc = plugin.npcEntities().spotOf(quest.npc);
        if (npc == null || at == null || at.getWorld() != npc.getWorld()) return false;
        List<Player> ps = players();
        if (ps.isEmpty()) return false;
        if (at.distanceSquared(npc) > 14 * 14) {
            Txt.actionbar(ps.get(0), "<gold>⚒ El yunque te espera junto a " + plugin.npcs().name(quest.npc));
            return false;
        }
        Player p = ps.get(0);
        anvil = plugin.mobs().spawnSpot(npc, 3);
        BlockDisplay b = keep(anvil.getWorld().spawn(anvil, BlockDisplay.class, d -> d.setVisibleByDefault(false)));
        b.setBlock(Material.ANVIL.createBlockData());
        b.setTransformation(new Transformation(new Vector3f(-0.5f, 0, -0.5f), new AxisAngle4f(), new Vector3f(1, 1, 1), new AxisAngle4f()));
        ItemDisplay i = keep(anvil.getWorld().spawn(anvil.clone().add(0, 1.06, 0), ItemDisplay.class, d -> d.setVisibleByDefault(false)));
        i.setItemStack(product(0));
        i.setBrightness(new Display.Brightness(15, 15));
        i.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f((float) Math.PI / 2, 1, 0, 0), new Vector3f(1.1f, 1.1f, 1.1f), new AxisAngle4f()));
        i.setGlowing(true);
        i.setGlowColorOverride(org.bukkit.Color.fromRGB(255, 90, 20));
        blade = i.getUniqueId();
        p.showEntity(plugin, b);
        p.showEntity(plugin, i);
        Txt.send(p, "<gold>⚒ Ponte frente al yunque. <white>Las chispas <yellow>●</yellow> corren hacia la marca <red>┃</red>: "
                + "<yellow>clic izquierdo</yellow> justo cuando la toquen.");
        Txt.send(p, "<gray>Tres tandas, cada una más rápida. Golpear de más también resta. <white>Da un golpe para empezar.");
        return true;
    }

    private ItemStack product(int quality) {
        String id = obj.targets.isEmpty() ? null : obj.targets.get(0).replace("custom:", "");
        ItemStack it = id == null || plugin.items().def(id) == null ? new ItemStack(Material.IRON_SWORD) : plugin.items().create(id, 1);
        for (int k = 0; k < quality; k++) plugin.items().upgrade(it, plugin.items().maxUpgrade());
        return it;
    }

    /** 0 a 3 según los puntos; -1 = el metal se parte. */
    static int quality(int points, int max) {
        double s = max == 0 ? 0 : points / (double) max;
        return s >= 0.85 ? 3 : s >= 0.68 ? 2 : s >= 0.5 ? 1 : s >= 0.3 ? 0 : -1;
    }

    /** Puntos de un golpe dado en el tick "at" de una tanda: 2 perfecto, 1 bueno, -1 fuera. Marca la chispa como usada. */
    static int judge(int[] song, boolean[] done, int at) {
        int best = -1, bd = GOOD + 1;
        for (int k = 0; k < song.length; k++) {
            int d = Math.abs(song[k] - at);
            if (!done[k] && d < bd) {
                bd = d;
                best = k;
            }
        }
        if (best < 0) return -1;
        done[best] = true;
        return bd <= PERFECT ? 2 : 1;
    }

    private void phase(Player p, int n) {
        phase = n;
        start = t + 30;
        done = new boolean[SONG[n].length];
        p.showTitle(net.kyori.adventure.title.Title.title(Txt.mm("<gold>Tanda " + (n + 1) + "/3"), Txt.mm("<gray>" + new String[]{"Lento y firme", "El metal se enfría", "¡Sin parar!"}[n]),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(100), java.time.Duration.ofMillis(900), java.time.Duration.ofMillis(200))));
    }

    @Override
    protected void tick() {
        List<Player> ps = players();
        if (ps.isEmpty()) return;
        Player p = ps.get(0);
        double far = p.getWorld() == anvil.getWorld() ? p.getLocation().distance(anvil) : 999;
        if (phase >= 0 && far > 9) {
            lose("Te alejaste del yunque y el metal se enfrió.");
            return;
        }
        if (phase < 0) {
            if (t % 10 == 0) {
                bar(p, "<gold>⚒ Da un golpe junto al yunque para empezar", 1, BossBar.Color.YELLOW);
                anvil.getWorld().spawnParticle(Particle.LAVA, anvil.clone().add(0, 1.2, 0), 1);
            }
            return;
        }
        int[] song = SONG[phase];
        int now = t - start;
        for (int k = 0; k < song.length; k++) if (song[k] == now) p.playSound(anvil, Sound.BLOCK_NOTE_BLOCK_HAT, 0.7f, 1f);
        // carril: cada casilla son 2 ticks; la marca está en la cuarta
        StringBuilder sb = new StringBuilder("<dark_gray>");
        for (int c = -3; c <= 22; c++) {
            if (c == 0) sb.append("<red><bold>┃</bold></red>");
            boolean note = false;
            for (int k = 0; k < song.length; k++) note |= !done[k] && Math.floorDiv(song[k] - now, 2) == c;
            sb.append(note ? (c <= 2 && c >= -2 ? "<yellow>●</yellow>" : "<gold>●</gold>") : "·");
        }
        Txt.actionbar(p, sb.toString());
        if (t % 10 == 0) bar(p, "<gold>⚒ Tanda " + (phase + 1) + "/3 <gray>· temple <white>" + Math.max(0, Math.round(100f * points / max)) + " %",
                Math.max(0, points) / (double) max, BossBar.Color.RED);
        if (now > song[song.length - 1] + 12) {
            if (phase < 2) phase(p, phase + 1);
            else finish(p);
        }
    }

    private void finish(Player p) {
        int q = quality(points, max);
        if (q < 0) {
            anvil.getWorld().playSound(anvil, Sound.ENTITY_ITEM_BREAK, 1f, 0.7f);
            lose("El metal se partió: hay que llevar mejor el ritmo.");
            return;
        }
        String[] names = {"<white>tosca", "<green>firme", "<aqua>fina", "<gold><bold>perfecta"};
        plugin.items().give(p, product(q));
        Txt.send(p, "<gold>⚒ Temple " + Math.max(0, Math.round(100f * points / max)) + " %: una hoja " + names[q] + (q > 0 ? " <gray>(nace con +" + q + ")" : ""));
        anvil.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, anvil.clone().add(0, 1.3, 0), 50, 0.3, 0.4, 0.3, 0.3);
        win("Forjaste tu propia arma");
    }

    @Override
    protected void swing(Player p) {
        if (t - lastSwing < 3 || p.getWorld() != anvil.getWorld() || p.getLocation().distanceSquared(anvil) > 6 * 6) return;
        lastSwing = t;
        if (phase < 0) {
            phase(p, 0);
            return;
        }
        // lo que el jugador ve llega tarde y su clic también: se descuenta su ping
        int now = t - start - Math.min(8, Math.round(p.getPing() / 50f));
        if (now < SONG[phase][0] - 12) return;
        int r = judge(SONG[phase], done, now);
        points += r;
        Location c = anvil.clone().add(0, 1.15, 0);
        if (r > 0) {
            c.getWorld().playSound(c, Sound.BLOCK_ANVIL_LAND, 0.45f, r == 2 ? 1.8f : 1.4f);
            c.getWorld().spawnParticle(r == 2 ? Particle.ELECTRIC_SPARK : Particle.CRIT, c, r == 2 ? 24 : 10, 0.2, 0.1, 0.2, 0.3);
            Entity e = Bukkit.getEntity(blade);
            if (e instanceof ItemDisplay d) d.setGlowColorOverride(r == 2 ? org.bukkit.Color.fromRGB(255, 240, 150) : org.bukkit.Color.fromRGB(255, 120, 30));
        } else p.playSound(c, Sound.BLOCK_ANVIL_PLACE, 0.4f, 0.6f);
    }

    @Override
    protected Location target(Player p) {
        return anvil;
    }

    /** Prueba de la puntuación: a tiempo = perfecta, tarde = peor, al azar = se parte. */
    public static String selfTest() {
        int best = 0, late = 0, bad = 0, max = 0;
        for (int[] s : SONG) {
            boolean[] a = new boolean[s.length], b = new boolean[s.length], c = new boolean[s.length];
            for (int n : s) {
                best += judge(s, a, n);
                late += judge(s, b, n + 3);
                max += 2;
            }
            for (int k = 0; k < 120; k += 3) bad += judge(s, c, k);
        }
        return quality(best, max) == 3 && quality(late, max) == 1 && quality(bad, max) < 1 ? null : "puntos " + best + "/" + late + "/" + bad + " de " + max;
    }
}
