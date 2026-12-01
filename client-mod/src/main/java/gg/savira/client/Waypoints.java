package gg.savira.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;

import java.util.List;
import java.util.Locale;

/** Waypoints of the mod menu: set at the player, kept per world (server or save) and dimension. */
public final class Waypoints {
    private Waypoints() {}

    /** The colours a waypoint cycles through, as in the design. */
    public static final int[] COLORS = {0xFFFFFF, 0xFF5A5F, 0x4F8CFF, 0xD4F45C, 0xF2C94C, 0xB48CFF, 0x5FD38A};

    /** The world the player is in: the singleplayer save or the server address; "" without a world. */
    public static String worldKey() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return "";
        if (mc.isIntegratedServerRunning() && mc.getServer() != null) return "sp:" + mc.getServer().getSaveProperties().getLevelName();
        ServerInfo server = mc.getCurrentServerEntry();
        return server != null ? "mp:" + server.address.toLowerCase(Locale.ROOT) : "";
    }
    public static String dimension() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc.world == null ? "" : mc.world.getRegistryKey().getValue().toString();
    }
    public static String dimensionLabel(String id) {
        return switch (id) {
            case "minecraft:overworld" -> "Oberwelt";
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "End";
            default -> id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
        };
    }

    /** The waypoints of this world; all of them on the title screen. */
    public static List<HudConfig.Waypoint> listed() {
        String world = worldKey();
        List<HudConfig.Waypoint> all = SaviraClient.config.waypoints();
        return MinecraftClient.getInstance().world == null ? all : all.stream().filter(w -> world.equals(w.world)).toList();
    }
    /** Visible waypoints in the player's world and dimension, for the compass. */
    public static List<HudConfig.Waypoint> shown() {
        String world = worldKey(), dim = dimension();
        return SaviraClient.config.waypoints().stream().filter(w -> w.visible && world.equals(w.world) && dim.equals(w.dimension)).toList();
    }

    /** A new waypoint where the player stands; null without a player. */
    public static HudConfig.Waypoint add() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return null;
        HudConfig cfg = SaviraClient.config;
        HudConfig.Waypoint w = new HudConfig.Waypoint();
        w.name = "Wegpunkt " + (listed().size() + 1);
        w.world = worldKey(); w.dimension = dimension();
        w.x = mc.player.getBlockX(); w.y = mc.player.getBlockY(); w.z = mc.player.getBlockZ();
        w.color = COLORS[(cfg.waypoints().size() + 4) % COLORS.length];
        cfg.waypoints().add(0, w);
        return w;
    }

    /** Distance in blocks, or -1 when the player is elsewhere. */
    public static int distance(HudConfig.Waypoint w) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || !w.world.equals(worldKey()) || !w.dimension.equals(dimension())) return -1;
        return (int) Math.round(Math.hypot(w.x + .5 - mc.player.getX(), w.z + .5 - mc.player.getZ()));
    }
}
