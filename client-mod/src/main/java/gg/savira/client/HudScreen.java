package gg.savira.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static gg.savira.client.MenuType.Face.INTER;
import static gg.savira.client.MenuType.Face.PIXEL;

/**
 * Savira's Right-Shift menu, built after the design "Rshift Menu v5": a rail on the left (Mods,
 * Cosmetics, Freunde, HUD-Editor; light/dark and settings at the bottom) and the window with the
 * top bar (Savira, version, active modules, profile, close) and the page.
 *
 * Pages: the mod grid with search and the profiles tab, a mod's settings in sections, Cosmetics and
 * Freunde (coming soon), the menu settings (accent, look, behaviour) and the HUD editor, where the
 * HUD elements are dragged, resized, nudged with the arrow keys and hidden.
 *
 * Everything is laid out in the design's CSS pixels; u is gui units per design pixel, so the menu
 * keeps the design's proportions at every window size and GUI scale. Controls are drawn directly
 * and register their click areas each frame.
 */
public final class HudScreen extends Screen {
    private enum Page { MODS, DETAIL, COSMETICS, FRIENDS, SETTINGS, EDITOR }
    private record Hit(float x, float y, float w, float h, String label, Runnable left, Runnable right, float[] clip) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h && (clip == null || mx >= clip[0] && mx < clip[2] && my >= clip[1] && my < clip[3]);
        }
    }
    /** One row of a settings section. Toggles take half a line, everything else the whole line. */
    private record Row(String label, Kind kind, Object control) {}
    private enum Kind { SLIDER, ENUM, COLOR, TOGGLE, KEY, TEXT, ICONS }
    private record Slider(double min, double max, double step, double reset, DoubleSupplier get, DoubleConsumer set, DoubleFunction<String> format) {}
    private record Cycle(Supplier<String> value, IntConsumer step) {}
    private record Swatch(IntSupplier get, IntConsumer set) {}
    private record Toggle(BooleanSupplier get, Runnable flip) {}
    private record Field(Supplier<String> get, Consumer<String> set, String placeholder) {}
    private record Section(String title, List<Row> rows) {}

    /**
     * Design "Mod-Menü v6": a 96 px side bar and, 10 px beside it, the 886 × 640 window with a
     * 64 px head, the page (16 px / 18 px padding) and a 44 px foot. Square corners throughout.
     */
    private static final int SIDE = 96, SIDE_GAP = 10, SIDE_ITEM = 67, TOP_BAR = 64, FOOT = 44, ROW_H = 36, PAD_X = 18;
    /** Labels and titles in the shop's pixel font, so all in-game windows match. */
    private static final MenuType.Face SILK = MenuType.Face.BLOCK, TITLE = MenuType.Face.BLOCK_BOLD;
    /** Glass like the shop (#16181E at 76 %), hairlines in white. */
    private static final int WINDOW = 0xC216181E, HAIR = 0x14FFFFFF, RING = 0x1AFFFFFF;

    private Page page = Page.MODS;
    /** Head tabs of the mods page: 0 Mods, 1 Profile, 2 Wegpunkte. */
    private int tab;
    private float sideX;
    /** The profile or waypoint whose name is being typed, with its field. */
    private Object renaming;
    private Field renameField;
    private List<com.google.gson.JsonObject> friends;
    private boolean friendsLoading;
    private HudModule editing;
    private float u = 1, sw, sh;
    private float wx, wy, ww, wh, mainX, mainW;
    private double mouseX, mouseY;
    private final List<Hit> hits = new ArrayList<>();
    private List<Hit> lastHits = List.of();
    private float[] clip;
    private final long openedAt = Util.getMeasuringTimeMs();
    private long pageAt = openedAt, lastFrame;
    private float dt, windowAlpha = 1;
    private final Map<String, Float> anims = new HashMap<>();
    // Scrolling content of the page.
    private float scroll, scrollPos, maxScroll, bodyTop, bodyBottom;
    private boolean draggingBar;
    // Text input: the search, or the text of a HUD module.
    private String query = "";
    private Field typing;
    /** What is typed into the focused field; it may be empty while the setting falls back to its default. */
    private String buffer = "";
    private KeyBinding listening;
    private Slider sliding;
    private float slideX, slideW;
    private ColorPicker picker;
    private String saveError = "";
    private int friendsOnline;
    // HUD editor, in screen (gui) coordinates.
    private HudModule selected, dragging;
    private boolean resizing;
    private double grabX, grabY;
    private float initialSize;

    public HudScreen() { super(Text.literal("Savira · Mod-Menü")); }
    /** The menu opened on its Cosmetics page (the main menu's Garderobe button). */
    public static HudScreen cosmetics() { HudScreen s = new HudScreen(); s.page = Page.COSMETICS; return s; }

    /** Gui units per design pixel for a screen of this size. */
    public static float unitFor(int width, int height) { return Math.max(.2f, Math.min(height / 1000f, width / 1440f)); }
    public float unit() { return u; }
    public ColorPicker picker() { return picker; }
    private DesignTheme t() { return DesignTheme.current(); }
    private boolean anim() { return SaviraClient.config.menuAnimations; }
    private float px() { return Paint.pixels(u); }

    @Override
    protected void init() {
        u = Math.max(.2f, Math.min(height / 900f, width / 1600f)) * .86f;
        sw = width / u; sh = height / u;
        float total = Math.min(SIDE + SIDE_GAP + 886, sw - 40);
        ww = total - SIDE - SIDE_GAP; wh = Math.min(640, sh - 40);
        sideX = (sw - total) / 2f; wx = sideX + SIDE + SIDE_GAP; wy = (sh - wh) / 2f;
        mainX = wx; mainW = ww;
        if (lastFrame == 0) SaviraSounds.play(SaviraSounds.Sound.OPEN);
        if (lastFrame == 0) loadFriends();
    }

    /** Friends from the Savira server: the list for the Freunde page and the count in the foot. */
    private void loadFriends() {
        if (!SaviraApi.available() || friendsLoading) return;
        friendsLoading = true;
        SaviraApi.call("GET", "/v1/friends", null, json -> {
            List<com.google.gson.JsonObject> list = new ArrayList<>();
            int n = 0;
            for (var f : json.getAsJsonArray("friends")) {
                var o = f.getAsJsonObject();
                list.add(o);
                if (o.has("online") && o.get("online").getAsBoolean()) n++;
            }
            friends = list; friendsOnline = n; friendsLoading = false;
        }, e -> friendsLoading = false);
    }

    private void show(Page next) {
        if (next == page && next != Page.DETAIL) return;
        persist();
        if (page == Page.EDITOR || next == Page.EDITOR) SaviraSounds.play(SaviraSounds.Sound.WINDOW);
        page = next; pageAt = Util.getMeasuringTimeMs();
        scroll = scrollPos = 0; picker = null; typing = null; renaming = null; listening = null; sliding = null; selected = dragging = null;
        if (next == Page.FRIENDS) loadFriends();
    }
    private void openModule(HudModule module) { editing = module; show(Page.DETAIL); }

    private void persist() { saveError = SaviraClient.config.save() ? "" : "Speichern fehlgeschlagen. Bitte Spielordner prüfen."; }

    // ---------- Small drawing helpers ----------
    private static float ease(float t) { t = Math.clamp(t, 0f, 1f); return 1 - (1 - t) * (1 - t) * (1 - t); }
    /** Eased value for a control, moving towards target over about the design's 0.22 s. */
    private float approach(String key, float target) {
        float v = anims.getOrDefault(key, target);
        v = anim() ? v + (target - v) * (1 - (float) Math.exp(-dt * 18)) : target;
        if (Math.abs(target - v) < .002f) v = target;
        anims.put(key, v);
        return v;
    }
    /** Square boxes and 1 px frames: the v6 design has no rounded corners. */
    private void box(DrawContext c, float x, float y, float w, float h, int color) { if (w > 0 && h > 0) Paint.round(c, x, y, w, h, 0, color, px()); }
    /**
     * Corner radius of the design (2026-11) for a shape of this size: lines and bars stay square,
     * controls up to 48 px high are pills, square tiles get rounded corners (13 of 44), panels 20.
     */
    public static float radius(float w, float h) {
        float m = Math.min(w, h);
        if (m <= 4) return 0;
        if (Math.abs(w - h) < .5f && m >= 28) return 8;
        return m <= 48 ? Math.min(5, m / 2f) : 8;
    }
    /** A filled shape with the design's corners. */
    public static void fill(DrawContext c, float x, float y, float w, float h, int color, float px) { if (w > 0 && h > 0) Paint.round(c, x, y, w, h, radius(w, h), color, px); }
    /** A 1 px border, as thin as the screen allows, following the same corners. */
    public static void frame(DrawContext c, float x, float y, float w, float h, int color, float px) {
        float r = radius(w, h);
        if (r > 0) { Paint.outline(c, x, y, w, h, r, color, px); return; }
        float b = Math.max(1, Math.round(px)) / px;
        Paint.round(c, x, y, w, b, 0, color, px);
        Paint.round(c, x, y + h - b, w, b, 0, color, px);
        Paint.round(c, x, y + b, b, h - 2 * b, 0, color, px);
        Paint.round(c, x + w - b, y + b, b, h - 2 * b, 0, color, px);
    }
    private void frame(DrawContext c, float x, float y, float w, float h, int color) {
        float b = Math.max(1, Math.round(px())) / px();
        box(c, x, y, w, b, color);
        box(c, x, y + h - b, w, b, color);
        box(c, x, y + b, b, h - 2 * b, color);
        box(c, x + w - b, y + b, b, h - 2 * b, color);
    }
    private int accent() { return MenuStyle.launcherAccent(); }
    /** The accent lightened, for text and icons on accent tints (the design's #a9c4ff). */
    private int accentLight() { return Paint.lerp(accent(), 0xFFFFFFFF, .5f); }
    private boolean over(float x, float y, float w, float h) {
        if (picker != null && picker.contains(mouseX, mouseY)) return false;
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h && (clip == null || mouseX >= clip[0] && mouseX < clip[2] && mouseY >= clip[1] && mouseY < clip[3]);
    }
    private void hit(float x, float y, float w, float h, String label, Runnable left) { hit(x, y, w, h, label, left, null); }
    private void hit(float x, float y, float w, float h, String label, Runnable left, Runnable right) { hits.add(new Hit(x, y, w, h, label, left, right, clip)); }
    private void startClip(DrawContext c, float x0, float y0, float x1, float y1) {
        clip = new float[] {x0, y0, x1, y1};
        // Minecraft's scissor ignores the matrix: in gui units, following the window's opening.
        var m = c.getMatrices().peek().getPositionMatrix();
        var a = m.transformPosition(x0, y0, 0, new org.joml.Vector3f());
        var b = m.transformPosition(x1, y1, 0, new org.joml.Vector3f());
        c.enableScissor((int) Math.floor(a.x), (int) Math.floor(a.y), (int) Math.ceil(b.x), (int) Math.ceil(b.y));
    }
    private void endClip(DrawContext c) { c.disableScissor(); clip = null; }
    /** Fades in content and lifts it 8 px, the design's svIn, after a delay in steps of 25 ms. */
    private float svIn(DrawContext c, int index) {
        if (!anim()) return 1;
        float k = ease((Util.getMeasuringTimeMs() - pageAt - Math.min(index, 14) * 25) / 380f);
        if (k >= 1) return 1;
        c.draw();
        RenderSystem.setShaderColor(1f, 1f, 1f, Math.max(.01f, k * windowAlpha));
        c.getMatrices().push();
        c.getMatrices().translate(0, (1 - k) * 8, 0);
        return k;
    }
    private void svOut(DrawContext c, float k) {
        if (k >= 1) return;
        c.draw();
        c.getMatrices().pop();
        RenderSystem.setShaderColor(1f, 1f, 1f, windowAlpha);
    }

    private void caps(DrawContext c, String s, float x, float middle, float size, int color, float spacing) { MenuType.middle(c, SILK, s, x, middle, size, color, spacing, u); }
    private float width(MenuType.Face face, String s, float size) { return MenuType.width(face, s, size, face == SILK ? .06f : 0, u); }
    private void icon(DrawContext c, char glyph, float cx, float cy, float size, int color) { MenuType.icon(c, glyph, cx, cy, size, color, false, u); }

    /** The design's check box: 22 × 22, dark, framed in the accent with a light tick when on. */
    private void toggle(DrawContext c, float x, float y, boolean on, String key, String label, Runnable flip) {
        boolean hv = over(x, y, 22, 22);
        box(c, x, y, 22, 22, 0x59000000);
        frame(c, x, y, 22, 22, on ? accent() : hv ? 0x66FFFFFF : 0x40FFFFFF);
        if (on) { frame(c, x + .5f, y + .5f, 21, 21, accent()); icon(c, MenuType.CHECK, x + 11, y + 11, 14, accentLight()); }
        hit(x, y, 22, 22, label, flip);
    }
    /** The design's square switch (40 × 20), for waypoints. */
    private void square(DrawContext c, float x, float y, boolean on, String label, Runnable flip) {
        float k = approach("sq:" + label, on ? 1 : 0);
        box(c, x, y, 40, 20, Paint.lerp(0x14FFFFFF, DesignTheme.mix(accent(), 0xFF101114, .6f), k));
        frame(c, x, y, 40, 20, on ? accent() : 0x26FFFFFF);
        box(c, x + 5 + 20 * k, y + 5, 10, 10, Paint.lerp(0xFF6F727A, 0xFFFFFFFF, k));
        hit(x, y, 40, 20, label, flip);
    }
    /**
     * A head button (36 high, Silkscreen) drawn leftwards from {@code right}; returns its width.
     * Tinted ones are the design's blue "Profil hinzufügen", plain ones "Zurücksetzen".
     */
    private float headButton(DrawContext c, float right, float mid, char glyph, String label, int bg, int ring, int fg, String hitLabel, Runnable run) {
        float w = 24 + MenuType.width(SILK, label, 13, .02f, u) + (glyph != 0 ? 21 : 0), x = right - w, y = mid - 18;
        boolean hv = over(x, y, w, 36);
        box(c, x, y, w, 36, bg);
        if (hv) box(c, x, y, w, 36, 0x12FFFFFF);
        frame(c, x, y, w, 36, ring);
        float tx = x + 12;
        if (glyph != 0) { icon(c, glyph, tx + 7, mid, 13, fg); tx += 21; }
        MenuType.middle(c, SILK, label, tx, mid, 13, fg, .02f, u);
        hit(x, y, w, 36, hitLabel, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); run.run(); });
        return w;
    }
    private float tinted(DrawContext c, float right, float mid, char glyph, String label, String hitLabel, Runnable run) {
        return headButton(c, right, mid, glyph, label, DesignTheme.alpha(accent(), .16f), DesignTheme.alpha(accent(), .5f), Paint.lerp(accent(), 0xFFFFFFFF, .7f), hitLabel, run);
    }
    /** 34 × 34 icon button without a box, like "Neu laden". */
    private void iconButton(DrawContext c, float x, float y, char glyph, float size, int color, String label, Runnable run) {
        boolean hv = over(x, y, 34, 34);
        if (hv) box(c, x, y, 34, 34, 0x1AFFFFFF);
        icon(c, glyph, x + 17, y + 17, size, hv ? 0xFFFFFFFF : color);
        hit(x, y, 34, 34, label, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); run.run(); });
    }
    private static int onAccent(int c) {
        float l = (.2126f * (c >> 16 & 255) + .7152f * (c >> 8 & 255) + .0722f * (c & 255)) / 255f;
        return l > .55f ? 0xFF0B0C0F : 0xFFFFFFFF;
    }
    private float buttonWidth(char glyph, String label) { return 28 + width(SILK, label, 11) + (glyph != 0 ? 21 : 0); }
    /** Button with a border, Silkscreen label and an optional icon, like "STANDARD" or "IMPORT". */
    private float button(DrawContext c, float x, float y, float h, char glyph, String label, boolean primary, String hitLabel, Runnable run) {
        DesignTheme t = t();
        float w = buttonWidth(glyph, label);
        boolean hover = over(x, y, w, h);
        int acc = MenuStyle.launcherAccent();
        if (primary) box(c, x, y, w, h, hover ? Paint.lerp(acc, 0xFFFFFFFF, .12f) : acc);
        else box(c, x, y, w, h, hover ? 0x1FFFFFFF : 0x0FFFFFFF);
        int fg = primary ? onAccent(acc) : t.tx();
        float tx = x + 14, mid = y + h / 2f;
        if (glyph != 0) { icon(c, glyph, tx + 7, mid, 14, fg); tx += 21; }
        caps(c, label, tx, mid, 11, fg, .06f);
        hit(x, y, w, h, hitLabel, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); run.run(); });
        return w;
    }

    // ---------- Rendering ----------
    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) { }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        long now = Util.getMeasuringTimeMs();
        dt = lastFrame == 0 ? 0 : Math.min(.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        mouseX = mx / u; mouseY = my / u;
        lastHits = new ArrayList<>(hits);
        hits.clear();
        DesignTheme t = t();
        RenderSystem.enableBlend();

        if (page == Page.EDITOR) {
            // Without a world (opened from the main menu) the panorama stays behind the HUD.
            if (client.world == null) super.renderBackground(c, mx, my, delta);
            renderEditor(c, mx, my); SaviraToasts.render(c, width); return;
        }

        // The game (or the title panorama) behind the menu, with the HUD, blurred and veiled.
        if (client.world == null) super.renderBackground(c, mx, my, delta);
        else {
            SaviraHud.renderModules(c, true);
            if (SaviraClient.config.menuBlur) applyBlur(delta);
        }
        c.fill(0, 0, width, height, t.scrim());

        float k = anim() ? ease((now - openedAt) / 220f) : 1;
        windowAlpha = Math.max(.02f, k);
        c.draw();
        RenderSystem.setShaderColor(1f, 1f, 1f, windowAlpha);
        c.getMatrices().push();
        c.getMatrices().translate(0, 0, 400);
        c.getMatrices().scale(u, u, 1);
        // The window rises 14 px and grows from 98 % as it opens.
        float s = .98f + .02f * k;
        c.getMatrices().translate(sw / 2f, sh / 2f + (1 - k) * 14, 0);
        c.getMatrices().scale(s, s, 1);
        c.getMatrices().translate(-sw / 2f, -sh / 2f, 0);

        box(c, sideX, wy, SIDE, wh, WINDOW);
        frame(c, sideX, wy, SIDE, wh, RING);
        box(c, wx, wy, ww, wh, WINDOW);
        frame(c, wx, wy, ww, wh, RING);
        renderRail(c);
        renderTopBar(c);
        renderFooter(c);
        bodyTop = wy + TOP_BAR; bodyBottom = wy + wh - FOOT;
        switch (page) {
            case MODS -> { if (tab == 1) renderProfiles(c); else if (tab == 2) renderWaypoints(c); else renderMods(c); }
            case DETAIL -> renderDetail(c);
            case COSMETICS -> renderSoon(c, "Cosmetics", MenuType.SHIRT, "Flügel und Hüte gibt es im Shop.", "Capes stellst du im Launcher unter Garderobe ein.");
            case FRIENDS -> renderFriends(c);
            case SETTINGS -> renderSettings(c);
            default -> { }
        }
        if (picker != null) picker.render(c, mouseX, mouseY, u);
        if (!saveError.isEmpty()) MenuType.centered(c, INTER, saveError, sw / 2f, wy + wh + 14, 13, 0xFFFF9C9C, 0, u);
        c.draw();
        c.getMatrices().pop();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        SaviraToasts.render(c, width);
    }

    // ---------- Side bar ----------
    private record RailItem(String label, String hitLabel, char glyph, Runnable action, boolean active) {}
    /**
     * The design's side bar: Savira+, Galerie, Cosmetics, Freunde and Emotes on top (icon over a
     * small label), the HUD editor and the menu settings at the bottom.
     */
    private void renderRail(DrawContext c) {
        List<RailItem> top = List.of(
            new RailItem("Savira+", "Savira+", MenuType.LIGHTNING, () -> SaviraToasts.show("Savira+", "Kommt bald."), false),
            new RailItem("Galerie", "Galerie", MenuType.CAMERA, () -> Util.getOperatingSystem().open(new java.io.File(client.runDirectory, "screenshots")), false),
            new RailItem("Cosmetics", "Cosmetics", MenuType.SHIRT, () -> client.setScreen(new SaviraShopScreen(SaviraShopScreen.Nav.FEATURED)), page == Page.COSMETICS),
            new RailItem("Freunde", "Freunde", MenuType.USERS, () -> show(Page.FRIENDS), page == Page.FRIENDS),
            // Its own name, so it is not mistaken for the Emotes mod.
            new RailItem("Emotes", "Emote-Rad", MenuType.SMILEY, () -> client.setScreen(new EmoteWheelScreen()), false));
        float y = wy + 14;
        for (int i = 0; i < top.size(); i++) { railButton(c, top.get(i), y, i == 0); y += SIDE_ITEM + 6; }
        float by = wy + wh - 14 - 2 * SIDE_ITEM - 6;
        if (by > y + 4) {
            box(c, sideX + 14, by - 10, SIDE - 28, 1, HAIR);
            railButton(c, new RailItem("HUD-Editor", "HUD-Editor", MenuType.LAYOUT, () -> show(Page.EDITOR), false), by, false);
            railButton(c, new RailItem("Optionen", "Einstellungen", MenuType.GEAR, () -> show(Page.SETTINGS), page == Page.SETTINGS), by + SIDE_ITEM + 6, false);
        }
    }
    private void railButton(DrawContext c, RailItem item, float y, boolean special) {
        float x = sideX + 6, w = SIDE - 12, h = SIDE_ITEM;
        boolean hover = over(x, y, w, h);
        int ac = accent();
        if (item.active()) { box(c, x, y, w, h, DesignTheme.alpha(ac, .12f)); frame(c, x, y, w, h, DesignTheme.alpha(ac, .5f)); }
        else if (hover) box(c, x, y, w, h, 0x0FFFFFFF);
        int fg = special ? accentLight() : item.active() || hover ? 0xFFFFFFFF : 0xFFC9CBD0;
        MenuType.icon(c, item.glyph(), x + w / 2f, y + 10 + 16, 28, special ? ac : fg, special, u);
        MenuType.centered(c, SILK, item.label(), x + w / 2f, y + 10 + 32 + 6 + 5, 9, fg, 0, u);
        hit(x, y, w, h, item.hitLabel(), () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); item.action().run(); });
    }

    // ---------- Head ----------
    private void renderTopBar(DrawContext c) {
        float mid = wy + TOP_BAR / 2f, right = wx + ww - 16;
        box(c, wx, wy + TOP_BAR - 1, ww, 1, HAIR);
        int ac = accent();
        if (page == Page.MODS) {
            // Mods | Profile | Wegpunkte, the chosen one tinted and framed in the accent.
            float x = wx + 16;
            String[] labels = {"Mods", "Profile", "Wegpunkte"};
            for (int i = 0; i < labels.length; i++) {
                boolean on = i == tab;
                float w = 28 + MenuType.width(SILK, labels[i], 16, .02f, u);
                boolean hv = over(x, mid - 19, w, 38);
                if (on) { box(c, x, mid - 19, w, 38, DesignTheme.alpha(ac, .12f)); frame(c, x, mid - 19, w, 38, ac); frame(c, x + .5f, mid - 18.5f, w - 1, 37, ac); }
                MenuType.middle(c, SILK, labels[i], x + 14, mid, 16, on || hv ? 0xFFFFFFFF : 0xFFA9ACB3, .02f, u);
                int index = i;
                hit(x, mid - 19, w, 38, labels[i], () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); pickTab(index); });
                x += w + 8;
            }
            float rx = right;
            if (tab == 0) {
                // Search, then reload and the profile switcher.
                float sw0 = 190, sx = rx - sw0;
                boolean focused = typing == searchField;
                box(c, sx, mid - 18, sw0, 36, 0x59000000);
                frame(c, sx, mid - 18, sw0, 36, focused ? ac : over(sx, mid - 18, sw0, 36) ? 0x40FFFFFF : 0x1FFFFFFF);
                inputText(c, SILK, focused ? buffer : query, "Suchen …", sx + 10, mid, sw0 - 36, focused);
                hit(sx, mid - 18, sw0, 36, "Mods suchen", () -> focus(searchField));
                if (!query.isEmpty() || focused && !buffer.isEmpty()) {
                    boolean xh = over(sx + sw0 - 28, mid - 12, 24, 24);
                    icon(c, MenuType.X, sx + sw0 - 16, mid, 11, xh ? 0xFFFFFFFF : 0xFF8A8D94);
                    hit(sx + sw0 - 28, mid - 12, 24, 24, "Suche leeren", () -> { query = ""; buffer = ""; typing = null; scroll = scrollPos = 0; });
                }
                rx = sx - 8;
            } else if (tab == 1) {
                rx -= tinted(c, rx, mid, (char) 0, "Importieren", "Profil importieren", this::importProfile) + 8;
                rx -= tinted(c, rx, mid, MenuType.PLUS, "Profil hinzufügen", "Profil hinzufügen", this::addProfile) + 8;
            } else {
                rx -= tinted(c, rx, mid, MenuType.PLUS, "Hier setzen", "Wegpunkt setzen", this::addWaypoint) + 8;
            }
            iconButton(c, rx - 34, mid - 17, MenuType.RESET, 17, 0xFFC9CBD0, "Neu laden", this::refresh);
            rx -= 34 + 8;
            if (tab == 0) profileSwitch(c, rx, mid);
            return;
        }
        // Other pages: "‹ TITLE" back to the mods, and the page's buttons on the right.
        String title = switch (page) {
            case DETAIL -> editing.title; case SETTINGS -> "Einstellungen"; case FRIENDS -> "Freunde"; case COSMETICS -> "Cosmetics"; default -> "";
        };
        String shown = title.toUpperCase(Locale.ROOT);
        float tx = wx + 16, limit = right - tx - 430, tw = Math.min(limit, MenuType.width(SILK, shown, 16, .02f, u));
        boolean bh = over(tx, mid - 19, 26 + tw, 38);
        icon(c, MenuType.CARET_LEFT, tx + 7, mid, 16, bh ? 0xFFFFFFFF : 0xFFE9EAEC);
        MenuType.middle(c, SILK, MenuType.fit(SILK, shown, 16, limit, u), tx + 26, mid, 16, bh ? 0xFFFFFFFF : 0xFFE9EAEC, .02f, u);
        hit(tx, mid - 19, 26 + tw, 38, "< Mods", () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); show(Page.MODS); });
        float rx = right;
        iconButton(c, rx - 34, mid - 17, MenuType.RESET, 17, 0xFFC9CBD0, "Neu laden", this::refresh);
        rx -= 34 + 8;
        if (page == Page.DETAIL) {
            HudModule m = editing;
            rx -= headButton(c, rx, mid, (char) 0, "Zurücksetzen", 0x0FFFFFFF, RING, 0xFFE9EAEC, "Zurücksetzen", () -> resetModule(m)) + 8;
            boolean on = m.enabled();
            rx -= headButton(c, rx, mid, (char) 0, on ? "AN" : "AUS", on ? DesignTheme.alpha(ac, .2f) : 0x0FFFFFFF, on ? ac : RING, on ? 0xFFFFFFFF : 0xFFA9ACB3, "Modul an/aus", () -> toggleModule(m)) + 8;
            if (m == HudModule.EMOTES) headButton(c, rx, mid, MenuType.HAND_WAVING, "Emote-Rad", 0x0FFFFFFF, RING, 0xFFE9EAEC, "Emote-Rad öffnen", () -> client.setScreen(new EmoteWheelScreen()));
        }
    }
    /** "‹ Standard ›": switches between the profiles right from the mods page. */
    private void profileSwitch(DrawContext c, float right, float mid) {
        HudConfig cfg = SaviraClient.config;
        List<HudConfig.Profile> list = cfg.profiles();
        String name = MenuType.fit(SILK, list.get(cfg.activeProfile).name, 11, 110, u);
        float nameW = Math.max(70, MenuType.width(SILK, name, 11, .02f, u) + 8), w = 4 + 24 + nameW + 24 + 4, x = right - w, y = mid - 17;
        box(c, x, y, w, 34, 0x4D000000);
        frame(c, x, y, w, 34, RING);
        boolean lh = over(x + 4, y + 4, 24, 26), rh = over(x + w - 28, y + 4, 24, 26);
        icon(c, MenuType.CARET_LEFT, x + 16, mid, 11, lh ? 0xFFFFFFFF : accentLight());
        icon(c, MenuType.CARET_RIGHT, x + w - 16, mid, 11, rh ? 0xFFFFFFFF : accentLight());
        MenuType.centered(c, SILK, name, x + 28 + nameW / 2f, mid, 11, 0xFFC9CBD0, .02f, u);
        int n = list.size();
        hit(x + 4, y + 4, 24, 26, "Vorheriges Profil", () -> { if (n > 1) { SaviraSounds.play(SaviraSounds.Sound.CLICK); loadProfile(Math.floorMod(cfg.activeProfile - 1, n)); } else SaviraToasts.show("Profile", "Lege unter Profile ein zweites an."); });
        hit(x + w - 28, y + 4, 24, 26, "Nächstes Profil", () -> { if (n > 1) { SaviraSounds.play(SaviraSounds.Sound.CLICK); loadProfile(Math.floorMod(cfg.activeProfile + 1, n)); } else SaviraToasts.show("Profile", "Lege unter Profile ein zweites an."); });
    }
    /** "Neu laden": friends from the server again, the settings from disk. */
    private void refresh() {
        loadFriends();
        if (!SaviraCosmetics.loading()) SaviraCosmetics.refresh(null);
        SaviraToasts.show("Savira", "Aktualisiert");
    }

    // ---------- Foot: friends online ----------
    private void renderFooter(DrawContext c) {
        float y = wy + wh - FOOT, mid = y + FOOT / 2f;
        box(c, wx, y, ww, 1, HAIR);
        String online = friendsOnline + (friendsOnline == 1 ? " Freund online" : " Freunde online");
        float ow = MenuType.width(SILK, online, 10, .02f, u), ox = wx + ww - 16 - ow;
        boolean hv = over(ox - 18, mid - 12, ow + 18, 24);
        box(c, ox - 18, mid - 5, 10, 10, 0xFF3ECF5A);
        MenuType.middle(c, SILK, online, ox, mid, 10, hv ? 0xFFFFFFFF : 0xFF8A8D94, .02f, u);
        hit(ox - 18, mid - 12, ow + 18, 24, "Freunde online", () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); show(Page.FRIENDS); });
    }
    private String launcherVersion() {
        String v = SaviraClient.config.launcherVersion;
        if (v != null && !v.isBlank()) return v;
        return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("savira").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
    }

    // ---------- Page header ----------
    /** "CLIENT" over a 40 px title; returns the bottom of the title. */
    private float header(DrawContext c, String kicker, String title) {
        return bodyTop + 4;
    }
    /** Tabs like "MODS | PROFILE" with the accent line under the chosen one. */
    private void tabs(DrawContext c, float y, String[] labels, int chosen, IntConsumer pick) {
        DesignTheme t = t();
        float x = mainX + PAD_X, total = 8 - 2;
        for (String label : labels) total += 32 + MenuType.width(SILK, label, 11, .08f, u) + 2;
        box(c, x, y - 4, total, 44, 0x0FFFFFFF);
        x += 4;
        for (int i = 0; i < labels.length; i++) {
            float w = 32 + MenuType.width(SILK, labels[i], 11, .08f, u);
            boolean on = i == chosen, hover = over(x, y, w, 36);
            if (on) box(c, x, y, w, 36, DesignTheme.WHITE);
            caps(c, labels[i], x + 16, y + 18, 11, on ? DesignTheme.INK : hover ? t.tx() : t.mu(), .08f);
            int index = i;
            hit(x, y, w, 36, labels[i], () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); pick.accept(index); });
            x += w + 2;
        }
    }
    private void focus(Field f) { typing = f; buffer = f.get().get(); }
    private void pickTab(int index) { tab = index; pageAt = Util.getMeasuringTimeMs(); scroll = scrollPos = 0; typing = null; renaming = null; }

    /** Smooth scrolling of the page body; returns where the content starts this frame. */
    private float scrollBody(float contentTop) {
        if (draggingBar || Math.abs(scroll - scrollPos) < .05f) scrollPos = scroll;
        else scrollPos += (scroll - scrollPos) * (1 - (float) Math.exp(-dt * 16));
        return contentTop - scrollPos;
    }
    private void endBody(DrawContext c, float listTop, float contentBottom) {
        maxScroll = Math.max(0, contentBottom + scrollPos - bodyBottom);
        scroll = Math.clamp(scroll, 0, maxScroll);
        scrollPos = Math.clamp(scrollPos, 0, maxScroll);
        if (maxScroll <= 0) return;
        DesignTheme t = t();
        float track = bodyBottom - listTop - 8, thumb = Math.max(30, track * track / (track + maxScroll));
        float top = listTop + 4 + (track - thumb) * scrollPos / maxScroll;
        box(c, mainX + mainW - 8, top, 4, thumb, draggingBar ? t.mu() : t.line());
    }

    // ---------- Mods ----------
    private static char glyph(HudModule m) {
        return switch (m) {
            case FPS -> MenuType.GAUGE; case CPS -> MenuType.CURSOR_CLICK; case KEYSTROKES -> MenuType.KEYBOARD; case PING -> MenuType.WIFI;
            case COORDINATES -> MenuType.MAP_PIN; case ARMOR -> MenuType.SHIELD; case POTIONS -> MenuType.FLASK; case SPRINT -> MenuType.RUN;
            case ZOOM -> MenuType.ZOOM; case RAM -> MenuType.MEMORY; case ICON -> MenuType.BADGE; case NAMETAG -> MenuType.TAG;
            case LIGHT_LEVEL -> MenuType.LIGHTBULB; case EMOTES -> MenuType.SMILEY; case DIRECTION -> MenuType.GLOBE;
        };
    }
    private List<HudModule> visibleModules() {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        return Arrays.stream(HudModule.values())
            .filter(m -> (m.title + " " + m.category + " " + m.description).toLowerCase(Locale.ROOT).contains(needle))
            .sorted(java.util.Comparator.comparing((HudModule m) -> !m.isNew()).thenComparing(m -> m.isNew() ? -m.released().toEpochDay() : 0)).toList();
    }
    private void toggleModule(HudModule m) {
        m.toggle(); persist();
        SaviraSounds.play(m.enabled() ? SaviraSounds.Sound.ON : SaviraSounds.Sound.OFF);
        SaviraToasts.show(m.title, m.enabled() ? "Aktiviert" : "Deaktiviert");
    }
    private final Field searchField = new Field(() -> query, v -> { query = v; scroll = scrollPos = 0; }, "Mods suchen…");

    private void renderMods(DrawContext c) {
        DesignTheme t = t();
        float listTop = bodyTop;
        List<HudModule> list = visibleModules();
        float innerW = mainW - 2 * PAD_X, gap = 10;
        int cols = 2;
        float cardW = (innerW - gap) / cols, cardH = 84;
        startClip(c, mainX, listTop, mainX + mainW, bodyBottom);
        float y = scrollBody(listTop + 16);
        for (int i = 0; i < list.size(); i++) {
            float x = mainX + PAD_X + (i % cols) * (cardW + gap), cy = y + (i / cols) * (cardH + gap);
            if (cy + cardH < listTop || cy > bodyBottom) continue;
            float ki = svIn(c, i);
            moduleCard(c, list.get(i), x, cy, cardW, cardH);
            svOut(c, ki);
        }
        float end = y + ((list.size() + cols - 1) / cols) * (cardH + gap) + 8;
        if (list.isEmpty()) MenuType.centered(c, SILK, "Keine Mods gefunden.", mainX + mainW / 2f, y + 60, 13, 0xFF74777E, .02f, u);
        endClip(c);
        endBody(c, listTop, end);
    }

    /** A mod: click switches it on or off, "…" (or right click) opens its settings. */
    private void moduleCard(DrawContext c, HudModule m, float x, float y, float w, float h) {
        boolean on = m.enabled(), hover = over(x, y, w, h);
        int ac = accent();
        float k = approach("card:" + m.name(), on ? 1 : 0), hk = approach("cardh:" + m.name(), hover ? 1 : 0);
        // Off: dark glass; on: tinted in the accent with an accent frame and a 3 px bar on the left.
        int bg = Paint.lerp(0xB8121318, 0xC0000000 | DesignTheme.mix(ac, 0xFF121318, .14f) & 0xFFFFFF, k);
        box(c, x, y, w, h, Paint.lerp(bg, 0xF0282C38, hk * .8f));
        frame(c, x, y, w, h, on ? DesignTheme.alpha(ac, .7f) : 0x12FFFFFF);
        if (k > .01f) box(c, x, y, 3, h, DesignTheme.alpha(ac, k));
        // Icon tile.
        float ix = x + 14, iy = y + (h - 52) / 2f;
        box(c, ix, iy, 52, 52, on ? DesignTheme.alpha(ac, .2f) : 0x0DFFFFFF);
        frame(c, ix, iy, 52, 52, on ? DesignTheme.alpha(ac, .45f) : 0x14FFFFFF);
        icon(c, glyph(m), ix + 26, iy + 26, 26, on ? accentLight() : 0xFF8A8D94);
        // Title with the yellow NEU chip, two lines of description under it.
        float tx = x + 80, tw = w - 80 - 14 - 34 - 10;
        float neuW = m.isNew() ? MenuType.width(SILK, "NEU", 9, .02f, u) + 10 + 8 : 0;
        String title = MenuType.fit(SILK, m.title.toUpperCase(Locale.ROOT), 15, tw - neuW, u);
        List<String> lines = MenuType.wrap(INTER, m.description, 12, tw, u);
        int count = Math.min(2, lines.size());
        float top = y + (h - (15 + 6 + count * 16.8f)) / 2f;
        MenuType.middle(c, SILK, title, tx, top + 7.5f, 15, on ? 0xFFFFFFFF : 0xFFC9CBD0, .02f, u);
        if (m.isNew()) {
            float nx = tx + MenuType.width(SILK, title, 15, .02f, u) + 8;
            box(c, nx, top + 1, neuW - 8, 13, 0xFFFFD83D);
            MenuType.middle(c, SILK, "NEU", nx + 5, top + 7.5f, 9, 0xFF2A2300, .02f, u);
        }
        for (int i = 0; i < count; i++) {
            String line = i == 1 && lines.size() > 2 ? MenuType.fit(INTER, lines.get(1) + " " + lines.get(2), 12, tw, u) : lines.get(i);
            MenuType.middle(c, INTER, line, tx, top + 21 + 8.4f + i * 16.8f, 12, on ? Paint.lerp(accentLight(), 0xFF9AA0AC, .55f) : 0xFF6B6E75, u);
        }
        hit(x, y, w, h, m.title + ": An/Aus", () -> toggleModule(m), () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); openModule(m); });
        // "…": the settings.
        float dx = x + w - 10 - 34, dy = y + h / 2f - 17;
        boolean dh = over(dx, dy, 34, 34);
        if (dh) box(c, dx, dy, 34, 34, 0x1AFFFFFF);
        MenuType.centered(c, SILK, "...", dx + 17, dy + 15, 15, dh ? 0xFFFFFFFF : 0xFFC9CBD0, .06f, u);
        hit(dx, dy, 34, 34, m.title, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); openModule(m); });
    }

    // ---------- Profiles ----------
    private void renderProfiles(DrawContext c) {
        List<HudConfig.Profile> profiles = SaviraClient.config.profiles();
        float listTop = bodyTop;
        startClip(c, mainX, listTop, mainX + mainW, bodyBottom);
        float y = intro(c, scrollBody(listTop + 16), "Speichere verschiedene Mod- und Einstellungs-Konfigurationen und wechsle zwischen ihnen.");
        for (int i = 0; i < profiles.size(); i++) {
            float ki = svIn(c, i + 1);
            profileRow(c, profiles.get(i), i, y);
            svOut(c, ki);
            y += 62 + 8;
        }
        endClip(c);
        endBody(c, listTop, y + 10);
    }
    /** The page's explanation in Silkscreen over a hairline; returns where the list starts. */
    private float intro(DrawContext c, float y, String text) {
        float x = mainX + PAD_X, w = mainW - 2 * PAD_X;
        List<String> lines = MenuType.wrap(SILK, text, 13, w, u);
        for (int i = 0; i < lines.size(); i++) MenuType.middle(c, SILK, lines.get(i), x, y + 9.75f + i * 19.5f, 13, 0xFFC9CBD0, .02f, u);
        y += lines.size() * 19.5f + 14;
        box(c, x, y, w, 1, 0x1AFFFFFF);
        return y + 17;
    }
    private record ProfileAction(char glyph, String label, int color, boolean ring, Runnable run) {}
    /** Row actions: 40 × 40 dark squares with an icon, the delete one in red. */
    private void actions(DrawContext c, List<ProfileAction> actions, float right, float mid) {
        float ax = right - actions.size() * 40 - (actions.size() - 1) * 8;
        for (ProfileAction a : actions) {
            boolean hover = over(ax, mid - 20, 40, 40);
            box(c, ax, mid - 20, 40, 40, hover ? 0x1AFFFFFF : 0x40000000);
            frame(c, ax, mid - 20, 40, 40, a.ring() ? accent() : hover ? 0x40FFFFFF : 0x24FFFFFF);
            icon(c, a.glyph(), ax + 20, mid, 17, a.color());
            hit(ax, mid - 20, 40, 40, a.label(), () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); a.run().run(); });
            ax += 48;
        }
    }
    /** A name being typed in a row: dark field framed in the accent, Enter or a click ends it. */
    private void nameField(DrawContext c, float x, float mid, float w, float size) {
        box(c, x, mid - 18, w, 36, 0x66000000);
        frame(c, x, mid - 18, w, 36, accent());
        frame(c, x + .5f, mid - 17.5f, w - 1, 35, accent());
        inputText(c, SILK, buffer, "Name", x + 10, mid, w - 20, true, size);
    }
    private void rename(Object target, Supplier<String> get, Consumer<String> set) {
        renaming = target;
        renameField = new Field(get, v -> { String s = v.strip(); if (!s.isEmpty()) set.accept(s.substring(0, Math.min(24, s.length()))); }, "Name");
        focus(renameField);
    }
    private boolean renamingNow(Object target) { return renaming == target && typing != null && typing == renameField; }

    private void profileRow(DrawContext c, HudConfig.Profile p, int index, float y) {
        HudConfig cfg = SaviraClient.config;
        boolean active = index == cfg.activeProfile;
        int ac = accent();
        float x = mainX + PAD_X, w = mainW - 2 * PAD_X, h = 62, mid = y + h / 2f;
        boolean hover = over(x, y, w, h);
        box(c, x, y, w, h, active ? DesignTheme.alpha(DesignTheme.mix(ac, 0xFF1A1C24, .45f), .45f) : hover ? 0x0FFFFFFF : 0x08FFFFFF);
        frame(c, x, y, w, h, active ? ac : 0x14FFFFFF);
        if (active) frame(c, x + .5f, y + .5f, w - 1, h - 1, ac);
        // Click on a saved profile loads it.
        if (!active) hit(x, y, w, h, "Profil: " + p.name, () -> loadProfile(index));
        List<ProfileAction> list = new ArrayList<>();
        list.add(new ProfileAction(MenuType.PENCIL, "Umbenennen: " + p.name, 0xFFE9EAEC, false, () -> {
            if (renamingNow(p)) { typing = null; renaming = null; }
            else rename(p, () -> p.name, v -> p.name = v);
        }));
        list.add(new ProfileAction(MenuType.PLAY, "Laden: " + p.name, active ? accentLight() : 0xFFE9EAEC, active, () -> {
            if (active) SaviraToasts.show("Profile", p.name + " ist schon aktiv"); else loadProfile(index);
        }));
        list.add(new ProfileAction(MenuType.COPY, "Kopieren: " + p.name, 0xFFE9EAEC, false, () -> duplicateProfile(index)));
        list.add(new ProfileAction(MenuType.UPLOAD, "Exportieren: " + p.name, 0xFFE9EAEC, false, () -> exportProfile(index)));
        list.add(new ProfileAction(MenuType.TRASH, "Löschen: " + p.name, 0xFFFF8A8A, false, () -> {
            if (cfg.profiles().size() < 2) SaviraToasts.show("Profile", "Mindestens ein Profil muss bleiben"); else deleteProfile(index);
        }));
        float actionsW = list.size() * 48 - 8;
        if (renamingNow(p)) nameField(c, x + 14, mid, w - 14 - 10 - actionsW - 14, 16);
        else {
            MenuType.middle(c, SILK, MenuType.fit(SILK, p.name, 18, w - actionsW - 50, u), x + 14, mid - 8, 18, 0xFFFFFFFF, .02f, u);
            long on = active ? Arrays.stream(HudModule.values()).filter(HudModule::enabled).count() : p.modules.values().stream().filter(Boolean::booleanValue).count();
            String sub = active ? "Aktives Profil · " + on + " Mods an" : "Gespeichert · " + on + " Mods an · zum Laden klicken";
            MenuType.middle(c, SILK, sub, x + 14, mid + 13, 10, active ? accentLight() : 0xFF6F727A, .02f, u);
        }
        actions(c, list, x + w - 10, mid);
    }
    /** Keeps the active profile up to date with the current setup. */
    private void storeActive() {
        HudConfig cfg = SaviraClient.config;
        List<HudConfig.Profile> list = cfg.profiles();
        list.set(cfg.activeProfile, cfg.capture(list.get(cfg.activeProfile).name));
    }
    private String freeName(String base) {
        String name = base;
        for (int n = 2; ; n++) {
            String test = name;
            if (SaviraClient.config.profiles().stream().noneMatch(p -> p.name.equalsIgnoreCase(test))) return name;
            name = base + " " + n;
        }
    }
    private void addProfile() {
        HudConfig cfg = SaviraClient.config;
        storeActive();
        HudConfig.Profile p = cfg.capture(freeName("Profil " + (cfg.profiles().size() + 1)));
        cfg.profiles().add(p); cfg.activeProfile = cfg.profiles().size() - 1; persist();
        SaviraToasts.show("Profile", p.name + " angelegt");
    }
    private void loadProfile(int index) {
        HudConfig cfg = SaviraClient.config;
        storeActive();
        cfg.activeProfile = index; cfg.apply(cfg.profiles().get(index)); persist();
        SaviraSounds.play(SaviraSounds.Sound.ON);
        SaviraToasts.show("Profile", cfg.profiles().get(index).name + " geladen");
    }
    private void exportProfile(int index) {
        HudConfig cfg = SaviraClient.config;
        if (index == cfg.activeProfile) storeActive();
        client.keyboard.setClipboard(HudConfig.export(cfg.profiles().get(index)));
        SaviraToasts.show("Profile", "In die Zwischenablage kopiert");
    }
    private void importProfile() {
        HudConfig.Profile p = HudConfig.parseProfile(client.keyboard.getClipboard());
        if (p == null) { SaviraToasts.show("Profile", "Kein Profil in der Zwischenablage"); return; }
        p.name = freeName(p.name);
        SaviraClient.config.profiles().add(p); persist();
        SaviraToasts.show("Profile", p.name + " importiert");
    }
    private void duplicateProfile(int index) {
        HudConfig cfg = SaviraClient.config;
        if (index == cfg.activeProfile) storeActive();
        HudConfig.Profile copy = HudConfig.parseProfile(HudConfig.export(cfg.profiles().get(index)));
        if (copy == null) return;
        copy.name = freeName(cfg.profiles().get(index).name + " Kopie");
        cfg.profiles().add(index + 1, copy);
        if (cfg.activeProfile > index) cfg.activeProfile++;
        persist();
        SaviraToasts.show("Profile", copy.name + " angelegt");
    }
    private void deleteProfile(int index) {
        HudConfig cfg = SaviraClient.config;
        if (cfg.profiles().size() <= 1) return;
        String name = cfg.profiles().remove(index).name;
        if (index == cfg.activeProfile) { cfg.activeProfile = 0; cfg.apply(cfg.profiles().get(0)); }
        else if (cfg.activeProfile > index) cfg.activeProfile--;
        persist();
        SaviraToasts.show("Profile", name + " gelöscht");
    }

    // ---------- Waypoints ----------
    private void renderWaypoints(DrawContext c) {
        List<HudConfig.Waypoint> list = Waypoints.listed();
        float listTop = bodyTop;
        startClip(c, mainX, listTop, mainX + mainW, bodyBottom);
        float y = intro(c, scrollBody(listTop + 16), "Markiere Orte in deiner Welt. Sichtbare Wegpunkte erscheinen im Richtungs-HUD.");
        if (list.isEmpty()) {
            String line = client.world == null ? "Wegpunkte setzt du in einer Welt mit „Hier setzen“." : "Noch keine Wegpunkte in dieser Welt. Setze einen mit „Hier setzen“.";
            MenuType.centered(c, SILK, line, mainX + mainW / 2f, y + 44, 12, 0xFF74777E, .02f, u);
            y += 90;
        }
        for (int i = 0; i < list.size(); i++) {
            float ki = svIn(c, i + 1);
            waypointRow(c, list.get(i), y);
            svOut(c, ki);
            y += 62 + 8;
        }
        endClip(c);
        endBody(c, listTop, y + 10);
    }
    private void waypointRow(DrawContext c, HudConfig.Waypoint wp, float y) {
        float x = mainX + PAD_X, w = mainW - 2 * PAD_X, h = 62, mid = y + h / 2f;
        box(c, x, y, w, h, over(x, y, w, h) ? 0x0FFFFFFF : 0x08FFFFFF);
        frame(c, x, y, w, h, 0x14FFFFFF);
        // Colour: a click takes the next one.
        float sx = x + 14;
        box(c, sx, mid - 13, 26, 26, 0xFF000000 | wp.color);
        frame(c, sx, mid - 13, 26, 26, over(sx, mid - 13, 26, 26) ? 0xCCFFFFFF : 0x59000000);
        hit(sx, mid - 13, 26, 26, "Farbe: " + wp.name, () -> {
            SaviraSounds.play(SaviraSounds.Sound.CLICK);
            int i = 0;
            for (int k = 0; k < Waypoints.COLORS.length; k++) if (Waypoints.COLORS[k] == wp.color) i = k;
            wp.color = Waypoints.COLORS[(i + 1) % Waypoints.COLORS.length]; persist();
        });
        float tx = sx + 26 + 14, right = x + w - 12, textW = right - 36 - 14 - 40 - 14 - tx;
        if (renamingNow(wp)) nameField(c, tx, mid, textW, 16);
        else {
            MenuType.middle(c, SILK, MenuType.fit(SILK, wp.name, 16, textW, u), tx, mid - 8, 16, 0xFFFFFFFF, .02f, u);
            int d = Waypoints.distance(wp);
            String sub = wp.x + " / " + wp.y + " / " + wp.z + " · " + Waypoints.dimensionLabel(wp.dimension) + (d >= 0 ? " · " + d + " m" : "");
            MenuType.middle(c, SILK, MenuType.fit(SILK, sub, 10, textW, u), tx, mid + 12, 10, 0xFF8A8D94, .02f, u);
            hit(tx, mid - 18, Math.min(textW, MenuType.width(SILK, wp.name, 16, .02f, u) + 8), 22, "Umbenennen: " + wp.name, () -> rename(wp, () -> wp.name, v -> wp.name = v));
        }
        // Delete, and left of it whether it shows in the compass.
        float dx = right - 36;
        boolean dh = over(dx, mid - 18, 36, 36);
        box(c, dx, mid - 18, 36, 36, dh ? 0x26FF5A5A : 0x40000000);
        frame(c, dx, mid - 18, 36, 36, dh ? 0x80FF8A8A : 0x1FFFFFFF);
        icon(c, MenuType.TRASH, dx + 18, mid, 16, 0xFFFF8A8A);
        hit(dx, mid - 18, 36, 36, "Wegpunkt löschen: " + wp.name, () -> {
            SaviraSounds.play(SaviraSounds.Sound.OFF);
            SaviraClient.config.waypoints().remove(wp); persist();
            SaviraToasts.show("Wegpunkte", wp.name + " gelöscht");
        });
        square(c, dx - 14 - 40, mid - 10, wp.visible, "Sichtbar: " + wp.name, () -> {
            wp.visible = !wp.visible; persist();
            SaviraSounds.play(wp.visible ? SaviraSounds.Sound.ON : SaviraSounds.Sound.OFF);
        });
    }
    private void addWaypoint() {
        HudConfig.Waypoint wp = Waypoints.add();
        if (wp == null) { SaviraToasts.show("Wegpunkte", "Wegpunkte setzt du in einer Welt."); return; }
        HudConfig cfg = SaviraClient.config;
        boolean turnedOn = !cfg.direction;
        cfg.direction = true; persist();
        SaviraSounds.play(SaviraSounds.Sound.ON);
        SaviraToasts.show("Wegpunkte", wp.name + " gesetzt" + (turnedOn ? " · Richtungs-HUD an" : ""));
        scroll = scrollPos = 0;
        rename(wp, () -> wp.name, v -> wp.name = v);
    }

    // ---------- Friends ----------
    private void renderFriends(DrawContext c) {
        float listTop = bodyTop;
        startClip(c, mainX, listTop, mainX + mainW, bodyBottom);
        float y = intro(c, scrollBody(listTop + 16), "Wer gerade online ist und wo gespielt wird. Freunde hinzufügen und chatten kannst du im Launcher.");
        float cx = mainX + mainW / 2f;
        if (!SaviraApi.available()) MenuType.centered(c, SILK, "Starte das Spiel über den Savira-Launcher, um deine Freunde zu sehen.", cx, y + 44, 12, 0xFF74777E, .02f, u);
        else if (friends == null) MenuType.centered(c, SILK, "Freunde werden geladen …", cx, y + 44, 12, 0xFF74777E, .02f, u);
        else if (friends.isEmpty()) MenuType.centered(c, SILK, "Noch keine Freunde. Füge Freunde im Launcher hinzu.", cx, y + 44, 12, 0xFF74777E, .02f, u);
        else {
            float colW = (mainW - 2 * PAD_X - 10) / 2f;
            for (int i = 0; i < friends.size(); i++) {
                float ki = svIn(c, i + 1);
                friendRow(c, friends.get(i), mainX + PAD_X + (i % 2) * (colW + 10), y + (i / 2) * (62 + 8), colW);
                svOut(c, ki);
            }
            y += (friends.size() + 1) / 2 * (62 + 8);
        }
        endClip(c);
        endBody(c, listTop, y + 60);
    }
    private static String str(com.google.gson.JsonObject o, String key) { return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : ""; }
    private void friendRow(DrawContext c, com.google.gson.JsonObject f, float x, float y, float w) {
        float h = 62, mid = y + h / 2f;
        boolean online = f.has("online") && f.get("online").getAsBoolean();
        String presence = str(f, "presence"), name = str(f, "name"), server = str(f, "server");
        int dot = !online ? 0xFF5B5E65 : switch (presence) { case "away" -> 0xFFF2C94C; case "busy" -> 0xFFFF5A5F; default -> 0xFF3ECF5A; };
        String status = !online ? "Offline"
            : presence.equals("away") ? "Abwesend" : presence.equals("busy") ? "Bitte nicht stören"
            : str(f, "activity").equals("game") ? (server.isEmpty() ? "Im Spiel" : "Spielt auf " + server) : "Im Launcher";
        box(c, x, y, w, h, 0x08FFFFFF);
        frame(c, x, y, w, h, 0x14FFFFFF);
        // The friend's head from their skin, if the game knows it, else a tile with the initial.
        float hx = x + 14, hy = mid - 17;
        box(c, hx, hy, 34, 34, 0x40000000);
        String uuid = str(f, "uuid");
        boolean drawn = false;
        if (!uuid.isEmpty() && client.getNetworkHandler() != null) {
            try {
                var entry = client.getNetworkHandler().getPlayerListEntry(java.util.UUID.fromString(uuid));
                if (entry != null) {
                    c.draw();
                    c.getMatrices().push();
                    c.getMatrices().translate(hx + 1, hy + 1, 0);
                    c.getMatrices().scale(32 / 8f, 32 / 8f, 1);
                    PlayerSkinDrawer.draw(c, entry.getSkinTextures(), 0, 0, 8);
                    c.getMatrices().pop();
                    drawn = true;
                }
            } catch (IllegalArgumentException ignored) { }
        }
        if (!drawn) MenuType.centered(c, SILK, name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT), hx + 17, mid, 16, 0xFFC9CBD0, 0, u);
        box(c, hx + 34 - 9, hy + 34 - 9, 11, 11, 0xFF15171C);
        box(c, hx + 34 - 7, hy + 34 - 7, 7, 7, dot);
        float tx = hx + 34 + 14, tw = x + w - 14 - tx;
        MenuType.middle(c, SILK, MenuType.fit(SILK, name, 16, tw, u), tx, mid - 8, 16, online ? 0xFFFFFFFF : 0xFFA9ACB3, .02f, u);
        MenuType.middle(c, SILK, MenuType.fit(SILK, status, 10, tw, u), tx, mid + 12, 10, online ? 0xFF8A8D94 : 0xFF5B5E65, .02f, u);
    }

    // ---------- A mod's settings ----------
    private void renderDetail(DrawContext c) {
        DesignTheme t = t();
        HudModule m = editing;
        float titleBottom = bodyTop;
        float listTop = titleBottom;
        startClip(c, mainX, listTop, mainX + mainW, bodyBottom);
        float innerW = mainW - 2 * PAD_X;
        float cy = intro(c, scrollBody(listTop + 16), m.description) - 11;
        List<Section> sections = sections(m);
        for (int i = 0; i < sections.size(); i++) {
            float ki = svIn(c, i + 1);
            cy = section(c, sections.get(i), mainX + PAD_X, cy, innerW);
            svOut(c, ki);
        }
        if (previewable(m)) {
            float ki = svIn(c, sections.size() + 1);
            cy = preview(c, m, mainX + PAD_X, cy, innerW);
            svOut(c, ki);
        }
        endClip(c);
        endBody(c, listTop, cy + 16);
    }

    /** The sections of a module's settings page. */
    private List<Section> sections(HudModule m) {
        HudConfig cfg = SaviraClient.config;
        List<Section> out = new ArrayList<>();
        switch (m) {
            case ICON -> {
                out.add(new Section("Icon", List.of(new Row("Icon", Kind.ICONS, null))));
                out.add(new Section("Anzeige", List.of(
                    toggleRow("Im Nametag anzeigen", () -> cfg.iconNametag, () -> cfg.iconNametag = !cfg.iconNametag),
                    toggleRow("In Tab-Liste anzeigen", () -> cfg.iconTablist, () -> cfg.iconTablist = !cfg.iconTablist),
                    toggleRow("Abstand zum Namen", () -> cfg.iconSpace, () -> cfg.iconSpace = !cfg.iconSpace))));
            }
            case NAMETAG -> out.add(new Section("Nametag", List.of(
                toggleRow("In F5 anzeigen", () -> cfg.nametagF5, () -> cfg.nametagF5 = !cfg.nametagF5),
                toggleRow("Textschatten", () -> cfg.nametagShadow, () -> cfg.nametagShadow = !cfg.nametagShadow),
                toggleRow("Kein Hintergrund", () -> cfg.nametagNoBackground, () -> cfg.nametagNoBackground = !cfg.nametagNoBackground))));
            case LIGHT_LEVEL -> {
                out.add(new Section("Allgemein", List.of(
                    new Row("Taste", Kind.KEY, SaviraClient.lightKey),
                    new Row("Reichweite", Kind.SLIDER, new Slider(1, 32, 1, 16, () -> cfg.lightRange, v -> { cfg.lightRange = (int) v; LightLevel.rescanNow(); }, v -> Integer.toString((int) v))))));
                List<Row> look = new ArrayList<>();
                look.add(new Row("Modus", Kind.ENUM, new Cycle(() -> LightLevel.Mode.parse(cfg.lightMode).label, step -> cfg.lightMode = LightLevel.Mode.parse(cfg.lightMode).next(step).name())));
                LightLevel.Mode mode = LightLevel.Mode.parse(cfg.lightMode);
                if (mode == LightLevel.Mode.NUMBER) look.add(new Row("Textgröße", Kind.SLIDER, new Slider(.5, 2, .1, 1, () -> cfg.lightTextSize, v -> cfg.lightTextSize = (float) v, v -> String.format(Locale.ROOT, "%.1f", v))));
                if (mode == LightLevel.Mode.FILL) look.add(new Row("Deckkraft", Kind.SLIDER, new Slider(.1, 1, .05, .4, () -> cfg.lightAlpha, v -> cfg.lightAlpha = (float) v, v -> String.format(Locale.ROOT, "%.2f", v))));
                look.add(toggleRow("Nur Spawnbare", () -> cfg.lightOnlySpawnable, () -> { cfg.lightOnlySpawnable = !cfg.lightOnlySpawnable; LightLevel.rescanNow(); }));
                out.add(new Section("Anzeige", look));
                out.add(new Section("Farben", List.of(
                    new Row("Spawnbar", Kind.COLOR, new Swatch(() -> cfg.lightColorSpawnable, v -> cfg.lightColorSpawnable = v)),
                    new Row("Nachts spawnbar", Kind.COLOR, new Swatch(() -> cfg.lightColorNight, v -> cfg.lightColorNight = v)),
                    new Row("Sicher", Kind.COLOR, new Swatch(() -> cfg.lightColorSafe, v -> cfg.lightColorSafe = v)))));
            }
            case EMOTES -> {
                String[][] seen = {{"ALL", "Alle"}, {"FRIENDS", "Freunde"}, {"NONE", "Niemand"}};
                out.add(new Section("Allgemein", List.of(
                    new Row("Taste", Kind.KEY, SaviraClient.emoteKey),
                    new Row("Interaktions-Taste", Kind.KEY, SaviraClient.emoteJoinKey),
                    new Row("Emotes sichtbar für", Kind.ENUM, new Cycle(() -> Arrays.stream(seen).filter(v -> v[0].equals(cfg.emoteVisibility)).map(v -> v[1]).findFirst().orElse("Alle"), step -> {
                        int i = 0;
                        for (int k = 0; k < seen.length; k++) if (seen[k][0].equals(cfg.emoteVisibility)) i = k;
                        cfg.emoteVisibility = seen[Math.floorMod(i + step, seen.length)][0];
                    })),
                    toggleRow("Automatisch wechseln", () -> cfg.emoteAutoSwitch, () -> cfg.emoteAutoSwitch = !cfg.emoteAutoSwitch),
                    toggleRow("Ego-Perspektive erlauben", () -> cfg.emoteFirstPerson, () -> cfg.emoteFirstPerson = !cfg.emoteFirstPerson))));
                out.add(new Section("Einstellungen", List.of(
                    new Row("Sound-Spieler-Limit", Kind.SLIDER, new Slider(1, 20, 1, 6, () -> cfg.emoteSoundLimit, v -> cfg.emoteSoundLimit = (int) v, v -> Integer.toString((int) v))),
                    new Row("Audio-Reichweite", Kind.SLIDER, new Slider(4, 64, 1, 16, () -> cfg.emoteAudioRange, v -> cfg.emoteAudioRange = (int) v, v -> Integer.toString((int) v))),
                    toggleRow("Immersive Emotes", () -> cfg.emoteImmersive, () -> cfg.emoteImmersive = !cfg.emoteImmersive),
                    toggleRow("Emote-Sounds", () -> cfg.emoteSounds, () -> cfg.emoteSounds = !cfg.emoteSounds))));
            }
            case DIRECTION -> {
                out.addAll(styleSections(m));
                out.add(1, new Section("Kompass", List.of(
                    new Row("Breite", Kind.SLIDER, new Slider(100, 400, 10, 200, () -> cfg.directionWidth, v -> cfg.directionWidth = (int) v, v -> Integer.toString((int) v))),
                    new Row("Sichtfeld", Kind.SLIDER, new Slider(60, 180, 5, 120, () -> cfg.directionFov, v -> cfg.directionFov = (int) v, v -> (int) v + "°")),
                    toggleRow("Zwischenrichtungen", () -> cfg.directionInter, () -> cfg.directionInter = !cfg.directionInter),
                    toggleRow("Striche", () -> cfg.directionTicks, () -> cfg.directionTicks = !cfg.directionTicks),
                    toggleRow("Kanten ausblenden", () -> cfg.directionFade, () -> cfg.directionFade = !cfg.directionFade))));
            }
            default -> out.addAll(styleSections(m));
        }
        if (m == HudModule.ZOOM) out.add(1, new Section("Steuerung", List.of(new Row("Taste", Kind.KEY, SaviraClient.zoomKey))));
        return out;
    }
    private Row toggleRow(String label, BooleanSupplier get, Runnable flip) { return new Row(label, Kind.TOGGLE, new Toggle(get, flip)); }

    /** Look of a HUD element: scale, background, colours, corners, text. */
    private List<Section> styleSections(HudModule m) {
        HudConfig cfg = SaviraClient.config;
        HudConfig.Style style = cfg.style(m);
        HudConfig.Placement placement = cfg.placement(m);
        HudBackground bg = HudBackground.parse(style.background);
        List<Row> look = new ArrayList<>();
        look.add(new Row("HUD-Skalierung", Kind.SLIDER, new Slider(50, 200, 5, 100, () -> Math.round(placement.size * 100), v -> placement.size = (float) (v / 100), v -> Math.round(v) + "%")));
        look.add(new Row("Hintergrund", Kind.ENUM, new Cycle(() -> HudBackground.parse(style.background).label, step -> style.background = HudBackground.parse(style.background).next(step).name())));
        if (bg.coloured) {
            look.add(new Row("Hintergrundfarbe", Kind.COLOR, new Swatch(() -> style.backgroundColor & 0xFFFFFF, v -> style.backgroundColor = (style.backgroundColor & 0xFF000000) | (v & 0xFFFFFF))));
            if (bg == HudBackground.COLOR) look.add(new Row("Deckkraft", Kind.SLIDER, new Slider(10, 100, 5, 70, () -> Math.round((style.backgroundColor >>> 24) / 2.55), v -> style.backgroundColor = ((int) Math.round(v * 2.55) << 24) | (style.backgroundColor & 0xFFFFFF), v -> Math.round(v) + "%")));
        }
        if (bg.rounded) look.add(new Row("Ecken", Kind.SLIDER, new Slider(0, 8, 1, 3, () -> style.radius, v -> style.radius = (int) v, v -> Integer.toString((int) v))));
        List<Row> text = new ArrayList<>();
        if (m.textual()) text.add(new Row("Text", Kind.TEXT, new Field(() -> style.text != null ? style.text : m.defaultText(), v -> style.text = v.isBlank() || v.equals(m.defaultText()) ? null : v, m.defaultText())));
        text.add(new Row("Textfarbe", Kind.COLOR, new Swatch(() -> style.textColor & 0xFFFFFF, v -> style.textColor = 0xFF000000 | v)));
        text.add(toggleRow("Textschatten", () -> style.textShadow, () -> style.textShadow = !style.textShadow));
        return List.of(new Section("Anzeige", look), new Section("Text", text));
    }

    private void resetModule(HudModule m) {
        HudConfig cfg = SaviraClient.config, fresh = new HudConfig();
        cfg.styles.remove(m.name());
        cfg.placement(m).size = 1f;
        switch (m) {
            case ICON -> { cfg.iconType = fresh.iconType; cfg.iconNametag = cfg.iconTablist = cfg.iconSpace = true; }
            case NAMETAG -> { cfg.nametagF5 = true; cfg.nametagShadow = cfg.nametagNoBackground = false; }
            case LIGHT_LEVEL -> {
                cfg.lightRange = fresh.lightRange; cfg.lightMode = fresh.lightMode; cfg.lightOnlySpawnable = fresh.lightOnlySpawnable;
                cfg.lightTextSize = fresh.lightTextSize; cfg.lightAlpha = fresh.lightAlpha;
                cfg.lightColorSpawnable = fresh.lightColorSpawnable; cfg.lightColorNight = fresh.lightColorNight; cfg.lightColorSafe = fresh.lightColorSafe;
                LightLevel.rescanNow();
            }
            case EMOTES -> {
                cfg.emoteAutoSwitch = fresh.emoteAutoSwitch; cfg.emoteImmersive = fresh.emoteImmersive; cfg.emoteSounds = fresh.emoteSounds;
                cfg.emoteFirstPerson = fresh.emoteFirstPerson; cfg.emoteSoundLimit = fresh.emoteSoundLimit; cfg.emoteAudioRange = fresh.emoteAudioRange;
                cfg.emoteVisibility = fresh.emoteVisibility;
                resetKey(SaviraClient.emoteKey); resetKey(SaviraClient.emoteJoinKey);
            }
            case ZOOM -> resetKey(SaviraClient.zoomKey);
            case DIRECTION -> {
                cfg.directionWidth = fresh.directionWidth; cfg.directionFov = fresh.directionFov;
                cfg.directionInter = fresh.directionInter; cfg.directionTicks = fresh.directionTicks; cfg.directionFade = fresh.directionFade;
            }
            default -> { }
        }
        persist(); picker = null; typing = null;
        SaviraToasts.show(m.title, "Einstellungen zurückgesetzt");
    }
    private void resetKey(KeyBinding key) {
        key.setBoundKey(key.getDefaultKey());
        KeyBinding.updateKeysByCode(); client.options.write();
    }

    /** "— TITLE ———": a short line, the title in grey and a line to the end; returns where rows start. */
    private float sectionHead(DrawContext c, String title, float x, float y, float w) {
        float mid = y + 18 + 7, tw = MenuType.width(SILK, title, 12, .02f, u);
        box(c, x, mid, 22, 1, 0x40FFFFFF);
        MenuType.middle(c, SILK, title, x + 32, mid, 12, 0xFF8A8D94, .02f, u);
        box(c, x + 42 + tw, mid, w - 42 - tw, 1, 0x1FFFFFFF);
        return y + 18 + 14 + 10;
    }
    /** A section: its head, then rows in two columns (28 px apart); check boxes take one column, the rest both. */
    private float section(DrawContext c, Section s, float x, float y, float w) {
        List<float[]> places = new ArrayList<>();
        float rowY = 0, colW = (w - 28) / 2f;
        int half = 0;
        for (Row r : s.rows()) {
            float h = r.kind() == Kind.ICONS ? 112 : ROW_H;
            if (r.kind() == Kind.TOGGLE) {
                places.add(new float[] {half * (colW + 28), rowY, colW, h});
                if (++half == 2) { half = 0; rowY += h; }
            } else {
                if (half == 1) { half = 0; rowY += ROW_H; }
                places.add(new float[] {0, rowY, w, h});
                rowY += h;
            }
        }
        if (half == 1) rowY += ROW_H;
        float top = sectionHead(c, s.title().toUpperCase(Locale.ROOT), x, y, w);
        for (int i = 0; i < s.rows().size(); i++) {
            float[] p = places.get(i);
            row(c, s.rows().get(i), x + p[0], top + p[1], p[2], p[3]);
        }
        return top + rowY;
    }

    private void row(DrawContext c, Row r, float x, float y, float w, float h) {
        if (r.kind() == Kind.ICONS) { iconTiles(c, x, y); return; }
        float mid = y + h / 2f, right = x + w;
        float control = switch (r.kind()) {
            case SLIDER -> 110 + 10 + 190;
            case ENUM -> 190;
            case COLOR -> 28;
            case TOGGLE -> 22;
            case KEY -> 140;
            case TEXT -> 240;
            default -> 0;
        };
        MenuType.middle(c, SILK, MenuType.fit(SILK, r.label(), 13, Math.max(40, w - control - 14), u), x, mid, 13, 0xFFD6D8DD, .02f, u);
        switch (r.kind()) {
            case SLIDER -> slider(c, r.label(), (Slider) r.control(), right, mid);
            case ENUM -> cycle(c, r.label(), (Cycle) r.control(), right - 190, mid - 14);
            case COLOR -> swatch(c, r.label(), (Swatch) r.control(), right - 28, mid - 14);
            case TOGGLE -> {
                Toggle tg = (Toggle) r.control();
                toggle(c, right - 22, mid - 11, tg.get().getAsBoolean(), r.label(), r.label(), () -> {
                    tg.flip().run(); persist();
                    SaviraSounds.play(tg.get().getAsBoolean() ? SaviraSounds.Sound.ON : SaviraSounds.Sound.OFF);
                    SaviraToasts.show(page == Page.DETAIL && editing != null ? editing.title : "Einstellungen", r.label() + ": " + (tg.get().getAsBoolean() ? "an" : "aus"));
                });
            }
            case KEY -> keyButton(c, r.label(), (KeyBinding) r.control(), right - 140, mid - 14);
            case TEXT -> textBox(c, r.label(), (Field) r.control(), right - 240, mid - 14);
            default -> { }
        }
    }

    /** The design's number row: value box (84 px) with an × to reset, then the thin slider (190 px). */
    private void slider(DrawContext c, String label, Slider s, float right, float mid) {
        int ac = accent();
        double value = s.get().getAsDouble(), pct = Math.clamp((value - s.min()) / (s.max() - s.min()), 0, 1);
        float tx = right - 190, bx = tx - 10 - 110;
        // Track: 2 px in the accent, an 8 × 14 handle with a light edge.
        boolean sh = over(tx - 4, mid - 11, 198, 22) || sliding == s;
        box(c, tx, mid - 1, 190, 2, DesignTheme.alpha(ac, .35f));
        box(c, tx, mid - 1, (float) (190 * pct), 2, ac);
        float knob = (float) (tx + (190 - 8) * pct);
        box(c, knob, mid - 7, 8, 14, sh ? Paint.lerp(ac, 0xFFFFFFFF, .25f) : ac);
        frame(c, knob, mid - 7, 8, 14, accentLight());
        hit(tx - 4, mid - 11, 198, 22, label, () -> { sliding = s; slideX = tx; slideW = 190; slideTo(mouseX); });
        // Value box with the reset ×.
        box(c, bx, mid - 14, 110, 28, 0x59000000);
        frame(c, bx, mid - 14, 110, 28, 0x24FFFFFF);
        MenuType.middle(c, SILK, s.format().apply(value), bx + 8, mid, 12, 0xFFFFFFFF, .02f, u);
        box(c, bx + 84, mid - 14, 1, 28, 0x1AFFFFFF);
        boolean resetHover = over(bx + 84, mid - 14, 26, 28);
        icon(c, MenuType.X, bx + 97, mid, 10, resetHover ? 0xFFFFFFFF : 0xFF74777E);
        hit(bx + 84, mid - 14, 26, 28, label + " zurücksetzen", () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); s.set().accept(s.reset()); persist(); });
    }
    private void slideTo(double mx) {
        Slider s = sliding;
        if (s == null) return;
        double pct = Math.clamp((mx - slideX - 4) / (slideW - 8), 0, 1), raw = s.min() + pct * (s.max() - s.min());
        double snapped = Math.clamp(Math.round((raw - s.min()) / s.step()) * s.step() + s.min(), s.min(), s.max());
        s.set().accept(Math.round(snapped * 1000) / 1000.0);
    }

    /** "‹ Option ›" in a 190 px box tinted and framed in the accent. */
    private void cycle(DrawContext c, String label, Cycle cy, float x, float y) {
        int ac = accent();
        box(c, x, y, 190, 28, DesignTheme.alpha(ac, .1f));
        frame(c, x, y, 190, 28, ac);
        frame(c, x + .5f, y + .5f, 189, 27, ac);
        boolean left = over(x, y, 28, 28), right = over(x + 162, y, 28, 28);
        icon(c, MenuType.CARET_LEFT, x + 14, y + 14, 11, left ? 0xFFFFFFFF : accentLight());
        icon(c, MenuType.CARET_RIGHT, x + 176, y + 14, 11, right ? 0xFFFFFFFF : accentLight());
        MenuType.centered(c, SILK, MenuType.fit(SILK, cy.value().get(), 11, 130, u), x + 95, y + 14, 11, 0xFFFFFFFF, .02f, u);
        hit(x, y, 28, 28, label + " zurück", () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); cy.step().accept(-1); persist(); });
        hit(x + 28, y, 162, 28, label, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); cy.step().accept(1); persist(); });
    }

    private void swatch(DrawContext c, String label, Swatch s, float x, float y) {
        box(c, x, y, 28, 28, 0xFF000000 | s.get().getAsInt());
        frame(c, x, y, 28, 28, 0x4D000000);
        frame(c, x - 1, y - 1, 30, 30, over(x, y, 28, 28) ? 0x99FFFFFF : 0x33FFFFFF);
        hit(x, y, 28, 28, label, () -> {
            SaviraSounds.play(SaviraSounds.Sound.CLICK);
            typing = null;
            float px0 = Math.clamp(x - ColorPicker.W - 10, mainX + 8, mainX + mainW - ColorPicker.W - 8);
            float py0 = Math.clamp(y - 60, wy + 8, wy + wh - ColorPicker.H - 8);
            picker = new ColorPicker(Math.round(px0), Math.round(py0), s.get().getAsInt(), v -> s.set().accept(v & 0xFFFFFF));
        });
    }

    private void keyButton(DrawContext c, String label, KeyBinding key, float x, float y) {
        boolean wait = listening == key;
        String shown = wait ? "Taste …" : key.isUnbound() ? "Keine" : key.getBoundKeyLocalizedText().getString();
        box(c, x, y, 140, 28, wait ? DesignTheme.alpha(accent(), .12f) : 0x59000000);
        frame(c, x, y, 140, 28, wait ? accent() : over(x, y, 140, 28) ? 0x66FFFFFF : 0x24FFFFFF);
        MenuType.centered(c, SILK, MenuType.fit(SILK, shown, 11, 124, u), x + 70, y + 14, 11, 0xFFFFFFFF, .02f, u);
        hit(x, y, 140, 28, label, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); listening = listening == key ? null : key; });
    }

    private void textBox(DrawContext c, String label, Field f, float x, float y) {
        boolean focused = typing == f;
        box(c, x, y, 240, 28, 0x59000000);
        frame(c, x, y, 240, 28, focused ? accent() : over(x, y, 240, 28) ? 0x66FFFFFF : 0x24FFFFFF);
        inputText(c, SILK, focused ? buffer : f.get().get(), f.placeholder(), x + 9, y + 14, 222, focused, 12);
        hit(x, y, 240, 28, label, () -> focus(f));
    }
    private void inputText(DrawContext c, MenuType.Face face, String value, String placeholder, float x, float mid, float maxW, boolean focused) { inputText(c, face, value, placeholder, x, mid, maxW, focused, 14); }
    /** Typed text (its end stays visible) with a blinking caret, or the placeholder. */
    private void inputText(DrawContext c, MenuType.Face face, String value, String placeholder, float x, float mid, float maxW, boolean focused, float size) {
        float sp = face == SILK ? .02f : 0;
        String shown = value;
        while (shown.length() > 1 && MenuType.width(face, shown, size, sp, u) > maxW - 4) shown = shown.substring(1);
        if (value.isEmpty() && !focused) MenuType.middle(c, face, MenuType.fit(face, placeholder, size, maxW, u), x, mid, size, 0xFF74777E, sp, u);
        else MenuType.middle(c, face, shown, x, mid, size, 0xFFFFFFFF, sp, u);
        if (focused && Util.getMeasuringTimeMs() / 530 % 2 == 0) box(c, x + (shown.isEmpty() ? 0 : MenuType.width(face, shown, size, sp, u) + 1), mid - size * .6f, 1, size * 1.2f, 0xFFFFFFFF);
    }

    /** Icon module: the three icons as tiles. */
    private void iconTiles(DrawContext c, float x, float y) {
        DesignTheme t = t();
        float tile = 72, gx = x;
        for (SaviraIcon.Type type : SaviraIcon.TYPES) {
            boolean chosen = SaviraIcon.current() == type, hover = over(gx, y + 10, tile, tile + 22);
            box(c, gx, y + 10, tile, tile, chosen ? DesignTheme.alpha(accent(), .14f) : 0x40000000);
            frame(c, gx, y + 10, tile, tile, chosen ? accent() : hover ? 0x66FFFFFF : 0x24FFFFFF);
            c.draw();
            c.getMatrices().push();
            c.getMatrices().translate(gx + tile / 2f - 24, y + 10 + tile / 2f - 24, 0);
            c.getMatrices().scale(1.5f, 1.5f, 1);
            if (type.tint() == 0) MenuStyle.logo(c, 0, 0, 2, 0xFFFFFFFF, false);
            else MenuStyle.logoTinted(c, 0, 0, 2, type.tint());
            c.getMatrices().pop();
            MenuType.centered(c, SILK, type.label(), gx + tile / 2f, y + 10 + tile + 11, 10, chosen ? accentLight() : 0xFF8A8D94, .02f, u);
            hit(gx, y + 10, tile, tile + 22, "Icon: " + type.label(), () -> {
                SaviraSounds.play(SaviraSounds.Sound.CLICK);
                SaviraClient.config.iconType = type.id(); persist();
                SaviraToasts.show("Icon", "Icon aktualisiert: " + type.label());
            });
            gx += tile + 12;
        }
    }

    private static boolean previewable(HudModule m) { return m.onHud() || m == HudModule.ICON || m == HudModule.NAMETAG; }
    /** Live preview of the HUD element, or of the name with the icon. */
    private float preview(DrawContext c, HudModule m, float x, float y, float w) {
        DesignTheme t = t();
        float top = sectionHead(c, "VORSCHAU", x, y, w);
        float bx = x, by = top + 2, bw = w, bh = 96, h = by + bh - y;
        box(c, bx, by, bw, bh, 0x40000000);
        frame(c, bx, by, bw, bh, 0x14FFFFFF);
        c.draw();
        if (m == HudModule.ICON || m == HudModule.NAMETAG) {
            HudConfig cfg = SaviraClient.config;
            Text name = Text.literal(client.getSession().getUsername());
            Text shown = m == HudModule.ICON
                ? (cfg.icon ? Text.empty().append(SaviraIcon.glyph(SaviraIcon.current())).append(cfg.iconSpace ? " " : "").append(name) : name)
                : SaviraIcon.decorate(name, client.getSession().getUuidOrNull(), false);
            int tw = textRenderer.getWidth(shown);
            c.getMatrices().push();
            c.getMatrices().translate(bx + bw / 2f, by + bh / 2f - 9, 0);
            c.getMatrices().scale(2f, 2f, 1f);
            boolean plain = m == HudModule.NAMETAG && cfg.nametag && cfg.nametagNoBackground;
            if (!plain) c.fill(-tw / 2 - 2, -2, tw / 2 + 2, 9, 0x40000000);
            c.drawText(textRenderer, shown, -tw / 2, 0, 0xFFFFFFFF, m == HudModule.ICON || cfg.nametag && cfg.nametagShadow);
            c.getMatrices().pop();
            if (m == HudModule.NAMETAG && cfg.nametag && !cfg.nametagF5) MenuType.centered(c, INTER, "Dein Nametag ist in F5 ausgeblendet", bx + bw / 2f, by + bh - 14, 12, t.mu(), 0, u);
        } else SaviraHud.renderPreview(c, m, Math.round(bx + 8), Math.round(by + 8), Math.round(bw - 16), Math.round(bh - 16));
        return y + h;
    }

    // ---------- Cosmetics: the way to the shop ----------
    private void renderSoon(DrawContext c, String title, char glyph, String line, String sub) {
        float listTop = bodyTop;
        startClip(c, mainX, listTop, mainX + mainW, bodyBottom);
        float y = intro(c, scrollBody(listTop + 16), line + " " + sub);
        float x = mainX + PAD_X, w = mainW - 2 * PAD_X;
        record Way(char glyph, String title, String text, String button, String hitLabel, Runnable run) {}
        List<Way> ways = List.of(
            new Way(MenuType.SHIRT, "Cosmetics-Shop", "Flügel und Hüte ansehen, kaufen und anlegen.", "Shop", "Cosmetics-Shop öffnen", () -> client.setScreen(new SaviraShopScreen(SaviraShopScreen.Nav.FEATURED))),
            new Way(MenuType.USERS, "Meine Items", "Was du besitzt, anlegen oder ablegen.", "Garderobe", "Garderobe öffnen", () -> client.setScreen(new SaviraShopScreen(SaviraShopScreen.Nav.OWNED))),
            new Way(MenuType.SMILEY, "Emotes", "Winken, Tanzen und mehr: im Emote-Rad.", "Emote-Rad", "Emote-Rad öffnen", () -> client.setScreen(new EmoteWheelScreen())));
        for (int i = 0; i < ways.size(); i++) {
            Way way = ways.get(i);
            float ki = svIn(c, i + 1), mid = y + 31;
            box(c, x, y, w, 62, 0x08FFFFFF);
            frame(c, x, y, w, 62, 0x14FFFFFF);
            box(c, x + 14, mid - 20, 40, 40, i == 0 ? DesignTheme.alpha(accent(), .2f) : 0x0DFFFFFF);
            frame(c, x + 14, mid - 20, 40, 40, i == 0 ? DesignTheme.alpha(accent(), .45f) : 0x14FFFFFF);
            icon(c, way.glyph(), x + 34, mid, 20, i == 0 ? accentLight() : 0xFFC9CBD0);
            MenuType.middle(c, SILK, way.title(), x + 68, mid - 8, 16, 0xFFFFFFFF, .02f, u);
            MenuType.middle(c, SILK, way.text(), x + 68, mid + 12, 10, 0xFF8A8D94, .02f, u);
            tinted(c, x + w - 12, mid, (char) 0, way.button(), way.hitLabel(), way.run());
            svOut(c, ki);
            y += 62 + 8;
        }
        endClip(c);
        endBody(c, listTop, y + 10);
    }

    // ---------- Menu settings ----------
    private void renderSettings(DrawContext c) {
        HudConfig cfg = SaviraClient.config;
        float listTop = bodyTop;
        startClip(c, mainX, listTop, mainX + mainW, bodyBottom);
        float x = mainX + PAD_X, w = mainW - 2 * PAD_X;
        float y = intro(c, scrollBody(listTop + 16), "Farbe und Verhalten des Mod-Menüs und des HUD-Editors.") - 11;

        // Accent: the launcher's first, then the design's thirteen.
        List<DesignTheme.Accent> options = new ArrayList<>();
        options.add(null);
        options.addAll(DesignTheme.ACCENTS);
        float k1 = svIn(c, 1);
        float top = sectionHead(c, "AKZENTFARBE", x, y, w);
        int perRow = Math.max(1, (int) ((w + 8) / 42)), lines = (options.size() + perRow - 1) / perRow;
        for (int i = 0; i < options.size(); i++) {
            DesignTheme.Accent a = options.get(i);
            float sx = x + (i % perRow) * 42, sy = top + 4 + (i / perRow) * 42;
            boolean chosen = a == null ? cfg.menuAccent.isEmpty() : a.name().equals(cfg.menuAccent);
            int color = a == null ? MenuStyle.launcherAccent() : DesignTheme.oklch(a.l(), a.c(), a.h(), 1);
            String name = a == null ? "Launcher" : a.name();
            float lift = approach("acc:" + name, over(sx, sy, 34, 34) ? 1 : 0) * 2;
            box(c, sx, sy - lift, 34, 34, color);
            int ink = DesignTheme.oklch(.18f, .02f, 268, 1);
            if (chosen) { frame(c, sx - 2, sy - lift - 2, 38, 38, 0xFFFFFFFF); icon(c, MenuType.CHECK, sx + 17, sy - lift + 17, 14, ink); }
            else if (a == null) MenuType.centered(c, SILK, "L", sx + 17, sy - lift + 17, 11, ink, 0, u);
            hit(sx, sy, 34, 34, "Akzent: " + name, () -> {
                SaviraSounds.play(SaviraSounds.Sound.CLICK);
                cfg.menuAccent = a == null ? "" : a.name(); persist();
            });
        }
        svOut(c, k1);
        y = top + 4 + lines * 42;

        // Behaviour: animations, blur, interface sounds.
        float k2 = svIn(c, 2);
        y = section(c, new Section("Verhalten", List.of(
            toggleRow("Animationen", () -> cfg.menuAnimations, () -> cfg.menuAnimations = !cfg.menuAnimations),
            toggleRow("Hintergrund-Unschärfe", () -> cfg.menuBlur, () -> cfg.menuBlur = !cfg.menuBlur),
            toggleRow("UI-Sounds", () -> cfg.uiSounds, () -> cfg.uiSounds = !cfg.uiSounds))), x, y, w);
        svOut(c, k2);
        endClip(c);
        endBody(c, listTop, y + 16);
    }

    // ---------- HUD editor ----------
    private void renderEditor(DrawContext c, int mx, int my) {
        DesignTheme t = t();
        HudConfig cfg = SaviraClient.config;
        // The design's grid over the slightly darkened game.
        c.fill(0, 0, width, height, 0x40000000);
        float step = 32 * u;
        for (float gx = step; gx < width; gx += step) c.fill(Math.round(gx), 0, Math.round(gx) + 1, height, 0x14FFFFFF);
        for (float gy = step; gy < height; gy += step) c.fill(0, Math.round(gy), width, Math.round(gy) + 1, 0x14FFFFFF);
        if (cfg.snap) {
            c.fill(width / 2, 0, width / 2 + 1, height, DesignTheme.alpha(t.ac(), .5f));
            c.fill(0, height / 2, width, height / 2 + 1, DesignTheme.alpha(t.ac(), .5f));
        }
        SaviraHud.renderModules(c, true);
        for (HudModule module : HudModule.values()) {
            if (!module.enabled() || !module.onHud()) continue;
            SaviraHud.Bounds b = SaviraHud.bounds(module, width, height);
            boolean hover = b.contains(mx, my) || onRemove(b, mx, my), focus = module == selected || module == dragging;
            int color = focus || hover ? t.ac() : DesignTheme.alpha(0xFFFFFFFF, .35f);
            c.drawBorder(b.x() - 3, b.y() - 3, b.width() + 6, b.height() + 6, color);
            c.fill(b.x() + b.width() - 1, b.y() + b.height() - 1, b.x() + b.width() + 4, b.y() + b.height() + 4, color);
            int rx = b.x() + b.width() - 2, ry = b.y() - 7;
            c.fill(rx, ry, rx + 7, ry + 7, onRemove(b, mx, my) ? 0xFFE5484D : 0xC0B23A3E);
            for (int i = 0; i < 5; i++) { c.fill(rx + 1 + i, ry + 1 + i, rx + 2 + i, ry + 2 + i, 0xFFFFFFFF); c.fill(rx + 5 - i, ry + 1 + i, rx + 6 - i, ry + 2 + i, 0xFFFFFFFF); }
            // The element's name beside it, in the accent, as in the design.
            c.getMatrices().push();
            c.getMatrices().translate(0, 0, 300);
            c.getMatrices().scale(u, u, 1);
            String name = module.title.toUpperCase(Locale.ROOT);
            float nw = width(SILK, name, 9) + 10, nx = (b.x() + b.width() + 9) / u, ny = b.y() / u;
            if (nx + nw > sw) nx = (b.x() - 9) / u - nw;
            box(c, nx, ny, nw, 16, t.ac());
            caps(c, name, nx + 5, ny + 8, 9, t.acx(), .06f);
            c.draw();
            c.getMatrices().pop();
        }
        // Toolbar at the top.
        c.getMatrices().push();
        c.getMatrices().translate(0, 0, 400);
        c.getMatrices().scale(u, u, 1);
        String hint = selected == null ? "Elemente ziehen · Mausrad: Größe · R-Shift beendet" : selected.title + " · " + Math.round(cfg.placement(selected).size * 100) + " % · Pfeile: verschieben";
        String grid = cfg.snap ? "RASTER: AN" : "RASTER: AUS";
        float hintW = MenuType.width(INTER, hint, 13, u);
        float barW = 16 + 18 + 12 + MenuType.width(PIXEL, "HUD-Editor", 18, u) + 12 + hintW + 12 + buttonWidth((char) 0, grid) + 8 + buttonWidth(MenuType.RESET, "STANDARD") + 8 + buttonWidth((char) 0, "FERTIG") + 8, barH = 47;
        float bx = sw / 2f - barW / 2f, by = 16, mid = by + barH / 2f;
        box(c, bx, by, barW, barH, DesignTheme.alpha(t.bg(), .9f));
        frame(c, bx, by, barW, barH, t.line());
        float x = bx + 16;
        MenuType.icon(c, MenuType.LIGHTNING, x + 9, mid, 18, t.act(), true, u);
        x += 30;
        MenuType.middle(c, PIXEL, "HUD-Editor", x, mid, 18, t.tx(), u);
        x += MenuType.width(PIXEL, "HUD-Editor", 18, u) + 12;
        MenuType.middle(c, INTER, hint, x, mid, 13, t.mu(), u);
        x += hintW + 12;
        x += button(c, x, by + 8, 31, (char) 0, grid, false, cfg.snap ? "Raster: AN" : "Raster: AUS", () -> { cfg.snap = !cfg.snap; persist(); }) + 8;
        x += button(c, x, by + 8, 31, MenuType.RESET, "STANDARD", false, "Layout resetten", () -> { cfg.layout.clear(); persist(); SaviraToasts.show("HUD", "Layout zurückgesetzt"); }) + 8;
        button(c, x, by + 8, 31, (char) 0, "FERTIG", true, "Fertig", () -> show(Page.MODS));
        c.draw();
        c.getMatrices().pop();
    }
    private static boolean onRemove(SaviraHud.Bounds b, double x, double y) {
        int rx = b.x() + b.width() - 2, ry = b.y() - 7;
        return x >= rx && x < rx + 7 && y >= ry && y < ry + 7;
    }
    private void move(HudModule module, double x, double y, boolean snap) {
        SaviraHud.Bounds b = SaviraHud.bounds(module, width, height);
        if (snap) {
            x = Math.round(x / 4) * 4; y = Math.round(y / 4) * 4;
            if (Math.abs(x + b.width() / 2d - width / 2d) < 6) x = (width - b.width()) / 2d;
            if (Math.abs(y + b.height() / 2d - height / 2d) < 6) y = (height - b.height()) / 2d;
        }
        HudConfig.Placement p = SaviraClient.config.placement(module);
        p.x = (float) Math.clamp(x / Math.max(1, width - b.width()), 0d, 1d);
        p.y = (float) Math.clamp(y / Math.max(1, height - b.height()), 0d, 1d);
    }

    // ---------- Input ----------
    private Hit hitAt(double ux, double uy) {
        for (int i = lastHits.size() - 1; i >= 0; i--) if (lastHits.get(i).contains(ux, uy)) return lastHits.get(i);
        return null;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        double ux = x / u, uy = y / u;
        mouseX = ux; mouseY = uy;
        listening = null;
        if (picker != null) {
            if (picker.mouseClicked(ux, uy)) return true;
            picker = null; persist();
            return true;
        }
        typing = null;
        Hit hit = hitAt(ux, uy);
        if (hit != null) {
            if (button == 1 && hit.right() != null) hit.right().run();
            else if (button == 0 && hit.left() != null) hit.left().run();
            return true;
        }
        if (page == Page.EDITOR) return editorClick(x, y, button);
        // The scroll bar of the page.
        if (button == 0 && maxScroll > 0 && ux >= mainX + mainW - 12 && ux < mainX + mainW && uy >= bodyTop && uy < bodyBottom) {
            draggingBar = true; scrollToBar(uy); return true;
        }
        // A click beside the window closes the menu, as in the design.
        boolean inside = ux >= sideX && ux < wx + ww && uy >= wy && uy < wy + wh;
        if (!inside && button == 0) close();
        return true;
    }
    private void scrollToBar(double uy) { scroll = (float) Math.clamp((uy - bodyTop) / (bodyBottom - bodyTop), 0, 1) * maxScroll; }
    private boolean editorClick(double x, double y, int button) {
        if (button != 0) return false;
        HudModule[] modules = HudModule.values();
        for (int i = modules.length - 1; i >= 0; i--) {
            HudModule module = modules[i];
            if (!module.enabled() || !module.onHud()) continue;
            SaviraHud.Bounds b = SaviraHud.bounds(module, width, height);
            if (onRemove(b, x, y)) {
                module.toggle(); persist();
                SaviraSounds.play(SaviraSounds.Sound.OFF);
                SaviraToasts.show(module.title, "Ausgeblendet");
                if (selected == module) selected = null;
                return true;
            }
            if (x >= b.x() - 3 && x <= b.x() + b.width() + 3 && y >= b.y() - 3 && y <= b.y() + b.height() + 3) {
                selected = dragging = module;
                resizing = x >= b.x() + b.width() - 7 && y >= b.y() + b.height() - 7;
                initialSize = SaviraClient.config.placement(module).size;
                grabX = resizing ? x : x - b.x(); grabY = resizing ? y : y - b.y();
                return true;
            }
        }
        selected = null;
        return false;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        mouseX = x / u; mouseY = y / u;
        if (picker != null) { picker.mouseDragged(x / u, y / u); return true; }
        if (sliding != null) { slideTo(x / u); return true; }
        if (draggingBar) { scrollToBar(y / u); return true; }
        if (dragging != null && button == 0) {
            if (resizing) SaviraClient.config.placement(dragging).size = Math.clamp(initialSize + (float) (x - grabX) / SaviraHud.size(dragging)[0], .5f, 2f);
            else move(dragging, x - grabX, y - grabY, SaviraClient.config.snap);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (picker != null) picker.mouseReleased();
        if (sliding != null) { sliding = null; persist(); return true; }
        if (draggingBar) { draggingBar = false; return true; }
        if (dragging != null) { dragging = null; persist(); return true; }
        return false;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (page == Page.EDITOR) {
            for (HudModule module : HudModule.values()) {
                if (module.enabled() && module.onHud() && SaviraHud.bounds(module, width, height).contains(x, y)) {
                    selected = module;
                    HudConfig.Placement p = SaviraClient.config.placement(module);
                    p.size = Math.clamp(p.size + (float) vertical * .05f, .5f, 2f); persist(); return true;
                }
            }
            return false;
        }
        if (picker == null) scroll = Math.clamp(scroll - (float) vertical * 48, 0, maxScroll);
        return true;
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (picker != null && picker.typing()) return picker.charTyped(chr);
        if (typing != null && !Character.isISOControl(chr)) {
            if (buffer.length() < 48) { buffer += chr; typing.set().accept(buffer); }
            if (typing != searchField) persist();
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (listening != null) {
            KeyBinding binding = listening;
            listening = null;
            binding.setBoundKey(key == GLFW.GLFW_KEY_ESCAPE ? InputUtil.UNKNOWN_KEY : InputUtil.fromKeyCode(key, scan));
            KeyBinding.updateKeysByCode();
            client.options.write();
            String title = binding == SaviraClient.lightKey ? "Light Level" : binding == SaviraClient.zoomKey ? "Zoom" : "Emotes";
            SaviraToasts.show(title, binding.isUnbound() ? "Taste entfernt" : "Taste: " + binding.getBoundKeyLocalizedText().getString());
            return true;
        }
        if (picker != null) {
            if (picker.typing() && key == GLFW.GLFW_KEY_BACKSPACE) return picker.backspace();
            if (picker.typing() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) { picker.stopTyping(); return true; }
            if (key == GLFW.GLFW_KEY_ESCAPE) { if (picker.typing()) picker.stopTyping(); else { picker = null; persist(); } return true; }
        }
        if (typing != null) {
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                if (!buffer.isEmpty()) { buffer = hasControlDown() ? "" : buffer.substring(0, buffer.length() - 1); typing.set().accept(buffer); }
                if (typing != searchField) persist();
                return true;
            }
            if (key == GLFW.GLFW_KEY_V && hasControlDown()) {
                String next = buffer + client.keyboard.getClipboard().replaceAll("[\\r\\n]", " ");
                buffer = next.substring(0, Math.min(48, next.length()));
                typing.set().accept(buffer);
                if (typing != searchField) persist();
                return true;
            }
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { typing = null; return true; }
            // Other keys belong to the text field, except the menu key.
            if (SaviraClient.menuKey == null || !SaviraClient.menuKey.matchesKey(key, scan)) return true;
        }
        // Right Shift closes the menu, or leaves the HUD editor.
        if (SaviraClient.menuKey != null && SaviraClient.menuKey.matchesKey(key, scan)) {
            if (page == Page.EDITOR) show(Page.MODS); else close();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (page == Page.EDITOR || page == Page.DETAIL) show(Page.MODS);
            else close();
            return true;
        }
        if (page == Page.EDITOR && selected != null && key >= GLFW.GLFW_KEY_RIGHT && key <= GLFW.GLFW_KEY_UP) {
            SaviraHud.Bounds b = SaviraHud.bounds(selected, width, height);
            int step = hasShiftDown() ? 10 : 1;
            move(selected, b.x() + (key == GLFW.GLFW_KEY_RIGHT ? step : key == GLFW.GLFW_KEY_LEFT ? -step : 0), b.y() + (key == GLFW.GLFW_KEY_DOWN ? step : key == GLFW.GLFW_KEY_UP ? -step : 0), false);
            persist(); return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void close() { storeActive(); persist(); super.close(); }
    @Override
    public void removed() { storeActive(); persist(); }
    @Override
    public boolean shouldPause() { return false; }
    @Override
    public boolean shouldCloseOnEsc() { return false; }

    // ---------- For the UI test: controls by their label, as a player would click them ----------
    public boolean has(String label) { return lastHits.stream().anyMatch(h -> h.label().equals(label) || h.label().startsWith(label)); }
    public void click(String label) { find(label).left().run(); }
    public void rightClick(String label) { Hit h = find(label); (h.right() != null ? h.right() : h.left()).run(); }
    private Hit find(String label) {
        return lastHits.stream().filter(h -> h.label().equals(label)).findFirst()
            .or(() -> lastHits.stream().filter(h -> h.label().startsWith(label)).findFirst())
            .orElseThrow(() -> new IllegalStateException("Control missing: " + label + " (page " + page + ")"));
    }
    /** Labels of the controls on screen, in drawing order. */
    public List<String> labels() { return lastHits.stream().map(Hit::label).toList(); }
    /** Test hook: the Profile tab, as the PROFILE tab in the top bar opens it. */
    /** Test hook: filter the mods as typing into the search does. */
    public void search(String q) { query = q; scroll = scrollPos = 0; }
    public void showProfiles() { show(Page.MODS); pickTab(1); }
    public String page() { return page == Page.MODS && tab == 1 ? "PROFILES" : page == Page.MODS && tab == 2 ? "WAYPOINTS" : page.name(); }
    /** Test hook: the Wegpunkte tab. */
    public void showWaypoints() { show(Page.MODS); pickTab(2); }
    public void type(String text) { for (char ch : text.toCharArray()) charTyped(ch, 0); }
    public float scrollMax() { return maxScroll; }
    public float scrollShown() { return scrollPos; }
    /** Centre of a control in screen (gui) coordinates, for clicks and drags in the test. */
    public double[] centerOf(String label) { Hit h = find(label); return new double[] {(h.x() + h.w() / 2) * u, (h.y() + h.h() / 2) * u}; }
}
