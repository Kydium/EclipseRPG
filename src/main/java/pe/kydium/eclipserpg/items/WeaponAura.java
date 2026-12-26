package pe.kydium.eclipserpg.items;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Keys;

import java.util.List;

/**
 * Aura del arma según su mejora: +1 a +5 verde, +6 y +7 azul, +8 y +9 roja, +10 morada.
 * El dibujo está en el paquete de recursos (AuraPack); aquí solo se marca el objeto con su color.
 */
public final class WeaponAura {
    private static final NamespacedKey MARK = Keys.k("aura");

    private WeaponAura() {}

    /** Color de esa mejora; null = sin aura. */
    public static Color color(int lvl) {
        return lvl <= 0 ? null : lvl <= 5 ? Color.fromRGB(60, 230, 80) : lvl <= 7 ? Color.fromRGB(60, 140, 255)
                : lvl <= 9 ? Color.fromRGB(255, 45, 40) : Color.fromRGB(175, 60, 255);
    }

    /** Pone, cambia o quita la marca del aura. true = el objeto cambió. */
    public static boolean apply(EclipseRPG plugin, ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return false;
        boolean on = plugin.getConfig().getBoolean("mejoras.aura", true) && plugin.getConfig().getBoolean("paquete-recursos.activo", true);
        int lvl = plugin.items().upgradeLevel(it);
        Color want = on && lvl > 0 && plugin.items().upKind(it) == ItemManager.UpKind.WEAPON ? color(lvl) : null;
        var meta = it.getItemMeta();
        var pdc = meta.getPersistentDataContainer();
        Integer has = pdc.get(MARK, PersistentDataType.INTEGER);
        if (want == null ? has == null : has != null && has == want.asRGB()) return false;
        var c = meta.getCustomModelDataComponent();
        c.setFlags(want == null ? List.of() : List.of(true));
        c.setColors(want == null ? List.of() : List.of(want));
        meta.setCustomModelDataComponent(c);
        if (want == null) {
            pdc.remove(MARK);
            meta.setEnchantmentGlintOverride(null);
        } else {
            pdc.set(MARK, PersistentDataType.INTEGER, want.asRGB());
            meta.setEnchantmentGlintOverride(false);   // el brillo morado de los encantamientos ensuciaría el color
        }
        it.setItemMeta(meta);
        return true;
    }

    /** Las armas mejoradas antes de esta versión reciben su aura al llevarlas en la mano. */
    public static void start(EclipseRPG plugin) {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HAND, EquipmentSlot.OFF_HAND}) {
                ItemStack it = p.getInventory().getItem(s);
                if (apply(plugin, it)) p.getInventory().setItem(s, it);
            }
        }, 60L, 20L);
    }
}
