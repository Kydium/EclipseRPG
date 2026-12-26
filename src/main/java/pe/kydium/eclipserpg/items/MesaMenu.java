package pe.kydium.eclipserpg.items;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.menu.Menu;
import pe.kydium.eclipserpg.menu.Ui;
import pe.kydium.eclipserpg.quests.Quest;
import pe.kydium.eclipserpg.util.Txt;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Ventana de la Mesa Astral: cinco huecos en círculo y el grimorio con lo descubierto. */
final class MesaMenu extends Menu {
    private static final int[] IN = {4, 20, 24, 39, 41};
    private static final int GO = 22, BOOK = 49, HELP = 45, CLOSE = 53;
    private static final int PER_PAGE = 45;
    private final EclipseRPG plugin;
    private final MesaManager mesa;
    private final ItemStack[] put = new ItemStack[IN.length];
    private boolean book, busy;
    private int page;
    private String said;

    MesaMenu(EclipseRPG plugin, Player p) {
        super(p, 6, "<dark_purple>✦ Mesa Astral");
        this.plugin = plugin;
        this.mesa = plugin.mesa();
    }

    @Override
    protected boolean isInputSlot(int slot) {
        if (!book) for (int s : IN) if (s == slot) return true;
        return false;
    }

    private List<MesaManager.Recipe> list() {
        return mesa.open(Math.max(1, plugin.quests().chapter(player)));
    }

    @Override
    public void render() {
        inventory.clear();
        if (book) renderBook();
        else {
            for (int i = 0; i < IN.length; i++) if (put[i] != null) inventory.setItem(IN[i], put[i]);
            int n = (int) java.util.Arrays.stream(put).filter(java.util.Objects::nonNull).count();
            List<String> l = new ArrayList<>();
            if (said != null) {
                l.addAll(List.of(said.split("\n")));
                l.add("");
            }
            l.add(n < 2 ? "<gray>Pon de 2 a 5 ingredientes" : "<yellow>Clic: mezclar");
            inventory.setItem(GO, icon(n < 2 ? Material.ENDER_EYE : Material.NETHER_STAR, "<light_purple><bold>Mezclar", l));
            List<MesaManager.Recipe> all = list();
            long known = all.stream().filter(r -> mesa.known(player, r)).count();
            inventory.setItem(BOOK, Ui.button(Material.KNOWLEDGE_BOOK, "<gold>Grimorio <white>" + known + "/" + all.size(),
                    List.of("<gray>Recetas descubiertas y pistas de las que faltan"), "Clic: abrir"));
            inventory.setItem(HELP, Ui.help("Cómo funciona", List.of("<gray>Clic en tus objetos para ponerlos, de uno en uno.",
                    "<gray>No importa el orden, sí cuáles y cuántos.", "<gray>Si no es una receta, la mesa te dice cuántos",
                    "<gray>ingredientes van bien, <red>quema uno<gray> y te deja", "<gray><light_purple>Polvo Astral</light_purple>: con 3 revelas un ingrediente.",
                    "<gray>En cada capítulo aparecen recetas nuevas.")));
            inventory.setItem(CLOSE, Ui.close());
        }
        fillEmpty();
    }

    private void renderBook() {
        List<MesaManager.Recipe> all = list();
        for (int i = page * PER_PAGE; i < all.size() && i < (page + 1) * PER_PAGE; i++) inventory.setItem(i - page * PER_PAGE, card(all.get(i)));
        inventory.setItem(45, Ui.back("la mesa"));
        if (page > 0) inventory.setItem(48, icon(Material.ARROW, "<yellow>◀ Anterior", List.of()));
        if ((page + 1) * PER_PAGE < all.size()) inventory.setItem(50, icon(Material.ARROW, "<yellow>Siguiente ▶", List.of()));
        inventory.setItem(53, icon(Material.PURPLE_DYE, "<light_purple>Polvo Astral: <white>" + plugin.items().count(player, MesaManager.DUST), List.of("<gray>Sale de las mezclas fallidas")));
    }

    private ItemStack card(MesaManager.Recipe r) {
        boolean known = mesa.known(player, r);
        int seen = known ? r.parts.size() : mesa.revealed(player, r);
        ItemStack it = known ? plugin.shops().buildSpec(r.result, r.amount) : new ItemStack(Material.GRAY_DYE);
        ItemMeta m = it.getItemMeta();
        List<Component> l = new ArrayList<>();
        if (known && m.lore() != null) l.addAll(m.lore());
        if (!known) m.displayName(Txt.item("<gray><bold>? ? ?"));
        if (!r.hint.isBlank()) l.add(Txt.item("<dark_gray><i>«" + r.hint + "»"));
        l.add(Component.empty());
        l.add(Txt.item("<light_purple>Ingredientes:"));
        for (int i = 0; i < r.parts.size(); i++) {
            ItemStack s = i < seen ? mesa.sample(r.parts.get(i)) : null;
            l.add(s == null ? Txt.item("<gray>• <dark_gray>???") : Txt.item("<gray>• <white>").append(name(s)));
        }
        l.add(Component.empty());
        l.add(Txt.item(known ? Ui.action("Clic: poner los ingredientes") : seen >= r.parts.size() ? "<green>Ya la conoces entera: pruébala"
                : Ui.action("Clic: revelar un ingrediente (" + MesaManager.DUST_COST + " Polvo Astral)")));
        m.lore(l);
        it.setItemMeta(m);
        return it;
    }

    private static Component name(ItemStack s) {
        ItemMeta m = s.getItemMeta();
        return m != null && m.hasDisplayName() ? m.displayName() : Component.translatable(s.translationKey());
    }

    @Override
    public void onBottomClick(InventoryClickEvent e, int slot) {
        if (book || busy) return;
        ItemStack it = player.getInventory().getItem(slot);
        if (it == null || it.getType().isAir()) return;
        if (!mesa.allowed(it)) {
            Txt.send(player, "<red>Eso no va en la mesa <gray>(ni equipo ni objetos únicos: podrían quemarse).");
            return;
        }
        for (int i = 0; i < put.length; i++) if (put[i] == null) {
            put[i] = it.asOne();
            it.setAmount(it.getAmount() - 1);
            player.getInventory().setItem(slot, it.getAmount() <= 0 ? null : it);
            Txt.sound(player, "block.amethyst_block.place", 0.7f, 1f + i * 0.12f);
            render();
            return;
        }
    }

    @Override
    public void onClick(InventoryClickEvent e, int slot) {
        if (busy) return;
        if (book) {
            clickBook(slot);
            return;
        }
        for (int i = 0; i < IN.length; i++) if (IN[i] == slot && put[i] != null) {
            ItemStack back = put[i];
            put[i] = null;
            plugin.items().give(player, back);
            render();
            return;
        }
        if (slot == BOOK) {
            book = true;
            page = 0;
            render();
        } else if (slot == CLOSE) player.closeInventory();
        else if (slot == GO) mix();
    }

    private void clickBook(int slot) {
        if (slot == 45) book = false;
        else if (slot == 48 && page > 0) page--;
        else if (slot == 50 && (page + 1) * PER_PAGE < list().size()) page++;
        else if (slot < PER_PAGE && page * PER_PAGE + slot < list().size()) {
            MesaManager.Recipe r = list().get(page * PER_PAGE + slot);
            if (mesa.known(player, r)) fill(r);
            else if (mesa.revealed(player, r) < r.parts.size()) {
                if (!plugin.items().take(player, MesaManager.DUST, MesaManager.DUST_COST)) {
                    Txt.send(player, "<red>Necesitas " + MesaManager.DUST_COST + " de Polvo Astral. <gray>Sale al fallar una mezcla.");
                    return;
                }
                mesa.reveal(player, r);
                Txt.sound(player, "block.enchantment_table.use", 1f, 1.3f);
            }
        }
        render();
    }

    /** Pone en la mesa los ingredientes de una receta conocida que tengas encima. */
    private void fill(MesaManager.Recipe r) {
        giveBack();
        int miss = 0;
        for (int i = 0; i < r.parts.size(); i++) {
            for (int s = 0; s < player.getInventory().getSize() && put[i] == null; s++) {
                ItemStack it = player.getInventory().getItem(s);
                if (it == null || it.getType().isAir() || !mesa.allowed(it) || !MesaManager.fits(r.parts.get(i), mesa.key(it))) continue;
                put[i] = it.asOne();
                it.setAmount(it.getAmount() - 1);
                player.getInventory().setItem(s, it.getAmount() <= 0 ? null : it);
            }
            if (put[i] == null) miss++;
        }
        said = miss == 0 ? "<green>Todo listo" : "<red>Te faltan " + miss + " ingredientes";
        book = false;
    }

    private void mix() {
        List<Integer> used = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < put.length; i++) if (put[i] != null) {
            used.add(i);
            keys.add(mesa.key(put[i]));
        }
        if (keys.size() < 2) return;
        MesaManager.Recipe r = mesa.exact(list(), keys);
        if (r != null) {
            java.util.Arrays.fill(put, null);
            boolean first = mesa.learn(player, r);
            ItemStack out = plugin.shops().buildSpec(r.result, r.amount);
            plugin.items().give(player, out);
            said = first ? "<gold><bold>¡Receta nueva!</bold>\n<gray>Quedó escrita en el grimorio" : "<green>Hecho";
            if (first) {
                Txt.send(player, "<light_purple>✦ Descubriste una receta de la Mesa Astral.");
                Txt.sound(player, "ui.toast.challenge_complete", 0.8f, 1.4f);
                plugin.levels().reward(player, 60L * r.chapter, 0);
            } else Txt.sound(player, "block.enchantment_table.use", 1f, 1.1f);
            player.getWorld().spawnParticle(Particle.ENCHANT, player.getLocation().add(0, 1.6, 0), 60, 0.6, 0.5, 0.6, 1);
            // "fabrica X" cuenta siempre; "descubre N recetas" solo la primera vez
            plugin.quests().addProgress(player, Quest.Type.MESA, r.id, 1, first);
        } else {
            int best = 0, size = 0;
            for (MesaManager.Recipe c : list()) {
                if (mesa.known(player, c)) continue;
                int o = MesaManager.overlap(c.parts, keys);
                if (o > best || o == best && o > 0 && c.parts.size() < size) {
                    best = o;
                    size = c.parts.size();
                }
            }
            int burn = used.get(ThreadLocalRandom.current().nextInt(used.size()));
            put[burn] = null;
            plugin.items().give(player, plugin.items().create(MesaManager.DUST, 1));
            said = (best < 2 ? "<red>Ninguna receta nueva junta estas cosas" : "<yellow>" + best + " de estos van juntos\n<gray>en una receta de " + size + " ingredientes")
                    + "\n<dark_gray>Se quemó uno: +1 Polvo Astral";
            Txt.sound(player, "block.fire.extinguish", 0.8f, 1.2f);
            busy = true;   // una pausa corta para que se lea
            org.bukkit.Bukkit.getScheduler().runTaskLater(plugin, () -> busy = false, 12L);
        }
        render();
    }

    private void giveBack() {
        for (int i = 0; i < put.length; i++) if (put[i] != null) {
            ItemStack it = put[i];
            put[i] = null;
            plugin.items().give(player, it);
        }
    }

    @Override
    public void onClose() {
        giveBack();
    }
}
