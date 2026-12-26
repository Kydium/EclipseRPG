package pe.kydium.eclipserpg.quests.play;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Color;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.quests.Quest;
import pe.kydium.eclipserpg.util.Txt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Seguir huellas que solo se ven a la luz de una vela que se consume. Correr y mojarse la gastan antes;
 * los cabos de vela del camino la alargan. Hay rastros falsos (sin sangre) que acaban en emboscada,
 * y si te quedas quieto algo te alcanza. Agachado, la llama se inclina hacia la huella siguiente (gasta cera).
 */
public final class Rastro extends Play {
    static final String CANDLE = "vela_astral";
    private static final int STEP = 3, STUB = 18;   // bloques entre huellas; huellas entre cabos

    private final List<double[]> path = new ArrayList<>();          // x, z
    private final List<List<double[]>> fakes = new ArrayList<>();
    private final boolean[] sprung = new boolean[2];
    private final Map<Integer, UUID> stubs = new HashMap<>();
    private World world;
    private Location dest;
    private int at, saved, still, nextHunter, dark;
    private double wax = 100;
    private final Map<UUID, Location> last = new HashMap<>();

    public Rastro(EclipseRPG plugin, Quest q, Quest.Objective o) {
        super(plugin, q, o);
    }

    @Override
    protected boolean begin(Location from) {
        int act = quest.dungeon > 0 ? quest.dungeon : quest.act;
        if (!plugin.dungeons().isBuilt(act)) {
            for (Player p : players()) Txt.actionbar(p, "<gray>Lía estudia las huellas… un momento");
            plugin.dungeons().prepare(act);
            return false;
        }
        dest = plugin.dungeons().entranceLocation(act);
        if (dest == null || from == null || from.getWorld() != dest.getWorld()) return false;
        world = dest.getWorld();
        path.addAll(trail(from.getX(), from.getZ(), dest.getX(), dest.getZ(), ThreadLocalRandom.current().nextLong()));
        for (int k = 1; k <= 2; k++) fakes.add(fake(path, path.size() * k / 3, k == 1 ? 1 : -1));
        for (Player p : players()) hello(p);
        return true;
    }

    /** Camino con curvas de A a B: una huella cada 3 bloques; empieza y acaba exactamente en los extremos. */
    static List<double[]> trail(double ax, double az, double bx, double bz, long seed) {
        java.util.Random r = new java.util.Random(seed);
        double dx = bx - ax, dz = bz - az, len = Math.max(1, Math.hypot(dx, dz));
        double ph1 = r.nextDouble() * 6.28, ph2 = r.nextDouble() * 6.28, amp = Math.min(22, len / 7);
        List<double[]> out = new ArrayList<>();
        double px = ax, pz = az;
        out.add(new double[]{ax, az});
        int fine = (int) (len * 2);
        for (int i = 1; i <= fine; i++) {
            double f = i / (double) fine, edge = Math.sin(Math.PI * f);
            double side = edge * amp * (0.65 * Math.sin(ph1 + f * len / 24) + 0.35 * Math.sin(ph2 + f * len / 11));
            double x = ax + dx * f - dz / len * side, z = az + dz * f + dx / len * side;
            if (Math.hypot(x - px, z - pz) >= STEP || i == fine) {
                out.add(new double[]{x, z});
                px = x;
                pz = z;
            }
        }
        return out;
    }

    /** Rastro falso: se separa del bueno en ángulo y se corta a los 13 pasos. */
    static List<double[]> fake(List<double[]> path, int idx, int side) {
        List<double[]> out = new ArrayList<>();
        int i = Math.max(1, Math.min(path.size() - 2, idx));
        double[] a = path.get(i - 1), b = path.get(i);
        double ang = Math.atan2(b[1] - a[1], b[0] - a[0]) + side * Math.toRadians(50);
        double x = b[0], z = b[1];
        for (int k = 0; k < 13; k++) {
            ang += side * 0.04;
            x += Math.cos(ang) * STEP;
            z += Math.sin(ang) * STEP;
            out.add(new double[]{x, z});
        }
        return out;
    }

    private void hello(Player p) {
        last.put(p.getUniqueId(), p.getLocation());
        Txt.send(p, "<gold>🕯 Lleva la <light_purple>Vela Astral</light_purple> en la mano. <white>Solo su luz muestra las huellas, y se va gastando.");
        Txt.send(p, "<gray>Las huellas buenas llevan <red>gotas rojas</red>; las grises son un engaño. Recoge los <yellow>cabos de vela</yellow>. "
                + "Correr o mojarte la gasta más. <white>Agáchate</white> y la llama se inclina hacia el rastro. No te quedes quieto.");
    }

    private boolean candle(Player p) {
        return CANDLE.equals(plugin.items().idOf(p.getInventory().getItemInMainHand()))
                || CANDLE.equals(plugin.items().idOf(p.getInventory().getItemInOffHand()));
    }

    private double ground(double x, double z) {
        return world.getHighestBlockYAt((int) Math.floor(x), (int) Math.floor(z), HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1.08;
    }

    private boolean loaded(double[] c) {
        return world.isChunkLoaded((int) Math.floor(c[0]) >> 4, (int) Math.floor(c[1]) >> 4);
    }

    private static double dist(Player p, double[] c) {
        return Math.hypot(p.getLocation().getX() - c[0], p.getLocation().getZ() - c[1]);
    }

    double radius() {
        return 4 + wax / 11;
    }

    @Override
    protected void tick() {
        if (t % 5 != 0) return;
        List<Player> ps = players();
        ps.removeIf(p -> p.getWorld() != world);
        if (ps.isEmpty()) return;
        for (Player p : ps) if (!last.containsKey(p.getUniqueId())) hello(p);
        Player lead = null;
        for (Player p : ps) if (candle(p) && (lead == null || dist(p, path.get(at)) < dist(lead, path.get(at)))) lead = p;
        if (dark > 0) {
            dark -= 5;
            if (dark <= 0) {
                wax = 55;
                for (Player p : ps) {
                    Txt.send(p, "<yellow>🕯 Prendes otra vez la mecha. El rastro sigue desde el último cabo.");
                    Txt.sound(p, "item.flintandsteel.use", 1f, 1f);
                }
            }
            return;
        }
        if (lead == null) {
            for (Player p : ps) bar(p, "<gold>🕯 Pon la Vela Astral en tu mano para ver el rastro", wax / 100, BossBar.Color.PURPLE);
            return;
        }
        // cera: 2 por segundo; corriendo más; el agua la apaga casi al instante
        double burn = 0.5;
        if (lead.isSprinting()) burn *= 1.6;
        if (world.hasStorm() && lead.getLocation().getBlock().getLightFromSky() == 15) burn *= 1.4;
        if (lead.isInWater()) burn = 5;
        if (lead.isSneaking()) burn += 0.6;
        wax -= burn;
        // avance: la huella más adelantada a la que llegó alguien
        for (int k = Math.min(path.size() - 1, at + 5); k > at; k--) {
            int kk = k;
            if (ps.stream().anyMatch(p -> dist(p, path.get(kk)) < 4)) {
                at = k;
                break;
            }
        }
        if (at >= path.size() - 2 || flat(lead.getLocation(), dest) < 9) {
            win("El rastro termina aquí");
            return;
        }
        stubs(ps);
        if (t % 10 == 0) draw(ps, lead);
        if (lead.isSneaking() && t % 10 == 0) lean(lead);
        traps(ps, lead);
        if (wax <= 0) {
            out(ps, lead);
            return;
        }
        if (t % 10 == 0) for (Player p : ps) bar(p, "<gold>🕯 Vela <white>" + (int) Math.ceil(wax) + " % <gray>· rastro <white>" + (100 * at / (path.size() - 1)) + " %",
                wax / 100, wax < 25 ? BossBar.Color.RED : BossBar.Color.PURPLE);
    }

    private void draw(List<Player> ps, Player lead) {
        double r = radius();
        Particle.DustOptions grey = new Particle.DustOptions(Color.fromRGB(70, 60, 80), 1.1f), red = new Particle.DustOptions(Color.fromRGB(190, 20, 25), 0.9f);
        for (int k = Math.max(0, at - 6); k < Math.min(path.size() - 1, at + 9); k++) print(ps, lead, path.get(k), path.get(k + 1), r, grey, red, k);
        for (List<double[]> f : fakes) for (int k = 0; k < f.size() - 1; k++) print(ps, lead, f.get(k), f.get(k + 1), r, grey, null, k);
        Location c = lead.getLocation().add(0, 1.4, 0);
        world.spawnParticle(Particle.SMALL_FLAME, c, 2, 0.25, 0.15, 0.25, 0.003);
    }

    private void print(List<Player> ps, Player lead, double[] a, double[] b, double r, Particle.DustOptions grey, Particle.DustOptions red, int k) {
        if (dist(lead, a) > r || !loaded(a)) return;
        double ang = Math.atan2(b[1] - a[1], b[0] - a[0]), side = (k % 2 == 0 ? 0.28 : -0.28);
        double x = a[0] - Math.sin(ang) * side, z = a[1] + Math.cos(ang) * side, y = ground(a[0], a[1]);
        for (Player p : ps) {
            for (double q = -0.3; q <= 0.31; q += 0.15) p.spawnParticle(Particle.DUST, x + Math.cos(ang) * q, y, z + Math.sin(ang) * q, 1, 0.03, 0, 0.03, 0, grey);
            if (red != null) p.spawnParticle(Particle.DUST, x + Math.cos(ang) * 0.6, y, z + Math.sin(ang) * 0.6, 2, 0.1, 0, 0.1, 0, red);
        }
    }

    /** La llama se inclina hacia la huella que sigue. */
    private void lean(Player p) {
        double[] n = path.get(Math.min(path.size() - 1, at + 2));
        Location e = p.getEyeLocation().add(p.getLocation().getDirection().multiply(0.8));
        double dx = n[0] - e.getX(), dz = n[1] - e.getZ(), l = Math.max(0.1, Math.hypot(dx, dz));
        for (double k = 0.2; k < 2.4; k += 0.25) p.spawnParticle(Particle.SMALL_FLAME, e.getX() + dx / l * k, e.getY() - 0.2, e.getZ() + dz / l * k, 1, 0, 0, 0, 0);
    }

    private void stubs(List<Player> ps) {
        for (int k = STUB; k < path.size() - 4; k += STUB) {
            if (k <= saved || k > at + 14 || k < at - 10) continue;
            double[] c = path.get(k);
            if (!stubs.containsKey(k) && loaded(c)) {
                Location l = new Location(world, c[0], ground(c[0], c[1]) + 0.35, c[1]);
                ItemDisplay d = keep(world.spawn(l, ItemDisplay.class));
                d.setItemStack(new ItemStack(Material.YELLOW_CANDLE));
                d.setBillboard(Display.Billboard.VERTICAL);
                d.setBrightness(new Display.Brightness(15, 15));
                stubs.put(k, d.getUniqueId());
            }
            int kk = k;
            if (stubs.containsKey(k) && ps.stream().anyMatch(p -> dist(p, path.get(kk)) < 2.6)) {
                var e = org.bukkit.Bukkit.getEntity(stubs.get(k));
                if (e != null) e.remove();
                saved = k;
                at = Math.max(at, k);
                wax = Math.min(100, wax + 38);
                for (Player p : ps) {
                    Txt.actionbar(p, "<yellow>🕯 Cabo de vela: +38 % de cera");
                    Txt.sound(p, "entity.experience_orb.pickup", 0.8f, 1.2f);
                }
            }
        }
    }

    private void traps(List<Player> ps, Player lead) {
        for (int i = 0; i < fakes.size(); i++) {
            double[] end = fakes.get(i).get(fakes.get(i).size() - 1);
            if (sprung[i] || dist(lead, end) > 5) continue;
            sprung[i] = true;
            for (Player p : ps) p.showTitle(net.kyori.adventure.title.Title.title(Txt.mm("<red>Era una trampa"), Txt.mm("<gray>Vuelve a las huellas con gotas rojas")));
            hunters(lead, 3);
        }
        // quieto: algo te alcanza
        Location was = last.get(lead.getUniqueId());
        if (was == null || flat(was, lead.getLocation()) > 3) {
            last.put(lead.getUniqueId(), lead.getLocation());
            still = 0;
        } else still += 5;
        if (still == 100) {
            Txt.actionbar(lead, "<dark_red>Oyes pasos detrás de ti… muévete");
            Txt.sound(lead, "entity.warden.heartbeat", 1f, 1f);
        }
        if (still >= 160 && t > nextHunter) {
            nextHunter = t + 300;
            still = 0;
            hunters(lead, 1);
        }
    }

    private void hunters(Player p, int n) {
        for (int i = 0; i < n; i++) {
            Location back = p.getLocation().add(p.getLocation().getDirection().setY(0).multiply(-9));
            Location l = plugin.mobs().spawnSpot(back, 3);
            LivingEntity m = quest.spawns.isEmpty() || plugin.mobs().def(quest.spawns.get(0).mob()) == null
                    ? (LivingEntity) world.spawnEntity(l, EntityType.ZOMBIE) : plugin.mobs().spawn(quest.spawns.get(0).mob(), l);
            if (m instanceof Mob mob) mob.setTarget(p);
        }
    }

    private void out(List<Player> ps, Player lead) {
        dark = 100;
        at = Math.max(0, saved - 1);
        for (Player p : ps) {
            p.showTitle(net.kyori.adventure.title.Title.title(Txt.mm("<dark_gray>La vela se apagó"), Txt.mm("<gray>…y no estás solo")));
            p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 90, 0, false, false));
            p.playSound(p, Sound.BLOCK_CANDLE_EXTINGUISH, 1f, 0.8f);
        }
        hunters(lead, 2);
    }

    /** Prueba del trazado: pasos parejos, llega al final y los falsos se apartan. */
    public static String selfTest() {
        for (int s = 0; s < 40; s++) {
            List<double[]> p = trail(0, 0, 240 - s * 9, 130 + s * 3, s);
            double[] e = p.get(p.size() - 1);
            if (Math.hypot(e[0] - (240 - s * 9), e[1] - (130 + s * 3)) > 0.01) return "no llega (" + s + ")";
            for (int i = 1; i < p.size(); i++) if (Math.hypot(p.get(i)[0] - p.get(i - 1)[0], p.get(i)[1] - p.get(i - 1)[1]) > STEP + 2) return "salto entre huellas (" + s + ")";
            List<double[]> f = fake(p, p.size() / 3, 1);
            double[] fe = f.get(f.size() - 1);
            double near = 1e9;
            for (double[] c : p) near = Math.min(near, Math.hypot(c[0] - fe[0], c[1] - fe[1]));
            if (near < 9) return "el rastro falso acaba junto al bueno (" + s + ": " + (int) near + ")";
        }
        return null;
    }
}
