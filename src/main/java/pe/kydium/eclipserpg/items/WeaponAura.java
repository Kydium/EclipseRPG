package pe.kydium.eclipserpg.items;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MainHand;
import org.bukkit.util.Vector;
import pe.kydium.eclipserpg.EclipseRPG;

import java.util.concurrent.ThreadLocalRandom;

/** Aura de color alrededor del arma en la mano según su mejora: +1 a +5 verde, +6 y +7 azul, +8 y +9 roja, +10 morada. */
public final class WeaponAura {
    private static final double SEE = 32;

    private WeaponAura() {}

    /** Color de esa mejora; null = sin aura. */
    public static Color color(int lvl) {
        return lvl <= 0 ? null : lvl <= 5 ? Color.fromRGB(60, 230, 80) : lvl <= 7 ? Color.fromRGB(60, 140, 255)
                : lvl <= 9 ? Color.fromRGB(255, 45, 40) : Color.fromRGB(175, 60, 255);
    }

    public static void start(EclipseRPG plugin) {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!plugin.getConfig().getBoolean("mejoras.aura", true)) return;
            for (Player p : Bukkit.getOnlinePlayers()) {
                // invisible o espectador: el aura lo delataría
                if (p.isDead() || p.isInvisible() || p.getGameMode() == GameMode.SPECTATOR) continue;
                ItemStack it = p.getInventory().getItemInMainHand();
                if (plugin.items().upKind(it) != ItemManager.UpKind.WEAPON) continue;
                int lvl = plugin.items().upgradeLevel(it);
                Color c = color(lvl);
                if (c != null) draw(p, c, lvl);
            }
        }, 60L, 4L);
    }

    private static void draw(Player p, Color c, int lvl) {
        Location l = p.getLocation();
        double yaw = Math.toRadians(l.getYaw());
        Vector front = new Vector(-Math.sin(yaw), 0, Math.cos(yaw)), right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        double side = p.getMainHand() == MainHand.RIGHT ? 0.38 : -0.38, low = p.isSneaking() ? 0.25 : 0;
        // de la mano a la punta del arma
        Location hand = l.clone().add(right.multiply(side)).add(front.clone().multiply(0.3)).add(0, 0.75 - low, 0);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        var dust = new Particle.DustOptions(c, lvl >= 10 ? 0.85f : 0.65f);
        int n = lvl >= 10 ? 4 : lvl >= 6 ? 3 : 2;
        for (int i = 0; i < n; i++) {
            double k = r.nextDouble();
            Location at = hand.clone().add(front.clone().multiply(k * 0.75)).add(0, k * 0.5, 0);
            for (Player o : p.getWorld().getPlayers())
                if (o.canSee(p) && o.getLocation().distanceSquared(l) < SEE * SEE) o.spawnParticle(Particle.DUST, at, 1, 0.05, 0.05, 0.05, 0, dust);
        }
    }
}
