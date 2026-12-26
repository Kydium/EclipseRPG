package pe.kydium.eclipserpg.shop;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Txt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Género a la vista: alrededor del puesto de cada vendedor giran objetos de su tienda, que van cambiando. */
public final class Counter {
    private static final int SHOW = 4;

    private static final class Stand {
        final List<UUID> items = new ArrayList<>();
        UUID text;
        int turn;
    }

    private final EclipseRPG plugin;
    private final Map<String, Stand> stands = new HashMap<>();
    private int spin;

    public Counter(EclipseRPG plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 200L, 40L);
    }

    public void clear() {
        for (Stand s : stands.values()) remove(s);
        stands.clear();
    }

    private static void remove(Stand s) {
        List<UUID> all = new ArrayList<>(s.items);
        if (s.text != null) all.add(s.text);
        for (UUID u : all) {
            Entity e = Bukkit.getEntity(u);
            if (e != null) e.remove();
        }
        s.items.clear();
        s.text = null;
    }

    private Location home(String npc) {
        var c = plugin.getConfig();
        String k = "npc-lugares." + npc;
        if (!c.contains(k + ".x")) return null;
        World w = Bukkit.getWorld(c.getString(k + ".mundo", "world"));
        return w == null ? null : new Location(w, c.getDouble(k + ".x"), c.getDouble(k + ".y"), c.getDouble(k + ".z"), (float) c.getDouble(k + ".yaw"), 0);
    }

    private void tick() {
        spin++;
        if (!plugin.getConfig().getBoolean("tiendas.muestrario", true)) {
            if (!stands.isEmpty()) clear();
            return;
        }
        for (String npc : plugin.npcs().ids()) {
            ShopManager.Shop shop = null;
            for (String s : plugin.npcs().def(npc).services) if (shop == null && s.startsWith("tienda:")) shop = plugin.shops().shop(s.substring(7));
            Location at = shop == null ? null : home(npc);
            boolean near = false;
            if (at != null && at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4))
                for (Player p : at.getWorld().getPlayers()) near |= p.getLocation().distanceSquared(at) < 28 * 28;
            Stand st = stands.get(npc);
            if (!near) {
                if (st != null) {
                    remove(st);
                    stands.remove(npc);
                }
                continue;
            }
            if (st == null || Bukkit.getEntity(st.text) == null) {
                if (st != null) remove(st);
                stands.put(npc, st = build(at));
            }
            show(st, shop);
        }
    }

    private Stand build(Location at) {
        Stand s = new Stand();
        for (int i = 0; i < 12 && s.items.size() < SHOW; i++) {
            // primero a los lados, después alrededor
            double a = Math.toRadians(at.getYaw() + new int[]{75, -75, 115, -115, 40, -40, 150, -150, 180, 95, -95, 0}[i]);
            double x = at.getX() - Math.sin(a) * 1.6, z = at.getZ() + Math.cos(a) * 1.6;
            Block feet = at.getWorld().getBlockAt((int) Math.floor(x), at.getBlockY(), (int) Math.floor(z)), head = feet.getRelative(0, 1, 0);
            if (!head.isPassable() || head.isLiquid()) continue;
            boolean table = !feet.isPassable();
            double y = at.getBlockY() + (table ? feet.getBoundingBox().getHeight() + 0.28 : 0.75);
            ItemDisplay d = at.getWorld().spawn(new Location(at.getWorld(), x, y, z), ItemDisplay.class, e -> {
                e.setPersistent(false);
                e.addScoreboardTag("eclipse_actividad");
                e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND);
                e.setViewRange(0.4f);
            });
            s.items.add(d.getUniqueId());
        }
        TextDisplay t = at.getWorld().spawn(at.clone().add(0, 3.05, 0), TextDisplay.class, e -> {
            e.setPersistent(false);
            e.addScoreboardTag("eclipse_actividad");
            e.setBillboard(Display.Billboard.CENTER);
            e.setViewRange(0.25f);
            e.setShadowed(true);
            e.setBackgroundColor(org.bukkit.Color.fromARGB(0, 0, 0, 0));
        });
        s.text = t.getUniqueId();
        return s;
    }

    private void show(Stand s, ShopManager.Shop shop) {
        List<ShopManager.Entry> l = new ArrayList<>();
        for (ShopManager.Entry e : plugin.shops().visibleEntries(shop)) if (e.kind == ShopManager.Kind.COMPRAR && e.chapter <= 1) l.add(e);
        if (l.isEmpty()) return;
        boolean change = s.turn++ % 4 == 0;
        for (int i = 0; i < s.items.size(); i++) {
            if (!(Bukkit.getEntity(s.items.get(i)) instanceof ItemDisplay d)) continue;
            if (change) {
                ItemStack it = plugin.shops().build(l.get(ShopLife.mix(shop.id + i, s.turn) % l.size()));
                if (it != null) d.setItemStack(it.asOne());
            }
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(40);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f((float) (spin * Math.PI / 2), 0, 1, 0), new Vector3f(0.85f, 0.85f, 0.85f), new AxisAngle4f()));
        }
        if (Bukkit.getEntity(s.text) instanceof TextDisplay t) {
            String ph = ShopLife.phrase(shop);
            t.text(Txt.mm(ph == null ? "" : "<gray><i>«" + ph + "»"));
        }
    }
}
