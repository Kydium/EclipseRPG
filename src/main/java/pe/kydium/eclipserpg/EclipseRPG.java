package pe.kydium.eclipserpg;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pe.kydium.eclipserpg.commands.AdminCommand;
import pe.kydium.eclipserpg.commands.PlayerCommands;
import pe.kydium.eclipserpg.contracts.ContractManager;
import pe.kydium.eclipserpg.data.DataManager;
import pe.kydium.eclipserpg.dungeon.DungeonManager;
import pe.kydium.eclipserpg.dungeon.RuinManager;
import pe.kydium.eclipserpg.dungeon.VillageBuilder;
import pe.kydium.eclipserpg.npc.NpcEntities;
import pe.kydium.eclipserpg.items.ItemManager;
import pe.kydium.eclipserpg.menu.HotkeyMenu;
import pe.kydium.eclipserpg.menu.MenuListener;
import pe.kydium.eclipserpg.mobs.MobManager;
import pe.kydium.eclipserpg.npc.NpcManager;
import pe.kydium.eclipserpg.quests.QuestManager;
import pe.kydium.eclipserpg.rift.RiftManager;
import pe.kydium.eclipserpg.rpg.LevelManager;
import pe.kydium.eclipserpg.shop.ShopManager;
import pe.kydium.eclipserpg.util.Keys;

import java.io.File;

/** EclipseRPG — niveles, Soles, tiendas, Corrompidos, jefes y Grietas para "Crónicas del Eclipse". */
public final class EclipseRPG extends JavaPlugin {
    private DataManager data;
    private LevelManager levels;
    private ItemManager items;
    private MobManager mobs;
    private ShopManager shops;
    private pe.kydium.eclipserpg.items.MesaManager mesa;
    private pe.kydium.eclipserpg.world.NetherPosts netherPosts;
    private pe.kydium.eclipserpg.shop.Counter counter;
    private ContractManager contracts;
    private RiftManager rifts;
    private QuestManager quests;
    private NpcManager npcs;
    private DungeonManager dungeons;
    private RuinManager ruins;
    private VillageBuilder village;
    private NpcEntities npcEntities;
    private HotkeyMenu hotkeys;
    private pe.kydium.eclipserpg.dungeon.VillageGuard guard;
    private pe.kydium.eclipserpg.world.WorldManager world;
    private pe.kydium.eclipserpg.structure.StructureManager structures;
    private pe.kydium.eclipserpg.city.CityManager cities;
    private pe.kydium.eclipserpg.story.StoryManager story;
    private pe.kydium.eclipserpg.npc.ResourcePack resourcePack;
    private pe.kydium.eclipserpg.web.EditorApi editor;

    /** Zona segura de la aldea y las ciudades. */
    public pe.kydium.eclipserpg.dungeon.VillageGuard guard() {
        return guard;
    }

    /** Antes se llamaba EclipseRPG: mueve su carpeta (config, historias, jugadores) a la nueva. */
    @Override
    public void onLoad() {
        pe.kydium.eclipserpg.menu.HotkeyMenu.installEarly(this);
        File now = getDataFolder();
        File old = new File(now.getParentFile(), "EclipseRPG");
        if (!old.isDirectory() || new File(now, "config.yml").exists()) return;
        try {
            if (now.isDirectory()) {
                String[] left = now.list();
                if (left != null && left.length == 0) java.nio.file.Files.delete(now.toPath());
            }
            if (!now.exists()) {
                java.nio.file.Files.move(old.toPath(), now.toPath());
                getLogger().info("Se movió la carpeta plugins/EclipseRPG a plugins/AventuraMaker (el plugin ahora se llama Aventura Maker).");
            }
        } catch (java.io.IOException e) {
            getLogger().warning("No se pudo mover plugins/EclipseRPG a plugins/AventuraMaker: " + e.getMessage()
                    + ". Muévela a mano con el servidor apagado.");
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // v6.2: el nivel ya no tiene límite (0 = sin límite). Se migra una sola vez el 50 antiguo.
        if (!getConfig().getBoolean("niveles.migrado-sin-limite", false)) {
            if (getConfig().getInt("niveles.nivel-maximo", 0) == 50) getConfig().set("niveles.nivel-maximo", 0);
            getConfig().set("niveles.migrado-sin-limite", true);
            saveConfig();
        }
        Keys.init(this);
        checkNewWorld();
        story = new pe.kydium.eclipserpg.story.StoryManager(this);
        story.init();

        data = new DataManager(this);
        levels = new LevelManager(this);
        items = new ItemManager(this);
        mobs = new MobManager(this);
        shops = new ShopManager(this);
        mesa = new pe.kydium.eclipserpg.items.MesaManager(this);
        netherPosts = new pe.kydium.eclipserpg.world.NetherPosts(this);
        getServer().getPluginManager().registerEvents(netherPosts, this);
        counter = new pe.kydium.eclipserpg.shop.Counter(this);
        contracts = new ContractManager(this);
        rifts = new RiftManager(this);
        quests = new QuestManager(this);
        npcs = new NpcManager(this);
        dungeons = new DungeonManager(this);
        ruins = new RuinManager(this);
        ruins.load();
        village = new VillageBuilder(this);
        npcEntities = new NpcEntities(this);
        hotkeys = new HotkeyMenu(this);
        world = new pe.kydium.eclipserpg.world.WorldManager(this);
        structures = new pe.kydium.eclipserpg.structure.StructureManager(this);
        cities = new pe.kydium.eclipserpg.city.CityManager(this);
        specialBlocks = new pe.kydium.eclipserpg.blocks.SpecialBlocks(this);
        loadContent();

        var pm = Bukkit.getPluginManager();
        pm.registerEvents(new MenuListener(), this);
        pm.registerEvents(levels, this);
        pm.registerEvents(items, this);
        powers = new pe.kydium.eclipserpg.items.Powers(this);
        pm.registerEvents(powers, this);
        pm.registerEvents(new pe.kydium.eclipserpg.items.ToolPowers(this, powers), this);
        penetration = new pe.kydium.eclipserpg.items.Penetration(this);
        pm.registerEvents(penetration, this);
        worldEvents = new pe.kydium.eclipserpg.world.WorldEvents(this);
        pm.registerEvents(worldEvents, this);
        worldEvents.start();
        bossPhases = new pe.kydium.eclipserpg.mobs.BossPhases(this);
        pm.registerEvents(bossPhases, this);
        bossPhases.start();
        traits = new pe.kydium.eclipserpg.mobs.Traits(this);
        pm.registerEvents(traits, this);
        traits.start();
        armorSets = new pe.kydium.eclipserpg.items.ArmorSets(this);
        pm.registerEvents(armorSets, this);
        armorSets.start();
        raids();
        pm.registerEvents(mobs, this);
        pm.registerEvents(contracts, this);
        pm.registerEvents(rifts, this);
        pm.registerEvents(quests, this);
        pm.registerEvents(dungeons, this);
        pm.registerEvents(ruins, this);
        pm.registerEvents(village, this);
        pm.registerEvents(npcEntities, this);
        pm.registerEvents(npcEntities.combat(), this);
        pm.registerEvents(new pe.kydium.eclipserpg.npc.Deaths(this, npcEntities.combat()), this);
        pm.registerEvents(world, this);
        pm.registerEvents(structures, this);
        pe.kydium.eclipserpg.util.Icons.enabled = getConfig().getBoolean("paquete-recursos.activo", true)
                && getConfig().getBoolean("paquete-recursos.iconos", true);
        bossModels = new pe.kydium.eclipserpg.mobs.BossModels(this);
        bossModels.start();   // antes del paquete: así ya se sabe si hay modelos que mandar
        pm.registerEvents(bossModels, this);
        resourcePack = new pe.kydium.eclipserpg.npc.ResourcePack(this);
        resourcePack.start();
        pm.registerEvents(resourcePack, this);
        editor = new pe.kydium.eclipserpg.web.EditorApi(this);
        if (resourcePack.server() != null) {
            editor.register(resourcePack.server());
            getLogger().info("Editor visual: " + editor.url(null) + "  (o usa /historia editor dentro del juego)");
        }
        pm.registerEvents(hotkeys, this);
        hotkeys.installDatapack();
        hud = new pe.kydium.eclipserpg.menu.Hud(this);
        pm.registerEvents(hud, this);
        hud.start();
        backpacks = new pe.kydium.eclipserpg.items.Backpacks(this);
        pm.registerEvents(backpacks, this);
        pm.registerEvents(specialBlocks, this);
        guard = new pe.kydium.eclipserpg.dungeon.VillageGuard(this);
        pm.registerEvents(guard, this);
        waystones = new pe.kydium.eclipserpg.world.Waystones(this);
        pm.registerEvents(waystones, this);
        waystones.startTask();
        new pe.kydium.eclipserpg.menu.HealthTags(this).start();
        mobHealth = new pe.kydium.eclipserpg.mobs.MobHealth(this);
        pm.registerEvents(mobHealth, this);
        mobHealth.start();
        minimap = new pe.kydium.eclipserpg.menu.Minimap(this);
        try {
            minimap.init();
            pm.registerEvents(minimap, this);
            minimap.startDeathTask();
        } catch (RuntimeException ex) {
            getLogger().warning("Minimapa no disponible: " + ex.getMessage());
        }
        specialBlocks.start();
        PluginCommand bc = getCommand("bloque");
        if (bc != null) {
            bc.setExecutor(specialBlocks);
            bc.setTabCompleter(specialBlocks);
        }

        var storyCmd = new pe.kydium.eclipserpg.story.StoryCommand(this);
        PluginCommand hc = getCommand("historia");
        if (hc != null) {
            hc.setExecutor(storyCmd);
            hc.setTabCompleter(storyCmd);
        }
        pm.registerEvents(storyCmd, this);
        PluginCommand stc = getCommand("estructura");
        if (stc != null) {
            var sc = new pe.kydium.eclipserpg.structure.StructureCommand(this);
            stc.setExecutor(sc);
            stc.setTabCompleter(sc);
        }
        PluginCommand evc = getCommand("evento");
        if (evc != null) {
            var wc = new pe.kydium.eclipserpg.world.WorldCommand(this);
            evc.setExecutor(wc);
            evc.setTabCompleter(wc);
        }
        PlayerCommands pc = new PlayerCommands(this);
        for (String c : new String[]{"nivel", "soles", "pagar", "misiones", "mision", "guardian"}) bind(c, pc);
        AdminCommand ac = new AdminCommand(this);
        PluginCommand eclipse = getCommand("eclipse");
        if (eclipse != null) {
            eclipse.setExecutor(ac);
            eclipse.setTabCompleter(ac);
        }

        items.startHeldEffectTask();
        pe.kydium.eclipserpg.items.WeaponAura.start(this);
        mobs.startBarTask();
        mobs.startRegenTask();
        bossAbilities = new pe.kydium.eclipserpg.mobs.BossAbilities(this, mobs);
        bossAbilities.start();
        getServer().getPluginManager().registerEvents(new pe.kydium.eclipserpg.mobs.BossRules(this), this);
        rifts.startTask();
        dungeons.startTask();
        ruins.startTask();
        npcEntities.startTask();
        world.startTasks();
        structures.startTask();
        Bukkit.getScheduler().runTaskLater(this, village::autoGenerate, 100L);
        Bukkit.getScheduler().runTaskLater(this, npcEntities::refreshIfChanged, 60L);
        if (pe.kydium.eclipserpg.test.SmokeTest.enabled()) new pe.kydium.eclipserpg.test.SmokeTest(this).start();
        long autosave = getConfig().getLong("autoguardado-minutos", 5) * 60L * 20L;
        Bukkit.getScheduler().runTaskTimer(this, data::saveAll, autosave, autosave);

        for (Player p : Bukkit.getOnlinePlayers()) {
            data.get(p);
            levels.applyAll(p);
        }
        getLogger().info("Aventura Maker listo — historia: " + title());
        // si quedó el jar viejo (EclipseRPG) en la carpeta plugins, apagarlo para que no choquen
        Bukkit.getScheduler().runTask(this, () -> {
            var old = Bukkit.getPluginManager().getPlugin("EclipseRPG");
            if (old != null && old != this && old.isEnabled()) {
                Bukkit.getPluginManager().disablePlugin(old);
                getLogger().severe("Había una copia vieja del plugin (EclipseRPG). La apagué: borra EclipseRPG-1.0.0.jar de la carpeta plugins.");
            }
        });
    }

    @Override
    public void onDisable() {
        if (rifts != null) rifts.stopAll();
        if (mobHealth != null) mobHealth.restoreAll();
        if (world != null) for (String ev : new java.util.ArrayList<>(world.activeEvents())) world.stop(ev, false);
        if (mobs != null) mobs.cleanup();
        if (data != null) data.saveAll();
        if (ruins != null) ruins.save();
        if (npcEntities != null) npcEntities.cleanup();
        if (resourcePack != null) resourcePack.stop();
        if (counter != null) counter.clear();
        if (hud != null) hud.cleanup();
        if (backpacks != null) backpacks.closeAll();
        if (specialBlocks != null) specialBlocks.savePlaced();
    }

    /**
     * Si el mundo es nuevo (se borró la carpeta world), olvida la aldea, NPCs, mazmorras y ruinas
     * del mundo anterior para que todo se genere de nuevo, y reinicia el progreso de los jugadores.
     */
    private void checkNewWorld() {
        if (Bukkit.getWorlds().isEmpty()) return;
        String uid = Bukkit.getWorlds().get(0).getUID().toString();
        String prev = getConfig().getString("mundo-uid");
        if (uid.equals(prev)) return;
        boolean hadOld = prev != null || getConfig().getBoolean("aldea.generada", false);
        getConfig().set("mundo-uid", uid);
        if (hadOld) {
            getLogger().info("Mundo nuevo detectado: se reinicia la aldea, los NPCs, las mazmorras y las ruinas.");
            for (String k : new String[]{"campamento", "aldea.centro", "aldea.puestos", "aldea.mundo", "npc-entidades", "relleno-entidades", "npc-lugares", "npc-firma"}) {
                getConfig().set(k, null);
            }
            getConfig().set("aldea.generada", false);
            for (String f : new String[]{"datos-mazmorras.yml", "datos-ruinas.yml", "datos-estructuras.yml", "datos-aldea.json", "datos-viajes.yml", "datos-bloques.yml", "datos-nether.yml"}) {
                File file = new File(getDataFolder(), f);
                if (file.exists() && !file.delete()) getLogger().warning("No se pudo borrar " + f);
            }
            if (getConfig().getBoolean("reiniciar-progreso-con-mundo-nuevo", true)) {
                File[] players = new File(getDataFolder(), "jugadores").listFiles((d, n) -> n.endsWith(".yml"));
                if (players != null) for (File f : players) if (!f.delete()) getLogger().warning("No se pudo borrar " + f.getName());
                getLogger().info("Progreso de los jugadores reiniciado (mundo nuevo).");
            } else forgetPlaces(new File(getDataFolder(), "jugadores"));
        }
        saveConfig();
    }

    /** Los jugadores conservan su progreso, pero no los sitios del mundo viejo (tesoro enterrado, guarida…). Se eligen otros. */
    public static int forgetPlaces(File dir) {
        int n = 0;
        File[] players = dir.listFiles((d, x) -> x.endsWith(".yml"));
        if (players != null) for (File f : players) {
            var y = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(f);
            java.util.List<String> keys = new java.util.ArrayList<>(java.util.List.of("historia.marcas"));
            var others = y.getConfigurationSection("historias");   // el avance guardado de las otras historias
            if (others != null) for (String h : others.getKeys(false)) keys.add("historias." + h + ".marcas");
            boolean changed = false;
            for (String k : keys) {
                java.util.List<String> fl = new java.util.ArrayList<>(y.getStringList(k));
                if (!fl.removeIf(x -> x.startsWith("tesoro:") || x.startsWith("lugar:") || x.startsWith("plazo:") || x.startsWith("campamento:"))) continue;
                y.set(k, fl);
                changed = true;
            }
            if (!changed) continue;
            try {
                y.save(f);
                n++;
            } catch (java.io.IOException e) {
                org.bukkit.Bukkit.getLogger().warning("[AventuraMaker] No se pudo limpiar " + f.getName() + ": " + e.getMessage());
            }
        }
        return n;
    }

    private void bind(String name, PlayerCommands pc) {
        PluginCommand c = getCommand(name);
        if (c != null) {
            c.setExecutor(pc);
            c.setTabCompleter(pc);
        }
    }

    private void loadContent() {
        items.load();
        mobs.load();
        shops.load();
        mesa.load();
        contracts.load();
        dungeons.load();
        world.load();
        structures.load();
        if (specialBlocks != null) {
            if (specialBlocks.placedCount() > 0) specialBlocks.savePlaced();
            specialBlocks.load();
        }
        ruins.reloadSettings();
        var r = story.read();
        story.apply(r);
        quests.load(story.doc());
        npcs.load(story.doc());
        cities.load(story.doc());
        npcEntities.load();
        logStory(r);
    }

    private void logStory(pe.kydium.eclipserpg.story.StoryParser.Result r) {
        getLogger().info("Historia \"" + r.doc().title + "\" (" + story.id() + "): " + r.doc().missions.size() + " misiones, "
                + r.doc().npcs.size() + " NPCs, " + r.errors() + " errores, " + (r.problems().size() - r.errors()) + " avisos");
        int shown = 0;
        for (var pr : r.problems()) {
            if (!pr.error()) continue;
            if (shown++ >= 15) {
                getLogger().warning("…y más. Mira historias/" + story.id() + "/errores.txt");
                break;
            }
            getLogger().warning(pr.toString());
        }
    }

    /**
     * Vuelve a leer la historia. Si tiene errores no la aplica (sigue la anterior) salvo que force sea true.
     * Devuelve el resultado para mostrarlo al jugador.
     */
    public pe.kydium.eclipserpg.story.StoryParser.Result reloadStory(boolean force) {
        reloadConfig();
        items.load();
        mobs.load();
        shops.load();
        mesa.load();
        contracts.load();
        dungeons.load();
        world.load();
        structures.load();
        npcEntities.combat().load();
        ruins.reloadSettings();
        var r = story.read();
        if (r.errors() > 0 && !force) {
            // guardar el informe pero seguir con la historia que ya funcionaba
            story.reportOnly(r);
            return r;
        }
        story.apply(r);
        quests.load(story.doc());
        npcs.load(story.doc());
        cities.load(story.doc());
        npcEntities.placeStoryNpcs();
        saveConfig();
        logStory(r);
        if (bossModels != null) bossModels.sync();   // los modelos de esta historia
        if (resourcePack != null) {
            String before = resourcePack.sha1() + resourcePack.extras().packs();
            resourcePack.extras().scan();   // cada historia puede traer sus propios paquetes (paquetes/<historia>/)
            resourcePack.rebuild();
            if (!before.equals(resourcePack.sha1() + resourcePack.extras().packs())) for (Player p : Bukkit.getOnlinePlayers()) resourcePack.send(p);
        }
        return r;
    }

    public void reloadAll() {
        reloadConfig();
        loadContent();
        for (Player p : Bukkit.getOnlinePlayers()) levels.applyAll(p);
    }

    public DataManager data() { return data; }
    public LevelManager levels() { return levels; }
    public ItemManager items() { return items; }
    public MobManager mobs() { return mobs; }
    public ShopManager shops() { return shops; }
    public pe.kydium.eclipserpg.items.MesaManager mesa() { return mesa; }
    public pe.kydium.eclipserpg.world.NetherPosts netherPosts() { return netherPosts; }
    public ContractManager contracts() { return contracts; }
    public RiftManager rifts() { return rifts; }
    public QuestManager quests() { return quests; }
    public NpcManager npcs() { return npcs; }
    public DungeonManager dungeons() { return dungeons; }
    public RuinManager ruins() { return ruins; }
    public VillageBuilder village() { return village; }
    public NpcEntities npcEntities() { return npcEntities; }
    public HotkeyMenu hotkeys() { return hotkeys; }
    public pe.kydium.eclipserpg.menu.Hud hud() { return hud; }
    public pe.kydium.eclipserpg.items.Backpacks backpacks() { return backpacks; }
    private pe.kydium.eclipserpg.menu.Hud hud;
    private pe.kydium.eclipserpg.world.Waystones waystones;
    private pe.kydium.eclipserpg.mobs.MobHealth mobHealth;
    private pe.kydium.eclipserpg.items.Powers powers;
    public pe.kydium.eclipserpg.items.Powers powers() { return powers; }

    private pe.kydium.eclipserpg.items.Penetration penetration;
    private pe.kydium.eclipserpg.items.ArmorSets armorSets;
    private pe.kydium.eclipserpg.mobs.Traits traits;
    private pe.kydium.eclipserpg.mobs.BossPhases bossPhases;
    private pe.kydium.eclipserpg.world.WorldEvents worldEvents;

    public pe.kydium.eclipserpg.world.WorldEvents worldEvents() { return worldEvents; }

    public pe.kydium.eclipserpg.mobs.BossPhases bossPhases() { return bossPhases; }

    private pe.kydium.eclipserpg.mobs.BossModels bossModels;

    /** Modelos 3D de los enemigos (con BetterModel, opcional). */
    public pe.kydium.eclipserpg.mobs.BossModels bossModels() { return bossModels; }

    public pe.kydium.eclipserpg.mobs.Traits traits() { return traits; }

    public pe.kydium.eclipserpg.items.ArmorSets armorSets() { return armorSets; }

    public pe.kydium.eclipserpg.items.Penetration penetration() { return penetration; }

    private pe.kydium.eclipserpg.mobs.Raids raids;

    public pe.kydium.eclipserpg.mobs.Raids raids() {
        if (raids == null) raids = new pe.kydium.eclipserpg.mobs.Raids(this);
        return raids;
    }
    private pe.kydium.eclipserpg.mobs.BossAbilities bossAbilities;
    public pe.kydium.eclipserpg.mobs.BossAbilities bossAbilities() { return bossAbilities; }
    public pe.kydium.eclipserpg.mobs.MobHealth mobHealth() { return mobHealth; }
    public pe.kydium.eclipserpg.world.Waystones waystones() { return waystones; }
    private pe.kydium.eclipserpg.menu.Minimap minimap;
    public pe.kydium.eclipserpg.menu.Minimap minimap() { return minimap; }
    private pe.kydium.eclipserpg.blocks.SpecialBlocks specialBlocks;
    public pe.kydium.eclipserpg.blocks.SpecialBlocks specialBlocks() { return specialBlocks; }
    private pe.kydium.eclipserpg.items.Backpacks backpacks;
    public pe.kydium.eclipserpg.world.WorldManager world() { return world; }
    public pe.kydium.eclipserpg.structure.StructureManager structures() { return structures; }
    public pe.kydium.eclipserpg.city.CityManager cities() { return cities; }
    public pe.kydium.eclipserpg.story.StoryManager story() { return story; }

    /** Nombre de la historia y de su aldea (para los textos del juego). */
    public String title() { return story == null ? "EclipseRPG" : story.doc().title; }

    public String villageName() { return story == null ? "la Aldea" : story.doc().village; }
    public pe.kydium.eclipserpg.npc.ResourcePack resourcePack() { return resourcePack; }
    public pe.kydium.eclipserpg.web.EditorApi editor() { return editor; }
}
