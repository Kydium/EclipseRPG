package pe.kydium.eclipserpg.items;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Keys;

import java.util.List;

/**
 * Aura de armas, armaduras y herramientas según su mejora: +4 y +5 verde, +6 y +7 azul, +8 y +9 roja, +10 morada.
 * El dibujo está en el paquete de recursos (AuraPack); aquí solo se marca el objeto con su color.
 */
public final class WeaponAura {
    private static final NamespacedKey MARK = Keys.k("aura");

    private WeaponAura() {}

    /** Color de esa mejora; null = sin aura. */
    public static Color color(int lvl) {
        return lvl < 4 ? null : lvl <= 5 ? Color.fromRGB(60, 230, 80) : lvl <= 7 ? Color.fromRGB(60, 140, 255)
                : lvl <= 9 ? Color.fromRGB(255, 45, 40) : Color.fromRGB(175, 60, 255);
    }

    /** Pone, cambia o quita la marca del aura. true = el objeto cambió. */
    public static boolean apply(EclipseRPG plugin, ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return false;
        boolean on = plugin.getConfig().getBoolean("mejoras.aura", true) && plugin.getConfig().getBoolean("paquete-recursos.activo", true);
        int lvl = plugin.items().upgradeLevel(it);
        ItemManager.UpKind kind = plugin.items().upKind(it);
        Color want = on && lvl > 0 && kind != null ? color(lvl) : null;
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
            var ci = plugin.items().def(plugin.items().idOf(it));
            meta.setEnchantmentGlintOverride(ci != null && ci.glint ? true : null);
        } else {
            pdc.set(MARK, PersistentDataType.INTEGER, want.asRGB());
            meta.setEnchantmentGlintOverride(false);   // el brillo morado de los encantamientos ensuciaría el color
        }
        it.setItemMeta(meta);
        return true;
    }

    /** Lo mejorado antes de esta versión recibe su aura: enseguida en la mano o puesto, y en unos segundos en el inventario. */
    public static void start(EclipseRPG plugin) {
        Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            private int n;

            @Override
            public void run() {
                boolean all = n++ % 5 == 0;
                for (Player p : Bukkit.getOnlinePlayers()) {
                    PlayerInventory inv = p.getInventory();
                    if (all) for (int i = 0; i < inv.getSize(); i++) {
                        ItemStack it = inv.getItem(i);
                        if (apply(plugin, it)) inv.setItem(i, it);
                    }
                    else {
                        ItemStack it = inv.getItemInMainHand();
                        if (apply(plugin, it)) inv.setItemInMainHand(it);
                    }
                }
            }
        }, 60L, 20L);
    }
}
