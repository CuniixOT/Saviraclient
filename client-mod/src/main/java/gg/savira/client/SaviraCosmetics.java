package gg.savira.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRendererRegistrationCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.DiffuseLighting;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.feature.FeatureRendererContext;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Cosmetics from the Savira shop: Blockbench "Java Block/Item" models (assets/savira/cosmetics/
 * <id>.json, textures in textures/cosmetics/), drawn on the back or the head of every player who
 * wears them. Catalog, owned items, coins and what everyone wears come from the Savira server.
 */
public final class SaviraCosmetics {
    private static final Logger LOGGER = LoggerFactory.getLogger("Savira");

    public record Item(String id, String name, String slot, String rarity, int price, boolean featured, int oldPrice, int discount) {}
    /** A running sale from the server (name, end in ms), or null. */
    public record Sale(String name, long endsAt) {}

    private static final List<Item> items = new ArrayList<>();
    private static final Set<String> owned = new HashSet<>();
    private static final Map<String, String> equipped = new HashMap<>();
    private static final Map<UUID, Map<String, String>> worn = new HashMap<>();
    private static int coins;
    private static Sale sale;
    private static final Set<String> wish = new HashSet<>();
    private static final java.nio.file.Path WISH = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("savira-wishlist.json");
    private static boolean loaded, loading;
    private static String error = "";
    private static int tick;
    /** While the shop draws its preview: what the own player wears there instead (slot → id). */
    private static Map<String, String> preview;
    private static final Map<String, Model> MODELS = new HashMap<>();

    private SaviraCosmetics() {}

    public static void init() {
        try { for (JsonElement e : JsonParser.parseString(java.nio.file.Files.readString(WISH)).getAsJsonArray()) wish.add(e.getAsString()); } catch (Exception ignored) { }
        LivingEntityFeatureRendererRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
            if (renderer instanceof PlayerEntityRenderer player) helper.register(new Layer(player));
        });
        // Every 10 s: what the players around wear.
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.world == null || ++tick % 200 != 5 || !SaviraApi.available()) return;
            StringBuilder ids = new StringBuilder();
            int n = 0;
            for (PlayerEntity p : client.world.getPlayers()) {
                if (p == client.player || n++ >= 150) continue;
                ids.append(ids.isEmpty() ? "" : ",").append(p.getUuid().toString().replace("-", ""));
            }
            if (!loaded && !loading) refresh(null);
            if (ids.isEmpty()) { worn.clear(); return; }
            SaviraApi.call("GET", "/v1/cosmetics/worn?u=" + ids, null, json -> {
                worn.clear();
                JsonObject all = json.getAsJsonObject("worn");
                for (String key : all.keySet()) {
                    Map<String, String> slots = new HashMap<>();
                    JsonObject o = all.getAsJsonObject(key);
                    for (String slot : o.keySet()) slots.put(slot, o.get(slot).getAsString());
                    try { worn.put(UUID.fromString(key.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5")), slots); } catch (IllegalArgumentException ignored) { }
                }
            }, e -> { });
        });
    }

    // ---------- Shop state ----------

    public static List<Item> items() { return items; }
    public static boolean owns(String id) { return owned.contains(id); }
    public static Set<String> owned() { return owned; }
    public static Map<String, String> equipped() { return equipped; }
    public static int coins() { return coins; }
    public static boolean loaded() { return loaded; }
    public static boolean loading() { return loading; }
    public static String error() { return error; }
    public static Sale sale() { return sale != null && sale.endsAt() > System.currentTimeMillis() ? sale : null; }
    public static Set<String> wishlist() { return wish; }
    /** Wishlist: kept only on this computer. */
    public static void toggleWish(String id) {
        if (!wish.remove(id)) wish.add(id);
        try { java.nio.file.Files.writeString(WISH, new com.google.gson.Gson().toJson(wish)); } catch (Exception ignored) { }
    }
    public static Item item(String id) { for (Item i : items) if (i.id().equals(id)) return i; return null; }

    private static void apply(JsonObject json) {
        items.clear(); owned.clear(); equipped.clear();
        for (JsonElement e : json.getAsJsonArray("items")) {
            JsonObject o = e.getAsJsonObject();
            items.add(new Item(o.get("id").getAsString(), o.get("name").getAsString(), o.get("slot").getAsString(), o.get("rarity").getAsString(), o.get("price").getAsInt(), o.has("featured") && o.get("featured").getAsBoolean(),
                o.has("oldPrice") ? o.get("oldPrice").getAsInt() : 0, o.has("discount") ? o.get("discount").getAsInt() : 0));
        }
        for (JsonElement e : json.getAsJsonArray("owned")) owned.add(e.getAsString());
        JsonObject eq = json.getAsJsonObject("equipped");
        for (String slot : eq.keySet()) equipped.put(slot, eq.get(slot).getAsString());
        coins = json.get("coins").getAsInt();
        JsonElement s = json.get("sale");
        sale = s != null && s.isJsonObject() ? new Sale(s.getAsJsonObject().get("name").getAsString(), s.getAsJsonObject().get("endsAt").getAsLong()) : null;
        SaviraClient.config.coins = coins;
        loaded = true; error = "";
    }

    public static void refresh(Runnable after) {
        loading = true;
        SaviraApi.call("GET", "/v1/cosmetics", null, json -> { loading = false; apply(json); if (after != null) after.run(); },
            e -> { loading = false; error = e; if (after != null) after.run(); });
    }

    /** creator: an optional creator code the purchase supports. */
    public static void buy(String id, String creator, Runnable done, Consumer<String> failed) {
        JsonObject body = new JsonObject(); body.addProperty("id", id);
        if (creator != null && creator.matches("[A-Za-z0-9]{3,16}")) body.addProperty("creator", creator);
        SaviraApi.call("POST", "/v1/cosmetics/buy", body, json -> { apply(json); done.run(); }, failed);
    }

    /** id null takes the slot off. */
    public static void equip(String slot, String id, Runnable done, Consumer<String> failed) {
        JsonObject body = new JsonObject(); body.addProperty("slot", slot);
        if (id != null) body.addProperty("id", id); else body.add("id", null);
        SaviraApi.call("POST", "/v1/cosmetics/equip", body, json -> { apply(json); done.run(); }, failed);
    }

    // ---------- Models ----------

    private record Quad(Vector3f[] corners, float[] uv, Vector3f normal) {}
    /** Quads per texture; head: the model's display.head (translation, rotation, scale) or null. */
    private record Model(Map<Identifier, List<Quad>> quads, float[] head, float[] min, float[] max) {}

    private static Model model(String id) {
        return MODELS.computeIfAbsent(id, key -> {
            Identifier file = Identifier.of("savira", "cosmetics/" + key + ".json");
            try (Reader reader = MinecraftClient.getInstance().getResourceManager().getResourceOrThrow(file).getReader()) {
                return parse(JsonParser.parseReader(reader).getAsJsonObject());
            } catch (Exception e) {
                LOGGER.warn("Cosmetic {} konnte nicht geladen werden.", key, e);
                return new Model(Map.of(), null, new float[3], new float[3]);
            }
        });
    }

    private static float[] vec(JsonArray a) { return new float[] { a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat() }; }

    /** Cubes with one-axis rotation and per-face UV (0–16), as Blockbench exports them. */
    static Model parse(JsonObject json) {
        Map<String, Identifier> textures = new HashMap<>();
        JsonObject tex = json.getAsJsonObject("textures");
        for (String key : tex.keySet()) {
            String path = tex.get(key).getAsString();
            textures.put("#" + key, Identifier.of("savira", "textures/cosmetics/" + path.substring(path.lastIndexOf('/') + 1) + ".png"));
        }
        Map<Identifier, List<Quad>> quads = new LinkedHashMap<>();
        float[] min = { 1e9f, 1e9f, 1e9f }, max = { -1e9f, -1e9f, -1e9f };
        for (JsonElement e : json.getAsJsonArray("elements")) {
            JsonObject el = e.getAsJsonObject();
            float[] a = vec(el.getAsJsonArray("from")), b = vec(el.getAsJsonArray("to"));
            float x1 = a[0], y1 = a[1], z1 = a[2], x2 = b[0], y2 = b[1], z2 = b[2];
            JsonObject faces = el.getAsJsonObject("faces");
            for (String face : faces.keySet()) {
                JsonObject f = faces.getAsJsonObject(face);
                if (!f.has("uv")) continue;
                Identifier texture = textures.get(f.has("texture") ? f.get("texture").getAsString() : "#0");
                if (texture == null) continue;
                float[] uv = new float[4];
                JsonArray u = f.getAsJsonArray("uv");
                for (int i = 0; i < 4; i++) uv[i] = u.get(i).getAsFloat() / 16f;
                if (uv[0] == uv[2] || uv[1] == uv[3]) continue;
                // Corners top-left, bottom-left, bottom-right, top-right as seen from outside.
                Vector3f[] c; Vector3f n;
                switch (face) {
                    case "north" -> { c = corners(x2, y2, z1, x2, y1, z1, x1, y1, z1, x1, y2, z1); n = new Vector3f(0, 0, -1); }
                    case "south" -> { c = corners(x1, y2, z2, x1, y1, z2, x2, y1, z2, x2, y2, z2); n = new Vector3f(0, 0, 1); }
                    case "east" -> { c = corners(x2, y2, z2, x2, y1, z2, x2, y1, z1, x2, y2, z1); n = new Vector3f(1, 0, 0); }
                    case "west" -> { c = corners(x1, y2, z1, x1, y1, z1, x1, y1, z2, x1, y2, z2); n = new Vector3f(-1, 0, 0); }
                    case "up" -> { c = corners(x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1); n = new Vector3f(0, 1, 0); }
                    case "down" -> { c = corners(x1, y1, z2, x1, y1, z1, x2, y1, z1, x2, y1, z2); n = new Vector3f(0, -1, 0); }
                    default -> { continue; }
                }
                int rot = f.has("rotation") ? f.get("rotation").getAsInt() : 0;
                if (rot != 0) uv = rotateUv(uv, rot);
                if (el.has("rotation")) {
                    JsonObject r = el.getAsJsonObject("rotation");
                    float angle = (float) Math.toRadians(r.get("angle").getAsFloat());
                    float[] o = vec(r.getAsJsonArray("origin"));
                    String axis = r.get("axis").getAsString();
                    for (Vector3f v : c) { v.sub(o[0], o[1], o[2]); rotate(v, axis, angle); v.add(o[0], o[1], o[2]); }
                    rotate(n, axis, angle);
                }
                for (Vector3f v : c) { min[0] = Math.min(min[0], v.x); min[1] = Math.min(min[1], v.y); min[2] = Math.min(min[2], v.z); max[0] = Math.max(max[0], v.x); max[1] = Math.max(max[1], v.y); max[2] = Math.max(max[2], v.z); }
                quads.computeIfAbsent(texture, k -> new ArrayList<>()).add(new Quad(c, uv, n));
            }
        }
        float[] head = null;
        if (json.has("display") && json.getAsJsonObject("display").has("head")) {
            JsonObject h = json.getAsJsonObject("display").getAsJsonObject("head");
            float[] t = h.has("translation") ? vec(h.getAsJsonArray("translation")) : new float[3];
            float[] r = h.has("rotation") ? vec(h.getAsJsonArray("rotation")) : new float[3];
            float[] s = h.has("scale") ? vec(h.getAsJsonArray("scale")) : new float[] { 1, 1, 1 };
            head = new float[] { t[0], t[1], t[2], r[0], r[1], r[2], s[0], s[1], s[2] };
        }
        return new Model(quads, head, min, max);
    }

    /** Face UV rotated in steps of 90°: the texture corners move round the face. */
    private static float[] rotateUv(float[] uv, int deg) { return new float[] { uv[0], uv[1], uv[2], uv[3], deg }; }

    private static Vector3f[] corners(float... p) {
        return new Vector3f[] { new Vector3f(p[0], p[1], p[2]), new Vector3f(p[3], p[4], p[5]), new Vector3f(p[6], p[7], p[8]), new Vector3f(p[9], p[10], p[11]) };
    }

    private static void rotate(Vector3f v, String axis, float angle) {
        switch (axis) { case "x" -> v.rotateX(angle); case "y" -> v.rotateY(angle); default -> v.rotateZ(angle); }
    }

    private static void draw(Model model, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
        MatrixStack.Entry entry = matrices.peek();
        for (Map.Entry<Identifier, List<Quad>> group : model.quads().entrySet()) {
            VertexConsumer out = buffers.getBuffer(RenderLayer.getEntityCutoutNoCull(group.getKey()));
            for (Quad q : group.getValue()) {
                float[] uv = q.uv();
                float[][] tex = { { uv[0], uv[1] }, { uv[0], uv[3] }, { uv[2], uv[3] }, { uv[2], uv[1] } };
                int shift = uv.length > 4 ? ((int) uv[4] / 90) & 3 : 0;
                for (int i = 0; i < 4; i++) {
                    Vector3f v = q.corners()[i];
                    float[] t = tex[(i + shift) & 3];
                    out.vertex(entry, v.x, v.y, v.z).color(0xFFFFFFFF).texture(t[0], t[1])
                        .overlay(OverlayTexture.DEFAULT_UV).light(light).normal(entry, q.normal().x, q.normal().y, q.normal().z);
                }
            }
        }
    }

    /** The model's own place on a worn item: a head item like Minecraft draws it, scaled to pixels. */
    private static void headItem(MatrixStack m, Model model) {
        m.translate(0, -.25f, 0);
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180));
        m.scale(.625f, -.625f, -.625f);
        float[] h = model.head();
        if (h != null) {
            m.translate(h[0] / 16f, h[1] / 16f, h[2] / 16f);
            m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(h[3]));
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(h[4]));
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(h[5]));
            m.scale(h[6], h[7], h[8]);
        }
        m.translate(-.5f, -.5f, -.5f);
        m.scale(1 / 16f, 1 / 16f, 1 / 16f);
    }

    /** A model turning on its own in a GUI square (shop cards), centred on its bounds. */
    public static void drawMini(DrawContext c, String id, float cx, float cy, float size, float yawDeg) {
        Model model = model(id);
        if (model.quads().isEmpty()) return;
        float[] lo = model.min(), hi = model.max();
        float dim = Math.max(hi[0] - lo[0], Math.max(hi[1] - lo[1], hi[2] - lo[2]));
        MatrixStack m = c.getMatrices();
        m.push();
        m.translate(cx, cy, 150);
        float s = size / Math.max(1, dim);
        m.scale(s, -s, s);
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-18));
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yawDeg));
        m.translate(-(lo[0] + hi[0]) / 2f, -(lo[1] + hi[1]) / 2f, -(lo[2] + hi[2]) / 2f);
        DiffuseLighting.method_34742();
        draw(model, m, c.getVertexConsumers(), LightmapTextureManager.MAX_LIGHT_COORDINATE);
        c.draw();
        DiffuseLighting.enableGuiDepthLighting();
        m.pop();
    }

    /** The shop draws the own player wearing these (slot → id) until cleared with null. */
    public static void preview(Map<String, String> slots) { preview = slots; }
    public static boolean previewing() { return preview != null; }

    // ---------- On the players ----------

    private static final class Layer extends FeatureRenderer<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> {
        Layer(FeatureRendererContext<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> context) { super(context); }

        @Override
        public void render(MatrixStack matrices, VertexConsumerProvider buffers, int light, AbstractClientPlayerEntity player, float limbAngle, float limbDistance, float tickDelta, float age, float headYaw, float headPitch) {
            if (player.isInvisible()) return;
            boolean self = player == MinecraftClient.getInstance().player;
            Map<String, String> on = self ? (preview != null ? preview : equipped) : worn.get(player.getUuid());
            if (on == null || on.isEmpty()) return;
            String back = on.get("back"), hat = on.get("hat");
            // Wings sit where an elytra would.
            if (back != null && !player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA)) {
                Model model = model(back);
                matrices.push();
                getContextModel().body.rotate(matrices);
                // Body space: y down, back at +z, 1/16 block per pixel. The wings' hinge is the
                // middle of the model's front edge (block model, y up): flip y and put it on the back.
                float[] lo = model.min(), hi = model.max();
                matrices.translate(0, .30f, .16f);
                matrices.scale(1 / 16f, 1 / 16f, 1 / 16f);
                matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(180));
                matrices.scale(1.05f, 1.05f, 1.05f);
                matrices.translate(-(lo[0] + hi[0]) / 2f, -(lo[1] + hi[1]) / 2f, -lo[2]);
                draw(model, matrices, buffers, light);
                matrices.pop();
            }
            if (hat != null && player.getEquippedStack(EquipmentSlot.HEAD).isEmpty()) {
                Model model = model(hat);
                matrices.push();
                getContextModel().head.rotate(matrices);
                headItem(matrices, model);
                draw(model, matrices, buffers, light);
                matrices.pop();
            }
        }
    }
}
