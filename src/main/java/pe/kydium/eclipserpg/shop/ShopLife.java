package pe.kydium.eclipserpg.shop;

import org.bukkit.entity.Player;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.data.PlayerData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Lo que hace que una tienda cambie: ofertas que duran unos minutos, un objeto muy buscado que se paga mejor
 * y el descuento de cliente frecuente. Todo sale de la hora, así que es igual para todos y no hay que guardar nada
 * (menos lo gastado, que va en las marcas del jugador: "gasto:&lt;tienda&gt;=n").
 */
public final class ShopLife {
    static final long[] SPENT = {300, 1000, 3000, 8000, 20000};
    static final int[] OFF = {3, 5, 7, 9, 12};
    static final String[] RANK = {"Nuevo", "Conocido", "Cliente", "Buen cliente", "De la casa", "Familia"};
    private static final String KEY = "gasto:";

    private final EclipseRPG plugin;
    /** Lo que alguna tienda compra: no se rebaja, para que no se pueda ganar dinero comprando y vendiendo. */
    private final Set<String> bought = new HashSet<>();

    ShopLife(EclipseRPG plugin) {
        this.plugin = plugin;
    }

    void reset(Iterable<ShopManager.Shop> shops) {
        bought.clear();
        for (ShopManager.Shop s : shops) for (ShopManager.Entry e : s.entries) if (e.kind == ShopManager.Kind.VENDER) bought.add(plain(e.item));
    }

    private static String plain(String spec) {
        return spec == null ? "" : spec.toLowerCase(java.util.Locale.ROOT).replace("material:", "");
    }

    private long period() {
        return Math.max(5, plugin.getConfig().getInt("tiendas.ofertas-minutos", 20)) * 60_000L;
    }

    private long turn() {
        return System.currentTimeMillis() / period();
    }

    public long minutesLeft() {
        return Math.max(1, (period() - System.currentTimeMillis() % period() + 59_999) / 60_000);
    }

    /** Número repartido parejo y siempre igual para el mismo texto. */
    static int mix(String s, long turn) {
        long h = s.hashCode() * 0x9E3779B97F4A7C15L + turn * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 32;
        h *= 0xD6E8FEB86659FD93L;
        h ^= h >>> 32;
        return (int) (h & 0x7FFFFFFF);
    }

    static boolean open(EclipseRPG plugin, Player p, ShopManager.Entry e) {
        PlayerData d = plugin.data().get(p);
        return (e.chapter <= 0 || plugin.quests().chapter(p) >= e.chapter) && d.questIndex >= e.quest && d.level >= e.minLevel;
    }

    /** Las ofertas de ahora entre lo que este jugador puede comprar. */
    public List<ShopManager.Entry> offers(Player p, ShopManager.Shop s) {
        int n = plugin.getConfig().getInt("tiendas.ofertas", 5);
        List<ShopManager.Entry> l = new ArrayList<>();
        if (n <= 0 || s == null || s.rotating) return l;
        for (ShopManager.Entry e : s.entries)
            if (e.kind == ShopManager.Kind.COMPRAR && e.payWith == null && e.price >= 10 && !bought.contains(plain(e.item)) && open(plugin, p, e)) l.add(e);
        long t = turn();
        l.sort(Comparator.comparingInt(e -> mix(e.key, t)));
        return l.size() < n * 3 ? new ArrayList<>(l.subList(0, l.size() / 3)) : new ArrayList<>(l.subList(0, n));
    }

    /** Rebaja de una oferta: 20, 25, 30 o 35 %. */
    int percent(ShopManager.Entry e) {
        return 20 + mix("r" + e.key, turn()) % 4 * 5;
    }

    /** El pedido que ahora se paga 50 % más. */
    public ShopManager.Entry wanted(ShopManager.Shop s) {
        if (s == null || !plugin.getConfig().getBoolean("tiendas.se-busca", true)) return null;
        ShopManager.Entry best = null;
        long t = turn();
        for (ShopManager.Entry e : s.entries)
            if (e.kind == ShopManager.Kind.VENDER && (best == null || mix("b" + e.key, t) < mix("b" + best.key, t))) best = e;
        return best;
    }

    // ---------------------------------------------------------------- cliente frecuente

    public long spent(Player p, ShopManager.Shop s) {
        String k = KEY + s.id + "=";
        for (String f : plugin.data().get(p).flags) if (f.startsWith(k)) try {
            return Long.parseLong(f.substring(k.length()));
        } catch (NumberFormatException ignored) {
            return 0;
        }
        return 0;
    }

    static int rank(long spent) {
        int r = 0;
        while (r < SPENT.length && spent >= SPENT[r]) r++;
        return r;
    }

    static int off(int rank) {
        return rank <= 0 ? 0 : OFF[Math.min(rank, OFF.length) - 1];
    }

    /** Suma lo gastado. Devuelve el rango nuevo si acaba de subir, o -1. */
    int spend(Player p, ShopManager.Shop s, long soles) {
        if (soles <= 0) return -1;
        long before = spent(p, s), now = before + soles;
        PlayerData d = plugin.data().get(p);
        d.flags.remove(KEY + s.id + "=" + before);
        d.flags.add(KEY + s.id + "=" + now);
        d.dirty = true;
        return rank(now) > rank(before) ? rank(now) : -1;
    }

    // ---------------------------------------------------------------- precio

    public long price(Player p, ShopManager.Shop s, ShopManager.Entry e) {
        long base = plugin.shops().priceOf(s, e);
        if (p == null || s == null || e.payWith != null) return base;
        if (e.kind == ShopManager.Kind.VENDER) return e == wanted(s) ? Math.round(base * 1.5) : base;
        if (e.kind != ShopManager.Kind.COMPRAR || bought.contains(plain(e.item))) return base;
        int cut = off(rank(spent(p, s))) + (offers(p, s).contains(e) ? percent(e) : 0);
        return Math.max(1, (long) Math.ceil(base * (100 - cut) / 100.0));
    }

    /** Lo que dice el vendedor: cambia cada minuto. */
    static String phrase(ShopManager.Shop s) {
        return s.phrases.isEmpty() ? null : s.phrases.get(mix(s.id, System.currentTimeMillis() / 60_000) % s.phrases.size());
    }
}
