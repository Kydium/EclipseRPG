package pe.kydium.eclipserpg.items;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.data.PlayerData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Mesa Astral: recetas que se descubren probando (avanzado/mesa.yml). La mesa dice cuántos ingredientes encajan,
 * una prueba fallida quema uno y deja Polvo Astral, y con polvo se revela un ingrediente de una receta.
 */
public final class MesaManager {
    public static final String DUST = "polvo_astral";
    public static final int DUST_COST = 3;

    public static final class Recipe {
        public String id, result, hint;
        public int amount = 1, chapter = 1;
        public final List<String> parts = new ArrayList<>();   // "honeycomb" | "custom:x" | "oak_log|birch_log"
    }

    private final EclipseRPG plugin;
    private final Map<String, Recipe> recipes = new LinkedHashMap<>();

    public MesaManager(EclipseRPG plugin) {
        this.plugin = plugin;
    }

    public void load() {
        recipes.clear();
        ConfigurationSection root = plugin.story().yaml("mesa").getConfigurationSection("recetas");
        if (root == null) return;
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;
            Recipe r = new Recipe();
            r.id = id;
            r.result = s.getString("resultado", "custom:" + id);
            r.amount = Math.max(1, s.getInt("cantidad", 1));
            r.chapter = s.getInt("capitulo", 1);
            r.hint = s.getString("pista", "");
            for (String p : s.getStringList("ingredientes")) r.parts.add(p.toLowerCase(Locale.ROOT).trim());
            if (r.parts.size() < 2 || r.parts.size() > 5 || plugin.shops().buildSpec(r.result, 1) == null) {
                plugin.getLogger().warning("mesa.yml: receta inválida '" + id + "' (de 2 a 5 ingredientes y un resultado que exista)");
                continue;
            }
            recipes.put(id, r);
        }
        plugin.getLogger().info("Recetas de la Mesa Astral: " + recipes.size());
    }

    public Collection<Recipe> all() {
        return recipes.values();
    }

    public List<Recipe> open(int chapter) {
        List<Recipe> out = new ArrayList<>();
        for (Recipe r : recipes.values()) if (r.chapter <= chapter) out.add(r);
        return out;
    }

    /** Dónde está el NPC que tiene la mesa. */
    public Location place() {
        for (String id : plugin.npcs().ids()) if (plugin.npcs().def(id).services.contains("mesa")) return plugin.npcEntities().spotOf(id);
        return null;
    }

    public void open(Player p) {
        if (recipes.isEmpty()) {
            pe.kydium.eclipserpg.util.Txt.send(p, "<gray>Esta historia no tiene recetas para la Mesa Astral.");
            return;
        }
        new MesaMenu(plugin, p).open();
    }

    /** Nombre con el que se compara un objeto: "custom:id" o el material. */
    public String key(ItemStack it) {
        String id = plugin.items().idOf(it);
        return id != null ? "custom:" + id : it.getType().getKey().getKey();
    }

    /** ¿Se puede poner en la mesa? Nada de equipo: una prueba fallida quema un ingrediente. */
    public boolean allowed(ItemStack it) {
        if (it == null || it.getType().isAir() || Powers.isRune(it)) return false;
        String k = key(it);
        for (Recipe r : recipes.values()) for (String p : r.parts) if (fits(p, k)) return true;
        return !k.startsWith("custom:") && it.getMaxStackSize() > 1;
    }

    static boolean fits(String part, String key) {
        for (String a : part.split("\\|")) if (a.trim().equals(key)) return true;
        return false;
    }

    /** Cuántos ingredientes distintos de la receta cubren estos objetos (cada objeto cubre uno). */
    public static int overlap(List<String> parts, List<String> keys) {
        return match(parts, keys, 0, new boolean[keys.size()]);
    }

    private static int match(List<String> parts, List<String> keys, int i, boolean[] used) {
        if (i >= parts.size()) return 0;
        int best = match(parts, keys, i + 1, used);
        for (int k = 0; k < keys.size(); k++) {
            if (used[k] || !fits(parts.get(i), keys.get(k))) continue;
            used[k] = true;
            best = Math.max(best, 1 + match(parts, keys, i + 1, used));
            used[k] = false;
        }
        return best;
    }

    public Recipe exact(List<Recipe> list, List<String> keys) {
        for (Recipe r : list) if (r.parts.size() == keys.size() && overlap(r.parts, keys) == keys.size()) return r;
        return null;
    }

    // ---------- lo que sabe cada jugador ----------

    public boolean known(Player p, Recipe r) {
        return plugin.data().get(p).flags.contains("mesa:" + r.id);
    }

    public int discovered(Player p) {
        int n = 0;
        for (Recipe r : recipes.values()) if (known(p, r)) n++;
        return n;
    }

    /** true si es la primera vez. */
    public boolean learn(Player p, Recipe r) {
        PlayerData d = plugin.data().get(p);
        d.flags.remove("mesaver:" + r.id + ":" + revealed(p, r));
        d.dirty = true;
        return d.flags.add("mesa:" + r.id);
    }

    /** Ingredientes ya revelados con polvo (los primeros de la lista). */
    public int revealed(Player p, Recipe r) {
        PlayerData d = plugin.data().get(p);
        for (int n = r.parts.size(); n > 0; n--) if (d.flags.contains("mesaver:" + r.id + ":" + n)) return n;
        return 0;
    }

    public void reveal(Player p, Recipe r) {
        PlayerData d = plugin.data().get(p);
        int n = revealed(p, r);
        d.flags.remove("mesaver:" + r.id + ":" + n);
        d.flags.add("mesaver:" + r.id + ":" + (n + 1));
        d.dirty = true;
    }

    /** Un objeto de ejemplo para mostrar un ingrediente. */
    public ItemStack sample(String part) {
        String a = part.split("\\|")[0].trim();
        return plugin.shops().buildSpec(a.startsWith("custom:") ? a : "material:" + a.toUpperCase(Locale.ROOT), 1);
    }
}
