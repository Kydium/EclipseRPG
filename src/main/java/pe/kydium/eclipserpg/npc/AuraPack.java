package pe.kydium.eclipserpg.npc;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aura de las armas mejoradas, hecha en el paquete de recursos: a cada modelo de arma se le suma otro con un halo de luz
 * que calca su silueta y se mueve con ella. El halo solo se dibuja si el objeto lleva la marca 0 de custom_model_data,
 * y su color es el color 0 de ese mismo dato (los pone WeaponAura). No depende de Bukkit para poder probarlo aparte.
 */
public final class AuraPack {

    /** De dónde salen los modelos y texturas de los paquetes extra (null = no lo trae). Rutas sin "minecraft:". */
    public interface Source {
        JsonObject model(String path);

        BufferedImage texture(String path);

        /** Aspecto de armadura puesta (equipment/<nombre>.json). */
        JsonObject equipment(String name);
    }

    /** El halo sobresale 4 unidades por lado (el objeto mide 16) y su dibujo tiene 2 píxeles por unidad. */
    private static final int OUT = 4, PX = 2, SIDE = (16 + 2 * OUT) * PX;
    private static final double REACH = 7;   // píxeles que tarda en apagarse
    private static final String GLOW = "eclipse:item/aura/luz";
    /** Tridente en la mano: no es un modelo sino una figura del juego. Sus piezas (desde, hasta). */
    private static final double[][] TRIDENT = {{-0.5, 2, -0.5, 0.5, 27, 0.5}, {-1.5, 0, -0.5, 1.5, 2, 0.5}, {-2.5, -3, -0.5, -1.5, 1, 0.5},
            {-0.5, -4, -0.5, 0.5, 0, 0.5}, {1.5, -3, -0.5, 2.5, 1, 0.5}};

    private final JsonObject vanilla;
    private final Source source;
    /** Archivos que hay que meter en el paquete. */
    public final Map<String, byte[]> files = new LinkedHashMap<>();
    private final Map<String, String> halos = new HashMap<>();   // modelo → modelo del halo ("" = no se puede)
    private final Map<String, String> drawings = new HashMap<>();   // textura(s) → dibujo del halo
    private final Map<String, String> same = new HashMap<>();   // contenido del modelo → nombre (los adornos de armadura repiten el mismo)
    public int flat, solid, failed, worn;

    public AuraPack(JsonObject vanilla, Source source) {
        this.vanilla = vanilla;
        this.source = source;
    }

    /** Definición del juego para un arma sin tocar (null = no la conozco). */
    public JsonObject vanillaItem(String base) {
        JsonObject i = vanilla.getAsJsonObject("items");
        return i.has(base) ? i.getAsJsonObject(base).deepCopy() : null;
    }

    /** Copia de la definición con el halo sumado a cada modelo que use (estados del arco, de la ballesta, en la mano…). */
    public JsonElement with(JsonElement el) {
        if (el == null || el.isJsonPrimitive() || el.isJsonNull()) return el;
        if (el.isJsonArray()) {
            JsonArray a = new JsonArray();
            for (JsonElement x : el.getAsJsonArray()) a.add(with(x));
            return a;
        }
        JsonObject o = el.getAsJsonObject();
        String type = str(o, "type");
        String halo = null;
        if (type != null && short_(type).equals("model")) halo = halo(str(o, "model"));
        else if (type != null && short_(type).equals("special") && o.has("model") && o.get("model").isJsonObject()
                && "trident".equals(short_(String.valueOf(str(o.getAsJsonObject("model"), "type"))))) halo = trident(str(o, "base"));
        if (type != null && (short_(type).equals("model") || short_(type).equals("special"))) {
            if (halo == null || halo.isEmpty()) return o;
            JsonObject tint = new JsonObject();
            tint.addProperty("type", "minecraft:custom_model_data");
            tint.addProperty("index", 0);
            tint.addProperty("default", 0xFFFFFF);
            JsonArray tints = new JsonArray();
            tints.add(tint);
            JsonObject h = new JsonObject();
            h.addProperty("type", "minecraft:model");
            h.addProperty("model", halo);
            h.add("tints", tints);
            JsonObject none = new JsonObject();
            none.addProperty("type", "minecraft:empty");
            JsonObject cond = new JsonObject();
            cond.addProperty("type", "minecraft:condition");
            cond.addProperty("property", "minecraft:custom_model_data");
            cond.addProperty("index", 0);
            cond.add("on_true", h);
            cond.add("on_false", none);
            JsonArray both = new JsonArray();
            both.add(o);
            both.add(cond);
            JsonObject c = new JsonObject();
            c.addProperty("type", "minecraft:composite");
            c.add("models", both);
            return c;
        }
        JsonObject out = new JsonObject();
        for (Map.Entry<String, JsonElement> e : o.entrySet()) out.add(e.getKey(), with(e.getValue()));
        return out;
    }

    // ---------------------------------------------------------------- modelos

    /** Modelo con todo lo que hereda de sus padres. */
    private static final class Full {
        final JsonObject textures = new JsonObject(), display = new JsonObject();
        JsonArray elements;
        String light;
        boolean found;
    }

    private Full resolve(String id) {
        Full f = new Full();
        for (int depth = 0; id != null && depth < 12; depth++) {
            String p = path(id);
            JsonObject m = source.model(p);
            if (m == null && vanilla.getAsJsonObject("models").has(p)) m = vanilla.getAsJsonObject("models").getAsJsonObject(p);
            if (m == null) break;
            f.found = true;
            merge(f.textures, m, "textures");
            merge(f.display, m, "display");
            if (f.elements == null && m.has("elements") && m.get("elements").isJsonArray()) f.elements = m.getAsJsonArray("elements");
            if (f.light == null) f.light = str(m, "gui_light");
            id = str(m, "parent");
        }
        return f;
    }

    private static void merge(JsonObject to, JsonObject m, String key) {
        if (m.has(key) && m.get(key).isJsonObject()) for (Map.Entry<String, JsonElement> e : m.getAsJsonObject(key).entrySet())
            if (!to.has(e.getKey())) to.add(e.getKey(), e.getValue());
    }

    private String halo(String id) {
        if (id == null) return null;
        String p = path(id), known = halos.get(p);
        if (known != null) return known;
        String made = "";
        try {
            Full f = resolve(p);
            if (f.elements != null) {
                made = save(p, shell(f.elements), f, GLOW);
                solid++;
            } else if (f.found) {
                String d = drawing(f.textures);
                if (d != null) {
                    made = save(p, planes(), f, d);
                    flat++;
                }
            }
        } catch (RuntimeException | IOException ex) {
            made = "";   // modelo raro: el arma se queda sin halo, pero se ve
        }
        if (made.isEmpty()) failed++;
        halos.put(p, made);
        return made;
    }

    private String trident(String base) {
        if (base == null) return null;
        String p = path(base), known = halos.get(p);
        if (known != null) return known;
        JsonArray boxes = new JsonArray();
        for (double[] b : TRIDENT) boxes.add(box(b[0], b[1], b[2], b[3], b[4], b[5], null));
        String made = save(p, boxes, resolve(p), GLOW);
        halos.put(p, made);
        solid++;
        return made;
    }

    private String save(String path, JsonArray elements, Full f, String texture) {
        if (texture.equals(GLOW)) files.computeIfAbsent("assets/eclipse/textures/item/aura/luz.png", k -> plain());
        JsonObject tex = new JsonObject();
        tex.addProperty("halo", texture);
        tex.addProperty("particle", texture);
        JsonObject m = new JsonObject();
        m.addProperty("gui_light", f.light == null ? "front" : f.light);
        m.add("textures", tex);
        m.add("elements", elements);
        if (f.display.size() > 0) m.add("display", f.display);
        String body = m.toString(), twin = same.get(body);
        if (twin != null) return twin;
        String name = "item/aura/" + path.replaceAll("[^a-z0-9_./-]", "_");
        same.put(body, "eclipse:" + name);
        files.put("assets/eclipse/models/" + name + ".json", m.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return "eclipse:" + name;
    }

    /** Objeto plano: dos láminas de luz dentro de su grosor, así se ve por los dos lados y la hoja queda delante. */
    private static JsonArray planes() {
        JsonArray a = new JsonArray();
        for (double z : new double[]{7.75, 8.25}) {
            JsonObject faces = new JsonObject();
            faces.add("south", face(0, 0, 16, 16));
            faces.add("north", face(16, 0, 0, 16));
            JsonObject e = new JsonObject();
            e.add("from", vec(-OUT, -OUT, z));
            e.add("to", vec(16 + OUT, 16 + OUT, z));
            e.addProperty("shade", false);
            e.addProperty("light_emission", 15);
            e.add("faces", faces);
            a.add(e);
        }
        return a;
    }

    /** Objeto con volumen: cada pieza, un poco más grande y de luz. */
    private static JsonArray shell(JsonArray elements) {
        JsonArray a = new JsonArray();
        for (JsonElement x : elements) {
            JsonObject o = x.getAsJsonObject();
            JsonArray f = o.getAsJsonArray("from"), t = o.getAsJsonArray("to");
            a.add(box(f.get(0).getAsDouble(), f.get(1).getAsDouble(), f.get(2).getAsDouble(), t.get(0).getAsDouble(), t.get(1).getAsDouble(), t.get(2).getAsDouble(), o.get("rotation")));
        }
        return a;
    }

    private static JsonObject box(double x1, double y1, double z1, double x2, double y2, double z2, JsonElement rotation) {
        double g = 0.45;
        JsonObject faces = new JsonObject();
        for (String s : new String[]{"north", "east", "south", "west", "up", "down"}) faces.add(s, face(0, 0, 16, 16));
        JsonObject e = new JsonObject();
        e.add("from", vec(low(Math.min(x1, x2) - g), low(Math.min(y1, y2) - g), low(Math.min(z1, z2) - g)));
        e.add("to", vec(low(Math.max(x1, x2) + g), low(Math.max(y1, y2) + g), low(Math.max(z1, z2) + g)));
        if (rotation != null) e.add("rotation", rotation);
        e.addProperty("shade", false);
        e.addProperty("light_emission", 15);
        e.add("faces", faces);
        return e;
    }

    /** El juego no acepta piezas fuera de -16 a 32. */
    private static double low(double v) {
        return Math.round(Math.max(-16, Math.min(32, v)) * 1000) / 1000.0;
    }

    private static JsonObject face(double... uv) {
        JsonObject f = new JsonObject();
        f.add("uv", vec(uv));
        f.addProperty("texture", "#halo");
        f.addProperty("tintindex", 0);
        return f;
    }

    private static JsonArray vec(double... v) {
        JsonArray a = new JsonArray();
        for (double d : v) a.add(d == Math.rint(d) ? new JsonPrimitive((int) d) : new JsonPrimitive(d));
        return a;
    }

    // ---------------------------------------------------------------- dibujo

    /** Dibuja el halo de las capas de un objeto plano. Devuelve su textura, o null si no se conoce ninguna. */
    private String drawing(JsonObject textures) throws IOException {
        List<String> layers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String t = sprite(textures, "layer" + i, 0);
            // las capas que no conozco (adornos) no cambian la silueta
            if (t != null && (source.texture(path(t)) != null || vanilla.getAsJsonObject("siluetas").has(path(t)))) layers.add(path(t));
        }
        if (layers.isEmpty()) return null;
        String key = String.join("+", layers), known = drawings.get(key);
        if (known != null) return known;
        boolean[][] in = new boolean[SIDE][SIDE];
        boolean any = false;
        for (String l : layers) any |= stamp(in, l);
        if (!any) return null;
        String name = "item/aura/" + key.replaceAll("[^a-z0-9_./-]", "_");
        files.put("assets/eclipse/textures/" + name + ".png", glow(in));
        drawings.put(key, "eclipse:" + name);
        return "eclipse:" + name;
    }

    private static String sprite(JsonObject textures, String k, int depth) {
        JsonElement e = textures.get(k);
        if (e == null || depth > 6) return null;
        String s = e.isJsonObject() ? str(e.getAsJsonObject(), "sprite") : e.getAsString();
        return s != null && s.startsWith("#") ? sprite(textures, s.substring(1), depth + 1) : s;
    }

    /** Marca en el lienzo por dónde pasa la textura (si es animada, por donde pasa en algún cuadro). */
    private boolean stamp(boolean[][] in, String tex) {
        BufferedImage im = source.texture(tex);
        String[] rows = null;
        int n;
        if (im != null) n = im.getWidth();
        else {
            JsonObject s = vanilla.getAsJsonObject("siluetas");
            if (!s.has(tex)) return false;
            JsonArray r = s.getAsJsonArray(tex);
            n = r.size();
            rows = new String[n];
            for (int i = 0; i < n; i++) rows[i] = r.get(i).getAsString();
        }
        int size = 16 * PX, off = OUT * PX;
        boolean any = false;
        // se recorre el mayor de los dos tamaños para no perder detalles finos
        int steps = Math.max(n, size);
        for (int y = 0; y < steps; y++) for (int x = 0; x < steps; x++) {
            int sx = x * n / steps, sy = y * n / steps;
            boolean on = false;
            if (rows != null) on = rows[sy].charAt(sx) == '#';
            else for (int fr = 0; fr * n + sy < im.getHeight() && !on; fr++) on = (im.getRGB(sx, fr * n + sy) >>> 24) > 25;
            if (on) {
                in[off + y * size / steps][off + x * size / steps] = true;
                any = true;
            }
        }
        return any;
    }

    // ---------------------------------------------------------------- armadura puesta

    /** Nombres de los aspectos de armadura del juego. */
    public java.util.Set<String> vanillaEquipment() {
        return vanilla.getAsJsonObject("equipo").keySet();
    }

    /**
     * Armadura puesta: el juego la pinta pegada al cuerpo (sin halo ni luz propia), así que lleva el borde de color.
     * La capa es "teñible": solo sale si la pieza tiene color, y ese color es el del aura. Sin aura, nada cambia.
     * Devuelve el archivo nuevo o null si no hay nada que hacer.
     */
    public JsonObject equipment(String name) {
        JsonObject d = def(name);
        return d != null && layers(d, null) ? d : null;
    }

    /** El cuero ya usa el tinte para su propio color: el borde va con el color fijo. */
    public JsonObject leather(int rgb) {
        JsonObject d = def("leather");
        return d != null && layers(d, rgb) ? d : null;
    }

    private JsonObject def(String name) {
        JsonObject d = source.equipment(name);
        if (d == null && vanilla.getAsJsonObject("equipo").has(name)) d = vanilla.getAsJsonObject("equipo").getAsJsonObject(name);
        return d == null || !d.has("layers") ? null : d.deepCopy();
    }

    private boolean layers(JsonObject d, Integer rgb) {
        boolean any = false;
        for (String kind : new String[]{"humanoid", "humanoid_leggings"}) {
            JsonObject ls = d.getAsJsonObject("layers");
            if (!ls.has(kind) || ls.getAsJsonArray(kind).isEmpty()) continue;
            String t = str(ls.getAsJsonArray(kind).get(0).getAsJsonObject(), "texture");
            if (t == null) continue;
            String name = "aura/" + path(t).replaceAll("[^a-z0-9_./-]", "_") + (rgb == null ? "" : "_" + Integer.toHexString(rgb & 0xFFFFFF));
            String file = "assets/eclipse/textures/entity/equipment/" + kind + "/" + name + ".png";
            if (!files.containsKey(file)) {
                byte[] png;
                try {
                    png = rim("entity/equipment/" + kind + "/" + path(t), rgb == null ? 0xFFFFFF : rgb & 0xFFFFFF);
                } catch (IOException e) {
                    png = null;
                }
                if (png == null) continue;
                files.put(file, png);
                worn++;
            }
            JsonObject l = new JsonObject();
            l.addProperty("texture", "eclipse:" + name);
            if (rgb == null) l.add("dyeable", new JsonObject());
            ls.getAsJsonArray(kind).add(l);
            any = true;
        }
        return any;
    }

    /** Borde de la pieza: una línea entera y otra salteada por dentro, para que se desvanezca. */
    private byte[] rim(String tex, int rgb) throws IOException {
        BufferedImage im = source.texture(tex);
        JsonObject s = vanilla.getAsJsonObject("siluetas");
        if (im == null && !s.has(tex)) return null;
        JsonArray rows = im == null ? s.getAsJsonArray(tex) : null;
        int w = im != null ? im.getWidth() : rows.get(0).getAsString().length(), h = im != null ? im.getHeight() : rows.size(), u = Math.max(1, w / 64);
        boolean[][] on = new boolean[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++)
            on[y][x] = im != null ? (im.getRGB(x, y) >>> 24) > 25 : rows.get(y).getAsString().charAt(x) == '#';
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (!on[y][x]) continue;
            int near = 3 * u;
            for (int k = 1; k < near; k++) if (off(on, x + k, y) || off(on, x - k, y) || off(on, x, y + k) || off(on, x, y - k)) near = k;
            if (near <= u || near <= 2 * u && (x / u + y / u) % 2 == 0) out.setRGB(x, y, 0xFF000000 | rgb);
        }
        return png(out);
    }

    private static boolean off(boolean[][] on, int x, int y) {
        return y >= 0 && y < on.length && x >= 0 && x < on[0].length && !on[y][x];
    }

    private static byte[] glow(boolean[][] in) throws IOException {
        // distancia a la silueta en dos pasadas
        double[][] d = new double[SIDE][SIDE];
        double r2 = Math.sqrt(2);
        for (int y = 0; y < SIDE; y++) for (int x = 0; x < SIDE; x++) {
            double v = in[y][x] ? 0 : 1e6;
            if (y > 0) v = Math.min(v, d[y - 1][x] + 1);
            if (x > 0) v = Math.min(v, d[y][x - 1] + 1);
            if (y > 0 && x > 0) v = Math.min(v, d[y - 1][x - 1] + r2);
            if (y > 0 && x < SIDE - 1) v = Math.min(v, d[y - 1][x + 1] + r2);
            d[y][x] = v;
        }
        BufferedImage out = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_ARGB);
        for (int y = SIDE - 1; y >= 0; y--) for (int x = SIDE - 1; x >= 0; x--) {
            double v = d[y][x];
            if (y < SIDE - 1) v = Math.min(v, d[y + 1][x] + 1);
            if (x < SIDE - 1) v = Math.min(v, d[y][x + 1] + 1);
            if (y < SIDE - 1 && x < SIDE - 1) v = Math.min(v, d[y + 1][x + 1] + r2);
            if (y < SIDE - 1 && x > 0) v = Math.min(v, d[y + 1][x - 1] + r2);
            d[y][x] = v;
            double a = v >= REACH + 1 ? 0 : 0.78 * Math.pow(1 - Math.max(0, v - 1) / REACH, 1.5);
            int al = (int) Math.round(a * 15) * 17;   // pocos tonos: el archivo pesa menos
            if (al > 0) out.setRGB(x, y, al << 24 | 0xFFFFFF);
        }
        return png(out);
    }

    private static byte[] plain() {
        BufferedImage b = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) b.setRGB(x, y, 90 << 24 | 0xFFFFFF);
        try {
            return png(b);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static byte[] png(BufferedImage b) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(b, "png", o);
        return o.toByteArray();
    }

    // ---------------------------------------------------------------- utilidades

    static String path(String id) {
        return id.startsWith("minecraft:") ? id.substring(10) : id;
    }

    private static String short_(String type) {
        return type.substring(type.indexOf(':') + 1);
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
    }
}
