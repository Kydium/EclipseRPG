package pe.kydium.eclipserpg.items;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.util.Vector;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Reg;
import pe.kydium.eclipserpg.util.Txt;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Objetos con efecto al hacer clic derecho (objetos.yml › usar). Una lista de acciones:
 * "curar 8" · "efecto speed 30 1" · "impulso 1.4" · "revelar 14" · "luz_sagrada 8 14" · "criar 8" · "crecer 4" · "atraer 14".
 */
public final class Usables {
    private static final Map<UUID, Map<String, Long>> READY = new HashMap<>();
    public static final List<String> KNOWN = List.of("curar", "efecto", "impulso", "revelar", "luz_sagrada", "criar", "crecer", "atraer", "saciar", "llamarada", "volver");

    private Usables() {}

    static void use(EclipseRPG plugin, Player p, ItemStack it, ItemManager.CustomItem ci) {
        Map<String, Long> mine = READY.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
        long left = mine.getOrDefault(ci.id, 0L) - System.currentTimeMillis();
        if (left > 0) {
            Txt.actionbar(p, "<red>Listo en " + (left / 1000 + 1) + " s");
            return;
        }
        boolean did = false;
        for (String u : ci.uses) {
            String[] a = u.trim().split("\\s+");
            did |= run(plugin, p, a[0].toLowerCase(Locale.ROOT), a);
        }
        if (!did) {
            Txt.actionbar(p, "<gray>Aquí no hace nada");
            return;
        }
        if (ci.cooldown > 0) {
            mine.put(ci.id, System.currentTimeMillis() + ci.cooldown * 1000L);
            if (!ci.consumed) p.setCooldown(it, ci.cooldown * 20);
        }
        if (ci.consumed) it.setAmount(it.getAmount() - 1);
        p.swingMainHand();
    }

    private static double num(String[] a, int i, double def) {
        try {
            return i < a.length ? Double.parseDouble(a[i]) : def;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static boolean run(EclipseRPG plugin, Player p, String what, String[] a) {
        World w = p.getWorld();
        Location l = p.getLocation();
        switch (what) {
            case "curar" -> {
                var mh = p.getAttribute(Attribute.MAX_HEALTH);
                double max = mh == null ? 20 : mh.getValue();
                if (p.getHealth() >= max) return false;
                p.setHealth(Math.min(max, p.getHealth() + num(a, 1, 6)));
                w.spawnParticle(Particle.HEART, l.add(0, 1.8, 0), 6, 0.4, 0.3, 0.4, 0);
                w.playSound(p.getLocation(), Sound.ENTITY_GENERIC_DRINK, 0.8f, 1.1f);
                return true;
            }
            case "efecto" -> {
                var type = a.length > 1 ? Reg.effect(a[1]) : null;
                if (type == null) return false;
                p.addPotionEffect(new PotionEffect(type, (int) (num(a, 2, 30) * 20), (int) num(a, 3, 1) - 1));
                w.playSound(l, Sound.ENTITY_GENERIC_DRINK, 0.8f, 1f);
                return true;
            }
            case "impulso" -> {
                Vector v = l.getDirection().multiply(num(a, 1, 1.4));
                v.setY(Math.max(0.35, Math.min(1.1, v.getY() + 0.3)));
                p.setVelocity(v);
                p.setFallDistance(0);
                p.addPotionEffect(new PotionEffect(org.bukkit.potion.PotionEffectType.SLOW_FALLING, 30, 0, false, false));
                w.spawnParticle(Particle.CLOUD, l, 16, 0.3, 0.1, 0.3, 0.05);
                w.playSound(l, Sound.ENTITY_BREEZE_SHOOT, 0.8f, 1.2f);
                return true;
            }
            case "revelar" -> {
                int r = (int) Math.min(18, num(a, 1, 14));
                Block best = null;
                double bd = 1e9;
                Block c = l.getBlock();
                for (int x = -r; x <= r; x++) for (int y = -r; y <= r; y++) for (int z = -r; z <= r; z++) {
                    double d = x * x + y * y + z * z;
                    if (d > r * r || d >= bd || c.getY() + y < w.getMinHeight() || c.getY() + y >= w.getMaxHeight()) continue;
                    if (!w.isChunkLoaded((c.getX() + x) >> 4, (c.getZ() + z) >> 4)) continue;
                    Block b = c.getRelative(x, y, z);
                    String n = b.getType().name();
                    if (!n.endsWith("_ORE") && b.getType() != Material.ANCIENT_DEBRIS) continue;
                    if (n.contains("COAL") || n.contains("COPPER")) d += r * r * 0.5;   // prefiere lo valioso
                    if (d < bd) {
                        bd = d;
                        best = b;
                    }
                }
                if (best == null) return false;
                Location from = p.getEyeLocation().add(p.getLocation().getDirection()), to = best.getLocation().add(0.5, 0.5, 0.5);
                Vector v = to.toVector().subtract(from.toVector());
                double len = v.length();
                for (int k = 0; k < 4; k++) Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    for (double s = 0; s < len; s += 0.4) p.spawnParticle(Particle.WAX_ON, from.clone().add(v.clone().multiply(s / len)), 1, 0, 0, 0, 0);
                }, k * 12L);
                Txt.send(p, "<gold>La varilla tira hacia <lang:" + best.getType().translationKey() + "> <gray>a " + (int) p.getLocation().distance(to) + " bloques.");
                w.playSound(l, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1f);
                return true;
            }
            case "luz_sagrada" -> {
                double r = num(a, 1, 8), dmg = num(a, 2, 12);
                for (Entity e : p.getNearbyEntities(r, r, r)) {
                    if (!(e instanceof LivingEntity le) || !plugin.npcEntities().combat().hostile(e)) continue;
                    boolean dead = Tag.ENTITY_TYPES_UNDEAD.isTagged(e.getType());
                    le.damage(dead ? dmg : dmg / 3, p);
                    le.addPotionEffect(new PotionEffect(org.bukkit.potion.PotionEffectType.GLOWING, 160, 0));
                }
                w.spawnParticle(Particle.END_ROD, l.add(0, 1, 0), 120, r / 3, 0.8, r / 3, 0.12);
                w.playSound(l, Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.6f);
                return true;
            }
            case "criar" -> {
                int n = 0;
                double r = num(a, 1, 8);
                for (Entity e : p.getNearbyEntities(r, 4, r)) if (e instanceof Animals an && an.isAdult() && an.canBreed() && !an.isLoveMode()) {
                    an.setLoveModeTicks(600);
                    n++;
                }
                if (n > 0) w.playSound(l, Sound.ENTITY_VILLAGER_YES, 0.7f, 1.5f);
                return n > 0;
            }
            case "crecer" -> {
                int r = (int) Math.min(8, num(a, 1, 4)), n = 0;
                for (int x = -r; x <= r; x++) for (int y = -2; y <= 2; y++) for (int z = -r; z <= r; z++) {
                    Block b = l.getBlock().getRelative(x, y, z);
                    if (!(b.getBlockData() instanceof Ageable ag) || ag.getAge() >= ag.getMaximumAge() || !Tag.CROPS.isTagged(b.getType())) continue;
                    ag.setAge(ag.getMaximumAge());
                    b.setBlockData(ag);
                    w.spawnParticle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 0.5, 0.5), 3, 0.2, 0.2, 0.2, 0);
                    n++;
                }
                if (n > 0) w.playSound(l, Sound.ITEM_BONE_MEAL_USE, 1f, 0.8f);
                return n > 0;
            }
            case "atraer" -> {
                int n = 0;
                double r = num(a, 1, 14);
                for (Entity e : p.getNearbyEntities(r, r, r)) if (e instanceof Item i && i.getOwner() == null) {
                    i.teleport(l);
                    i.setPickupDelay(0);
                    n++;
                }
                if (n > 0) w.playSound(l, Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 1.6f);
                return n > 0;
            }
            case "saciar" -> {
                p.setFoodLevel(Math.min(20, p.getFoodLevel() + (int) num(a, 1, 6)));
                p.setSaturation(Math.min(p.getFoodLevel(), p.getSaturation() + (float) num(a, 1, 6)));
                w.playSound(l, Sound.ENTITY_GENERIC_EAT, 0.9f, 1f);
                return true;
            }
            case "llamarada" -> {
                double r = num(a, 1, 7), dmg = num(a, 2, 14);
                for (Entity e : p.getNearbyEntities(r, r, r)) {
                    if (!(e instanceof LivingEntity le) || !plugin.npcEntities().combat().hostile(e)) continue;
                    // a lo que vive en el fuego le duele el golpe, no las llamas
                    le.damage(dmg, p);
                    le.setFireTicks(Math.max(le.getFireTicks(), 100));
                    le.setVelocity(le.getLocation().toVector().subtract(l.toVector()).setY(0).add(new Vector(0.001, 0, 0)).normalize().multiply(0.6).setY(0.3));
                }
                w.spawnParticle(Particle.FLAME, l.add(0, 0.6, 0), 220, r / 3, 0.5, r / 3, 0.12);
                w.playSound(l, Sound.ENTITY_BLAZE_SHOOT, 1f, 0.7f);
                return true;
            }
            case "volver" -> {
                Location v = plugin.village().center();
                if (v == null) return false;
                Location to = plugin.mobs().spawnSpot(v, 4);
                w.spawnParticle(Particle.PORTAL, l, 80, 0.4, 0.8, 0.4, 0.5);
                p.teleport(to);
                p.setFallDistance(0);
                to.getWorld().playSound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.2f);
                return true;
            }
            default -> { return false; }
        }
    }
}
