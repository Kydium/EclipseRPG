package pe.kydium.eclipserpg.quests.play;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.quests.Quest;
import pe.kydium.eclipserpg.util.Txt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * La aldea arde. El fuego salta de foco en foco hacia donde sopla el viento; se apaga lanzando agua con un cubo
 * (4 chorros por carga) y se recarga en los calderos o en cualquier agua. El fuego es un adorno: no quema bloques.
 */
public final class Incendio extends Play {
    static final int LIMIT = 22, CHARGES = 4;
    private static final String[] WIND = {"sur ↓", "oeste ←", "norte ↑", "este →"};
    private static final int[][] DIR = {{0, 1}, {-1, 0}, {0, -1}, {1, 0}};

    private static final class Fire {
        Location at;
        UUID display;
        int heat = 2;
    }

    private final List<Fire> fires = new ArrayList<>();
    private final List<Location> wells = new ArrayList<>();
    private final Map<UUID, Integer> water = new HashMap<>();
    private Location center;
    private int wind, total;

    public Incendio(EclipseRPG plugin, Quest q, Quest.Objective o) {
        super(plugin, q, o);
    }

    @Override
    protected boolean begin(Location at) {
        center = plugin.village().center();
        if (center == null) return false;
        if (at != null && flat(at, center) > 70) {
            for (Player p : players()) Txt.actionbar(p, "<gold>🔥 La aldea está ardiendo: vuelve (punto dorado)");
            return false;
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        wind = r.nextInt(4);
        for (int i = 0; i < 10; i++) {
            double a = Math.PI * 2 * i / 10 + r.nextDouble(0.4), d = 9 + r.nextDouble(20);
            ignite(center.clone().add(Math.cos(a) * d, 0, Math.sin(a) * d));
        }
        for (int i = 0; i < 3; i++) {
            double a = Math.PI * 2 * i / 3;
            well(plugin.mobs().spawnSpot(center.clone().add(Math.cos(a) * 13, 0, Math.sin(a) * 13), 3));
        }
        total = fires.size();
        for (Player p : players()) hello(p);
        return !fires.isEmpty();
    }

    private void hello(Player p) {
        water.put(p.getUniqueId(), CHARGES);
        if (!p.getInventory().contains(Material.BUCKET) && !p.getInventory().contains(Material.WATER_BUCKET))
            plugin.items().give(p, new ItemStack(Material.BUCKET));
        Txt.send(p, "<gold>🔥 ¡Fuego! <white>Con un <yellow>cubo en la mano<white>, clic derecho hacia las llamas: tienes " + CHARGES + " chorros.");
        Txt.send(p, "<gray>Recarga con clic derecho junto a un <aqua>caldero azul</aqua> o mirando agua. El viento decide hacia dónde se extiende: corta el fuego por ese lado.");
    }

    private void well(Location l) {
        wells.add(l);
        BlockData bd = Material.WATER_CAULDRON.createBlockData();
        if (bd instanceof Levelled lv) lv.setLevel(lv.getMaximumLevel());
        BlockDisplay d = keep(l.getWorld().spawn(l, BlockDisplay.class));
        d.setBlock(bd);
        d.setTransformation(new Transformation(new Vector3f(-0.5f, 0, -0.5f), new AxisAngle4f(), new Vector3f(1, 1, 1), new AxisAngle4f()));
        TextDisplay x = keep(l.getWorld().spawn(l.clone().add(0, 1.7, 0), TextDisplay.class));
        x.text(Txt.mm("<aqua><bold>💧 Agua"));
        x.setBillboard(Display.Billboard.CENTER);
        x.setSeeThrough(true);
    }

    boolean ignite(Location near) {
        Location l = plugin.mobs().spawnSpot(near, 2);
        for (Fire f : fires) if (f.at.distanceSquared(l) < 4) return false;
        if (flat(l, center) > 40) return false;
        Fire f = new Fire();
        f.at = l;
        BlockDisplay d = keep(l.getWorld().spawn(l, BlockDisplay.class));
        d.setBlock(Material.FIRE.createBlockData());
        d.setBrightness(new Display.Brightness(15, 15));
        f.display = d.getUniqueId();
        fires.add(f);
        size(f);
        l.getWorld().playSound(l, Sound.ITEM_FIRECHARGE_USE, 0.8f, 0.9f);
        return true;
    }

    private void size(Fire f) {
        if (!(Bukkit.getEntity(f.display) instanceof BlockDisplay d)) return;
        float s = f.heat >= 2 ? 1.9f : 1.1f;
        d.setTransformation(new Transformation(new Vector3f(-s / 2, 0, -s / 2), new AxisAngle4f(), new Vector3f(s, s * 1.2f, s), new AxisAngle4f()));
    }

    /** Un chorro cae aquí: baja la fuerza de los focos cercanos. */
    int splash(Location hit) {
        World w = hit.getWorld();
        w.spawnParticle(Particle.SPLASH, hit, 40, 1.2, 0.4, 1.2, 0.1);
        w.playSound(hit, Sound.ENTITY_PLAYER_SPLASH, 0.7f, 1.3f);
        int n = 0;
        for (Iterator<Fire> it = fires.iterator(); it.hasNext(); ) {
            Fire f = it.next();
            if (f.at.distanceSquared(hit) > 3.4 * 3.4) continue;
            n++;
            w.spawnParticle(Particle.CLOUD, f.at.clone().add(0, 0.8, 0), 14, 0.4, 0.5, 0.4, 0.03);
            w.playSound(f.at, Sound.BLOCK_FIRE_EXTINGUISH, 0.8f, 1f);
            if (--f.heat > 0) {
                size(f);
                continue;
            }
            Entity e = Bukkit.getEntity(f.display);
            if (e != null) e.remove();
            it.remove();
        }
        return n;
    }

    int count() {
        return fires.size();
    }

    /** El fuego salta de un foco hacia donde sopla el viento. */
    boolean spread() {
        if (fires.isEmpty()) return false;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Fire f = fires.get(r.nextInt(fires.size()));
        double k = 4 + r.nextDouble(3);
        return ignite(f.at.clone().add(DIR[wind][0] * k + r.nextDouble(-2, 2), 0, DIR[wind][1] * k + r.nextDouble(-2, 2)));
    }

    @Override
    protected void tick() {
        List<Player> ps = players();
        World w = center.getWorld();
        if (t % 400 == 0) {
            wind = (wind + 1 + ThreadLocalRandom.current().nextInt(3)) % 4;
            for (Player p : ps) Txt.send(p, "<yellow>🌬 Cambia el viento: ahora el fuego avanza hacia el <white>" + WIND[wind]);
        }
        if (t % 6 == 0) for (Fire f : fires) {
            Location c = f.at.clone().add(0, 0.9, 0);
            w.spawnParticle(Particle.FLAME, c, 5, 0.45, 0.6, 0.45, 0.01);
            w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, c.add(0, 1, 0), 0, DIR[wind][0] * 0.08, 0.09, DIR[wind][1] * 0.08, 1);
            for (Player p : ps) if (p.getWorld() == w && p.getLocation().distanceSquared(f.at) < 1.7) p.setFireTicks(Math.max(p.getFireTicks(), 40));
        }
        if (t % 40 == 0 && !fires.isEmpty()) {
            Location c = fires.get(ThreadLocalRandom.current().nextInt(fires.size())).at;
            w.playSound(c, Sound.BLOCK_FIRE_AMBIENT, 1.4f, 1f);
        }
        // con más gente el fuego corre más
        int every = Math.max(100, 260 - 40 * Math.max(0, ps.size() - 1));
        if (t % every == 0 && !ps.isEmpty()) spread();
        if (t % 10 == 0) for (Player p : ps) {
            if (!water.containsKey(p.getUniqueId())) hello(p);
            int c = water.get(p.getUniqueId());
            bar(p, "<gold>🔥 Focos <white>" + fires.size() + "<gray>/" + LIMIT + " · 💧 <aqua>" + "▮".repeat(c) + "<dark_gray>" + "▯".repeat(CHARGES - c)
                    + " <gray>· viento al <white>" + WIND[wind], fires.size() / (double) LIMIT,
                    fires.size() > LIMIT * 0.7 ? BossBar.Color.RED : BossBar.Color.YELLOW);
        }
        if (fires.isEmpty()) win("No queda ni una brasa");
        else if (fires.size() >= LIMIT) lose("El fuego se tragó la plaza.");
    }

    @Override
    protected boolean use(Player p, PlayerInteractEvent e) {
        Material m = p.getInventory().getItemInMainHand().getType();
        if (m != Material.BUCKET && m != Material.WATER_BUCKET) return false;
        if (flat(p.getLocation(), center) > 70) return false;
        // recargar
        RayTraceResult wr = p.getWorld().rayTraceBlocks(p.getEyeLocation(), p.getEyeLocation().getDirection(), 5, org.bukkit.FluidCollisionMode.ALWAYS, false);
        boolean near = wr != null && wr.getHitBlock() != null && wr.getHitBlock().getType() == Material.WATER;
        for (Location l : wells) near |= l.distanceSquared(p.getLocation()) < 3.2 * 3.2;
        int c = water.getOrDefault(p.getUniqueId(), 0);
        if (near && c < CHARGES) {
            water.put(p.getUniqueId(), CHARGES);
            Txt.sound(p, "item.bucket.fill", 1f, 1f);
            Txt.actionbar(p, "<aqua>💧 Cubo lleno: " + CHARGES + " chorros");
            return true;
        }
        if (c <= 0) {
            Txt.actionbar(p, "<red>Cubo vacío: ve a un caldero azul");
            Txt.sound(p, "block.dispenser.fail", 0.6f, 1.2f);
            return true;
        }
        water.put(p.getUniqueId(), c - 1);
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        // el chorro llega al primer bloque o al primer foco que cruce, a 9 bloques como mucho
        RayTraceResult hit = p.getWorld().rayTraceBlocks(eye, dir, 9, org.bukkit.FluidCollisionMode.NEVER, true);
        double max = hit == null ? 9 : hit.getHitPosition().distance(eye.toVector());
        Location end = eye.clone().add(dir.clone().multiply(max));
        if (hit != null && hit.getHitBlockFace() == BlockFace.UP) end.add(0, 0.3, 0);
        for (double k = 1; k < max; k += 0.5) {
            Location s = eye.clone().add(dir.clone().multiply(k));
            s.getWorld().spawnParticle(Particle.FALLING_WATER, s, 3, 0.1, 0.1, 0.1, 0);
            boolean touch = false;
            for (Fire f : fires) touch |= f.at.clone().add(0, 0.9, 0).distanceSquared(s) < 1.7;
            if (touch) {
                end = s;
                break;
            }
        }
        if (splash(end) == 0) Txt.actionbar(p, "<gray>Fallaste: apunta a la base de las llamas");
        return true;
    }

    @Override
    protected Location target(Player p) {
        Location best = null;
        for (Fire f : fires) if (f.at.getWorld() == p.getWorld()
                && (best == null || f.at.distanceSquared(p.getLocation()) < best.distanceSquared(p.getLocation()))) best = f.at;
        return best == null ? center : best;
    }

    /** Prueba sin jugadores: arde, se extiende y se apaga. */
    public static String selfTest(EclipseRPG plugin) {
        Quest q = new Quest();
        q.id = "prueba";
        Quest.Objective o = new Quest.Objective();
        o.type = Quest.Type.INCENDIO;
        Incendio f = new Incendio(plugin, q, o);
        try {
            if (!f.begin(null)) return "no empieza";
            int a = f.count(), jumps = 0;
            for (int i = 0; i < 12; i++) if (f.spread()) jumps++;
            int b = f.count();
            for (int i = 0; i < 5; i++) f.tick();
            for (int k = 0; k < 60 && f.count() > 0; k++) f.splash(f.fires.get(0).at);
            f.tick();
            return a >= 6 && jumps > 0 && b == a + jumps && f.count() == 0 && f.over && f.total == a ? null
                    : a + " focos, " + jumps + " saltos, quedan " + f.count() + ", terminado " + f.over;
        } finally {
            f.dispose();
        }
    }
}
