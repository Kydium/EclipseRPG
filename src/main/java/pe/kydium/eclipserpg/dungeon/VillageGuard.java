package pe.kydium.eclipserpg.dungeon;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.raid.RaidTriggerEvent;
import org.bukkit.persistence.PersistentDataType;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Keys;
import pe.kydium.eclipserpg.util.Txt;

import java.util.HashSet;
import java.util.Set;

/**
 * La aldea es zona segura: los jugadores pueden romper y poner bloques (aldea.construir), pero no la dañan
 * explosiones, fuego, endermans, pistones ni líquidos que entran desde fuera, y no hay enemigos dentro
 * (aldea.sin-enemigos): no aparecen, y los que intentan entrar son devueltos al borde.
 * Las otras ciudades de la historia siguen sin poderse romper.
 */
public final class VillageGuard implements Listener {

    private final EclipseRPG plugin;
    private long lastMsg;

    public VillageGuard(EclipseRPG plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, (Runnable) this::sweep, 60L, 10L);
    }

    private boolean on() {
        return plugin.getConfig().getBoolean("aldea.indestructible", true);
    }

    public boolean inside(Location l) {
        if (l == null || !on()) return false;
        if (plugin.cities().inside(l, plugin.getConfig().getInt("aldea.margen-proteccion", 6))) return true;
        Location c = plugin.village().center();
        if (c == null || c.getWorld() == null || !c.getWorld().equals(l.getWorld())) return false;
        int r = plugin.village().radius() + plugin.getConfig().getInt("aldea.margen-proteccion", 6);
        double dx = l.getX() - c.getX(), dz = l.getZ() - c.getZ();
        return dx * dx + dz * dz <= (double) r * r && l.getY() > c.getY() - 40;
    }

    private boolean inside(Block b) {
        return inside(mid(b));
    }

    private static Location mid(Block b) {
        return b.getLocation().add(0.5, 0, 0.5);
    }

    /** ¿Puede este jugador cambiar bloques aquí? En la aldea sí; en las ciudades solo los admins en creativo. */
    private boolean allowed(Player p, Location l) {
        return canBuild(l) || p.getGameMode() == GameMode.CREATIVE && p.hasPermission("eclipserpg.admin");
    }

    /** La aldea se puede editar; las otras ciudades no. */
    public boolean canBuild(Location l) {
        if (!inside(l)) return true;
        return plugin.getConfig().getBoolean("aldea.construir", true) && !plugin.cities().inside(l, margin());
    }

    private int margin() {
        return plugin.getConfig().getInt("aldea.margen-proteccion", 6);
    }

    // ---------- Sin enemigos ----------

    /** Las pruebas automáticas lo apagan para poder pelear dentro de la aldea. */
    public boolean safeZone = true;

    private boolean safe() {
        return safeZone && plugin.getConfig().getBoolean("aldea.sin-enemigos", true);
    }

    /** Círculo protegido donde cae este punto: {centro x, centro z, radio}; null si está fuera. */
    private double[] zone(Location l) {
        if (l == null || l.getWorld() == null) return null;
        int pad = margin();
        Location c = plugin.village().center();
        if (c != null && l.getWorld().equals(c.getWorld())) {
            double r = plugin.village().radius() + pad, dx = l.getX() - c.getX(), dz = l.getZ() - c.getZ();
            if (dx * dx + dz * dz <= r * r && l.getY() > c.getY() - 40) return new double[]{c.getX(), c.getZ(), r};
        }
        return plugin.cities() == null ? null : plugin.cities().circle(l, pad);
    }

    /** ¿Está en la zona sin enemigos? */
    public boolean peaceful(Location l) {
        return safe() && zone(l) != null;
    }

    /** Si el punto cae en zona segura, el sitio más cercano fuera de ella (extra = bloques más allá del borde). */
    public Location outside(Location l, double extra) {
        if (!safe()) return l;
        Location at = l;
        for (int guard = 0; guard < 4; guard++) {   // al salir de una zona podría caer en otra
            double[] z = zone(at);
            if (z == null) return at;
            at = edge(at, z, extra);
        }
        return at;
    }

    private Location edge(Location l, double[] z, double extra) {
        World w = l.getWorld();
        double base = Math.atan2(l.getZ() - z[1], l.getX() - z[0]);
        Location best = null;
        for (int i = 0; i < 12; i++) {   // primero en línea recta; si hay agua, un poco a los lados
            double a = base + (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * 0.2;
            int x = (int) Math.floor(z[0] + Math.cos(a) * (z[2] + extra)), zz = (int) Math.floor(z[1] + Math.sin(a) * (z[2] + extra));
            if (w.getEnvironment() == World.Environment.NETHER) {   // allí la superficie es el techo
                best = new Location(w, x + 0.5, l.getY(), zz + 0.5);
                break;
            }
            Block ground = w.getHighestBlockAt(x, zz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Location at = new Location(w, x + 0.5, ground.getY() + 1, zz + 0.5, l.getYaw(), l.getPitch());
            if (best == null) best = at;
            if (ground.isLiquid()) continue;
            best = at;
            break;
        }
        return best;
    }

    /** Monstruos de Minecraft y los del plugin (también gólems y lobos corrompidos). */
    private static boolean hostile(Entity e) {
        if (!(e instanceof LivingEntity) || e instanceof Player || e instanceof EnderDragon) return false;
        return e instanceof Enemy || e.getPersistentDataContainer().has(Keys.MOB, PersistentDataType.STRING);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHostileSpawn(CreatureSpawnEvent e) {
        // los que crea el plugin salen ya fuera (MobManager.spawn); los demás los saca sweep()
        if (e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.CUSTOM || e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.COMMAND) return;
        if (e.getEntity() instanceof Enemy && peaceful(e.getLocation())) e.setCancelled(true);
    }

    /** Sin asaltos de saqueadores: con la aldea sin enemigos se quedarían a medias. */
    @EventHandler(ignoreCancelled = true)
    public void onRaid(RaidTriggerEvent e) {
        if (peaceful(e.getPlayer().getLocation())) e.setCancelled(true);
    }

    /** Dos veces por segundo: el enemigo que entra vuelve al borde; el que ya estaba muy adentro y es común, desaparece. */
    public void sweep() {
        if (!safe()) return;
        Set<World> worlds = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) worlds.add(p.getWorld());
        for (World w : worlds) sweep(w);
    }

    public void sweep(World w) {
        for (LivingEntity le : w.getLivingEntities()) {
            if (!hostile(le) || le.isDead()) continue;
            Location l = le.getLocation();
            double[] z = zone(l);
            if (z == null) continue;
            double depth = z[2] - Math.hypot(l.getX() - z[0], l.getZ() - z[1]);
            boolean common = le.getRemoveWhenFarAway() && le.customName() == null
                    && !le.getPersistentDataContainer().has(Keys.MOB, PersistentDataType.STRING);
            if (common && depth > 8) {
                w.spawnParticle(Particle.CLOUD, l.clone().add(0, 0.8, 0), 12, 0.3, 0.5, 0.3, 0.02);
                le.remove();
                continue;
            }
            if (le.getVehicle() != null) le.leaveVehicle();
            le.eject();
            if (le instanceof Mob m) m.setTarget(null);
            le.teleport(outside(l, 3));
        }
    }

    private void warn(Player p) {
        long now = System.currentTimeMillis();
        if (now - lastMsg < 1500) return;
        lastMsg = now;
        p.sendActionBar(Txt.mm("<gold>🛡 Zona protegida: no se puede romper ni construir aquí."));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (allowed(e.getPlayer(), mid(e.getBlock()))) return;
        // los bloques especiales (menas que se regeneran…) sí se pueden picar
        if (plugin.specialBlocks() != null && plugin.specialBlocks().isSpecial(e.getBlock())) return;
        e.setCancelled(true);
        warn(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (allowed(e.getPlayer(), mid(e.getBlock()))) return;
        e.setCancelled(true);
        warn(e.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (!allowed(e.getPlayer(), mid(e.getBlockClicked().getRelative(e.getBlockFace())))) {
            e.setCancelled(true);
            warn(e.getPlayer());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (!allowed(e.getPlayer(), mid(e.getBlockClicked()))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTrample(PlayerInteractEvent e) {
        if (e.getAction() == Action.PHYSICAL && e.getClickedBlock() != null && e.getClickedBlock().getType() == Material.FARMLAND
                && inside(e.getClickedBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::inside);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::inside);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (inside(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (!inside(e.getBlock())) return;
        if (e.getPlayer() != null && allowed(e.getPlayer(), mid(e.getBlock()))) return;
        // dejar prender fogatas/velas con mechero a mano no hace daño, pero el fuego que se propaga sí
        if (e.getCause() == BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL && e.getPlayer() != null) {
            e.setCancelled(true);
            warn(e.getPlayer());
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        if (e.getNewState().getType() == Material.FIRE && inside(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        // líquidos de fuera no entran
        if (inside(e.getToBlock()) && !inside(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonOut(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks())
            if (inside(b) || inside(b.getRelative(e.getDirection()))) {
                e.setCancelled(true);
                return;
            }
        if (inside(e.getBlock().getRelative(e.getDirection())) && !inside(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonIn(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks())
            if (inside(b) && !inside(e.getBlock())) {
                e.setCancelled(true);
                return;
            }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityBlock(EntityChangeBlockEvent e) {
        // endermans, devastadores, wither… (las cosechas de los aldeanos y la arena que cae se dejan)
        if (!inside(e.getBlock())) return;
        if (e.getEntity() instanceof Player p && allowed(p, mid(e.getBlock()))) return;
        if (e.getEntity() instanceof org.bukkit.entity.Villager || e.getEntity() instanceof org.bukkit.entity.FallingBlock) return;
        e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHanging(HangingBreakEvent e) {
        if (!inside(e.getEntity().getLocation())) return;
        if (e instanceof org.bukkit.event.hanging.HangingBreakByEntityEvent be && be.getRemover() instanceof Player p && allowed(p, e.getEntity().getLocation())) return;
        if (e.getCause() == HangingBreakEvent.RemoveCause.PHYSICS) return;
        e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDecay(LeavesDecayEvent e) {
        if (inside(e.getBlock())) e.setCancelled(true);
    }
}
