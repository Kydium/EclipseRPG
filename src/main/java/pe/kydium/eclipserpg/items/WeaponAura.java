package pe.kydium.eclipserpg.items;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.util.Keys;

import java.util.List;

/**
 * Aura de armas, armaduras y herramientas según su mejora: +1 a +5 verde, +6 y +7 azul, +8 y +9 roja, +10 morada.
 * El dibujo está en el paquete de recursos (AuraPack); aquí solo se marca el objeto con su color.
 */
public final class WeaponAura {
    private static final NamespacedKey MARK = Keys.k("aura");

    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private WeaponAura() {}

    /** Color de esa mejora; null = sin aura. */
    public static Color color(int lvl) {
        return lvl <= 0 ? null : lvl <= 5 ? Color.fromRGB(60, 230, 80) : lvl <= 7 ? Color.fromRGB(60, 140, 255)
                : lvl <= 9 ? Color.fromRGB(255, 45, 40) : Color.fromRGB(175, 60, 255);
    }

    /** Aspecto de la armadura de cuero con el borde de ese color (el cuero ya usa el tinte para sí mismo). */
    public static String leatherLook(Color c) {
        return "aura_cuero_" + Integer.toHexString(c.asRGB() & 0xFFFFFF);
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
            meta.setEnchantmentGlintOverride(null);
        } else {
            pdc.set(MARK, PersistentDataType.INTEGER, want.asRGB());
            meta.setEnchantmentGlintOverride(false);   // el brillo morado de los encantamientos ensuciaría el color
        }
        boolean dye = kind == ItemManager.UpKind.ARMOR && worn(plugin, it, meta, want);
        it.setItemMeta(meta);
        if (dye) {
            if (want == null) it.unsetData(DataComponentTypes.DYED_COLOR);
            else it.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(want));
        }
        return true;
    }

    /** Lo que se ve al llevarla puesta. true = además hay que teñir la pieza (el borde usa ese color). */
    private static boolean worn(EclipseRPG plugin, ItemStack it, ItemMeta meta, Color want) {
        if (!(meta instanceof LeatherArmorMeta l)) {
            if (want == null) meta.removeItemFlags(ItemFlag.HIDE_DYE);
            else meta.addItemFlags(ItemFlag.HIDE_DYE);
            return true;
        }
        NamespacedKey look = meta.hasEquippable() ? meta.getEquippable().getModel() : null;
        if (look != null && !look.getKey().equals("leather") && !look.getKey().startsWith("aura_cuero_")) {
            // cuero con el aspecto de un paquete: ese no usa el tinte, así que sirve para el borde
            var ci = plugin.items().def(plugin.items().idOf(it));
            Color own = null;
            try {
                if (ci != null && ci.color != null) own = Color.fromRGB(Integer.parseInt(ci.color.replace("#", ""), 16));
            } catch (NumberFormatException ignored) {
                // color inválido
            }
            l.setColor(want == null ? own : want);
            return false;
        }
        if (want == null) {
            meta.setEquippable(null);
            return false;
        }
        var eq = meta.getEquippable();
        eq.setSlot(it.getType().getEquipmentSlot());
        eq.setEquipSound(Sound.ITEM_ARMOR_EQUIP_LEATHER);
        eq.setModel(new NamespacedKey("eclipse", leatherLook(want)));
        meta.setEquippable(eq);
        return false;
    }

    /** Lo mejorado antes de esta versión recibe su aura al llevarlo en la mano o puesto. */
    public static void start(EclipseRPG plugin) {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) for (EquipmentSlot s : SLOTS) {
                ItemStack it = p.getInventory().getItem(s);
                if (apply(plugin, it)) p.getInventory().setItem(s, it);
            }
        }, 60L, 20L);
    }
}
