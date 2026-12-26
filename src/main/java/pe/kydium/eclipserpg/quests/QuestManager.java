package pe.kydium.eclipserpg.quests;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import pe.kydium.eclipserpg.EclipseRPG;
import pe.kydium.eclipserpg.data.PlayerData;
import pe.kydium.eclipserpg.mobs.MobManager;
import pe.kydium.eclipserpg.util.Keys;
import pe.kydium.eclipserpg.util.Txt;

import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Historia de 110 misiones: diálogos con NPCs, objetivos, entregas y recompensas. */
public final class QuestManager implements Listener {
    private final EclipseRPG plugin;
    private final List<Quest> quests = new ArrayList<>();
    private final Map<Integer, String> actNames = new HashMap<>();
    private final Set<UUID> talking = new HashSet<>();
    private final DialogUI ui;
    private final QuestExtras extras;
    private QuestActivities activities;
    private pe.kydium.eclipserpg.quests.play.Plays plays;
    private SideQuests sides;

    private StoryWindow window;

    DialogUI ui() { return ui; }

    /** Cola de escenas: la historia sale en ventana cuando es seguro leerla. */
    public StoryWindow window() { return window; }

    /** Alguien cuenta algo sin que hables con él: ventana (o chat, si las ventanas están apagadas). */
    public void scene(Player p, String speaker, List<String> lines) {
        if (lines.isEmpty()) return;
        if (ui.enabled()) window.add(p, speaker, lines);
        else for (String l : lines) p.sendMessage(Txt.mm(speaker + "<dark_gray>: <white>" + l));
    }

    /** Mecánicas propias de las misiones principales. */
    public pe.kydium.eclipserpg.quests.play.Plays plays() { return plays; }

    /** Encargos secundarios (opcionales, varios a la vez). */
    public SideQuests sides() { return sides; }

    public QuestActivities activities() { return activities; }

    public QuestExtras extras() {
        return extras;
    }

    public QuestManager(EclipseRPG plugin) {
        this.plugin = plugin;
        this.ui = new DialogUI(plugin);
        this.extras = new QuestExtras(plugin, this);
        this.window = new StoryWindow(plugin, this, ui);
        this.activities = new QuestActivities(plugin, this);
        plugin.getServer().getPluginManager().registerEvents(activities, plugin);
        org.bukkit.Bukkit.getPluginManager().registerEvents(extras, plugin);
        this.plays = new pe.kydium.eclipserpg.quests.play.Plays(plugin, this);
        org.bukkit.Bukkit.getPluginManager().registerEvents(plays, plugin);
        this.sides = new SideQuests(plugin, this);
        org.bukkit.Bukkit.getScheduler().runTaskTimer(plugin, this::structureSpawnTick, 80L, 20L);
    }

    /** Jugadores a los que ya les salieron los enemigos de la misión en su estructura (uuid + misión). */
    private final java.util.Set<String> spawnedAt = new java.util.HashSet<>();

    /** Misión con "aparecen:" y "estructura:": los enemigos salen al llegar a ese lugar, no alrededor del jugador. */
    private final java.util.Set<String> dungeonChecked = new java.util.HashSet<>();

    /** Brújula de la misión: la de su mazmorra si tiene; si no, la de la aldea. */
    public void missionCompass(Player p) {
        Quest q = current(p);
        if (q != null && plugin.data().get(p).questAccepted && q.dungeon > 0) plugin.dungeons().ensure(q.dungeon, p);
        else plugin.village().giveCompass(p);
    }

    private void structureSpawnTick() {
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) {
            Quest q = current(p);
            if (q != null && ui.enabled()) narrate(p, q);
            if (q != null) {
                PlayerData pd = plugin.data().get(p);
                // las ciudades se descubren cuando la historia te manda allí
                String c = cityOf(q.npc);
                if (c != null && !plugin.cities().isBuilt(c)) plugin.cities().ensure(c, p, false);
                if (pd.questAccepted) for (Quest.Objective o : q.objectives) {
                    if (o.type == Quest.Type.HABLAR) for (String t : o.targets) {
                        String tc = cityOf(t);
                        if (tc != null && !plugin.cities().isBuilt(tc)) plugin.cities().ensure(tc, p, false);
                    }
                    if (o.type == Quest.Type.ESTRUCTURA) for (String t : o.targets)
                        if (t.startsWith("ciudad_") && !plugin.cities().isBuilt(t.substring(7))) plugin.cities().ensure(t.substring(7), p, false);
                }
                // etapa intermedia cumplida: se cierra sola y te manda con el siguiente
                if (q.auto && pd.questAccepted && !q.objectives.isEmpty() && isComplete(p, q)) {
                    turnIn(p, q, null, true);
                    continue;
                }
            }
            // si la mazmorra de la misión no llegó a crearse (por ejemplo, el servidor se cerró), se crea y da la brújula
            if (q != null && q.dungeon > 0 && plugin.data().get(p).questAccepted && !plugin.dungeons().isBuilt(q.dungeon)
                    && dungeonChecked.add(p.getUniqueId() + ";" + q.id)) plugin.dungeons().ensure(q.dungeon, p);
            if (q == null || q.structure == null || q.spawns.isEmpty() || !plugin.data().get(p).questAccepted || isComplete(p, q)) continue;
            String key = p.getUniqueId() + ";" + q.id;
            if (spawnedAt.contains(key)) continue;
            var inst = plugin.structures().nearest(q.structure, p.getLocation());
            if (inst == null || !p.getWorld().getName().equals(inst.world)) continue;
            org.bukkit.Location c = new org.bukkit.Location(p.getWorld(), inst.x + 0.5, inst.y, inst.z + 0.5);
            double r = Math.max(14, Math.max(inst.rx, inst.rz) + 6);
            if (c.distanceSquared(p.getLocation()) > r * r) continue;
            spawnedAt.add(key);
            java.util.List<int[]> spots = inst.enemySpots;
            int k = 0;
            for (Quest.Spawn sp : q.spawns)
                for (int i = 0; i < sp.amount(); i++, k++) {
                    org.bukkit.Location at = !spots.isEmpty()
                            ? new org.bukkit.Location(p.getWorld(), spots.get(k % spots.size())[0] + 0.5, spots.get(k % spots.size())[1], spots.get(k % spots.size())[2] + 0.5)
                            : c;
                    plugin.mobs().spawn(sp.mob(), plugin.mobs().spawnSpot(at, 3));
                }
            p.showTitle(Title.title(Txt.mm("<red>⚔"), Txt.mm("<gray>¡Te estaban esperando!"),
                    Title.Times.times(Duration.ofMillis(150), Duration.ofSeconds(2), Duration.ofMillis(400))));
            Txt.sound(p, "entity.evoker.prepare_attack", 1f, 0.8f);
        }
    }

    private String cityOf(String npcId) {
        var d = npcId == null ? null : plugin.npcs().def(npcId);
        return d == null ? null : d.city;
    }

    /** " (en Puerto Bruma)" si el NPC vive en otra ciudad. */
    public String whereIs(String npcId) {
        String c = cityOf(npcId);
        return c == null ? "" : " <gray>(en " + plugin.cities().name(c) + "<gray>)";
    }

    // ---------- Carga ----------

    /** Carga las misiones de la historia activa (historia.txt). */
    public void load(pe.kydium.eclipserpg.story.StoryDoc doc) {
        quests.clear();
        actNames.clear();
        actNames.putAll(doc.acts);
        for (pe.kydium.eclipserpg.story.StoryDoc.Mission m : doc.missions) {
            if (m.npc == null) continue;
            Quest q = build(m);
            q.number = quests.size() + 1;
            quests.add(q);
        }
        sides.load(doc);
        toBeContinued = doc.toBeContinued;
        long roots = quests.stream().filter(x -> x.stage == 1).count();
        plugin.getLogger().info("Misiones cargadas: " + roots + " (" + quests.size() + " etapas en total) · " + sides.count() + " secundarias");
    }

    private String toBeContinued;

    /** Convierte una misión del texto en la misión del juego. */
    Quest build(pe.kydium.eclipserpg.story.StoryDoc.Mission m) {
            Quest q = new Quest();
            q.id = m.id;
            q.act = m.act;
            q.name = m.name;
            q.npc = m.npc;
            q.minLevel = m.level;
            q.boss = m.boss;
            q.noDeath = m.noDeath;
            q.dungeon = m.dungeon;
            q.event = m.event;
            q.structure = m.structure;
            q.weather = m.weather;
            q.xp = m.xp;
            q.soles = m.money;
            q.start.addAll(m.start);
            q.end.addAll(m.end);
            q.reminder.addAll(m.reminder);
            q.thoughts.addAll(m.thoughts);
            q.replies.addAll(m.replies);
            q.decline = m.decline;
            q.timeLimit = m.timeLimit;
            q.waveEvery = m.waveEvery;
            for (String sp : m.waves) {
                String[] parts = sp.split(":");
                q.waves.add(new Quest.Spawn(parts[0].trim(), parts.length > 1 ? intOf(parts[1].trim(), 1) : 1));
            }
            q.suspects.addAll(m.suspects);
            q.culprit = m.culprit;
            q.clues.addAll(m.clues);
            q.riddle = m.riddle;
            q.answer = m.answer;
            q.wrong.addAll(m.wrong);
            for (pe.kydium.eclipserpg.story.StoryDoc.Objective so : m.objectives) {
                Quest.Objective o = new Quest.Objective();
                try {
                    o.type = Quest.Type.valueOf(so.type);
                } catch (IllegalArgumentException | NullPointerException e) {
                    continue;
                }
                o.targets.addAll(so.targets);
                o.amount = so.amount;
                o.corrupted = so.corrupted;
                o.text = so.text;
                q.objectives.add(o);
            }
            for (String sp : m.spawns) {
                String[] parts = sp.split(":");
                q.spawns.add(new Quest.Spawn(parts[0].trim(), parts.length > 1 ? intOf(parts[1].trim(), 1) : 1));
            }
            if (q.riddle != null && q.objectives.stream().noneMatch(o -> o.type == Quest.Type.RESPONDER)) {
                Quest.Objective o = new Quest.Objective();
                o.type = Quest.Type.RESPONDER;
                o.targets.add("*");
                o.text = "Resuelve el acertijo de " + plugin.npcs().name(q.npc).replaceAll("<[^>]+>", "");
                q.objectives.add(o);
            }
            q.stage = m.stage;
            q.stages = m.root != null ? m.root.stages : m.stages;
            q.stageName = m.stageName;
            q.city = m.city;
            for (var e : m.talks.entrySet()) q.talks.put(e.getKey(), new ArrayList<>(e.getValue()));
            q.giveOnAccept.addAll(m.receive);
            q.rewards.addAll(m.rewards);
            for (pe.kydium.eclipserpg.story.StoryDoc.Choice c : m.choices) {
                q.choices.add(new Quest.Choice(c.text, new ArrayList<>(c.rewards), c.flag, c.message));
            }
            // una etapa intermedia se cierra sola al cumplir sus objetivos (si no hay que entregar ni responder nada)
            q.auto = !q.isLastStage() && !m.returnTo && q.riddle == null && q.choices.isEmpty()
                    && q.objectives.stream().noneMatch(o -> o.type == Quest.Type.ENTREGAR || o.type == Quest.Type.RESPONDER);
            return q;
    }

    /** Capítulo por el que va el jugador (si terminó la historia, el último). */
    public int chapter(Player p) {
        Quest q = current(p);
        return q != null ? q.act : quests.isEmpty() ? 0 : quests.get(quests.size() - 1).act;
    }

    private static int intOf(Object o, int def) {
        if (o == null) return def;
        try {
            return (int) Double.parseDouble(o.toString());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public int total() {
        return quests.size();
    }

    /** Misiones de la historia sin contar sus etapas. */
    public int missionCount() {
        return (int) quests.stream().filter(x -> x.stage == 1).count();
    }

    public String actName(int act) {
        return actNames.getOrDefault(act, "Acto " + act);
    }

    public Quest current(Player p) {
        PlayerData d = plugin.data().get(p);
        if (!d.keyChecked) locate(d);
        if (d.questIndex < 0 || d.questIndex >= quests.size()) return null;
        Quest q = quests.get(d.questIndex);
        if (d.questProgress.length != q.objectives.size()) {
            d.questProgress = new int[q.objectives.size()];
            d.dirty = true;
        }
        return q;
    }

    /** Nombre de la etapa en la que está (o "tras:" la última, si terminó lo que hay). */
    public String keyAt(int index) {
        if (quests.isEmpty()) return null;
        return index < quests.size() ? quests.get(Math.max(0, index)).key() : "tras:" + quests.get(quests.size() - 1).key();
    }

    /** Al cargar: si la historia creció por delante o por el medio, busca la etapa por su nombre. */
    private void locate(PlayerData d) {
        if (quests.isEmpty()) return;
        d.keyChecked = true;
        d.questIndex = locate(d.questIndex, d.questAccepted, d.questKey, d.stored, plugin.story().id());
    }

    /** Lo mismo sin tocar nada (para probarlo). */
    public int locate(int index, boolean accepted, String key, boolean stored, String story) {
        if (key == null) {
            // partidas de Renacer anteriores al prólogo: su misión 1 era el incendio
            if (!stored || !"renacer".equals(story) || index == 0 && !accepted) return index;
            for (int i = 0; i < quests.size(); i++) if (quests.get(i).name.equals("Cenizas al amanecer")) return Math.min(quests.size(), index + i);
            return index;
        }
        if (key.equals(keyAt(index))) return index;
        boolean after = key.startsWith("tras:");
        String want = after ? key.substring(5) : key;
        for (int i = 0; i < quests.size(); i++) if (quests.get(i).key().equals(want)) return after ? i + 1 : i;
        return index;
    }

    public Quest byNumber(int n) {
        return n >= 1 && n <= quests.size() ? quests.get(n - 1) : null;
    }

    public boolean isTalking(Player p) {
        return talking.contains(p.getUniqueId());
    }

    // ---------- Estado ----------

    public enum State { NONE, OTHER_NPC, LOCKED, AVAILABLE, IN_PROGRESS, READY, TALK_TARGET, FINISHED }

    /** Qué ofrece este NPC al jugador ahora mismo. */
    public State stateFor(Player p, String npcId) {
        Quest q = current(p);
        if (q == null) return State.FINISHED;
        PlayerData d = plugin.data().get(p);
        if (!q.npc.equals(npcId)) {
            if (d.questAccepted && pendingTalk(p, q, npcId) >= 0) return State.TALK_TARGET;
            return State.OTHER_NPC;
        }
        if (!d.questAccepted) return d.level < q.minLevel ? State.LOCKED : State.AVAILABLE;
        return isComplete(p, q) ? State.READY : State.IN_PROGRESS;
    }

    private int pendingTalk(Player p, Quest q, String npcId) {
        PlayerData d = plugin.data().get(p);
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            if (o.type == Quest.Type.HABLAR && o.matches(npcId) && d.questProgress[i] < o.amount) return i;
        }
        return -1;
    }

    public int progressOf(Player p, Quest q, int i) {
        Quest.Objective o = q.objectives.get(i);
        if (o.isInventory()) return Math.min(o.amount, countItems(p, o));
        int[] pr = plugin.data().get(p).questProgress;
        return i < pr.length ? Math.min(o.amount, pr[i]) : 0;
    }

    public boolean isComplete(Player p, Quest q) {
        for (int i = 0; i < q.objectives.size(); i++) {
            if (progressOf(p, q, i) < q.objectives.get(i).amount) return false;
        }
        return true;
    }

    // ---------- Hablar con NPC ----------

    public void talk(Player p, String npcId) {
        if (isTalking(p)) return;
        Quest q = current(p);
        String npcName = plugin.npcs().name(npcId);
        PlayerData d = plugin.data().get(p);
        if (q == null) {
            say(p, npcName, List.of(plugin.npcs().talkLines(npcId).isEmpty() ? "Gracias por todo, héroe." : plugin.npcs().talkLines(npcId).get(0)), null);
            return;
        }
        if (!q.npc.equals(npcId)) {
            int idx = d.questAccepted ? pendingTalk(p, q, npcId) : -1;
            if (idx >= 0) {
                d.questProgress[idx] = q.objectives.get(idx).amount;
                d.dirty = true;
                List<String> lines = q.talks.getOrDefault(npcId, plugin.npcs().talkLines(npcId));
                say(p, npcName + " <dark_gray>· <aqua>" + q.name, lines.isEmpty() ? List.of("Cuenta conmigo para lo que viene.") : lines,
                        () -> notifyProgress(p, q));
            } else {
                List<String> extra = q.talks.get(npcId);
                if (extra != null && d.questAccepted) say(p, npcName, extra, null);
                else say(p, npcName, List.of("Ahora no tengo nada para ti. Te busca " + plugin.npcs().name(q.npc) + whereIs(q.npc) + "<white>."), null);
            }
            return;
        }
        if (!d.questAccepted) {
            if (d.level < q.minLevel) {
                say(p, npcName, List.of("Todavía no estás listo para esto. Vuelve cuando seas <yellow>nivel " + q.minLevel
                        + "<white>. Entrena con contratos, Grietas o explorando ruinas."), null);
                return;
            }
            if (ui.enabled()) {
                List<String> body = offerLines(q);
                // el jugador contesta con algo que tiene que ver con lo que le piden (no "Aceptar misión")
                List<DialogUI.Button> btns = new ArrayList<>();
                btns.addAll(replyButtons(p, q));
                btns.add(new DialogUI.Button("<gray>" + (q.decline == null || q.decline.isBlank() ? "Ahora no puedo. Vuelvo luego." : q.decline),
                        "Puedes volver cuando quieras", null));
                ui.show(p, npcName + " <dark_gray>· <yellow>" + q.title(), body, btns, true);
            } else {
                say(p, npcName, q.start, () -> accept(p, q));
            }
            return;
        }
        if (!isComplete(p, q) && ui.enabled() && extras.pendingRiddle(p, q)) {
            extras.askRiddle(p, q, npcName, ui);
            return;
        }
        if (!isComplete(p, q)) {
            List<String> lines = new ArrayList<>(q.reminder.isEmpty() ? List.of("¿Ya terminaste? Esto es lo que falta:") : q.reminder);
            if (ui.enabled()) {
                lines.add("");
                for (int i = 0; i < q.objectives.size(); i++) {
                    Quest.Objective o = q.objectives.get(i);
                    int have = progressOf(p, q, i);
                    lines.add((have >= o.amount ? "<green>✔ " : "<gray>• ") + "<white>" + o.text + " <gray>" + have + "/" + o.amount);
                }
                if (q.noDeath) lines.add("<red>⚠ Si mueres, el progreso se reinicia");
                lines.addAll(q.howTo());
                ui.show(p, npcName + " <dark_gray>· <yellow>" + q.title(), lines,
                        List.of(new DialogUI.Button("<yellow>Sigo en ello.", null, null)), true);
            } else {
                say(p, npcName, lines, () -> showObjectives(p, q));
            }
            return;
        }
        if (!q.choices.isEmpty()) {
            if (ui.enabled()) showChoices(p, q);
            else say(p, npcName, q.end.isEmpty() ? List.of("Es hora de decidir.") : q.end, () -> showChoices(p, q));
            return;
        }
        turnIn(p, q, null, false);
    }

    /** Lo que dice, lo que pide, cómo se hace y lo que da. */
    private List<String> offerLines(Quest q) {
        List<String> body = new ArrayList<>(q.start);
        if (!q.objectives.isEmpty()) {
            body.add("");
            body.add("<gold>Objetivos:");
            for (Quest.Objective o : q.objectives) body.add("<gray>• <white>" + o.text + " <gray>(" + o.amount + ")");
        }
        List<String> how = q.howTo();
        if (!how.isEmpty()) {
            body.add("");
            body.addAll(how);
        }
        List<String> rw = rewardLines(q);
        if (!rw.isEmpty()) {
            body.add("");
            body.addAll(rw);
        }
        return body;
    }

    private List<DialogUI.Button> replyButtons(Player p, Quest q) {
        List<DialogUI.Button> b = new ArrayList<>();
        for (String r : q.replies.isEmpty() ? List.of(q.autoReply()) : q.replies)
            b.add(new DialogUI.Button("<green>➜ <white>" + r, "<gray>Aceptas la misión · " + actName(q.act), () -> {
                if (current(p) == q && !plugin.data().get(p).questAccepted) accept(p, q);
            }));
        return b;
    }

    /** ¿La etapa anterior se cerró sola y este mismo NPC sigue hablando? Entonces no hace falta ir a buscarlo. */
    private boolean continues(Player p, Quest q) {
        PlayerData d = plugin.data().get(p);
        if (d.questAccepted || q.stage <= 1 || d.questIndex < 1 || d.level < q.minLevel) return false;
        Quest prev = quests.get(d.questIndex - 1);
        return prev.auto && prev.npc.equals(q.npc);
    }

    /** Cada segundo: la charla que se quedó a medias y lo que piensas al cumplir los objetivos. */
    private void narrate(Player p, Quest q) {
        PlayerData d = plugin.data().get(p);
        if (window.busy(p)) return;
        if (continues(p, q)) {
            window.add(p, plugin.npcs().name(q.npc) + " <dark_gray>· <yellow>" + q.title(), offerLines(q), replyButtons(p, q), false,
                    () -> current(p) == q && !plugin.data().get(p).questAccepted);
            return;
        }
        if (!d.questAccepted || q.auto || q.thoughts.isEmpty() || q.riddle != null || q.objectives.isEmpty()
                || d.flags.contains("pensado:" + q.id) || !isComplete(p, q)) return;
        QuestExtras.put(d, "pensado:", q.id);
        List<String> l = thoughts(q);
        l.add("");
        l.add("<yellow>➜ Vuelve con " + plugin.npcs().name(q.npc) + whereIs(q.npc) + "<yellow>.");
        window.add(p, "<aqua>" + p.getName() + " <dark_gray>· <gray>piensa", l, List.of(new DialogUI.Button("<yellow>Continuar", null, null)), true,
                () -> current(p) == q && plugin.data().get(p).questAccepted && isComplete(p, q));
    }

    private static List<String> thoughts(Quest q) {
        List<String> l = new ArrayList<>();
        for (String t : q.thoughts) l.add("<gray><italic>" + t);
        return l;
    }

    private void accept(Player p, Quest q) {
        PlayerData d = plugin.data().get(p);
        d.questAccepted = true;
        d.questProgress = new int[q.objectives.size()];
        d.dirty = true;
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            if (o.type == Quest.Type.DIMENSION && o.matches(envName(p.getWorld()))) d.questProgress[i] = o.amount;
            // lo que ya descubriste en la Mesa Astral cuenta
            if (o.type == Quest.Type.MESA && o.targets.contains("*")) d.questProgress[i] = Math.min(o.amount, plugin.mesa().discovered(p));
        }
        for (String g : q.giveOnAccept) give(p, g);
        extras.onAccept(p, q);
        if (q.dungeon > 0) plugin.dungeons().ensure(q.dungeon, p);
        if (q.structure != null && !plugin.structures().ensure(q.structure, p))
            plugin.getLogger().warning("La misión \"" + q.name + "\" pide la estructura '" + q.structure + "', que no existe.");
        if (q.city != null) plugin.cities().ensure(q.city, p, true);
        if (q.weather != null) plugin.world().setWeather(q.weather, 600);
        if (q.event != null && !plugin.world().start(q.event))
            plugin.getLogger().warning("La misión \"" + q.name + "\" pide el evento '" + q.event + "', que no existe en Mundo vivo.");
        if (q.structure != null && !q.spawns.isEmpty()) {
            // los enemigos esperan en la estructura: salen cuando llegues (sigue el punto dorado)
            spawnedAt.remove(p.getUniqueId() + ";" + q.id);
            Txt.send(p, "<gray>Los enemigos te esperan en el lugar marcado. <gold>Sigue el punto dorado</gold> de la barra.");
        }   // sin estructura: esperan en su guarida (QuestSites)
        p.showTitle(Title.title(Txt.mm("<gold>" + q.name), Txt.mm("<gray>" + (q.stages > 1 ? "Etapa " + q.stage + "/" + q.stages
                        + (q.stageName == null ? "" : " · " + q.stageName) : actName(q.act))),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(2), Duration.ofMillis(500))));
        Txt.sound(p, "item.book.page_turn", 1f, 1f);
        if (q.objectives.isEmpty()) {
            if (!q.choices.isEmpty()) showChoices(p, q);
            else turnIn(p, q, null, false);
            return;
        }
        if (!ui.enabled()) {
            showObjectives(p, q);
            return;
        }
        // la ventana ya lo contó todo: en el chat queda una sola línea
        List<String> goals = new ArrayList<>();
        for (Quest.Objective o : q.objectives) goals.add(o.text);
        Txt.send(p, "<gold>▶ " + q.name + " <dark_gray>· <white>" + String.join("<gray> · <white>", goals));
    }

    private void turnIn(Player p, Quest q, Quest.Choice choice) {
        turnIn(p, q, choice, false);
    }

    /** Cierra una etapa intermedia: premio, y el siguiente paso con su NPC (si es el mismo, la charla sigue). */
    private void finishStage(Player p, Quest q, boolean auto) {
        PlayerData d = plugin.data().get(p);
        extras.clear(p, q);
        if (!auto) for (Quest.Objective o : q.objectives) if (o.type == Quest.Type.ENTREGAR) takeItems(p, o, o.amount);
        for (String r : q.rewards) give(p, r);
        plugin.levels().reward(p, q.xp, q.soles);
        d.questIndex++;
        d.questAccepted = false;
        d.questProgress = new int[0];
        d.dirty = true;
        Quest next = current(p);
        Txt.sound(p, "entity.player.levelup", 0.7f, 1.6f);
        p.showTitle(Title.title(Txt.mm("<green>✔ " + (q.stageName == null ? q.name : q.stageName)),
                Txt.mm("<gray>" + q.name + " · " + q.stage + "/" + q.stages),
                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1600), Duration.ofMillis(400))));
        String npcName = plugin.npcs().name(q.npc);
        List<String> lines = new ArrayList<>(q.end);
        List<String> hand = ui.enabled() ? handed(q, null) : rewardLines(q);
        String tip = next == null || next.npc.equals(q.npc) || !ui.enabled() ? null : recommend(q.end, next);
        if (tip != null) lines.add(tip);
        if (!hand.isEmpty()) {
            if (!lines.isEmpty()) lines.add("");
            lines.addAll(hand);
        }
        handOver(p, q);
        if (next != null) {
            boolean same = next.npc.equals(q.npc);
            String go = same ? "<yellow>" + npcName + " <yellow>tiene algo más que decirte." :
                    "<yellow>➜ Ahora ve con " + plugin.npcs().name(next.npc) + whereIs(next.npc) + "<yellow>.";
            if (auto && ui.enabled()) {
                List<String> body = thoughts(q);
                if (!body.isEmpty() && !lines.isEmpty()) body.add("");
                body.addAll(lines);
                String head = npcName + " <dark_gray>· <green>✔ " + (q.stageName == null ? q.name : q.stageName);
                if (same && next.minLevel <= d.level) {
                    // el mismo NPC sigue la historia: contestas y empieza la siguiente etapa
                    body.add("");
                    body.addAll(offerLines(next));
                    window.add(p, head, body, replyButtons(p, next), false, () -> current(p) == next && !plugin.data().get(p).questAccepted);
                    return;
                }
                window.add(p, head, body);
                return;
            }
            if (auto) {
                for (String l : q.end) Txt.send(p, npcName + "<dark_gray>: <white>" + l);
                for (String l : rewardLines(q)) Txt.send(p, l);
                if (same && next.minLevel <= d.level) {
                    // el mismo NPC sigue la historia: la siguiente etapa empieza sola
                    for (String l : next.start) Txt.send(p, npcName + "<dark_gray>: <white>" + l);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (p.isOnline() && current(p) == next && !plugin.data().get(p).questAccepted) accept(p, next);
                    }, 30L);
                    return;
                }
                Txt.send(p, go + " <gray>Sigue el punto dorado de la barra.");
                return;
            }
            if (same) {
                if (lines.isEmpty()) talk(p, next.npc);
                else say(p, npcName + " <dark_gray>· <green>" + (q.stageName == null ? q.name : q.stageName), lines, () -> talk(p, next.npc));
                return;
            }
            if (!ui.enabled()) {
                lines.add("");
                lines.add(go);
                say(p, npcName + " <dark_gray>· <green>" + (q.stageName == null ? q.name : q.stageName), lines, null);
                return;
            }
            ui.show(p, npcName + " <dark_gray>· <green>" + (q.stageName == null ? q.name : q.stageName), lines, List.of(thanks(q)), true);
        }
    }

    private DialogUI.Button thanks(Quest q) {
        return new DialogUI.Button("<green>➜ <white>Gracias, " + shortName(q.npc) + ".", null, null);
    }

    private void turnIn(Player p, Quest q, Quest.Choice choice, boolean auto) {
        if (!q.isLastStage() && choice == null) {
            finishStage(p, q, auto);
            return;
        }
        PlayerData d = plugin.data().get(p);
        extras.clear(p, q);
        for (Quest.Objective o : q.objectives) {
            if (o.type == Quest.Type.ENTREGAR) takeItems(p, o, o.amount);
        }
        boolean told = ui.enabled() && (choice != null && choice.message() != null || !q.end.isEmpty());
        Runnable finish = () -> {
            for (String r : q.rewards) give(p, r);
            if (choice != null) {
                for (String r : choice.rewards()) give(p, r);
                if (choice.flag() != null) d.flags.add(choice.flag());
            }
            plugin.levels().reward(p, q.xp, q.soles);
            d.questIndex++;
            d.questAccepted = false;
            d.questProgress = new int[0];
            d.dirty = true;
            Txt.sound(p, "ui.toast.challenge_complete", 1f, 1.1f);
            p.showTitle(Title.title(Txt.mm("<green>¡Misión completada!"), Txt.mm("<white>" + q.name),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(2), Duration.ofMillis(500))));
            if (told) return;   // lo que sigue ya lo dice la ventana
            Quest next = current(p);
            if (next == null) {
                Txt.send(p, toBeContinued == null ? "<gold><bold>¡Completaste " + plugin.title() + "!" : "<gold>" + toBeContinued);
                return;
            }
            if (next.act != q.act) {
                Txt.send(p, "<light_purple><bold>Nuevo capítulo: " + actName(next.act));
            }
            String lvl = next.minLevel > d.level ? " <gray>(necesitas nivel " + next.minLevel + ")" : "";
            Txt.send(p, "<yellow>Siguiente misión: <white>" + next.name + " <gray>· habla con " + plugin.npcs().name(next.npc) + whereIs(next.npc) + lvl);
        };
        String npcName = plugin.npcs().name(q.npc);
        // Primero se entregan las recompensas (así cerrar la ventana no las pierde)
        finish.run();
        List<String> lines = new ArrayList<>();
        if (choice != null && choice.message() != null) lines.add(choice.message());
        else lines.addAll(q.end);
        if (lines.isEmpty()) return;
        Quest next = current(p);
        if (!told) {
            if (q.xp > 0 || q.soles > 0) {
                lines.add("");
                lines.add("<green>Recompensa: <aqua>+" + Txt.num(q.xp) + " XP <yellow>+" + Txt.num(q.soles) + " ☀");
            }
        } else {
            String tip = next == null || next.npc.equals(q.npc) ? null : recommend(lines, next);
            if (tip != null) lines.add(tip);
            lines.add("");
            lines.addAll(handed(q, choice));
            handOver(p, q);
            if (next == null) lines.add(toBeContinued == null ? "<gold><bold>¡Completaste " + plugin.title() + "!" : "<gold>" + toBeContinued);
            else {
                if (next.act != q.act) lines.add("<light_purple><bold>Nuevo capítulo: " + actName(next.act));
                if (next.minLevel > d.level) lines.add("<gray>🔒 " + shortName(next.npc) + " te pedirá ser <yellow>nivel " + next.minLevel
                        + "<gray>. Los encargos y contratos dan experiencia.");
            }
        }
        if (told) ui.show(p, npcName + " <dark_gray>· <green>" + q.name, lines, List.of(thanks(q)), true);
        else say(p, npcName + " <dark_gray>· <green>¡Misión completada!", lines, null);
    }

    private void showChoices(Player p, Quest q) {
        if (ui.enabled()) {
            List<DialogUI.Button> buttons = new ArrayList<>();
            for (int i = 0; i < q.choices.size(); i++) {
                final int idx = i;
                buttons.add(new DialogUI.Button("<yellow><bold>" + q.choices.get(i).text(), "Esta decisión no se puede deshacer", () -> choose(p, idx)));
            }
            List<String> body = new ArrayList<>(q.end.isEmpty() ? List.of("Es hora de decidir.") : q.end);
            ui.show(p, "<gold><bold>Elige tu destino", body, buttons, false);
            return;
        }
        p.sendMessage(Component.empty());
        p.sendMessage(Txt.mm("<gold><bold>Elige tu destino:"));
        for (int i = 0; i < q.choices.size(); i++) {
            Quest.Choice c = q.choices.get(i);
            p.sendMessage(Txt.mm("  <yellow><bold>[" + c.text() + "]")
                    .clickEvent(ClickEvent.runCommand("/mision elegir " + i))
                    .hoverEvent(HoverEvent.showText(Txt.mm("<gray>Clic para elegir"))));
        }
        p.sendMessage(Txt.mm("<gray>(Haz clic en una opción del chat)"));
    }

    public void choose(Player p, int index) {
        Quest q = current(p);
        PlayerData d = plugin.data().get(p);
        if (q == null || q.choices.isEmpty() || !d.questAccepted || !isComplete(p, q)) {
            Txt.send(p, "<red>No hay ninguna decisión pendiente.");
            return;
        }
        if (index < 0 || index >= q.choices.size()) return;
        turnIn(p, q, q.choices.get(index));
    }

    // ---------- Diálogos ----------

    /** Muestra líneas de diálogo una por una y al final ejecuta "then". */
    public void say(Player p, String speaker, List<String> lines, Runnable then) {
        if (ui.enabled()) {
            ui.show(p, speaker, lines, List.of(new DialogUI.Button(then == null ? "<yellow>Cerrar" : "<yellow>Continuar", null, then)), then == null);
            return;
        }
        talking.add(p.getUniqueId());
        long delay = 0;
        for (String line : lines) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline()) return;
                p.sendMessage(Txt.mm(speaker + "<dark_gray>: <white>" + line));
                Txt.sound(p, "entity.villager.ambient", 0.6f, 1.2f);
            }, delay);
            delay += Math.max(25, Math.min(70, line.length()));
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            talking.remove(p.getUniqueId());
            if (p.isOnline() && then != null) then.run();
        }, delay);
    }

    public void showObjectives(Player p, Quest q) {
        if (!plugin.data().get(p).questAccepted) {
            // la misión no se ve hasta aceptarla
            Txt.send(p, "<gray>No tienes una misión activa. Busca a " + plugin.npcs().name(q.npc) + whereIs(q.npc)
                    + " <gray>(tiene un <yellow>❗<gray> encima) para recibir la siguiente.");
            return;
        }
        p.sendMessage(Txt.mm("<gold>▶ " + q.title()));
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            int have = progressOf(p, q, i);
            String mark = have >= o.amount ? "<green>✔ " : "<gray>• ";
            p.sendMessage(Txt.mm("  " + mark + "<white>" + o.text + " <gray>" + have + "/" + o.amount));
        }
        if (q.noDeath) p.sendMessage(Txt.mm("  <red>⚠ Si mueres, el progreso se reinicia"));
        String left = extras.timeLeft(p, q);
        if (left != null) p.sendMessage(Txt.mm("  <gold>⏳ Te quedan <white>" + left));
        for (String l : rewardLines(q)) p.sendMessage(Txt.mm("  " + l));
        p.sendMessage(Txt.mm(q.auto ? "<gray>Al cumplirlo, la historia sigue sola. Diario: <white>/misiones"
                : "<gray>Vuelve con " + plugin.npcs().name(q.npc) + whereIs(q.npc) + " <gray>al terminar. Diario: <white>/misiones"));
    }

    private void notifyProgress(Player p, Quest q) {
        if (q.auto) return;   // se cierra sola en el siguiente segundo
        if (isComplete(p, q)) {
            p.sendActionBar(Txt.mm("<green>✔ Misión lista: vuelve con " + plugin.npcs().name(q.npc)));
            Txt.sound(p, "block.note_block.bell", 1f, 1.4f);
        }
    }

    // ---------- Progreso ----------

    /** Vuelve a poner en 0 (o en n) el avance de un tipo de objetivo (carrera fallida, escolta muerta…). */
    public void setProgress(Player p, Quest.Type type, int value) {
        Quest q = current(p);
        PlayerData d = plugin.data().get(p);
        if (q == null || !d.questAccepted) return;
        for (int i = 0; i < q.objectives.size() && i < d.questProgress.length; i++) {
            if (q.objectives.get(i).type == type) d.questProgress[i] = Math.max(0, Math.min(q.objectives.get(i).amount, value));
        }
        d.dirty = true;
        if (plugin.hud() != null && plugin.hud().panel().on(p)) plugin.hud().panel().update(p);
    }

    public void addProgress(Player p, Quest.Type type, String id, int amount, boolean corrupted) {
        sides.progress(p, type, id, amount, corrupted);
        Quest q = current(p);
        PlayerData d = plugin.data().get(p);
        if (q == null || !d.questAccepted) return;
        boolean changed = false;
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            if (o.type != type || d.questProgress[i] >= o.amount) continue;
            if (o.corrupted && !corrupted) continue;
            if (id != null && !o.matches(id)) continue;
            d.questProgress[i] = Math.min(o.amount, d.questProgress[i] + amount);
            changed = true;
            if (plugin.hud() != null && plugin.hud().panel().on(p)) plugin.hud().panel().update(p);
            else p.sendActionBar(Txt.mm("<yellow>" + o.text + " <white>" + d.questProgress[i] + "/" + o.amount));
        }
        if (changed) {
            d.dirty = true;
            notifyProgress(p, q);
        }
    }

    private List<Player> creditPlayers(LivingEntity dead, Player killer, boolean big) {
        List<Player> out = new ArrayList<>();
        double radius = big ? (dead.getType() == EntityType.ENDER_DRAGON ? 250 : 64) : 24;
        for (Player p : dead.getWorld().getPlayers()) {
            if (p.getGameMode() == GameMode.SPECTATOR) continue;
            if (p.getLocation().distanceSquared(dead.getLocation()) <= radius * radius) out.add(p);
        }
        if (killer != null && !out.contains(killer)) out.add(killer);
        if (!big && killer == null) out.clear();
        return out;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent e) {
        LivingEntity le = e.getEntity();
        if (le instanceof Player) return;
        String mobId = le.getPersistentDataContainer().get(Keys.MOB, PersistentDataType.STRING);
        MobManager.MobDef def = mobId == null ? null : plugin.mobs().def(mobId);
        boolean big = (def != null && def.boss) || le.getType() == EntityType.WITHER || le.getType() == EntityType.ENDER_DRAGON;
        String type = le.getType().getKey().getKey();
        boolean corrupted = mobId != null;
        for (Player p : creditPlayers(le, le.getKiller(), big)) {
            addProgress(p, Quest.Type.MATAR, type, 1, corrupted);
            if (mobId != null && !mobId.equals("natural")) addProgress(p, Quest.Type.MOB, mobId, 1, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        addProgress(e.getPlayer(), Quest.Type.MINAR, e.getBlock().getType().getKey().getKey(), 1, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSmelt(FurnaceExtractEvent e) {
        addProgress(e.getPlayer(), Quest.Type.FUNDIR, e.getItemType().getKey().getKey(), e.getItemAmount(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        if (e.getState() == PlayerFishEvent.State.CAUGHT_FISH) addProgress(e.getPlayer(), Quest.Type.PESCAR, null, 1, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTame(EntityTameEvent e) {
        if (e.getOwner() instanceof Player p) addProgress(p, Quest.Type.DOMESTICAR, e.getEntity().getType().getKey().getKey(), 1, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnchant(EnchantItemEvent e) {
        addProgress(e.getEnchanter(), Quest.Type.ENCANTAR, null, 1, false);
    }

    /** Fabricar a mano: con Mayús + clic salen varias tandas de golpe. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(org.bukkit.event.inventory.CraftItemEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || e.getInventory().getResult() == null) return;
        ItemStack out = e.getInventory().getResult();
        int n = out.getAmount();
        if (e.isShiftClick()) {
            int times = Integer.MAX_VALUE;
            for (ItemStack it : e.getInventory().getMatrix()) if (it != null && !it.getType().isAir()) times = Math.min(times, it.getAmount());
            if (times != Integer.MAX_VALUE) n *= times;
        }
        addProgress(p, Quest.Type.FABRICAR, out.getType().getKey().getKey(), n, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(org.bukkit.event.block.BlockPlaceEvent e) {
        // el objeto que corresponde al bloque puesto (antorcha en la pared → antorcha); la mano ya puede estar vacía
        Material m = e.getBlockPlaced().getBlockData().getPlacementMaterial();
        if (m.isAir()) m = e.getItemInHand().getType();
        addProgress(e.getPlayer(), Quest.Type.COLOCAR, m.getKey().getKey(), 1, false);
    }

    /** Acostarse cuenta también de día (Minecraft no deja dormir, pero la historia sí). */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBed(org.bukkit.event.player.PlayerBedEnterEvent e) {
        lieDown(e.getPlayer());
    }

    /** Tocar la cama basta: de día, Minecraft puede no avisar de que intentaste acostarte. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onTouchBed(org.bukkit.event.player.PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        if (e.useInteractedBlock() == org.bukkit.event.Event.Result.DENY || e.getPlayer().isSneaking()) return;
        if (org.bukkit.Tag.BEDS.isTagged(e.getClickedBlock().getType())) lieDown(e.getPlayer());
    }

    private void lieDown(Player p) {
        Quest q = current(p);
        if (q == null || !plugin.data().get(p).questAccepted || q.objectives.stream().noneMatch(o -> o.type == Quest.Type.DORMIR)) return;
        // si te acuestas en una cama, cama tienes: "coloca tu cama" se da por hecho
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            if (o.type == Quest.Type.COLOCAR && o.matches("white_bed") && progressOf(p, q, i) < o.amount)
                addProgress(p, Quest.Type.COLOCAR, "white_bed", o.amount, false);
        }
        List<String> missing = new ArrayList<>();
        boolean slept = false;
        for (int i = 0; i < q.objectives.size(); i++) {
            Quest.Objective o = q.objectives.get(i);
            boolean done = progressOf(p, q, i) >= o.amount;
            if (o.type == Quest.Type.DORMIR) slept = done;
            else if (!done) missing.add(o.text);
        }
        if (slept) return;
        if (!missing.isEmpty()) {
            Txt.actionbar(p, "<yellow>Antes de acostarte: <white>" + String.join("<gray> · <white>", missing));
            return;
        }
        p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS, 80, 0, false, false));
        p.showTitle(Title.title(Component.empty(), Txt.mm("<gray>Cierras los ojos un momento…"),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2), Duration.ofMillis(700))));
        addProgress(p, Quest.Type.DORMIR, null, 1, false);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        addProgress(e.getPlayer(), Quest.Type.DIMENSION, envName(e.getPlayer().getWorld()), 1, false);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        Quest q = current(p);
        PlayerData d = plugin.data().get(p);
        if (q == null || !q.noDeath || !d.questAccepted) return;
        d.questProgress = new int[q.objectives.size()];
        d.dirty = true;
        Txt.send(p, "<red>Moriste: el progreso de \"" + q.name + "\" se reinició.");
    }

    private static String envName(World w) {
        return switch (w.getEnvironment()) {
            case NETHER -> "nether";
            case THE_END -> "the_end";
            default -> "overworld";
        };
    }

    // ---------- Objetos ----------

    private boolean itemMatches(Quest.Objective o, ItemStack it) {
        if (it == null || it.getType().isAir()) return false;
        String custom = plugin.items().idOf(it);
        for (String t : o.targets) {
            if (t.startsWith("custom:")) {
                if (t.substring(7).equals(custom)) return true;
            }
        }
        if (custom != null) return false; // los objetos únicos no cuentan como materiales normales
        return o.matches(it.getType());
    }

    public int countItems(Player p, Quest.Objective o) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) if (itemMatches(o, it)) n += it.getAmount();
        return n;
    }

    void takeItems(Player p, Quest.Objective o, int amount) {
        ItemStack[] contents = p.getInventory().getContents();
        int left = amount;
        for (int i = 0; i < contents.length && left > 0; i++) {
            ItemStack it = contents[i];
            if (!itemMatches(o, it)) continue;
            int take = Math.min(left, it.getAmount());
            it.setAmount(it.getAmount() - take);
            left -= take;
            if (it.getAmount() <= 0) p.getInventory().setItem(i, null);
        }
    }

    /** "material:BREAD 10", "custom:hoja_del_alba", "pocion:healing 3", "libro:sharpness:4" */
    /** "Recompensa: +150 XP · +40 ☀ · 1 Espada…" para mostrar antes de terminar la misión. */
    public List<String> rewardLines(Quest q) {
        List<String> out = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        if (q.xp > 0) parts.add("<aqua>+" + Txt.num(q.xp) + " XP");
        if (q.soles > 0) parts.add("<yellow>+" + Txt.num(q.soles) + " ☀");
        for (String r : q.rewards) parts.add(itemName(r));
        if (!parts.isEmpty()) out.add("<gold>🎁 Recompensa: " + String.join(" <dark_gray>· ", parts));
        if (!q.choices.isEmpty()) out.add("<gold>🎁 <gray>Al terminar eliges entre " + q.choices.size() + " premios");
        return out;
    }

    private String itemName(String r) {
        String[] a = r.trim().split("\\s+");
        int n = a.length > 1 ? intOf(a[1], 1) : 1;
        return "<white>" + (n > 1 ? n + " " : "") + plugin.shops().specName(a[0].contains(":") ? a[0] : "material:" + a[0]);
    }

    /** "Tula te da: 4 Pan y 20 ☀": el premio sale de quien te habla. La experiencia es tuya, no de él. */
    private List<String> handed(Quest q, Quest.Choice choice) {
        List<String> parts = new ArrayList<>(), out = new ArrayList<>();
        for (String r : q.rewards) parts.add(itemName(r));
        if (choice != null) for (String r : choice.rewards()) parts.add(itemName(r));
        if (q.soles > 0) parts.add("<yellow>" + Txt.num(q.soles) + " ☀");
        if (!parts.isEmpty()) out.add("<gold>🎁 " + shortName(q.npc) + " te da: " + String.join(" <dark_gray>· ", parts));
        if (q.xp > 0) out.add("<aqua>+" + Txt.num(q.xp) + " XP");
        return out;
    }

    private static final Set<String> TITLES = Set.of("abuela", "abuelo", "capitana", "capitan", "capitán", "fray", "don", "doña", "el", "la", "los", "las", "de", "del", "maestro", "maestra", "rey", "reina");

    /** "Abuela Tula" → "Tula", "Bruno el Herrero" → "Bruno", "El Errante" → "Errante". */
    private String shortName(String npc) {
        String full = plugin.npcs().name(npc).replaceAll("<[^>]+>", "").trim();
        for (String w : full.split("\\s+")) if (!TITLES.contains(w.toLowerCase(Locale.ROOT))) return w;
        return full;
    }

    /** Quién sigue: si ya lo recomendó hablando no se repite; si no, lo dice él mismo. */
    private String recommend(List<String> said, Quest next) {
        String who = shortName(next.npc).toLowerCase(Locale.ROOT);
        for (String l : said) if (l.toLowerCase(Locale.ROOT).contains(who)) return null;
        return "Ve a ver a " + plugin.npcs().name(next.npc) + whereIs(next.npc) + "<white>. Creo que te puede ayudar con lo que sigue.";
    }

    /** El personaje te lo tiende de verdad: mueve la mano y suena. */
    private void handOver(Player p, Quest q) {
        if (q.rewards.isEmpty() && q.soles <= 0) return;
        if (plugin.npcEntities().entityOf(q.npc) instanceof LivingEntity le && le.getWorld() == p.getWorld()
                && le.getLocation().distanceSquared(p.getLocation()) < 100) le.swingMainHand();
        Txt.sound(p, "entity.item.pickup", 0.8f, 1f);
    }

    public void give(Player p, String spec) {
        String[] parts = spec.trim().split("\\s+");
        int amount = parts.length > 1 ? intOf(parts[1], 1) : 1;
        String s = parts[0].contains(":") ? parts[0] : "material:" + parts[0];
        ItemStack base = plugin.shops().buildSpec(s, 1);
        if (base == null) {
            plugin.getLogger().warning("Premio inválido: " + spec);
            return;
        }
        int max = Math.max(1, base.getMaxStackSize());
        while (amount > 0) {
            ItemStack it = base.clone();
            it.setAmount(Math.min(max, amount));
            amount -= it.getAmount();
            plugin.items().give(p, it);
        }
    }

    // ---------- Admin ----------

    public void setQuest(Player p, int number) {
        PlayerData d = plugin.data().get(p);
        d.questIndex = Math.max(0, Math.min(quests.size(), number - 1));
        d.questAccepted = false;
        d.questProgress = new int[0];
        d.keyChecked = true;
        d.flags.removeIf(f -> f.startsWith("pensado:") || d.questIndex == 0 && f.equals("intro"));   // la 1 vuelve a empezar desde la cama
        d.dirty = true;
    }

    public Material icon(State st) {
        return switch (st) {
            case AVAILABLE -> Material.WRITABLE_BOOK;
            case READY -> Material.EMERALD;
            case IN_PROGRESS -> Material.BOOK;
            case TALK_TARGET -> Material.PAPER;
            case LOCKED -> Material.BARRIER;
            default -> Material.GRAY_DYE;
        };
    }
}
