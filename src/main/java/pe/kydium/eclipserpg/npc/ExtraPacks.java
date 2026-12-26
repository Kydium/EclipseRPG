package pe.kydium.eclipserpg.npc;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import pe.kydium.eclipserpg.EclipseRPG;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Paquetes de texturas extra (por ejemplo "New Default+") que el dueño del servidor pone en
 * {@code plugins/AventuraMaker/paquetes/}. Se mandan a los jugadores tal cual, ANTES del paquete del plugin
 * (así las skins de NPCs, el HUD y los Corrompidos siguen ganando).
 * <p>
 * Además se lee qué modelos traen por nombre ("Hawkbrand", "Champion's Armor Chestplate"…) y qué aspectos de
 * armadura ({@code equipment}), para que los objetos de objetos.yml los usen con {@code textura:} y {@code aspecto:}
 * sin tener que ponerles ese nombre en inglés.
 */
public final class ExtraPacks {

    public record Pack(File file, String sha1, long size) {
        public String path() {
            return "/extra-" + sha1.substring(0, 12) + ".zip";
        }
    }

    /** Formato de paquete de recursos del cliente (Minecraft 26.x). */
    private static final int FORMAT = 82;

    private final EclipseRPG plugin;
    private final List<Pack> packs = new ArrayList<>();
    /** nombre en minúsculas → objeto base (netherite_sword) → modelo (JSON del "model" del caso). */
    private final Map<String, Map<String, JsonElement>> byName = new HashMap<>();
    /** id de aspecto de armadura (icons/minecraft_dungeons/archers_armor_1) */
    private final Set<String> equipment = new LinkedHashSet<>();
    /** Texturas de mobs que trae algún paquete (zombie/zombie.png…): el plugin no pone las suyas encima. */
    private final Set<String> entityTextures = new java.util.HashSet<>();
    /** Nombres originales (con mayúsculas) por objeto base, para elegir estilos al azar. */
    private final Map<String, List<String>> namesByBase = new HashMap<>();

    public ExtraPacks(EclipseRPG plugin) {
        this.plugin = plugin;
    }

    public File folder() {
        return new File(plugin.getDataFolder(), "paquetes");
    }

    public List<Pack> packs() {
        return packs;
    }

    public int models() {
        return byName.size();
    }

    public int looks() {
        return equipment.size();
    }

    /** Paquete que arma BetterModel con los modelos 3D (null = no hay). Va aparte: no trae estilos de objetos. */
    private Pack modelPack;

    public Pack modelPack() {
        return modelPack;
    }

    /** Todo lo que se manda a los jugadores antes del paquete del plugin. */
    public List<Pack> served() {
        List<Pack> all = new ArrayList<>();
        if (modelPack != null) all.add(modelPack);
        all.addAll(packs);
        return all;
    }

    /** Definición de cada objeto (iron_sword → items/iron_sword.json) que trae algún paquete; gana el último. */
    private final Map<String, JsonObject> itemDefs = new HashMap<>();
    /** "models/item/x.json" o "textures/item/x.png" → dónde está. */
    private final Map<String, Map.Entry<File, String>> assets = new HashMap<>();

    public JsonObject itemDef(String base) {
        JsonObject o = itemDefs.get(base);
        return o == null ? null : o.deepCopy();
    }

    /** Lector de modelos y texturas de los paquetes, para dibujar el aura. Hay que cerrarlo. */
    public final class Reader implements AuraPack.Source, AutoCloseable {
        private final Map<File, ZipFile> open = new HashMap<>();

        private byte[] read(String path) {
            Map.Entry<File, String> at = assets.get(path);
            if (at == null) return null;
            try {
                ZipFile z = open.get(at.getKey());
                if (z == null) open.put(at.getKey(), z = new ZipFile(at.getKey()));
                try (InputStream in = z.getInputStream(z.getEntry(at.getValue()))) {
                    return in.readAllBytes();
                }
            } catch (IOException e) {
                return null;
            }
        }

        @Override
        public JsonObject model(String path) {
            return json("models/" + path + ".json");
        }

        @Override
        public JsonObject equipment(String name) {
            return json("equipment/" + name + ".json");
        }

        private JsonObject json(String file) {
            byte[] b = read(file);
            try {
                return b == null ? null : JsonParser.parseString(new String(b, StandardCharsets.UTF_8).replace("\uFEFF", "")).getAsJsonObject();
            } catch (RuntimeException e) {
                return null;
            }
        }

        @Override
        public java.awt.image.BufferedImage texture(String path) {
            byte[] b = read("textures/" + path + ".png");
            try {
                return b == null ? null : javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(b));
            } catch (IOException e) {
                return null;
            }
        }

        @Override
        public void close() {
            for (ZipFile z : open.values()) try {
                z.close();
            } catch (IOException ignored) {
                // solo lectura
            }
            open.clear();
        }
    }

    /** Aspectos de armadura que traen los paquetes. */
    public Set<String> equipment() {
        return equipment;
    }

    public Reader reader() {
        return new Reader();
    }

    /** Cambia cuando cambian los paquetes. */
    public String signature() {
        StringBuilder b = new StringBuilder();
        for (Pack p : packs) b.append(p.sha1()).append(';');
        return b.toString();
    }

    public void scanModels() {
        modelPack = null;
        File f = plugin.bossModels() == null ? null : plugin.bossModels().pack();
        if (f == null) return;
        try {
            modelPack = new Pack(f, sha1(f), f.length());
        } catch (Exception e) {
            plugin.getLogger().warning("Modelos 3D: no se pudo leer " + f.getName() + ": " + e.getMessage());
        }
    }

    public void scan() {
        scanModels();
        packs.clear();
        byName.clear();
        equipment.clear();
        entityTextures.clear();
        namesByBase.clear();
        itemDefs.clear();
        assets.clear();
        File dir = folder();
        if (!dir.isDirectory()) {
            dir.mkdirs();
            try {
                Files.writeString(new File(dir, "LEEME.txt").toPath(), """
                        Pon aquí paquetes de texturas (.zip) para que todos los jugadores los reciban al entrar.
                        Se cargan por orden alfabético y el paquete del plugin va encima (NPCs, HUD, Corrompidos).
                        Si el paquete trae modelos con nombre (como New Default+), en objetos.yml puedes usar:
                          textura: "Hawkbrand"          (el nombre del modelo en el paquete)
                          aspecto: "champions_armor"    (cómo se ve la armadura puesta)
                        Usa /eclipse texturas para ver cuántos modelos y aspectos se encontraron.
                        Para que un paquete solo se use con UNA historia, ponlo en una carpeta con su id:
                          paquetes/eclipse/mobs-corrompidos.zip   (solo en Crónicas del Eclipse)
                        Consejo: quita la carpeta assets/minecraft/sounds del .zip si pesa mucho.
                        """, StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // sin instrucciones
            }
            return;
        }
        if (!plugin.getConfig().getBoolean("paquete-recursos.extra", true)) return;
        List<File> files = new ArrayList<>(zips(dir));
        // paquetes solo para una historia: paquetes/<id de la historia>/*.zip (van después, así ganan a los generales)
        if (plugin.story() != null) files.addAll(zips(new File(dir, plugin.story().id())));
        for (File f : files) {
            try {
                packs.add(new Pack(f, sha1(f), f.length()));
                index(f);
            } catch (Exception e) {
                plugin.getLogger().warning("Paquete extra " + f.getName() + ": " + e.getMessage());
            }
        }
        if (!packs.isEmpty())
            plugin.getLogger().info("Paquetes de texturas extra: " + packs.size() + " (" + byName.size() + " modelos con nombre, " + equipment.size() + " aspectos de armadura)");
    }

    private static List<File> zips(File dir) {
        File[] fs = dir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".zip"));
        if (fs == null) return List.of();
        java.util.Arrays.sort(fs);
        return java.util.Arrays.asList(fs);
    }

    private static String sha1(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (InputStream in = Files.newInputStream(f.toPath())) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    // ---------------------------------------------------------------- índice de modelos

    /** Lee items/*.json y equipment/ del paquete base y de sus capas para el formato actual (las de después ganan). */
    private void index(File f) throws IOException {
        try (ZipFile z = new ZipFile(f)) {
            List<String> roots = new ArrayList<>();
            roots.add("");
            ZipEntry mc = z.getEntry("pack.mcmeta");
            if (mc != null) {
                try (InputStream in = z.getInputStream(mc)) {
                    String txt = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("﻿", "");
                    JsonObject o = JsonParser.parseString(txt).getAsJsonObject();
                    if (o.has("overlays") && o.getAsJsonObject("overlays").has("entries"))
                        for (JsonElement en : o.getAsJsonObject("overlays").getAsJsonArray("entries")) {
                            JsonObject eo = en.getAsJsonObject();
                            if (applies(eo) && eo.has("directory")) roots.add(eo.get("directory").getAsString() + "/");
                        }
                }
            }
            Map<String, ZipEntry> items = new LinkedHashMap<>();
            for (String root : roots) {
                String ip = root + "assets/minecraft/items/", ep = root + "assets/minecraft/equipment/", tp = root + "assets/minecraft/textures/entity/";
                var en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String n = e.getName();
                    if (e.isDirectory()) continue;
                    String ap = root + "assets/minecraft/";
                    if (n.startsWith(ap + "models/item/") || n.startsWith(ap + "textures/item/")
                            || n.startsWith(ap + "equipment/") || n.startsWith(ap + "textures/entity/equipment/humanoid")) assets.put(n.substring(ap.length()), Map.entry(f, n));
                    if (n.startsWith(tp) && n.endsWith(".png") && !n.startsWith(tp + "equipment/")) {
                        entityTextures.add(n.substring(tp.length()));
                        continue;
                    }
                    if (!n.endsWith(".json")) continue;
                    if (n.startsWith(ip) && n.indexOf('/', ip.length()) < 0) items.put(n.substring(ip.length(), n.length() - 5), e);
                    else if (n.startsWith(ep)) equipment.add(n.substring(ep.length(), n.length() - 5));
                    else if (n.startsWith(tp) && n.endsWith(".png") && !n.startsWith(tp + "equipment/")) entityTextures.add(n.substring(tp.length()));
                }
            }
            for (Map.Entry<String, ZipEntry> e : items.entrySet()) {
                try (InputStream in = z.getInputStream(e.getValue()); var r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    JsonElement root = JsonParser.parseReader(r);
                    if (root.isJsonObject() && root.getAsJsonObject().has("model")) itemDefs.put(e.getKey(), root.getAsJsonObject());
                    walk(root, e.getKey());
                } catch (Exception ignored) {
                    // json roto: se salta
                }
            }
        }
    }

    private static boolean applies(JsonObject eo) {
        int min = 0, max = Integer.MAX_VALUE;
        if (eo.has("formats")) {
            JsonElement fm = eo.get("formats");
            if (fm.isJsonArray()) {
                min = fm.getAsJsonArray().get(0).getAsInt();
                max = fm.getAsJsonArray().get(1).getAsInt();
            } else if (fm.isJsonPrimitive()) min = max = fm.getAsInt();
            else if (fm.isJsonObject()) {
                min = fm.getAsJsonObject().get("min_inclusive").getAsInt();
                max = fm.getAsJsonObject().get("max_inclusive").getAsInt();
            }
        }
        if (eo.has("min_format")) min = first(eo.get("min_format"));
        if (eo.has("max_format")) max = first(eo.get("max_format"));
        return FORMAT >= min && FORMAT <= max;
    }

    private static int first(JsonElement e) {
        return e.isJsonArray() ? e.getAsJsonArray().get(0).getAsInt() : e.getAsInt();
    }

    private void walk(JsonElement el, String base) {
        if (el == null) return;
        if (el.isJsonArray()) {
            for (JsonElement x : el.getAsJsonArray()) walk(x, base);
            return;
        }
        if (!el.isJsonObject()) return;
        JsonObject o = el.getAsJsonObject();
        if ("minecraft:select".equals(str(o, "type")) && "minecraft:component".equals(str(o, "property"))
                && "minecraft:custom_name".equals(str(o, "component")) && o.has("cases")) {
            for (JsonElement c : o.getAsJsonArray("cases")) {
                if (!c.isJsonObject() || !c.getAsJsonObject().has("model")) continue;
                JsonElement when = c.getAsJsonObject().get("when");
                JsonElement model = c.getAsJsonObject().get("model");
                List<String> names = new ArrayList<>();
                if (when.isJsonPrimitive()) names.add(when.getAsString());
                else if (when.isJsonArray()) for (JsonElement w : (JsonArray) when) if (w.isJsonPrimitive()) names.add(w.getAsString());
                for (String n : names) {
                    Map<String, JsonElement> m = byName.computeIfAbsent(key(n), k -> new LinkedHashMap<>());
                    if (!m.containsKey(base)) namesByBase.computeIfAbsent(base, k -> new ArrayList<>()).add(n);
                    m.put(base, model);
                }
            }
        }
        for (Map.Entry<String, JsonElement> en : o.entrySet()) walk(en.getValue(), base);
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT).replace("’", "'").trim();
    }

    // ---------------------------------------------------------------- consultas

    /** Modelo para un objeto con {@code textura: <nombre>} (prefiere el del mismo tipo de objeto). */
    public JsonElement model(String name, String baseItem) {
        if (name == null) return null;
        Map<String, JsonElement> m = byName.get(key(name));
        if (m == null || m.isEmpty()) return null;
        JsonElement same = m.get(baseItem);
        return same != null ? same : m.values().iterator().next();
    }

    /** Nombres de modelos que contienen el texto (para /eclipse texturas buscar). */
    public List<String> search(String text, int max) {
        List<String> out = new ArrayList<>();
        String t = key(text);
        for (Map.Entry<String, Map<String, JsonElement>> e : byName.entrySet()) {
            if (!e.getKey().contains(t)) continue;
            out.add(e.getKey() + " §7(" + String.join(", ", e.getValue().keySet()) + ")");
            if (out.size() >= max) break;
        }
        return out;
    }

    /**
     * Aspecto de armadura: "champions_armor" → icons/minecraft_dungeons/champions_armor_1 (o _2 para grebas),
     * o el id exacto si existe.
     */
    public String look(String name, boolean leggings) {
        if (name == null || name.isBlank()) return null;
        String n = name.toLowerCase(Locale.ROOT).trim().replace(' ', '_').replace("'", "");
        if (n.startsWith("minecraft:")) n = n.substring(10);
        if (equipment.contains(n)) return n;
        String suffix = leggings ? "_2" : "_1";
        for (String e : equipment) if (e.endsWith("/" + n + suffix) || e.equals(n + suffix)) return e;
        for (String e : equipment) if (e.endsWith("/" + n)) return e;
        return null;
    }

    // ---------------------------------------------------------------- estilos al azar (novedades del día)

    public Set<String> entityTextures() {
        return entityTextures;
    }

    public Map<String, Map<String, JsonElement>> all() {
        return byName;
    }

    /** "Champion's Armor Chestplate" → "champion_s_armor_chestplate" */
    public static String slug(String name) {
        return key(name).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
    }

    /** Modelo de estilo para un objeto base: eclipse:v/<base>/<slug>. */
    public static String variantPath(String base, String name) {
        return "v/" + base + "/" + slug(name);
    }

    /** Nombres de estilos para este objeto (para armaduras, solo los de conjuntos que tienen aspecto puesto). */
    public List<String> namesFor(String base) {
        List<String> l = namesByBase.getOrDefault(base, List.of());
        String piece = base.endsWith("_helmet") ? " helmet" : base.endsWith("_chestplate") ? " chestplate" : base.endsWith("_leggings") ? " leggings"
                : base.endsWith("_boots") ? " boots" : null;
        if (piece == null) return l;
        List<String> out = new ArrayList<>();
        for (String n : l) {
            String k = key(n);
            if (!k.endsWith(piece)) continue;
            if (look(setOf(n), piece.equals(" leggings")) != null) out.add(n);
        }
        return out;
    }

    /** "Champion's Armor Chestplate" → "champions_armor" (el nombre del aspecto puesto). */
    public static String setOf(String pieceName) {
        String k = key(pieceName).replaceAll(" (helmet|chestplate|leggings|boots)$", "");
        return k.replace("'", "").replace(' ', '_');
    }
}
