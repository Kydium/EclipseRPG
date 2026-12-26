package pe.kydium.eclipserpg.story;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lee historia.txt (español sencillo) y lo convierte en una StoryDoc, juntando todos los
 * problemas con su número de línea. No depende de Bukkit: el catálogo dice qué existe.
 */
public final class StoryParser {

    /** Lo que existe en el juego / en la historia (lo aporta el lado de Bukkit). */
    public interface Catalog {
        boolean isItem(String id);

        boolean isBlock(String id);

        boolean isEntity(String id);

        /** id de mob personalizado → nombre visible (sin colores). */
        Map<String, String> customMobs();

        /** id de objeto personalizado → nombre visible (sin colores). */
        Map<String, String> customItems();

        /** acto → nombre de su mazmorra (sin colores). */
        Map<Integer, String> dungeons();

        Set<String> shops();

        Set<String> skins();

        Set<String> places();

        /** ids de las estructuras propias de la historia. */
        default Set<String> structures() {
            return Set.of();
        }
    }

    public record Problem(int line, boolean error, String message) {
        @Override
        public String toString() {
            return (error ? "ERROR" : "AVISO") + (line > 0 ? " (línea " + line + ")" : "") + ": " + message;
        }
    }

    public record Result(StoryDoc doc, List<Problem> problems) {
        public long errors() {
            return problems.stream().filter(Problem::error).count();
        }
    }

    private static final Map<String, String> VERBS = new HashMap<>();

    static {
        put("MATAR", "matar mata mate mata a elimina eliminar elimine caza cazar acaba acabar derrota derrotar derrote vence vencer venza asesina");
        put("MINAR", "minar mina mine picar pica romper rompe talar tala tale cavar cava cosechar cosecha recolectar recolecta extraer extrae");
        put("TENER", "tener ten tenga conseguir consigue consiga reunir reune junta juntar obtener obten obtenga craftear craftea fabricar fabrica crear crea forjar forja construir construye");
        put("ENTREGAR", "entregar entrega entregue traer trae traiga llevar lleva lleve dar da de");
        put("FUNDIR", "fundir funde funda cocinar cocina cocine hornear hornea asar asa");
        put("PESCAR", "pescar pesca pesque");
        put("DOMESTICAR", "domesticar domestica domar doma adoptar adopta");
        put("ENCANTAR", "encantar encanta encante");
        put("DIMENSION", "entrar entra entre ir ve vaya viajar viaja visitar visita llegar llega cruzar cruza");
        put("HABLAR", "hablar habla hable conversar conversa visitar_npc");
        put("MAZMORRA", "encontrar encuentra encuentre explorar explora descubrir descubre");
    }

    private static void put(String type, String words) {
        for (String w : words.split(" ")) VERBS.putIfAbsent(w, type);
    }

    private static final Map<String, Integer> NUMBERS = Map.ofEntries(
            Map.entry("un", 1), Map.entry("una", 1), Map.entry("uno", 1), Map.entry("dos", 2), Map.entry("tres", 3),
            Map.entry("cuatro", 4), Map.entry("cinco", 5), Map.entry("seis", 6), Map.entry("siete", 7), Map.entry("ocho", 8),
            Map.entry("nueve", 9), Map.entry("diez", 10), Map.entry("once", 11), Map.entry("doce", 12), Map.entry("quince", 15),
            Map.entry("veinte", 20), Map.entry("treinta", 30), Map.entry("cuarenta", 40), Map.entry("cincuenta", 50),
            Map.entry("cien", 100));

    private static final Map<String, String> COLORS = Map.ofEntries(
            Map.entry("verde", "green"), Map.entry("verde oscuro", "dark_green"), Map.entry("rojo", "red"),
            Map.entry("rojo oscuro", "dark_red"), Map.entry("azul", "blue"), Map.entry("azul oscuro", "dark_blue"),
            Map.entry("celeste", "aqua"), Map.entry("aqua", "aqua"), Map.entry("turquesa", "dark_aqua"),
            Map.entry("amarillo", "yellow"), Map.entry("dorado", "gold"), Map.entry("naranja", "gold"),
            Map.entry("morado", "dark_purple"), Map.entry("violeta", "dark_purple"), Map.entry("rosa", "light_purple"),
            Map.entry("blanco", "white"), Map.entry("gris", "gray"), Map.entry("gris oscuro", "dark_gray"),
            Map.entry("negro", "black"));

    private final Dictionary dict;
    private final Catalog cat;
    private final List<Problem> problems = new ArrayList<>();
    private final StoryDoc doc = new StoryDoc();
    private final Map<StoryDoc.Objective, String> pendingTalk = new HashMap<>();
    private int rootCount;

    public StoryParser(Dictionary dict, Catalog cat) {
        this.dict = dict;
        this.cat = cat;
    }

    private void error(int line, String msg) {
        problems.add(new Problem(line, true, msg));
    }

    private void warn(int line, String msg) {
        problems.add(new Problem(line, false, msg));
    }

    public Result parse(List<String> lines) {
        StoryDoc.Npc npc = null;
        StoryDoc.Mission mission = null;
        StoryDoc.Mission root = null;
        StoryDoc.City city = null;
        int currentAct = 1;
        for (int i = 0; i < lines.size(); i++) {
            int ln = i + 1;
            String raw = lines.get(i).replace("\t", "    ").replace("﻿", "");
            String t = raw.trim();
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("//")) continue;
            String head = Dictionary.norm(t).replace(":", " ").replaceAll("\\s+", " ").trim();

            // ---------- encabezados ----------
            if (head.startsWith("historia ") && t.contains(":")) {
                doc.title = after(t);
                npc = null;
                mission = null;
                city = null;
                continue;
            }
            if (head.startsWith("descripcion") && t.contains(":")) {
                doc.description = after(t);
                continue;
            }
            if (head.startsWith("aldea") && t.contains(":")) {
                doc.village = after(t);
                continue;
            }
            if (head.startsWith("continuara ") && t.contains(":") && !raw.startsWith(" ")) {
                doc.toBeContinued = after(t);
                continue;
            }
            if (head.startsWith("intro ") && t.contains(":") && !raw.startsWith(" ")) {
                intro(after(t), ln);
                continue;
            }
            if (head.startsWith("encargos tras ") && t.contains(":") && !raw.startsWith(" ")) {
                doc.sidesAfter = after(t);
                continue;
            }
            if ((head.startsWith("secundaria ") || head.startsWith("encargo ")) && !raw.startsWith(" ")) {
                String name = t.substring(t.indexOf(' ') + 1).replaceFirst("^[:\\s]+", "").trim();
                mission = new StoryDoc.Mission();
                mission.line = ln;
                mission.name = name;
                mission.side = true;
                mission.act = currentAct;
                mission.id = "s_" + slug(name);
                String sid = mission.id;
                if (name.isEmpty() || doc.sides.stream().anyMatch(x -> x.id.equals(sid))) error(ln, "La SECUNDARIA necesita un título que no se repita");
                doc.sides.add(mission);
                root = null;
                npc = null;
                city = null;
                continue;
            }
            if (head.startsWith("moneda") && t.contains(":")) {
                doc.currency = after(t);
                continue;
            }
            if (head.startsWith("acto ")) {
                String rest = t.substring(4).trim();
                int colon = rest.indexOf(':');
                String num = (colon < 0 ? rest : rest.substring(0, colon)).trim();
                try {
                    currentAct = Integer.parseInt(num);
                    doc.acts.put(currentAct, colon < 0 ? "Acto " + currentAct : "Acto " + currentAct + " — " + rest.substring(colon + 1).trim());
                } catch (NumberFormatException e) {
                    error(ln, "El acto debe tener número, por ejemplo:  ACTO 2: Las Minas");
                }
                npc = null;
                mission = null;
                root = null;
                city = null;
                continue;
            }
            if ((head.startsWith("ciudad ") || head.startsWith("pueblo ")) && !raw.startsWith(" ")) {
                String rest = t.substring(t.indexOf(' ') + 1).trim();
                String id = slug(rest.contains(":") ? rest.substring(0, rest.indexOf(':')) : rest);
                if (id.isEmpty()) {
                    error(ln, "Falta el nombre corto de la ciudad, por ejemplo:  CIUDAD puerto_bruma");
                    continue;
                }
                if (doc.cities.containsKey(id)) error(ln, "Ya existe una ciudad llamada '" + id + "' (línea " + doc.cities.get(id).line + ")");
                city = new StoryDoc.City();
                city.line = ln;
                city.id = id;
                city.name = rest.contains(":") ? rest.substring(rest.indexOf(':') + 1).trim() : capital(rest.replace('_', ' '));
                doc.cities.put(id, city);
                npc = null;
                mission = null;
                root = null;
                continue;
            }
            if (head.startsWith("etapa ") || head.startsWith("etapa:") || head.equals("etapa")) {
                if (root == null) {
                    error(ln, "ETAPA tiene que ir debajo de una MISIÓN (es un paso de esa misión)");
                    continue;
                }
                String name = t.length() > 5 ? t.substring(5).replaceFirst("^[:\\s]+", "").trim() : "";
                StoryDoc.Mission st = new StoryDoc.Mission();
                st.line = ln;
                st.root = root;
                st.name = root.name;
                root.stages++;
                st.stage = root.stages;
                st.stageName = name.isEmpty() ? "Etapa " + st.stage : name;
                st.act = root.act;
                st.level = root.level;
                st.npc = null;
                st.id = root.id + "e" + st.stage;
                doc.missions.add(st);
                mission = st;
                npc = null;
                city = null;
                continue;
            }
            if (head.startsWith("npc ") && !raw.startsWith(" ")) {
                String rest = t.substring(4).trim();
                String id = slug(rest.contains(":") ? rest.substring(0, rest.indexOf(':')) : rest);
                if (id.isEmpty()) {
                    error(ln, "Falta el nombre corto del NPC, por ejemplo:  NPC herrero");
                    continue;
                }
                if (doc.npcs.containsKey(id)) error(ln, "Ya existe un NPC llamado '" + id + "' (línea " + doc.npcs.get(id).line + ")");
                npc = new StoryDoc.Npc();
                npc.line = ln;
                npc.id = id;
                npc.name = rest.contains(":") ? rest.substring(rest.indexOf(':') + 1).trim() : capital(rest);
                doc.npcs.put(id, npc);
                mission = null;
                root = null;
                city = null;
                continue;
            }
            if ((head.startsWith("mision ") || head.startsWith("mision:")) && !raw.startsWith(" ")) {
                String name = t.substring(6).replaceFirst("^[:\\s]+", "").trim();
                if (name.isEmpty()) {
                    error(ln, "La misión necesita un título, por ejemplo:  MISIÓN El mapa robado");
                    name = "Misión sin título";
                }
                mission = new StoryDoc.Mission();
                mission.line = ln;
                mission.name = name;
                mission.act = currentAct;
                mission.id = String.format(Locale.ROOT, "m%03d", ++rootCount);
                doc.missions.add(mission);
                root = mission;
                npc = null;
                city = null;
                continue;
            }

            // ---------- campos "clave: valor" ----------
            int colon = t.indexOf(':');
            if (colon < 0) {
                error(ln, "No entiendo esta línea. Debe ser 'campo: valor' dentro de un NPC o una MISIÓN: \"" + cut(t) + "\"");
                continue;
            }
            String key = Dictionary.norm(t.substring(0, colon));
            String val = t.substring(colon + 1).trim();
            if (npc != null) npcField(npc, key, val, ln);
            else if (mission != null) missionField(mission, key, val, ln);
            else if (city != null) cityField(city, key, val, ln);
            else error(ln, "Este campo está fuera de un NPC, MISIÓN o CIUDAD: \"" + cut(t) + "\"");
        }
        finish();
        return new Result(doc, problems);
    }

    private StoryDoc.Page introPage;

    /** INTRO: tula | lo que dice  ·  INTRO: piensa | lo que piensas  ·  INTRO: yo | tu respuesta (pasa de página) */
    private void intro(String val, int ln) {
        int bar = val.indexOf('|');
        String who = bar < 0 ? "" : val.substring(0, bar).trim(), what = bar < 0 ? "" : val.substring(bar + 1).trim();
        if (who.isEmpty() || what.isEmpty()) {
            error(ln, "Escribe:  INTRO: <npc> | lo que dice   ·   INTRO: yo | lo que respondes");
            return;
        }
        String w = Dictionary.norm(who);
        if (w.equals("yo")) {
            if (introPage == null) error(ln, "INTRO: antes de responder tiene que hablar alguien");
            else {
                introPage.reply = what;
                introPage = null;
            }
            return;
        }
        if (introPage == null) {
            introPage = new StoryDoc.Page();
            introPage.npc = w.equals("piensa") ? null : slug(who);
            doc.intro.add(introPage);
        } else if (introPage.npc == null && !w.equals("piensa")) introPage.npc = slug(who);
        introPage.lines.add(w.equals("piensa") ? "<gray><italic>" + what : what);
    }

    // ---------------------------------------------------------------- NPC

    private void npcField(StoryDoc.Npc n, String key, String val, int ln) {
        switch (key) {
            case "nombre" -> n.name = val;
            case "color" -> {
                String c = COLORS.get(Dictionary.norm(val));
                if (c == null && val.matches("#?[0-9a-fA-F]{6}")) c = val.startsWith("#") ? val : "#" + val;
                if (c == null) error(ln, "Color desconocido '" + val + "'. Usa: " + String.join(", ", COLORS.keySet()));
                else n.color = c;
            }
            case "skin", "aspecto", "apariencia" -> {
                String s = Dictionary.norm(val).replace(' ', '_');
                if (!cat.skins().contains(s)) {
                    String sug = closest(s, cat.skins());
                    error(ln, "No hay una skin llamada '" + val + "'." + (sug != null ? " ¿Quisiste decir '" + sug + "'?" : "")
                            + " Mira la lista con /historia skins o pon tu propia imagen en la carpeta skins/");
                } else n.skin = s;
            }
            case "oficio", "rol", "titulo", "profesion" -> n.role = val;
            case "lugar", "puesto", "sitio" -> {
                String p = Dictionary.norm(val).replace(' ', '_');
                if (!cat.places().contains(p)) {
                    String sug = closest(p, cat.places());
                    error(ln, "No hay un lugar llamado '" + val + "' en la aldea." + (sug != null ? " ¿Quisiste decir '" + sug + "'?" : "")
                            + " Lugares: " + String.join(", ", cat.places()) + ". (También puedes usar /historia colocar)");
                } else n.place = p;
            }
            case "objeto", "en la mano", "mano", "lleva" -> n.hand = itemId(val, ln, true);
            case "otra mano", "mano izquierda", "escudo" -> n.offhand = itemId(val, ln, true);
            case "servicio", "servicios", "ofrece" -> {
                for (String s : val.split(",")) {
                    String k = Dictionary.norm(s);
                    if (k.isEmpty()) continue;
                    if (k.startsWith("tienda")) {
                        String shop = k.substring(6).trim().replace(' ', '_');
                        if (shop.isEmpty()) error(ln, "Indica qué tienda: 'servicio: tienda herreria'. Tiendas: " + String.join(", ", cat.shops()));
                        else if (!cat.shops().contains(shop)) error(ln, "No existe la tienda '" + shop + "'. Tiendas: " + String.join(", ", cat.shops()));
                        else n.services.add("tienda:" + shop);
                    } else if (k.startsWith("contrato")) n.services.add("contratos");
                    else if (k.startsWith("grieta")) n.services.add("grieta");
                    else if (k.startsWith("mesa")) n.services.add("mesa");
                    else error(ln, "Servicio desconocido '" + s.trim() + "'. Usa: tienda <nombre>, contratos, grieta, mesa astral");
                }
            }
            case "charla", "dice", "frase" -> n.talk.add(val);
            case "combate", "pelea", "rol de combate" -> {
                String k = Dictionary.norm(val);
                if (k.startsWith("guardi") || k.equals("defensor")) n.combat = "guardian";
                else if (k.equals("cobarde") || k.equals("huye")) n.combat = "cobarde";
                else if (k.equals("neutral") || k.equals("ninguno") || k.equals("no")) n.combat = null;
                else error(ln, "combate: no entiendo '" + val + "'. Usa: guardián, cobarde o neutral");
            }
            case "ciudad", "pueblo", "vive en" -> n.city = slug(val);
            case "vida" -> n.combatHp = Math.max(1, intVal(val, ln, 40));
            case "dano", "danio", "ataque" -> n.combatDamage = Math.max(0, intVal(val, ln, 6));
            default -> error(ln, "El NPC no tiene un campo '" + key + "'. Campos: nombre, color, skin, oficio, lugar, ciudad, objeto, servicio, charla, combate, vida, daño");
        }
    }

    // ---------------------------------------------------------------- MISIÓN

    private void missionField(StoryDoc.Mission m, String key, String val, int ln) {
        switch (key) {
            case "acto" -> {
                if (m.root != null) error(ln, "Una ETAPA usa el acto de su misión");
                else m.act = intVal(val, ln, m.act);
            }
            case "conversa", "conversacion", "al hablar", "charla con", "dice al hablar" -> {
                int bar = val.indexOf('|');
                if (bar < 0) {
                    error(ln, "Escribe:  conversa: <npc> | lo que te dice cuando hablas con él");
                    return;
                }
                String who = val.substring(0, bar).trim(), what = val.substring(bar + 1).trim();
                if (who.isEmpty() || what.isEmpty()) error(ln, "conversa: falta el NPC o el texto");
                else m.talks.computeIfAbsent("?" + who, k -> new ArrayList<>()).add(what);
            }
            case "vuelve", "volver", "regresa" -> m.returnTo = bool(val);
            case "ciudad", "pueblo" -> m.city = slug(val);
            case "npc", "da", "la da", "lo da", "quien", "quien la da", "personaje" -> m.npc = val;
            case "nivel", "nivel minimo" -> m.level = Math.max(1, intVal(val, ln, 1));
            case "dice", "dialogo", "inicio", "texto" -> m.start.add(val);
            case "final", "al terminar", "termina", "al entregar", "fin" -> m.end.add(val);
            case "recuerda", "recordatorio", "pista" -> m.reminder.add(val);
            case "piensa", "piensas", "pensamiento" -> m.thoughts.add(val);
            case "responde", "respuesta", "respuestas", "aceptar", "acepta", "yo digo", "jugador", "jugador dice", "contesto", "contesta" -> m.replies.add(val);
            case "rechaza", "rechazar", "no acepta", "negarse" -> m.decline = val;
            case "objetivo", "objetivos", "tarea" -> {
                StoryDoc.Objective o = objective(val, ln);
                if (o != null) m.objectives.add(o);
            }
            case "aparecen", "aparece", "enemigos" -> {
                for (String s : val.split(",")) {
                    String sp = spawn(s.trim(), ln);
                    if (sp != null) m.spawns.add(sp);
                }
            }
            case "recibe", "al aceptar", "le dan" -> rewards(val, ln, m, m.receive, false);
            case "premio", "premios", "recompensa", "recompensas" -> rewards(val, ln, m, m.rewards, true);
            case "jefe" -> m.boss = bool(val);
            case "sin morir", "no morir" -> m.noDeath = bool(val);
            case "mazmorra" -> {
                m.dungeon = intVal(val, ln, 0);
                if (m.dungeon > 0 && !cat.dungeons().containsKey(m.dungeon))
                    error(ln, "No existe la mazmorra " + m.dungeon + ". Hay mazmorras para los actos " + cat.dungeons().keySet());
            }
            case "eleccion", "opcion", "decision" -> choice(val, ln, m);
            case "estructura" -> {
                m.structure = slug(val);
                if (!cat.structures().contains(m.structure))
                    error(ln, "No existe la estructura '" + val + "'. Estructuras: " + cat.structures());
            }
            case "evento" -> m.event = slug(val);
            case "tiempo", "tiempo limite", "limite de tiempo", "plazo" -> {
                m.timeLimit = seconds(val);
                if (m.timeLimit <= 0) error(ln, "Tiempo no válido: \"" + val + "\". Ejemplo: tiempo: 5 min");
            }
            case "oleadas", "oleada", "llegan" -> {
                // "zombi_corrompido 3 cada 20"  ·  "skeleton 2, spider 1 cada 15"
                String v = val;
                java.util.regex.Matcher every = java.util.regex.Pattern.compile("cada\\s+(\\d+)").matcher(Dictionary.norm(v));
                if (every.find()) {
                    m.waveEvery = Math.max(5, Integer.parseInt(every.group(1)));
                    v = v.replaceAll("(?i)cada\\s+\\d+\\s*(segundos|s|seg)?", "");
                }
                for (String part : v.split(",")) {
                    String[] w = part.trim().split("\\s+");
                    if (w.length == 0 || w[0].isBlank()) continue;
                    String mob = customMob(Dictionary.norm(w[0]).replace(' ', '_'));
                    if (mob == null) {
                        List<String> ids = dict.lookup("mobs", Dictionary.norm(w[0]));
                        mob = ids == null || ids.isEmpty() ? null : ids.get(0);
                    }
                    if (mob == null) {
                        error(ln, "No conozco el enemigo '" + w[0] + "' en oleadas");
                        continue;
                    }
                    m.waves.add(mob + ":" + (w.length > 1 && number(w[1]) != null ? number(w[1]) : 2));
                }
            }
            case "acertijo", "pregunta", "adivinanza" -> m.riddle = val;
            case "sospechosos", "sospechoso" -> {
                for (String x : val.split(",")) if (!x.isBlank()) m.suspects.add(npcRef(x.trim()) != null ? npcRef(x.trim()) : x.trim());
            }
            case "culpable" -> m.culprit = npcRef(val.trim()) != null ? npcRef(val.trim()) : val.trim();
            case "pistas" -> {
                for (String x : val.split("/")) if (!x.isBlank()) m.clues.add(x.trim());
            }
            case "correcta", "respuesta correcta", "solucion" -> m.answer = val;
            case "incorrecta", "incorrectas", "falsa", "falsas", "respuesta falsa", "otra respuesta" -> {
                for (String x : val.split("/")) if (!x.isBlank()) m.wrong.add(x.trim());
            }
            case "clima" -> {
                String k = Dictionary.norm(val);
                if (k.equals("tormenta") || k.equals("lluvia") || k.equals("despejado")) m.weather = k;
                else error(ln, "clima: no entiendo '" + val + "'. Usa: despejado, lluvia o tormenta");
            }
            default -> error(ln, "La misión no tiene un campo '" + key + "'. Campos: npc, acto, nivel, conversa, ciudad, vuelve, dice, responde, rechaza, final, objetivo, premio, aparecen, recibe, jefe, mazmorra, estructura, eleccion, evento, clima, tiempo, oleadas, acertijo, correcta, incorrecta");
        }
    }

    // ---------------------------------------------------------------- CIUDAD

    private void cityField(StoryDoc.City c, String key, String val, int ln) {
        switch (key) {
            case "nombre" -> c.name = val;
            case "tamano", "tamanio", "tipo", "tamaño" -> {
                String k = Dictionary.norm(val);
                if (k.startsWith("chic") || k.startsWith("peque")) c.size = "chica";
                else if (k.startsWith("med")) c.size = "mediana";
                else if (k.startsWith("enor") || k.startsWith("gigan") || k.startsWith("inmen") || k.startsWith("capital") || k.startsWith("metro")) c.size = "enorme";
                else if (k.startsWith("gran") || k.startsWith("amur")) c.size = "grande";
                else error(ln, "tamaño: usa chica, mediana, grande o enorme");
            }
            case "estilo" -> c.style = Dictionary.norm(val).replace(' ', '_');
            case "distancia", "lejos", "a" -> {
                java.util.regex.Matcher mm = java.util.regex.Pattern.compile("(\\d+)\\s*(?:-|a|hasta)?\\s*(\\d+)?").matcher(Dictionary.norm(val));
                if (!mm.find()) {
                    error(ln, "distancia: escribe bloques, por ejemplo  distancia: 900-1400");
                    return;
                }
                int a = Integer.parseInt(mm.group(1)), b = mm.group(2) == null ? a + 300 : Integer.parseInt(mm.group(2));
                c.distMin = Math.max(200, Math.min(a, b));
                c.distMax = Math.max(c.distMin + 50, Math.max(a, b));
            }
            case "direccion", "rumbo", "hacia" -> {
                String k = Dictionary.norm(val);
                if (Set.of("norte", "sur", "este", "oeste").contains(k)) c.direction = k;
                else error(ln, "dirección: usa norte, sur, este u oeste");
            }
            case "lema", "subtitulo", "frase" -> c.subtitle = val;
            case "descripcion", "historia", "lore", "cuenta" -> c.lore.add(val);
            default -> error(ln, "La ciudad no tiene un campo '" + key + "'. Campos: nombre, tamaño, estilo, distancia, dirección, lema, descripción");
        }
    }

    private void choice(String val, int ln, StoryDoc.Mission m) {
        StoryDoc.Choice c = new StoryDoc.Choice();
        c.line = ln;
        String[] parts = val.split("->", 2);
        c.text = parts[0].trim();
        if (parts.length > 1) {
            for (String kv : parts[1].split(";")) {
                int col = kv.indexOf(':');
                if (col < 0) continue;
                String k = Dictionary.norm(kv.substring(0, col));
                String v = kv.substring(col + 1).trim();
                switch (k) {
                    case "premio", "premios" -> rewards(v, ln, m, c.rewards, false);
                    case "mensaje", "dice" -> c.message = v;
                    case "marca" -> c.flag = slug(v);
                    default -> error(ln, "En una elección usa: -> premio: ...; mensaje: ...; marca: ...");
                }
            }
        }
        m.choices.add(c);
    }

    // ---------------------------------------------------------------- objetivos

    private StoryDoc.Objective objective(String val, int ln) {
        String shown = val;
        int bar = val.indexOf('|');
        if (bar >= 0) {
            shown = val.substring(bar + 1).trim();
            val = val.substring(0, bar).trim();
        }
        StoryDoc.Objective o = new StoryDoc.Objective();
        o.line = ln;
        o.text = capital(shown);
        List<String> words = new ArrayList<>(Arrays.asList(Dictionary.norm(val).split(" ")));
        if (words.isEmpty() || words.get(0).isEmpty()) {
            error(ln, "Objetivo vacío");
            return null;
        }
        String verb = words.remove(0);
        String type = VERBS.get(verb);
        String all = String.join(" ", words);
        if (Set.of("sobrevive", "resiste", "aguanta", "defiende", "protege", "sobrevivir", "resistir").contains(verb)) {
            o.type = "SOBREVIVIR";
            Integer n = null;
            for (String w : words) if ((n = number(w)) != null) break;
            int secs = n == null ? 60 : n;
            if (all.matches(".*\\bmin(uto|utos|s)?\\b.*")) secs *= 60;
            o.amount = Math.max(5, secs);
            o.targets.add("*");
            return o;
        }
        if (all.contains("tesoro") && Set.of("busca", "encuentra", "desentierra", "halla", "buscar", "encontrar", "desenterrar", "cava").contains(verb)) {
            o.type = "TESORO";
            o.amount = 1;
            o.targets.add("*");
            return o;
        }
        if (all.matches("^(a |al |hasta |hacia )?(la )?(ciudad|pueblo) .+")) {
            // "llega a la ciudad Puerto Bruma" (las CIUDADES se escriben antes que las misiones)
            String c = cityRef(all.replaceFirst("^(a |al |hasta |hacia )?(la )?(ciudad|pueblo) ", "").trim());
            if (c != null) {
                o.type = "ESTRUCTURA";
                o.amount = 1;
                o.targets.add("ciudad_" + c);
                return o;
            }
        }
        // ---- mecánicas propias de la historia (quests/play) ----
        if (Set.of("apaga", "apagar", "extingue", "extinguir").contains(verb)) {
            o.type = "INCENDIO";
            o.targets.add("*");
            return o;
        }
        if (Set.of("forja", "forjar").contains(verb) && all.contains("a golpes")) {
            o.type = "FORJAR";
            String what = customItem(all.replace("a golpes", "").replaceFirst("^\\s*(un |una |el |la |tu )?", "").trim());
            if (what == null) error(ln, "¿Qué se forja? Ejemplo:  objetivo: forja a golpes la hoja estelar  (tiene que estar en los objetos)");
            else o.targets.add("custom:" + what);
            return o;
        }
        if (Set.of("sigue", "seguir", "rastrea", "rastrear").contains(verb)) {
            o.type = "RASTRO";
            o.targets.add("*");
            return o;
        }
        if (all.contains("mesa astral") || all.matches(".*\\brecetas?\\b.*")) {
            o.type = "MESA";
            Integer n = null;
            for (String w : words) if ((n = number(w)) != null) break;
            o.amount = n == null ? 1 : n;
            if (all.contains("receta")) {
                o.targets.add("*");
                o.corrupted = true;   // solo cuentan las recetas nuevas
            }
            else {
                String what = customItem(all.replaceAll("\\b(en|con) la mesa astral\\b", "").replaceFirst("^(un |una |el |la |\\d+ )", "").trim());
                if (what == null) error(ln, "¿Qué se fabrica en la Mesa Astral? Usa el nombre de un objeto propio, o 'descubre 2 recetas'");
                else o.targets.add(what);
            }
            return o;
        }
        // ---- misiones que se juegan (QuestActivities) ----
        if (Set.of("escolta", "escoltar", "acompana", "acompanar", "guia", "guiar").contains(verb)
                && !all.matches("^\\d.*")) {
            o.type = "ESCOLTA";
            String rest = all.replaceFirst("^(a |al |a la |a los |a las )", "").trim();
            String dest = null;
            java.util.regex.Matcher mm = java.util.regex.Pattern.compile("^(.*?)\\s+(hasta|hacia|a)\\s+(la |el )?(.+)$").matcher(rest);
            if (mm.find()) {
                rest = mm.group(1).trim();
                String d = mm.group(4).trim();
                if (d.matches("^(ciudad|pueblo) .+")) {
                    String c = cityRef(d.replaceFirst("^(ciudad|pueblo) ", ""));
                    if (c == null) error(ln, "No conozco la ciudad '" + d + "' (escribe la CIUDAD antes que la misión)");
                    else dest = "ciudad_" + c;
                } else if (d.startsWith("aldea")) dest = "aldea";
            }
            o.targets.add(slug(rest.isEmpty() ? "viajero" : rest));
            if (dest != null) o.targets.add(dest);
            return o;
        }
        if (Set.of("persigue", "perseguir", "atrapa", "atrapar", "alcanza", "alcanzar").contains(verb)) {
            o.type = "PERSEGUIR";
            o.targets.add(all.replaceFirst("^(a |al |a la )", "").trim().isEmpty() ? "ladron" : all.replaceFirst("^(a |al |a la )", "").trim());
            return o;
        }
        if (Set.of("infiltrate", "infiltrarse", "infiltra", "espia", "espiar", "colate", "entra a escondidas").contains(verb)
                || all.contains("sin ser visto") || all.contains("sin que te vean")) {
            o.type = "SIGILO";
            o.targets.add("*");
            return o;
        }
        if (all.matches(".*\\b(mecanismo|santuario|secuencia|campanas|pilares)\\b.*")
                && Set.of("resuelve", "activa", "abre", "toca", "resolver", "activar", "abrir", "descifra", "descifrar").contains(verb)) {
            o.type = "SECUENCIA";
            o.targets.add("*");
            return o;
        }
        if (Set.of("investiga", "investigar", "averigua", "averiguar").contains(verb)
                || Set.of("descubre", "descubrir").contains(verb) && all.matches(".*\\b(culpable|quien|misterio|traidor|ladron)\\b.*")) {
            o.type = "INVESTIGAR";
            o.targets.add("*");
            return o;
        }
        if (Set.of("carrera", "corre", "recorre", "correr", "recorrer").contains(verb) || all.matches(".*\\bcarrera\\b.*")) {
            o.type = "CARRERA";
            Integer n = null;
            for (String w : words) if ((n = number(w)) != null) break;
            o.amount = n == null ? 6 : Math.max(3, Math.min(15, n));
            o.targets.add("*");
            return o;
        }
        if (Set.of("resuelve", "responde", "adivina", "resolver", "contesta").contains(verb)) {
            o.type = "RESPONDER";
            o.amount = 1;
            o.targets.add("*");
            return o;
        }
        if (Set.of("coloca", "colocar", "pon", "poner", "instala", "instalar").contains(verb)) type = "COLOCAR";
        if (Set.of("duerme", "dormir", "acuestate", "acostarse", "descansa").contains(verb)) {
            o.type = "DORMIR";
            o.targets.add("*");
            return o;
        }
        if (Set.of("fabrica", "fabricar", "craftea", "craftear").contains(verb) && all.contains("a mano")) {
            type = "FABRICAR";   // se cuenta al fabricarlo, no por llevarlo encima
            words.remove("mano");
            words.remove("a");
        }
        // "derrota al rey" / "ve al nether" / "habla con bruno"
        if (type == null) {
            if (verb.equals("mazmorra") || verb.equals("completa") || verb.equals("completar")) type = "MAZMORRA";
            else {
                error(ln, "No entiendo el verbo '" + verb + "'. Usa: matar, minar, talar, tener, entregar, fundir, pescar, domesticar, encantar, ir al nether, hablar con, explorar la mazmorra");
                return null;
            }
        }
        // cantidad
        while (!words.isEmpty() && Set.of("a", "al", "el", "la", "los", "las", "con").contains(words.get(0))) words.remove(0);
        if (!words.isEmpty()) {
            Integer n = number(words.get(0));
            if (n != null) {
                o.amount = n;
                words.remove(0);
            }
        }
        // corrompidos
        boolean corrupt = words.removeIf(w -> w.startsWith("corromp") || w.startsWith("corrupt"));
        o.corrupted = corrupt;
        String rest = String.join(" ", words).trim();

        switch (type) {
            case "MATAR" -> {
                String mob = customMob(rest);
                if (mob != null) {
                    o.type = "MOB";
                    o.targets.add(mob);
                    return o;
                }
                o.type = "MATAR";
                if (rest.isEmpty()) {
                    o.targets.add("*");
                    return o;
                }
                return targets(o, rest, "mobs", ln) ? o : null;
            }
            case "DOMESTICAR" -> {
                o.type = type;
                return targets(o, rest, "mobs", ln) ? o : null;
            }
            case "MINAR", "TENER", "ENTREGAR", "FUNDIR", "FABRICAR", "COLOCAR" -> {
                o.type = type;
                if (rest.isEmpty()) {
                    error(ln, "Falta qué cosa en el objetivo: \"" + val + "\"");
                    return null;
                }
                String ci = customItem(rest);
                if (ci != null && !Set.of("MINAR", "FABRICAR", "COLOCAR").contains(type)) {
                    o.targets.add("custom:" + ci);
                    return o;
                }
                return targets(o, rest, "objetos", ln) ? o : null;
            }
            case "PESCAR", "ENCANTAR" -> {
                o.type = type;
                List<String> ids = rest.isEmpty() ? null : dict.lookup("objetos", rest);
                if (ids == null || ids.contains("*")) o.targets.add("*");
                else o.targets.addAll(ids);
                return o;
            }
            case "DIMENSION" -> {
                o.type = type;
                List<String> ids = dict.lookup("dimensiones", rest);
                if (ids == null) {
                    // "entra a la mazmorra 3"
                    if (rest.contains("mazmorra")) return dungeonObjective(o, rest, ln, val);
                    error(ln, "¿A qué dimensión? Usa 'ir al nether' o 'ir al end' (escribiste \"" + val + "\")");
                    return null;
                }
                o.targets.addAll(ids);
                return o;
            }
            case "HABLAR" -> {
                o.type = type;
                if (rest.isEmpty()) {
                    error(ln, "¿Con quién? Ejemplo:  objetivo: habla con bruno");
                    return null;
                }
                pendingTalk.put(o, rest);
                return o;
            }
            case "MAZMORRA" -> {
                o.type = type;
                return dungeonObjective(o, rest, ln, val);
            }
            default -> {
                return null;
            }
        }
    }

    private StoryDoc.Objective dungeonObjective(StoryDoc.Objective o, String rest, int ln, String val) {
        // "encuentra la torre_vigia" / "explora la estructura torre vigia"
        String sr = rest.replaceFirst("^(la |el )?estructura ", "").trim().replace(' ', '_');
        if (cat.structures().contains(sr)) {
            o.type = "ESTRUCTURA";
            o.targets.add(sr);
            return o;
        }
        if (rest.contains("estructura")) {
            error(ln, "No existe la estructura '" + sr + "'. Estructuras: " + cat.structures());
            return null;
        }
        o.type = "MAZMORRA";
        for (String w : rest.split(" ")) {
            Integer n = number(w);
            if (n != null) {
                if (!cat.dungeons().containsKey(n)) error(ln, "No existe la mazmorra " + n);
                o.targets.add(String.valueOf(n));
                return o;
            }
        }
        String k = Dictionary.key(rest);
        for (Map.Entry<Integer, String> e : cat.dungeons().entrySet()) {
            if (Dictionary.key(e.getValue()).equals(k)) {
                o.targets.add(String.valueOf(e.getKey()));
                return o;
            }
        }
        error(ln, "¿Qué mazmorra? Escribe su número: 'explora la mazmorra 3' (escribiste \"" + val + "\")");
        return null;
    }

    private boolean targets(StoryDoc.Objective o, String rest, String section, int ln) {
        for (String part : rest.split(",| o ")) {
            part = part.trim();
            if (part.isEmpty()) continue;
            List<String> ids = dict.lookup(section, part);
            if (ids != null) {
                o.targets.addAll(ids);
                continue;
            }
            String rawId = Dictionary.rawId(part.replace(' ', '_'));
            boolean ok = rawId != null && (rawId.contains("*")
                    || (section.equals("mobs") ? cat.isEntity(rawId) : cat.isItem(rawId) || cat.isBlock(rawId)));
            if (ok) {
                o.targets.add(rawId);
                continue;
            }
            String sug = dict.suggest(section, part);
            error(ln, "No conozco '" + part + "'" + (sug != null ? ". ¿Quisiste decir '" + sug + "'?" : "")
                    + ". Puedes usar el nombre en español del diccionario o el id de Minecraft (ej. iron_ingot)");
            return false;
        }
        return !o.targets.isEmpty();
    }

    // ---------------------------------------------------------------- premios

    private static final Set<String> ENGLISH_POTIONS = Set.of("healing", "strong_healing", "harming", "strong_harming", "regeneration",
            "strong_regeneration", "long_regeneration", "strength", "strong_strength", "long_strength", "swiftness", "strong_swiftness",
            "long_swiftness", "slowness", "long_slowness", "fire_resistance", "long_fire_resistance", "night_vision", "long_night_vision",
            "invisibility", "long_invisibility", "water_breathing", "long_water_breathing", "leaping", "strong_leaping", "long_leaping",
            "slow_falling", "long_slow_falling", "poison", "strong_poison", "long_poison", "weakness", "long_weakness", "luck",
            "turtle_master", "strong_turtle_master", "long_turtle_master", "wind_charged", "weaving", "oozing", "infested");
    private static final Set<String> ENGLISH_ENCHANTS = Set.of("sharpness", "smite", "bane_of_arthropods", "knockback", "fire_aspect",
            "looting", "sweeping_edge", "efficiency", "silk_touch", "unbreaking", "fortune", "power", "punch", "flame", "infinity",
            "luck_of_the_sea", "lure", "loyalty", "impaling", "riptide", "channeling", "multishot", "quick_charge", "piercing", "mending",
            "protection", "fire_protection", "feather_falling", "blast_protection", "projectile_protection", "respiration", "aqua_affinity",
            "thorns", "depth_strider", "frost_walker", "soul_speed", "swift_sneak", "density", "breach", "wind_burst", "lunge");

    private void rewards(String val, int ln, StoryDoc.Mission m, List<String> out, boolean allowXp) {
        for (String part : val.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            List<String> w = new ArrayList<>(Arrays.asList(Dictionary.norm(p).split(" ")));
            Integer n = number(w.get(0));
            int amount = 1;
            if (n != null) {
                amount = n;
                w.remove(0);
            } else if (w.size() > 1 && number(w.get(w.size() - 1)) != null && !w.get(0).equals("libro") && !w.get(0).startsWith("enchanted")) {
                amount = number(w.remove(w.size() - 1));
            }
            String rest = String.join(" ", w);
            String cur = Dictionary.norm(doc.currency);
            if (Set.of("xp", "experiencia", "exp", "puntos experiencia", "puntos de experiencia").contains(rest)) {
                if (allowXp) m.xp += amount;
                else error(ln, "Aquí no se puede dar experiencia");
                continue;
            }
            if (rest.equals(cur) || rest.equals("monedas") || rest.equals("moneda") || rest.equals("soles") || rest.equals("sol")
                    || (cur.endsWith("s") && rest.equals(cur.substring(0, cur.length() - 1)))) {
                if (allowXp) m.money += amount;
                else error(ln, "Aquí no se puede dar dinero");
                continue;
            }
            if (rest.startsWith("objeto ") || rest.startsWith("especial ")) {
                String id = customItem(rest.substring(rest.indexOf(' ') + 1));
                if (id == null) error(ln, "No existe el objeto especial '" + rest.substring(rest.indexOf(' ') + 1) + "'. Están en objetos.yml");
                else out.add("custom:" + id + " " + amount);
                continue;
            }
            String ci = customItem(rest);
            if (ci != null) {
                out.add("custom:" + ci + " " + amount);
                continue;
            }
            // también como en los comandos, en inglés: potion of healing, healing potion, enchanted book sharpness 3
            rest = rest.replaceFirst("^minecraft:", "");
            if (rest.matches("^(splash |lingering )?potions? (of )?.+") || rest.matches(".+ potions?$"))
                rest = "pocion " + rest.replaceFirst("^(splash |lingering )?potions? (of )?", "").replaceFirst(" potions?$", "");
            if (rest.matches("^enchanted[ _]book (of )?.+")) rest = "libro " + rest.replaceFirst("^enchanted[ _]book (of )?", "");
            if (rest.startsWith("pocion") || rest.startsWith("pociones")) {
                String kind = rest.replaceFirst("^pocion(es)?( de)?", "").trim();
                if (kind.isEmpty()) kind = "curacion";
                List<String> ids = dict.lookup("pociones", kind);
                if (ids == null && kind.matches("[a-z_ ]+") && ENGLISH_POTIONS.contains(kind.replace(' ', '_'))) ids = List.of(kind.replace(' ', '_'));
                if (ids == null) error(ln, "Poción desconocida '" + kind + "'. Ejemplos: curación, fuerza, velocidad, regeneración (o en inglés: healing, strength)");
                else out.add("pocion:" + ids.get(0) + " " + amount);
                continue;
            }
            if (rest.startsWith("runa ") || rest.startsWith("runas ")) {
                // "runa al azar" · "runa de robo de vida 5"
                String kind = rest.replaceFirst("^runas? ((de|al) )?", "").trim();
                String power = "";
                String[] ws = kind.split(" ");
                if (ws.length > 1 && ws[ws.length - 1].matches("\\d+")) {
                    power = ":" + ws[ws.length - 1];
                    kind = String.join(" ", Arrays.copyOf(ws, ws.length - 1));
                }
                String type = kind.equals("azar") ? "azar" : pe.kydium.eclipserpg.items.Powers.normType(kind.replace(' ', '_'));
                if (type == null) error(ln, "Runa desconocida '" + kind + "'. Ejemplos: runa al azar, runa de robo de vida 5, runa de fuego 3");
                else out.add("runa:" + type + power + " " + amount);
                continue;
            }
            if (rest.startsWith("libro ") && !rest.equals("libro")) {
                String[] ws = rest.substring(6).replaceFirst("^de ", "").trim().split(" ");
                int lvl = 1;
                String ench = rest.substring(6).trim();
                Integer last = number(ws[ws.length - 1]);
                if (last != null && ws.length > 1) {
                    lvl = last;
                    ench = String.join(" ", Arrays.copyOf(ws, ws.length - 1));
                }
                List<String> ids = dict.lookup("encantamientos", ench);
                if (ids == null && ENGLISH_ENCHANTS.contains(ench.replace(' ', '_'))) ids = List.of(ench.replace(' ', '_'));
                if (ids == null) error(ln, "Encantamiento desconocido '" + ench + "'. Ejemplos: filo, eficiencia, protección, irrompibilidad");
                else out.add("libro:" + ids.get(0) + ":" + lvl + " " + amount);
                continue;
            }
            List<String> ids = dict.lookup("objetos", rest);
            String id = null;
            if (ids != null) {
                for (String x : ids) if (!x.contains("*")) {
                    id = x;
                    break;
                }
                if (id == null) {
                    error(ln, "'" + rest + "' es un grupo; como premio di uno concreto (ej. 'roble' → oak_log)");
                    continue;
                }
            } else {
                String r = Dictionary.rawId(rest.replace(' ', '_'));
                if (r != null && cat.isItem(r)) id = r;
            }
            if (id == null) {
                String sug = dict.suggest("objetos", rest);
                error(ln, "No conozco el premio '" + part.trim() + "'" + (sug != null ? ". ¿Quisiste decir '" + sug + "'?" : ""));
                continue;
            }
            out.add(id + " " + amount);
        }
    }

    private String spawn(String s, int ln) {
        if (s.isEmpty()) return null;
        List<String> w = new ArrayList<>(Arrays.asList(Dictionary.norm(s).split(" ")));
        int n = 1;
        Integer x = number(w.get(0));
        if (x != null) {
            n = x;
            w.remove(0);
        }
        String mob = customMob(String.join(" ", w));
        if (mob == null) {
            error(ln, "No existe el enemigo '" + String.join(" ", w) + "' en mobs.yml (aparecen: usa enemigos personalizados)");
            return null;
        }
        return mob + ":" + n;
    }

    // ---------------------------------------------------------------- utilidades

    private String customMob(String phrase) {
        return custom(phrase, cat.customMobs());
    }

    private String customItem(String phrase) {
        return custom(phrase, cat.customItems());
    }

    private static String custom(String phrase, Map<String, String> map) {
        if (phrase == null || phrase.isBlank()) return null;
        String id = Dictionary.norm(phrase).replace(' ', '_');
        if (map.containsKey(id)) return id;
        String k = Dictionary.key(phrase);
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (Dictionary.key(e.getValue()).equals(k)) return e.getKey();
        }
        // plural simple
        String ks = k.replaceAll("(es|s)$", "");
        for (Map.Entry<String, String> e : map.entrySet()) {
            String v = Dictionary.key(e.getValue());
            if (v.equals(ks) || Dictionary.key(e.getKey().replace('_', ' ')).equals(ks)) return e.getKey();
        }
        return null;
    }

    private String itemId(String val, int ln, boolean single) {
        List<String> ids = dict.lookup("objetos", val);
        if (ids != null) {
            for (String x : ids) if (!x.contains("*")) return x;
        }
        String r = Dictionary.rawId(Dictionary.norm(val).replace(' ', '_'));
        if (r != null && cat.isItem(r)) return r;
        String sug = dict.suggest("objetos", val);
        error(ln, "No conozco el objeto '" + val + "'" + (sug != null ? ". ¿Quisiste decir '" + sug + "'?" : ""));
        return null;
    }

    private static final Set<String> SIDE_TYPES = Set.of("MATAR", "MOB", "TENER", "ENTREGAR", "FUNDIR", "MINAR", "PESCAR", "DOMESTICAR",
            "ENCANTAR", "HABLAR", "MESA", "MAZMORRA", "ESTRUCTURA", "DIMENSION", "FABRICAR", "COLOCAR", "DORMIR");

    private void finish() {
        for (StoryDoc.Page g : doc.intro) if (g.npc == null || !doc.npcs.containsKey(g.npc))
            error(0, "INTRO: no hay ningún NPC llamado '" + g.npc + "'");
        if (doc.sidesAfter != null && doc.missions.stream().noneMatch(m -> m.name.equalsIgnoreCase(doc.sidesAfter)))
            error(0, "ENCARGOS TRAS: no existe la misión '" + doc.sidesAfter + "'");
        for (StoryDoc.Mission m : doc.sides) {
            for (StoryDoc.Objective o : m.objectives) if (!SIDE_TYPES.contains(o.type))
                error(o.line, "Una SECUNDARIA no puede usar ese objetivo (" + o.type + "). Vale: matar, minar, tener, entregar, fundir, pescar, domesticar, encantar, hablar, mesa astral, mazmorra o estructura");
            if (m.objectives.isEmpty()) error(m.line, "La SECUNDARIA \"" + m.name + "\" no tiene objetivos");
            if (!m.spawns.isEmpty() || !m.choices.isEmpty() || m.riddle != null || m.boss) error(m.line, "Una SECUNDARIA no usa aparecen, elección, acertijo ni jefe");
        }
        List<StoryDoc.Mission> all = new ArrayList<>(doc.missions);
        all.addAll(doc.sides);
        // NPCs que dan misiones y a los que hay que hablar
        for (StoryDoc.Mission m : all) {
            if (m.npc == null && m.root != null) m.npc = m.root.npc;   // la etapa la da el mismo NPC si no dice otro
            if (m.root != null) m.stages = m.root.stages;
            if (m.npc == null) {
                error(m.line, "La misión \"" + m.name + "\" no dice quién la da. Añade:  npc: <nombre del NPC>");
            } else {
                String id = npcRef(m.npc);
                if (id == null) error(m.line, "La misión \"" + m.name + "\" la da '" + m.npc + "', pero no hay un NPC así." + npcHint(m.npc));
                else m.npc = id;
            }
            if (m.start.isEmpty() && m.root == null) warn(m.line, "La misión \"" + m.name + "\" no tiene diálogo ('dice:')");
            // conversaciones con otros NPCs
            if (!m.talks.isEmpty()) {
                Map<String, List<String>> fixed = new java.util.LinkedHashMap<>();
                for (Map.Entry<String, List<String>> e : m.talks.entrySet()) {
                    String ref = e.getKey().startsWith("?") ? e.getKey().substring(1) : e.getKey();
                    String id = npcRef(ref);
                    if (id == null) error(m.line, "conversa: no hay un NPC '" + ref + "'." + npcHint(ref));
                    else fixed.computeIfAbsent(id, k -> new ArrayList<>()).addAll(e.getValue());
                }
                m.talks.clear();
                m.talks.putAll(fixed);
            }
            if (m.city != null && !doc.cities.containsKey(m.city)) error(m.line, "No existe la ciudad '" + m.city + "'. Ciudades: " + doc.cities.keySet());
            if (m.boss && m.dungeon == 0 && m.objectives.stream().noneMatch(o -> o.type.equals("MOB") || o.type.equals("MATAR")))
                warn(m.line, "La misión de jefe \"" + m.name + "\" no tiene un objetivo para derrotar a un jefe");
            if (!doc.acts.containsKey(m.act)) doc.acts.put(m.act, "Acto " + m.act);
        }
        for (Map.Entry<StoryDoc.Objective, String> e : pendingTalk.entrySet()) {
            String id = npcRef(e.getValue());
            if (id == null) error(e.getKey().line, "No hay un NPC '" + e.getValue() + "' para hablar." + npcHint(e.getValue()));
            else e.getKey().targets.add(id);
        }
        for (StoryDoc.Npc n : doc.npcs.values()) {
            if (n.city != null && !doc.cities.containsKey(n.city))
                error(n.line, "El NPC '" + n.id + "' vive en la ciudad '" + n.city + "', que no existe. Ciudades: " + doc.cities.keySet());
            if (n.skin == null) {
                warn(n.line, "El NPC '" + n.id + "' no tiene skin: usaré una de aldeano");
                n.skin = cat.skins().contains("aldeano_1") ? "aldeano_1" : cat.skins().stream().findFirst().orElse(null);
            }
        }
        if (doc.missions.isEmpty()) error(0, "La historia no tiene ninguna MISIÓN");
        if (doc.npcs.isEmpty()) error(0, "La historia no tiene ningún NPC");
        problems.sort((a, b) -> Integer.compare(a.line(), b.line()));
    }

    private String cityRef(String ref) {
        String s = slug(ref);
        if (doc.cities.containsKey(s)) return s;
        String k = Dictionary.key(ref);
        for (StoryDoc.City c : doc.cities.values()) if (Dictionary.key(c.name).equals(k)) return c.id;
        return null;
    }

    private String npcRef(String ref) {
        String s = slug(ref);
        if (doc.npcs.containsKey(s)) return s;
        String k = Dictionary.key(ref);
        for (StoryDoc.Npc n : doc.npcs.values()) {
            if (Dictionary.key(n.name).equals(k)) return n.id;
        }
        for (StoryDoc.Npc n : doc.npcs.values()) {
            String nk = Dictionary.key(n.name);
            if (nk.contains(k) && k.length() >= 3) return n.id;
        }
        return null;
    }

    private String npcHint(String ref) {
        String best = closest(slug(ref), doc.npcs.keySet());
        return best != null ? " ¿Quisiste decir '" + best + "'?" : " NPCs: " + String.join(", ", doc.npcs.keySet());
    }

    private static String closest(String s, java.util.Collection<String> options) {
        String best = null;
        int bd = Integer.MAX_VALUE;
        for (String o : options) {
            int d = Dictionary.lev(s, o);
            if (d < bd) {
                bd = d;
                best = o;
            }
        }
        return best != null && bd <= Math.max(2, s.length() / 3) ? best : null;
    }

    private static Integer number(String w) {
        if (w.matches("\\d{1,6}")) return Integer.parseInt(w);
        return NUMBERS.get(w);
    }

    private int intVal(String v, int ln, int def) {
        Integer n = number(Dictionary.norm(v));
        if (n == null) {
            error(ln, "Aquí va un número (escribiste \"" + v + "\")");
            return def;
        }
        return n;
    }

    private static boolean bool(String v) {
        return Set.of("si", "yes", "true", "1", "verdadero").contains(Dictionary.norm(v));
    }

    public static String slug(String s) {
        return Dictionary.norm(s).replace(' ', '_').replaceAll("[^a-z0-9_]", "");
    }

    private static String after(String t) {
        int c = t.indexOf(':');
        return c < 0 ? "" : t.substring(c + 1).trim();
    }

    private static String capital(String s) {
        s = s.trim();
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String cut(String s) {
        return s.length() > 60 ? s.substring(0, 57) + "…" : s;
    }

    /** "5 min", "90 s", "2 minutos", "1:30" → segundos. */
    private static int seconds(String v) {
        String t = Dictionary.norm(v);
        try {
            if (t.matches("\\d+:\\d{1,2}")) {
                String[] a = t.split(":");
                return Integer.parseInt(a[0]) * 60 + Integer.parseInt(a[1]);
            }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(t);
            if (!m.find()) return 0;
            int n = Integer.parseInt(m.group(1));
            if (t.contains("hora")) return n * 3600;
            if (t.contains("min")) return n * 60;
            return n;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
