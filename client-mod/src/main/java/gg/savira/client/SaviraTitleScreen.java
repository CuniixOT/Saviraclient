package gg.savira.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.RotatingCubeMapRenderer;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.screen.option.AccessibilityOptionsScreen;
import net.minecraft.client.gui.screen.option.LanguageOptionsScreen;
import net.minecraft.client.gui.screen.option.OptionsScreen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.client.network.MultiplayerServerListPinger;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.RotationAxis;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static gg.savira.client.MenuType.Face.BLOCK;
import static gg.savira.client.MenuType.Face.BLOCK_BOLD;
import static gg.savira.client.MenuType.Face.INTER;
import static gg.savira.client.MenuType.Face.PIXEL;
import static gg.savira.client.MenuType.Face.SILK;

/**
 * Savira's main menu in place of the vanilla title screen, built after the design "Im Spiel ·
 * Startbildschirm v2": the pixel logo with its splash text and the menu in the middle, Discord top
 * left, coins, friends and the account top right, the news card bottom right and the version bottom left.
 * Without the design's bottom dock, and drawn a little smaller than the design; the corners smaller still.
 *
 * Laid out in the design's CSS pixels for a 1600 × 900 screen; u is gui units per design pixel.
 * Everything the design paints lime follows the launcher's accent colour. Controls are drawn directly and register their click areas each frame.
 */
public final class SaviraTitleScreen extends Screen {
    private static final long NEWS_INTERVAL = 6000;

    /** The news card's entries, the same as the launcher's bundled news (src/news.ts). */
    private record News(String tag, int tagColor, String date, String title, String art) {
        Identifier texture() { return Identifier.of("savira", "textures/gui/news/" + art + ".png"); }
    }
    /** Tag colour 0 is the accent. */
    private static final List<News> NEWS = List.of(
        new News("Garderobe", 0xFFB48CFF, "12. Okt", "Skins und Capes im Launcher.", "wardrobe"),
        new News("Update", 0, "12. Okt", "Neues Logo, neues Gesicht.", "brand"),
        new News("Launcher", 0xFF6FB8FF, "11. Okt", "Mehrere Konten und Discord.", "accounts"),
        new News("Mod-Menü", 0xFFF2C94C, "07. Okt", "Jedes HUD-Element nach deinem Stil.", "modmenu"));
    private static final int ART_W = 640, ART_H = 360;

    private static final List<String> SPLASHES = List.of("Jetzt mit Kisten!", "Season 1 ist live!", "100 % Kekse!", "Auch mit Capes!", "Kein Lag, nur Skill!", "Probier Quick Join!");

    /** Big servers, pinged for the players online shown on Mehrspieler. */
    private record Server(String name, String address) {}
    private static final List<Server> SERVERS = List.of(new Server("Hypixel", "mc.hypixel.net"), new Server("GommeHD", "gommehd.net"), new Server("Cytooxien", "cytooxien.de"));
    private static final ExecutorService PINGS = Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r, "Savira server ping"); t.setDaemon(true); return t; });
    private final MultiplayerServerListPinger pinger = new MultiplayerServerListPinger();
    private final List<ServerInfo> serverInfos = new ArrayList<>();
    private long lastPing;

    /** Menu backgrounds: this version's own panorama, or one of earlier updates (see SaviraPanoramas). */
    private record Backdrop(String id, String label) {}
    private static final Backdrop CURRENT = new Backdrop("current", "Tricky Trials");
    private List<Backdrop> backdrops = List.of(CURRENT);

    private record Hit(float x, float y, float w, float h, String label, Runnable action) {
        boolean contains(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private final String modVersion = FabricLoader.getInstance().getModContainer("savira").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
    private final long openedAt = Util.getMeasuringTimeMs();
    /** The whole menu, and the corner pieces on top of that, smaller than the design. */
    private static final float SCALE = .88f, CORNERS = .9f;
    private float u = 1, sw, sh, dt, hs = 1;
    private long lastFrame;
    private double mouseX, mouseY;
    private int newsIndex, newsBefore = -1, splash;
    private long newsSince = Util.getMeasuringTimeMs(), newsPausedAt = -1;
    private boolean newsHover, friendsOpen;
    private final List<Hit> hits = new ArrayList<>();
    private List<Hit> lastHits = List.of();
    private final Map<String, Float> anims = new HashMap<>();

    public SaviraTitleScreen() { super(Text.literal("Savira")); }

    private Backdrop backdrop() {
        String id = SaviraClient.config.menuBackground;
        return backdrops.stream().filter(b -> b.id().equals(id)).findFirst().orElse(CURRENT);
    }
    private String launcherVersion() {
        String v = SaviraClient.config.launcherVersion;
        return v == null || v.isBlank() ? modVersion : v;
    }
    private boolean anim() { return SaviraClient.config.menuAnimations; }
    private float px() { return Paint.pixels(u); }
    private static float ease(float t) { t = Math.clamp(t, 0f, 1f); return 1 - (1 - t) * (1 - t) * (1 - t); }

    // ---------- Colours: the design's lime is the accent ----------
    private static final int TEXT = 0xFFE9EAEC, SOFT = 0xFFC9CBD0, MUTED = 0xFF8A8D94, GREY = 0xFFA9ACB3, WHITE = 0xFFFFFFFF;
    /** The HUD chips: rgba(8,9,11,.45), .7 on hover. */
    private static final int CHIP = 0x7308090B, CHIP_HOVER = 0xB308090B;
    /** The launcher's accent colour, as set in its settings. */
    private int ac() { return MenuStyle.launcherAccent(); }
    /** Text on the accent: dark on a light accent, white on a dark one (as in the launcher). */
    private int onAc() {
        int c = ac();
        double l = .2126 * lin(c >> 16 & 0xFF) + .7152 * lin(c >> 8 & 0xFF) + .0722 * lin(c & 0xFF);
        return l > .3 ? MenuStyle.shade(c, .1f) : WHITE;
    }
    private static double lin(int v) { double c = v / 255.0; return c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4); }
    private int acA(float a) { return DesignTheme.alpha(ac(), a); }

    @Override
    protected void init() {
        u = Math.max(.2f, Math.min(height / 900f, width / 1600f) * SCALE);
        sw = width / u; sh = height / u;
        List<Backdrop> list = new ArrayList<>(List.of(CURRENT));
        SaviraPanoramas.list().forEach(entry -> list.add(new Backdrop(entry.id(), entry.label())));
        backdrops = list;
        if (serverInfos.isEmpty()) for (Server s : SERVERS) serverInfos.add(new ServerInfo(s.name(), s.address(), ServerInfo.ServerType.OTHER));
    }

    private void toast(String title, String text) { SaviraToasts.show(title, text); }
    private void click() { SaviraSounds.play(SaviraSounds.Sound.CLICK); }
    private void showNews(int index) {
        newsBefore = newsIndex;
        newsIndex = Math.floorMod(index, NEWS.size());
        newsSince = Util.getMeasuringTimeMs();
        if (newsPausedAt >= 0) newsPausedAt = newsSince;
    }

    // ---------- Quick join: ping the servers in the background ----------
    private void pingServers() {
        // A ping that hangs for half a minute is started again.
        long since = lastPing == 0 ? Long.MAX_VALUE : Util.getMeasuringTimeMs() - lastPing;
        lastPing = Util.getMeasuringTimeMs();
        for (ServerInfo info : serverInfos) {
            if (info.getStatus() == ServerInfo.Status.PINGING && since < 30000) continue;
            info.setStatus(ServerInfo.Status.PINGING);
            PINGS.submit(() -> {
                // Minecraft leaves the result to the caller, as its own server list does.
                try { pinger.add(info, () -> { }, () -> info.setStatus(info.protocolVersion == SharedConstants.getProtocolVersion() ? ServerInfo.Status.SUCCESSFUL : ServerInfo.Status.INCOMPATIBLE)); }
                catch (Exception e) { info.setStatus(ServerInfo.Status.UNREACHABLE); org.slf4j.LoggerFactory.getLogger("Savira").warn("Server-Abfrage fehlgeschlagen: {}", info.address, e); }
            });
        }
    }
    private boolean online(ServerInfo info) { return info.getStatus() == ServerInfo.Status.SUCCESSFUL && info.players != null; }
    private void openDiscord() {
        click();
        String url = SaviraClient.config.discordUrl;
        if (url != null && (url.startsWith("https://discord.gg/") || url.startsWith("https://discord.com/"))) Util.getOperatingSystem().open(url);
        else toast("Discord", "Der Discord-Link kommt aus dem Launcher.");
    }
    private void openScreenshots() {
        click();
        File dir = new File(client.runDirectory, "screenshots");
        if (!dir.isDirectory() && !dir.mkdirs()) { toast("Screenshots", "Ordner konnte nicht angelegt werden."); return; }
        Util.getOperatingSystem().open(dir);
    }

    @Override
    public void tick() {
        pinger.tick();
        if (lastPing == 0 || Util.getMeasuringTimeMs() - lastPing > 15000) pingServers();
        // News turn by themselves, but not while the mouse rests on the card.
        if (newsHover) { if (newsPausedAt < 0) newsPausedAt = Util.getMeasuringTimeMs(); }
        else {
            if (newsPausedAt >= 0) { newsSince += Util.getMeasuringTimeMs() - newsPausedAt; newsPausedAt = -1; }
            if (Util.getMeasuringTimeMs() - newsSince > NEWS_INTERVAL) showNews(newsIndex + 1);
        }
    }
    @Override
    public void removed() { pinger.cancel(); }

    // ---------- Drawing helpers ----------
    private float approach(String key, float target) {
        float v = anims.getOrDefault(key, target);
        v = anim() ? v + (target - v) * (1 - (float) Math.exp(-dt * 16)) : target;
        if (Math.abs(target - v) < .002f) v = target;
        anims.put(key, v);
        return v;
    }
    private void box(DrawContext c, float x, float y, float w, float h, int color) { HudScreen.fill(c, x, y, w, h, color, px()); }
    private void rr(DrawContext c, float x, float y, float w, float h, float r, int color) { Paint.round(c, x, y, w, h, r, color, px()); }
    private void ring(DrawContext c, float x, float y, float w, float h, float r, int color) { Paint.outline(c, x, y, w, h, r, color, px()); }
    private boolean over(float x, float y, float w, float h) { double mouseX = this.mouseX / hs, mouseY = this.mouseY / hs; return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h; }
    private void hit(float x, float y, float w, float h, String label, Runnable action) { hits.add(new Hit(x * hs, y * hs, w * hs, h * hs, label, action)); }
    private void icon(DrawContext c, char glyph, float cx, float cy, float size, int color) { MenuType.icon(c, glyph, cx, cy, size, color, false, u); }
    private void fillIcon(DrawContext c, char glyph, float cx, float cy, float size, int color) { MenuType.icon(c, glyph, cx, cy, size, color, true, u); }
    /** The design's .px: Silkscreen. */
    private void block(DrawContext c, String s, float x, float middle, float size, int color) { MenuType.middle(c, BLOCK, s, x, middle, size, color, u); }
    /** The design's .mono: JetBrains Mono in capitals, .08em apart. */
    private void mono(DrawContext c, String s, float x, float middle, float size, int color) { MenuType.middle(c, SILK, s, x, middle, size, color, .08f, u); }
    private void inter(DrawContext c, String s, float x, float middle, float size, int color) { MenuType.middle(c, PIXEL, s, x, middle, size, color, u); }
    private float width(MenuType.Face face, String s, float size, float spacing) { return MenuType.width(face, s, size, spacing, u); }
    private float monoW(String s, float size) { return width(SILK, s, size, .08f); }
    private static String number(int n) { return String.format(Locale.GERMANY, "%,d", n); }
    /** Fades a group in, rising 8 px, groups 60 ms apart. */
    private float group(DrawContext c, int index) {
        if (!anim()) return 1;
        float k = ease((Util.getMeasuringTimeMs() - openedAt - index * 60) / 520f);
        if (k >= 1) return 1;
        c.draw();
        RenderSystem.setShaderColor(1f, 1f, 1f, Math.max(.01f, k));
        c.getMatrices().push();
        c.getMatrices().translate(0, (1 - k) * 8, 0);
        return k;
    }
    private void endGroup(DrawContext c, float k) {
        if (k >= 1) return;
        c.draw();
        c.getMatrices().pop();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    /** Draws the corner pieces CORNERS times as big, still anchored to the screen's edges. */
    private void small(DrawContext c, Runnable draw) {
        float u0 = u, sw0 = sw, sh0 = sh;
        c.getMatrices().push();
        c.getMatrices().scale(CORNERS, CORNERS, 1);
        u = u0 * CORNERS; sw = width / u; sh = height / u; hs = CORNERS;
        try { draw.run(); }
        finally { u = u0; sw = sw0; sh = sh0; hs = 1; c.getMatrices().pop(); }
    }

    // ---------- Rendering ----------
    @Override
    public void renderBackground(DrawContext c, int mouseX, int mouseY, float delta) {
        // The chosen panorama turns like Minecraft's own one, blurred; darker towards the top and bottom.
        Backdrop current = backdrop();
        RotatingCubeMapRenderer custom = current == CURRENT ? null : SaviraPanoramas.renderer(current.id());
        if (custom != null) custom.render(c, width, height, 1f, delta);
        else renderPanoramaBackground(c, delta);
        if (SaviraClient.config.menuBlur) applyBlur(delta);
        c.fill(0, 0, width, height, 0x1A08090B);
        c.fillGradient(0, 0, width, Math.round(height * .22f), 0x8C08090B, 0x0008090B);
        c.fillGradient(0, Math.round(height * .58f), width, height, 0x0008090B, 0xD908090B);
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        long now = Util.getMeasuringTimeMs();
        dt = lastFrame == 0 ? 0 : Math.min(.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        renderBackground(c, mx, my, delta);
        mouseX = mx / u; mouseY = my / u;
        lastHits = new ArrayList<>(hits);
        hits.clear();
        RenderSystem.enableBlend();
        c.getMatrices().push();
        c.getMatrices().scale(u, u, 1);

        renderCentre(c);
        small(c, () -> { renderNews(c); renderVersion(c); renderDiscord(c); renderAccount(c); });
        c.draw();
        c.getMatrices().pop();
        SaviraToasts.render(c, width, 76, true);
    }

    // ---------- Middle: logo and menu ----------
    private static final float NAV_W = 400;

    private void renderCentre(DrawContext c) {
        float cx = sw / 2f, top = Math.max(60, (sh - 446) / 2f - 30);
        float k = group(c, 0);
        renderLogo(c, cx, top);
        endGroup(c, k);
        float x = cx - NAV_W / 2, y = top + 128 + 42;
        float k1 = group(c, 1);
        menuRow(c, "Einzelspieler", MenuType.USER, x, y, false, () -> client.setScreen(new SelectWorldScreen(this)));
        y += 50 + 8;
        menuRow(c, "Mehrspieler", MenuType.USERS, x, y, true, () -> client.setScreen(new MultiplayerScreen(this)));
        y += 50 + 8;
        float half = (NAV_W - 8) / 2;
        menuHalf(c, "Realms", "Minecraft Realms", MenuType.CLOUD, x, y, half, TEXT, () -> client.setScreen(new net.minecraft.client.realms.gui.screen.RealmsMainScreen(this)));
        menuHalf(c, "Screenshots", "Screenshots", MenuType.CAMERA, x + half + 8, y, half, TEXT, this::openScreenshots);
        endGroup(c, k1);
        y += 46 + 8 + 4;
        float k2 = group(c, 2);
        float ix = cx - (5 * 44 + 4 * 8) / 2f;
        square(c, "Garderobe", MenuType.SHIRT, ix, y, false, () -> client.setScreen(HudScreen.cosmetics()));
        square(c, "Sprache", MenuType.GLOBE, ix + 52, y, false, () -> client.setScreen(new LanguageOptionsScreen(this, client.options, client.getLanguageManager())));
        square(c, "Mods", MenuType.PUZZLE, ix + 104, y, false, () -> client.setScreen(new HudScreen()));
        square(c, "Kisten", MenuType.PACKAGE, ix + 156, y, SaviraClient.config.caseCount > 0, () -> toast("Kisten", SaviraClient.config.caseCount > 0
            ? SaviraClient.config.caseCount + (SaviraClient.config.caseCount == 1 ? " Kiste wartet" : " Kisten warten") + " im Launcher unter Kisten."
            : "Kisten kaufst und öffnest du im Launcher unter Kisten."));
        square(c, "Barrierefreiheit", MenuType.PERSON, ix + 208, y, false, () -> client.setScreen(new AccessibilityOptionsScreen(this, client.options)));
        y += 44 + 4 + 8;
        menuHalf(c, "Optionen", "Optionen", MenuType.GEAR, x, y, half, TEXT, () -> client.setScreen(new OptionsScreen(this, client.options)));
        menuHalf(c, "Spiel beenden", "Spiel beenden", MenuType.SIGN_OUT, x + half + 8, y, half, 0xFFFFB1A6, () -> client.scheduleStop());
        endGroup(c, k2);
    }

    /** SAVIRA in Silkscreen Bold, stacked four times in darker accent shades below the face; the splash text tilted beside it. */
    private void renderLogo(DrawContext c, float cx, float top) {
        float bx = cx - 235, lift = anim() ? -3 + 3 * (float) Math.cos(Util.getMeasuringTimeMs() / 6000f * Math.PI * 2) : 0;
        c.getMatrices().push();
        c.getMatrices().translate(0, lift, 0);
        int ac = ac();
        String logo = "SAVIRA";
        float lw = width(BLOCK_BOLD, logo, 92, 0), lx = cx - lw / 2, base = top + 6 + 88;
        float[] shade = {.13f, .23f, .36f, .6f};
        for (int i = 0; i < 4; i++) MenuType.baseline(c, BLOCK_BOLD, logo, lx + 8 - 2 * i, base + 8 - 2 * i, 92, MenuStyle.shade(ac, shade[i]), u);
        MenuType.baseline(c, BLOCK_BOLD, logo, lx, base, 92, ac, u);
        String sub = "PvP Client · Java Edition";
        float subW = width(SILK, sub, 10, .5f);
        MenuType.middle(c, SILK, sub, cx - subW / 2, top + 114, 10, 0xCCFFFFFF, .5f, u);
        hit(bx, top, 470, 128, "Splash wechseln", () -> { click(); splash++; });
        // The splash: Minecraft's yellow, pulsing, from the right end of the logo.
        String text = SPLASHES.get(Math.floorMod(splash, SPLASHES.size()));
        float pulse = anim() ? 1 + .04f * (1 - (float) Math.cos(Util.getMeasuringTimeMs() / 900f * Math.PI * 2)) : 1;
        c.getMatrices().push();
        c.getMatrices().translate(lx + lw - 22, top + 84, 0);
        c.getMatrices().multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-14));
        c.getMatrices().scale(pulse, pulse, 1);
        block(c, text, 2, 2, 17, 0xFF3F3F15);
        block(c, text, 0, 0, 17, 0xFFFFFF55);
        c.getMatrices().pop();
        c.getMatrices().pop();
    }

    private float tbtn(DrawContext c, String key, float x, float y, float w, float h, int bg, int edge, int bgHover, int edgeHover) {
        float hv = approach("h:" + key, over(x, y, w, h) ? 1 : 0);
        rr(c, x, y, w, h, 8, Paint.lerp(bg, bgHover, hv));
        ring(c, x, y, w, h, 8, Paint.lerp(edge, edgeHover, hv));
        return hv;
    }
    /** Einzelspieler / Mehrspieler: full width, icon, label, a caret on hover (Mehrspieler: players online). */
    private void menuRow(DrawContext c, String label, char glyph, float x, float y, boolean accent, Runnable run) {
        float h = 50;
        float hv = accent ? tbtn(c, label, x, y, NAV_W, h, acA(.16f), acA(.5f), acA(.24f), acA(.75f))
                          : tbtn(c, label, x, y, NAV_W, h, 0x14FFFFFF, 0x1FFFFFFF, 0x24FFFFFF, 0x47FFFFFF);
        icon(c, glyph, x + 16 + 8.5f, y + h / 2, 17, accent ? ac() : SOFT);
        inter(c, label, x + 16 + 17 + 12, y + h / 2, 15, WHITE);
        String online = accent ? playersOnline() : null;
        if (online != null) mono(c, online, x + NAV_W - 16 - monoW(online, 8.5f), y + h / 2, 8.5f, ac());
        else icon(c, MenuType.CARET_RIGHT, x + NAV_W - 16 - 7 + 3 * hv, y + h / 2, 14, DesignTheme.alpha(WHITE, hv));
        hit(x, y, NAV_W, h, label, () -> { click(); run.run(); });
    }
    /** Players on the quick join servers that answered, e.g. "40.012 online". */
    private String playersOnline() {
        int sum = 0; boolean any = false;
        for (ServerInfo info : serverInfos) if (online(info)) { sum += info.players.online(); any = true; }
        return any ? number(sum) + " online" : null;
    }
    private void menuHalf(DrawContext c, String label, String hitLabel, char glyph, float x, float y, float w, int color, Runnable run) {
        float h = 46;
        tbtn(c, hitLabel, x, y, w, h, 0x14FFFFFF, 0x1FFFFFFF, 0x24FFFFFF, 0x47FFFFFF);
        float tw = 15 + 9 + width(PIXEL, label, 14, 0), tx = x + (w - tw) / 2;
        icon(c, glyph, tx + 7.5f, y + h / 2, 15, color);
        inter(c, label, tx + 15 + 9, y + h / 2, 14, color);
        hit(x, y, w, h, hitLabel, () -> { click(); run.run(); });
    }
    private void square(DrawContext c, String label, char glyph, float x, float y, boolean dot, Runnable run) {
        float hv = approach("h:" + label, over(x, y, 44, 44) ? 1 : 0), ly = y - 2 * hv;
        rr(c, x, ly, 44, 44, 8, Paint.lerp(0x14FFFFFF, 0x29FFFFFF, hv));
        ring(c, x, ly, 44, 44, 8, 0x1FFFFFFF);
        icon(c, glyph, x + 22, ly + 22, 18, TEXT);
        if (dot) { rr(c, x + 44 - 6 - 7 - 2, ly + 6 - 2, 11, 11, 5.5f, 0xFF1A1B1F); rr(c, x + 44 - 6 - 7, ly + 6, 7, 7, 3.5f, ac()); }
        if (hv > .5f) {
            float tw = width(PIXEL, label, 11, 0) + 16, tx = x + 22 - tw / 2, ty = ly - 30;
            rr(c, tx, ty, tw, 24, 5, 0xEB0C0D11);
            inter(c, label, tx + 8, ty + 12, 11, TEXT);
        }
        hit(x, y, 44, 44, label, () -> { click(); run.run(); });
    }

    // ---------- Bottom right: news ----------
    private static final float NEWS_W = 300, NEWS_IMG = 150, NEWS_H = 150 + 56;

    private void renderNews(DrawContext c) {
        float x = sw - 20 - NEWS_W, y = sh - 22 - NEWS_H;
        float k = group(c, 4);
        newsHover = over(x, y, NEWS_W, NEWS_H);
        rr(c, x - 6, y + 14, NEWS_W + 12, NEWS_H + 12, 16, 0x26000000);
        rr(c, x, y, NEWS_W, NEWS_H, 10, 0xBF0C0D11);
        News n = NEWS.get(newsIndex);
        float fade = anim() ? ease((Util.getMeasuringTimeMs() - newsSince) / 300f) : 1;
        if (fade < 1 && newsBefore >= 0) newsArt(c, NEWS.get(newsBefore), x, y, 1);
        newsArt(c, n, x, y, fade);
        // Shade: a little at the top for the progress bars, more at the bottom for the tag.
        Paint.gradient(c, x, y, NEWS_W, NEWS_IMG * .35f, 0, 0x40000000, 0x00000000, px());
        Paint.gradient(c, x, y + NEWS_IMG * .35f, NEWS_W, NEWS_IMG * .65f, 0, 0x00000000, 0xBF000000, px());
        // One bar per entry: done ones full, the current one filling up (paused while hovered).
        float bw = (NEWS_W - 20 - 4 * (NEWS.size() - 1)) / NEWS.size();
        long shown = (newsPausedAt >= 0 ? newsPausedAt : Util.getMeasuringTimeMs()) - newsSince;
        for (int i = 0; i < NEWS.size(); i++) {
            float bx = x + 10 + i * (bw + 4);
            rr(c, bx, y + 9, bw, 3, 1.5f, 0x4DFFFFFF);
            float part = i < newsIndex ? 1 : i == newsIndex ? Math.clamp(shown / (float) NEWS_INTERVAL, 0f, 1f) : 0;
            if (part > 0) rr(c, bx, y + 9, Math.max(3, bw * part), 3, 1.5f, WHITE);
        }
        float tagW = width(BLOCK, n.tag(), 10, 0) + 14;
        box(c, x + 10, y + NEWS_IMG - 9 - 20, tagW, 20, n.tagColor() == 0 ? ac() : n.tagColor());
        block(c, n.tag(), x + 17, y + NEWS_IMG - 9 - 10, 10, n.tagColor() == 0 ? onAc() : 0xFF111111);
        float ty = y + NEWS_IMG + 11;
        mono(c, "Neuigkeiten · " + n.date(), x + 13, ty + 5, 7.5f, MUTED);
        MenuType.middle(c, PIXEL, MenuType.fit(PIXEL, n.title(), 14, NEWS_W - 26, u), x + 13, ty + 10 + 4 + 9, 14, WHITE, u);
        ring(c, x, y, NEWS_W, NEWS_H, 10, 0x1FFFFFFF);
        hit(x, y, NEWS_W, NEWS_H, "Nächste Neuigkeit", () -> { click(); showNews(newsIndex + 1); });
        endGroup(c, k);
    }
    /** The picture covering the card's top 300 × 150 (cut from the middle of the 16:9 art). */
    private void newsArt(DrawContext c, News n, float x, float y, float alpha) {
        c.draw();
        RenderSystem.setShaderColor(1f, 1f, 1f, alpha);
        int cropH = Math.round(ART_W * NEWS_IMG / NEWS_W);
        c.getMatrices().push();
        c.getMatrices().translate(x, y, 0);
        c.getMatrices().scale(NEWS_W / ART_W, NEWS_IMG / cropH, 1);
        c.drawTexture(n.texture(), 0, 0, ART_W, cropH, 0f, (ART_H - cropH) / 2f, ART_W, cropH, ART_W, ART_H);
        c.getMatrices().pop();
        c.draw();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    // ---------- Bottom left: version ----------
    private void renderVersion(DrawContext c) {
        float x = 20, bottom = sh - 22;
        float k = group(c, 4);
        float y3 = bottom - 6.4f, y2 = y3 - 6.4f - 9 - 7.7f, y1 = y2 - 7.7f - 3 - 9;
        rr(c, x, y1 - 9, 18, 18, 4, WHITE);
        fillIcon(c, MenuType.LIGHTNING, x + 9, y1, 11, DesignTheme.INK);
        block(c, "Savira " + launcherVersion(), x + 26, y1, 13, WHITE);
        int mods = FabricLoader.getInstance().getAllMods().size();
        block(c, "Minecraft " + SharedConstants.getGameVersion().getName() + " (" + mods + " Mods)", x, y2, 12, 0xB3FFFFFF);
        block(c, "© Mojang AB. Nicht verbreiten!", x, y3, 10, 0x66FFFFFF);
        endGroup(c, k);
    }

    // ---------- Top left: Discord ----------
    private void renderDiscord(DrawContext c) {
        float x = 20, y = 18, h = 36;
        float k = group(c, 5);
        String label = "Discord";
        float w = 6 + 26 + 10 + width(BLOCK, label, 13, 0) + 14;
        float hv = approach("h:Discord", over(x, y, w, h) ? 1 : 0), lx = x + 2 * hv;
        rr(c, lx, y, w, h, 6, Paint.lerp(CHIP, CHIP_HOVER, hv));
        ring(c, lx, y, w, h, 6, 0x14FFFFFF);
        rr(c, lx + 6, y + 5, 26, 26, 5, 0xFF5865F2);
        icon(c, MenuType.DISCORD, lx + 6 + 13, y + 18, 16, WHITE);
        block(c, label, lx + 6 + 26 + 10, y + 18, 13, WHITE);
        hit(x, y, w, h, "Discord", this::openDiscord);
        endGroup(c, k);
    }

    // ---------- Top right: coins, friends, account ----------
    private void chip(DrawContext c, float x, float y, float w, int bg) {
        rr(c, x, y, w, 36, 6, bg);
        ring(c, x, y, w, 36, 6, 0x14FFFFFF);
    }
    private void renderAccount(DrawContext c) {
        float y = 18, right = sw - 20;
        float k = group(c, 5);
        String name = client.getSession().getUsername();
        float aw = 5 + 26 + 9 + width(BLOCK, name, 13, 0) + 12, ax = right - aw;
        chip(c, ax, y, aw, CHIP);
        c.draw();
        c.getMatrices().push();
        c.getMatrices().translate(ax + 5, y + 5, 0);
        c.getMatrices().scale(26 / 32f, 26 / 32f, 1);
        PlayerSkinDrawer.draw(c, client.getSkinProvider().getSkinTextures(client.getGameProfile()), 0, 0, 32);
        c.getMatrices().pop();
        block(c, name, ax + 5 + 26 + 9, y + 18, 13, WHITE);

        String soon = "Bald";
        float fw = 12 + 15 + 8 + width(BLOCK, soon, 13, 0) + 12, fx = ax - 8 - fw;
        float hf = approach("h:Freunde", over(fx, y, fw, 36) || friendsOpen ? 1 : 0);
        chip(c, fx, y, fw, friendsOpen ? acA(.18f) : Paint.lerp(CHIP, CHIP_HOVER, hf));
        icon(c, MenuType.USERS, fx + 12 + 7.5f, y + 18, 15, TEXT);
        block(c, soon, fx + 12 + 15 + 8, y + 18, 13, friendsOpen ? ac() : GREY);
        hit(fx, y, fw, 36, "Freunde", () -> { click(); friendsOpen = !friendsOpen; });

        String coins = number(SaviraClient.config.coins);
        float cw = 12 + 13 + 7 + width(BLOCK, coins, 13, 0) + 12, cx = fx - 8 - cw;
        chip(c, cx, y, cw, CHIP);
        rr(c, cx + 12, y + 18 - 6.5f, 13, 13, 6.5f, 0xFFD29F1F);
        rr(c, cx + 15, y + 18 - 3.5f, 7, 7, 3.5f, 0xFFF2C94C);
        block(c, coins, cx + 12 + 13 + 7, y + 18, 13, WHITE);
        hit(cx, y, cw, 36, "Savira Coins", () -> { click(); toast("Savira Coins", "Coins verdienst du mit Quests und dem Season Pass im Launcher."); });

        if (friendsOpen) {
            float pw = 290, px = right - pw, py = y + 36 + 8, ph = 8 + 26 + 54 + 8;
            rr(c, px, py, pw, ph, 8, 0xD10C0D11);
            ring(c, px, py, pw, ph, 8, 0x1AFFFFFF);
            mono(c, "Freunde · Bald", px + 16, py + 8 + 13, 8, MUTED);
            float ry = py + 8 + 26;
            rr(c, px + 16, ry + 12, 30, 30, 5, acA(.14f));
            icon(c, MenuType.USERS, px + 31, ry + 27, 15, ac());
            inter(c, "Freunde und Partys", px + 16 + 40, ry + 20, 13, WHITE);
            mono(c, "Kommen mit einem der nächsten Updates", px + 16 + 40, ry + 35, 7.5f, MUTED);
        }
        endGroup(c, k);
    }

    // ---------- Input ----------
    @Override
    public boolean mouseClicked(double x, double y, int button) {
        double mx = x / u, my = y / u;
        mouseX = mx; mouseY = my;
        for (int i = lastHits.size() - 1; i >= 0; i--) {
            Hit h = lastHits.get(i);
            if (!h.contains(mx, my)) continue;
            if (button == 0) {
                if (!h.label().equals("Freunde")) friendsOpen = false;
                h.action().run();
            }
            return true;
        }
        friendsOpen = false;
        return true;
    }
    @Override
    public boolean shouldCloseOnEsc() { return false; }

    // ---------- For the UI test ----------
    public int newsIndex() { return newsIndex; }
    public boolean has(String label) { return lastHits.stream().anyMatch(h -> h.label().equals(label)); }
    public void click(String label) {
        lastHits.stream().filter(h -> h.label().equals(label)).findFirst().orElseThrow(() -> new IllegalStateException("Control missing: " + label)).action().run();
    }
    /** Servers that answered the ping, for the test log. */
    public String serverStatus() {
        StringBuilder out = new StringBuilder();
        for (ServerInfo info : serverInfos) out.append(info.name).append('=').append(info.getStatus()).append(info.players != null ? " " + info.players.online() + " Spieler, " + info.ping + " ms" : "").append("; ");
        return out.toString();
    }
}
