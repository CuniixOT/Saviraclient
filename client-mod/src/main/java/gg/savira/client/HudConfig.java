package gg.savira.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public final class HudConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("Savira");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("savira.json");
    public boolean fps = true;
    public boolean cps = true;
    public boolean keystrokes = true;
    public boolean coordinates = false;
    public boolean ping = true;
    public boolean armor = true;
    public boolean potions = true;
    public boolean sprint = true;
    public boolean zoom = false;
    public boolean ram = true;
    public float scale = 1.0f;
    public boolean snap = true;
    /** RGB accent written by the launcher; keeps the in-game menu in the launcher's color. */
    public int accent = 0x5CCF95;
    /** Replace the vanilla title screen with Savira's main menu. */
    public boolean customTitleScreen = true;
    /** Written by the launcher: wear config/savira-cape.png as this player's cape. */
    public boolean customCape = false;
    /** Main menu panorama: "current" (this version) or the id of an earlier update's panorama. */
    public String menuBackground = "current";
    /** Written by the launcher: folder with the panoramas it downloaded from Mojang. */
    public String panoramaDir = "";
    /** Icon module: the Savira icon in front of the name in the nametag and tab list. */
    public boolean icon = true;
    public String iconType = "default";
    public boolean iconNametag = true, iconTablist = true, iconSpace = true;
    /** Nametag module: own nametag in third person (F5), text shadow, no background box. */
    /** Savira's own interface sounds in the menus (headphones button next to the search). */
    public boolean uiSounds = true;
    /** Right-Shift menu in the dark look instead of the light frosted one (sun/moon button). */
    public boolean menuDark = false;
    /** Right-Shift menu: accent by name (see DesignTheme), "" for the launcher's; animations; blurred game behind it. */
    public String menuAccent = "";
    public boolean menuAnimations = true, menuBlur = true;
    /** Main menu: the quick join list unfolded. */
    public boolean quickJoinOpen = true;
    /** Saved mod setups: which modules are on, their look and their place on the HUD. */
    public java.util.List<Profile> profiles;
    public int activeProfile;

    public static final class Profile {
        public String name;
        public Map<String, Boolean> modules = new HashMap<>();
        public Map<String, Style> styles = new HashMap<>();
        public Map<String, Placement> layout = new HashMap<>();
        public Profile(String name) { this.name = name; }
    }

    /** The profiles, with "Standard" holding the current setup when there are none yet. */
    public java.util.List<Profile> profiles() {
        if (profiles == null) profiles = new java.util.ArrayList<>();
        profiles.removeIf(p -> p == null || p.name == null || p.name.isBlank());
        if (profiles.isEmpty()) { profiles.add(capture("Standard")); activeProfile = 0; }
        activeProfile = Math.clamp(activeProfile, 0, profiles.size() - 1);
        return profiles;
    }
    /** The current setup as a profile. Styles and places are copied through JSON, so they stay apart. */
    public Profile capture(String name) {
        Profile p = new Profile(name);
        for (HudModule m : HudModule.values()) p.modules.put(m.name(), m.enabled());
        p.styles = copy(styles, new com.google.gson.reflect.TypeToken<Map<String, Style>>() {});
        p.layout = copy(layout, new com.google.gson.reflect.TypeToken<Map<String, Placement>>() {});
        return p;
    }
    /** Switches the modules, looks and places to those of the profile. */
    public void apply(Profile p) {
        for (HudModule m : HudModule.values()) {
            Boolean on = p.modules == null ? null : p.modules.get(m.name());
            if (on != null && on != m.enabled()) m.toggle();
        }
        styles = copy(p.styles, new com.google.gson.reflect.TypeToken<Map<String, Style>>() {});
        layout = copy(p.layout, new com.google.gson.reflect.TypeToken<Map<String, Placement>>() {});
    }
    private static <T> T copy(T value, com.google.gson.reflect.TypeToken<T> type) {
        T result = GSON.fromJson(GSON.toJson(value), type.getType());
        return result != null ? result : GSON.fromJson("{}", type.getType());
    }
    /** A profile as text for the clipboard, and back; null when the text is no profile. */
    public static String export(Profile p) { return GSON.toJson(p); }
    public static Profile parseProfile(String text) {
        try {
            Profile p = GSON.fromJson(text, Profile.class);
            if (p == null || p.name == null || p.name.isBlank() || p.modules == null) return null;
            p.name = p.name.strip().substring(0, Math.min(24, p.name.strip().length()));
            if (p.styles == null) p.styles = new HashMap<>();
            if (p.layout == null) p.layout = new HashMap<>();
            return p;
        } catch (RuntimeException e) { return null; }
    }
    /** Light Level module: marks where monsters can spawn around the player. */
    public boolean lightLevel = false, lightOnlySpawnable = false;
    public int lightRange = 16;
    public String lightMode = "NUMBER";
    public float lightTextSize = 1f, lightAlpha = .4f;
    public int lightColorSpawnable = 0xFF2828, lightColorNight = 0xE8B400, lightColorSafe = 0x2BE02B;
    public boolean nametag = true, nametagF5 = true, nametagShadow = false, nametagNoBackground = false;
    /** Emotes: camera to third person while emoting, items hidden, sounds, whose emotes show. */
    public boolean emotes = true;
    public boolean emoteAutoSwitch = true, emoteImmersive = true, emoteSounds = true, emoteFirstPerson = true;
    public int emoteSoundLimit = 6, emoteAudioRange = 16;
    public String emoteVisibility = "ALL";
    /** Emote wheel: 8 slots on each of 5 pages, emote ids; "" is an empty slot. Null until first use. */
    public java.util.List<String> emoteSlots;
    /** Discord invite written by the launcher; only discord.gg / discord.com links are used. */
    public String discordUrl = "";
    /** Launcher version for the main menu footer; the jar keeps its own fixed version. */
    public String launcherVersion = "";
    /** Savira Coins and unopened cases (with keys) from the launcher, for the main menu. */
    public int coins, caseCount;
    /** Richtungs-HUD: compass bar width (px) and field of view (degrees), intercardinals, ticks, faded edges. */
    public boolean direction = false;
    public int directionWidth = 200, directionFov = 120;
    public boolean directionInter = true, directionTicks = true, directionFade = true;
    /** Waypoints, each in the world (server or singleplayer save) and dimension where it was set. */
    public java.util.List<Waypoint> waypoints = new ArrayList<>();

    public static final class Waypoint {
        public String name = "Wegpunkt", world = "", dimension = "minecraft:overworld";
        public int x, y, z, color = 0xF2C94C;
        public boolean visible = true;
    }
    public java.util.List<Waypoint> waypoints() {
        if (waypoints == null) waypoints = new ArrayList<>();
        waypoints.removeIf(w -> w == null);
        return waypoints;
    }
    public Map<String, Placement> layout = new HashMap<>();
    /** Per-module look: background style, colours, corners and text template. */
    public Map<String, Style> styles = new HashMap<>();

    public static final class Style {
        public String background = HudBackground.DARK_PANEL.name();
        public int backgroundColor = 0xB4101318;
        public int radius = 3;
        public int textColor = 0xFFEEF1F4;
        public boolean textShadow = true;
        /** Text template for text modules; null means the module's default. */
        public String text;
    }

    public Style style(HudModule module) {
        if (styles == null) styles = new HashMap<>();
        Style s = styles.computeIfAbsent(module.name(), key -> new Style());
        s.background = HudBackground.parse(s.background).name();
        s.radius = Math.clamp(s.radius, 0, 8);
        if ((s.backgroundColor >>> 24) < 0x10) s.backgroundColor = (s.backgroundColor & 0xFFFFFF) | 0x10000000;
        s.textColor |= 0xFF000000;
        if (s.text != null && (s.text.isBlank() || s.text.length() > 48)) s.text = null;
        return s;
    }

    public static final class Placement {
        public float x, y, size = 1f;
        public Placement(float x, float y) { this.x = x; this.y = y; }
    }

    public Placement placement(HudModule module) {
        if (layout == null) layout = new HashMap<>();
        Placement p = layout.computeIfAbsent(module.name(), key -> new Placement(module.x, module.y));
        if (!Float.isFinite(p.x)) p.x = module.x;
        if (!Float.isFinite(p.y)) p.y = module.y;
        if (!Float.isFinite(p.size)) p.size = 1f;
        p.x = Math.clamp(p.x, 0f, 1f);
        p.y = Math.clamp(p.y, 0f, 1f);
        p.size = Math.clamp(p.size, .5f, 2f);
        return p;
    }

    public static HudConfig load() {
        if (Files.exists(FILE)) {
            try {
                HudConfig config = GSON.fromJson(Files.readString(FILE), HudConfig.class);
                if (config != null) {
                    if (config.scale != .75f && config.scale != 1f && config.scale != 1.25f && config.scale != 1.5f) config.scale = 1f;
                    config.accent &= 0xFFFFFF;
                    config.coins = Math.max(0, config.coins); config.caseCount = Math.max(0, config.caseCount);
                    return config;
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("HUD-Konfiguration konnte nicht geladen werden; verwende Standardwerte.", e);
            }
        }
        return new HudConfig();
    }

    public boolean save() {
        try {
            Files.createDirectories(FILE.getParent());
            Path temp = FILE.resolveSibling("savira.json.tmp");
            Files.writeString(temp, GSON.toJson(this));
            Files.move(temp, FILE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            LOGGER.error("HUD-Konfiguration konnte nicht gespeichert werden.", e);
            return false;
        }
    }
}
