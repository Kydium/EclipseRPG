package pe.kydium.eclipserpg.quests;

import org.bukkit.entity.Player;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.data.PlayerData;
import pe.kydium.eclipserpg.story.StoryDoc;
import pe.kydium.eclipserpg.util.Txt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Encargos secundarios (SECUNDARIA en historia.txt): opcionales, varios a la vez y una sola vez cada uno.
 * Se abren con su capítulo. El avance va en las marcas del jugador, así cada historia guarda el suyo:
 * "sec:&lt;id&gt;=1,0,3" en curso · "sechecha:&lt;id&gt;" terminado.
 */
public final class SideQuests {
    static final int MAX = 5;
    private static final String ON = "sec:", DONE = "sechecha:";

    private final EclipseRPG plugin;
    private final QuestManager qm;
    private final DialogUI ui;
    private final Map<String, Quest> all = new LinkedHashMap<>();
    private int from;   // los encargos se abren después de esta etapa de la historia

    SideQuests(EclipseRPG plugin, QuestManager qm) {
        this.plugin = plugin;
        this.qm = qm;
        this.ui = new DialogUI(plugin);
    }

    void load(StoryDoc doc) {
        all.clear();
        from = 0;
        for (int i = 0; doc.sidesAfter != null && i < doc.missions.size(); i++)
            if (doc.missions.get(i).name.equalsIgnoreCase(doc.sidesAfter)) {
                from = i;
                break;
            }
        for (StoryDoc.Mission m : doc.sides) if (m.npc != null) all.put(m.id, qm.build(m));
    }

    public int count() {
        return all.size();
    }

    private static String mark(PlayerData d, String id) {
        String k = ON + id + "=";
        for (String f : d.flags) if (f.startsWith(k)) return f;
        return null;
    }

    static int[] parse(String flag, int n) {
        int[] out = new int[n];
        if (flag == null) return out;
        String[] v = flag.substring(flag.indexOf('=') + 1).split(",");
        for (int i = 0; i < n && i < v.length; i++) {
            try {
                out[i] = Integer.parseInt(v[i]);
            } catch (NumberFormatException ignored) {
                // dato dañado: cuenta como 0
            }
        }
        return out;
    }

    private static void write(PlayerData d, String id, int[] pr) {
        String old = mark(d, id);
        if (old != null) d.flags.remove(old);
        d.flags.add(ON + id + "=" + Arrays.stream(pr).mapToObj(String::valueOf).collect(Collectors.joining(",")));
        d.dirty = true;
    }

    public boolean active(Player p, Quest q) {
        return mark(plugin.data().get(p), q.id) != null;
    }

    private boolean offered(Player p, Quest q) {
        PlayerData d = plugin.data().get(p);
        return d.questIndex > from && !d.flags.contains(DONE + q.id) && mark(d, q.id) == null && qm.chapter(p) >= q.act && d.level >= q.minLevel;
    }

    private int have(Player p, Quest q, int[] pr, int i) {
        Quest.Objective o = q.objectives.get(i);
        return Math.min(o.amount, o.isInventory() ? qm.countItems(p, o) : pr[i]);
    }

    private boolean complete(Player p, Quest q) {
        int[] pr = parse(mark(plugin.data().get(p), q.id), q.objectives.size());
        for (int i = 0; i < pr.length; i++) if (have(p, q, pr, i) < q.objectives.get(i).amount) return false;
        return true;
    }

    /** Marca sobre el NPC: 0 nada, 1 tiene un encargo nuevo (o le tienes que hablar), 2 puedes entregarle uno. */
    public int mark(Player p, String npc) {
        int r = 0;
        for (Quest q : all.values()) {
            if (active(p, q)) {
                if (q.npc.equals(npc) && complete(p, q)) return 2;
                if (talkIndex(p, q, npc) >= 0) r = 1;
            } else if (q.npc.equals(npc) && offered(p, q)) r = 1;
        }
        return r;
    }

    private int talkIndex(Player p, Quest q, String npc) {
        int[] pr = null;
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            if (o.type != Quest.Type.HABLAR || !o.matches(npc)) continue;
            if (pr == null) pr = parse(mark(plugin.data().get(p), q.id), q.objectives.size());
            if (pr[i] < o.amount) return i;
        }
        return -1;
    }

    /** Botones de encargos en la ventana del NPC. */
    public void buttons(Player p, String npc, List<String> body, List<DialogUI.Button> b) {
        for (Quest q : all.values()) {
            boolean on = active(p, q);
            if (on && talkIndex(p, q, npc) >= 0) b.add(new DialogUI.Button("<aqua>💬 " + q.name, "Tu encargo pide hablar con esta persona", () -> talked(p, q, npc)));
            if (!q.npc.equals(npc)) continue;
            if (on && complete(p, q)) b.add(new DialogUI.Button("<green>✔ Entregar encargo: <white>" + q.name, "Cumpliste lo que pedía", () -> finish(p, q)));
            else if (on) b.add(new DialogUI.Button("<gray>⌛ " + q.name, "Encargo en curso", () -> show(p, q)));
            else if (offered(p, q)) b.add(new DialogUI.Button("<aqua>❕ Encargo: <white>" + q.name, "Secundario: hazlo cuando quieras", () -> offer(p, q)));
        }
    }

    private void talked(Player p, Quest q, String npc) {
        int i = talkIndex(p, q, npc);
        if (i < 0) return;
        PlayerData d = plugin.data().get(p);
        int[] pr = parse(mark(d, q.id), q.objectives.size());
        pr[i] = q.objectives.get(i).amount;
        write(d, q.id, pr);
        List<String> l = q.talks.getOrDefault(npc, plugin.npcs().talkLines(npc));
        qm.say(p, plugin.npcs().name(npc) + " <dark_gray>· <aqua>" + q.name, l.isEmpty() ? List.of("Gracias por avisarme.") : l, null);
        ready(p, q);
    }

    private List<String> goals(Player p, Quest q) {
        List<String> out = new ArrayList<>();
        int[] pr = parse(mark(plugin.data().get(p), q.id), q.objectives.size());
        for (int i = 0; i < pr.length; i++) {
            Quest.Objective o = q.objectives.get(i);
            int h = have(p, q, pr, i);
            out.add((h >= o.amount ? "<green>✔ " : "<gray>• ") + "<white>" + o.text + " <gray>" + h + "/" + o.amount);
        }
        return out;
    }

    private void offer(Player p, Quest q) {
        List<String> body = new ArrayList<>(q.start);
        body.add("");
        for (Quest.Objective o : q.objectives) body.add("<gray>• <white>" + o.text + " <gray>(" + o.amount + ")");
        body.addAll(qm.rewardLines(q));
        List<DialogUI.Button> b = new ArrayList<>();
        for (String r : q.replies.isEmpty() ? List.of(q.autoReply()) : q.replies)
            b.add(new DialogUI.Button("<green>➜ <white>" + r, "Aceptas el encargo", () -> accept(p, q)));
        b.add(new DialogUI.Button("<gray>Quizás luego.", null, null));
        ui.show(p, plugin.npcs().name(q.npc) + " <dark_gray>· <aqua>" + q.name, body, b, true);
    }

    private void accept(Player p, Quest q) {
        if (!offered(p, q)) return;
        long n = all.values().stream().filter(x -> active(p, x)).count();
        if (n >= MAX) {
            Txt.send(p, "<red>Ya llevas " + MAX + " encargos. Termina alguno primero (menú › Encargos secundarios).");
            return;
        }
        write(plugin.data().get(p), q.id, new int[q.objectives.size()]);
        for (String g : q.giveOnAccept) qm.give(p, g);
        Txt.send(p, "<aqua>❕ Encargo aceptado: <white>" + q.name + " <gray>(lo ves en el menú › Encargos secundarios)");
        Txt.sound(p, "item.book.page_turn", 1f, 1.2f);
    }

    private void show(Player p, Quest q) {
        List<String> l = new ArrayList<>(q.reminder.isEmpty() ? List.of("Sin prisa. Esto es lo que falta:") : q.reminder);
        l.addAll(goals(p, q));
        qm.say(p, plugin.npcs().name(q.npc) + " <dark_gray>· <aqua>" + q.name, l, null);
    }

    private void finish(Player p, Quest q) {
        PlayerData d = plugin.data().get(p);
        String f = mark(d, q.id);
        if (f == null || !complete(p, q)) return;
        d.flags.remove(f);
        d.flags.add(DONE + q.id);
        d.dirty = true;
        for (Quest.Objective o : q.objectives) if (o.type == Quest.Type.ENTREGAR) qm.takeItems(p, o, o.amount);
        for (String r : q.rewards) qm.give(p, r);
        plugin.levels().reward(p, q.xp, q.soles);
        Txt.sound(p, "ui.toast.challenge_complete", 0.8f, 1.3f);
        List<String> l = new ArrayList<>(q.end.isEmpty() ? List.of("Gracias. De verdad.") : q.end);
        l.add("");
        l.addAll(qm.rewardLines(q));
        qm.say(p, plugin.npcs().name(q.npc) + " <dark_gray>· <green>Encargo cumplido", l, null);
    }

    private void ready(Player p, Quest q) {
        if (!complete(p, q)) return;
        Txt.send(p, "<green>✔ Encargo listo: <white>" + q.name + " <gray>· vuelve con " + plugin.npcs().name(q.npc) + qm.whereIs(q.npc));
        Txt.sound(p, "block.note_block.bell", 0.9f, 1.5f);
    }

    /** Todo lo que cuenta para la misión principal cuenta también para los encargos. */
    void progress(Player p, Quest.Type type, String id, int amount, boolean corrupted) {
        if (all.isEmpty()) return;
        PlayerData d = plugin.data().get(p);
        for (Quest q : all.values()) {
            String f = mark(d, q.id);
            if (f == null) continue;
            int[] pr = parse(f, q.objectives.size());
            boolean ch = false;
            for (int i = 0; i < pr.length; i++) {
                Quest.Objective o = q.objectives.get(i);
                if (o.type != type || pr[i] >= o.amount || o.corrupted && !corrupted || id != null && !o.matches(id)) continue;
                pr[i] = Math.min(o.amount, pr[i] + amount);
                ch = true;
                Txt.actionbar(p, "<aqua>❕ " + o.text + " <white>" + pr[i] + "/" + o.amount);
            }
            if (!ch) continue;
            write(d, q.id, pr);
            ready(p, q);
        }
    }

    /** Lista del menú: en curso, disponibles y cuántos van. */
    public void list(Player p) {
        List<String> body = new ArrayList<>();
        PlayerData d = plugin.data().get(p);
        int done = 0, chapter = qm.chapter(p), open = 0;
        for (Quest q : all.values()) {
            if (q.act > chapter) continue;
            open++;
            if (d.flags.contains(DONE + q.id)) {
                done++;
                continue;
            }
            if (active(p, q)) {
                body.add("<aqua>❕ " + q.name + " <gray>· " + plugin.npcs().name(q.npc) + qm.whereIs(q.npc));
                for (String g : goals(p, q)) body.add("   " + g);
            }
        }
        if (body.isEmpty()) body.add("<gray>No llevas ningún encargo.");
        List<String> free = new ArrayList<>();
        for (Quest q : all.values()) if (offered(p, q)) free.add("<white>" + q.name + " <gray>· " + plugin.npcs().name(q.npc) + qm.whereIs(q.npc));
        if (!free.isEmpty()) {
            body.add("");
            body.add("<yellow>Te esperan (<aqua>!</aqua> sobre su cabeza):");
            body.addAll(free);
        }
        body.add("");
        body.add("<gray>Hechos: <white>" + done + "/" + open + " <gray>de los abiertos hasta ahora");
        ui.show(p, "<aqua>❕ Encargos secundarios", body, List.of(new DialogUI.Button("<gray>Cerrar", null, null)), true);
    }
}
