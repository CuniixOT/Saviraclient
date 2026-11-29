package gg.savira.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.RotatingCubeMapRenderer;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.screen.option.AccessibilityOptionsScreen;
import net.minecraft.client.gui.screen.option.LanguageOptionsScreen;
import net.minecraft.client.gui.screen.option.OptionsScreen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.client.network.MultiplayerServerListPinger;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.render.DiffuseLighting;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.util.SkinTextures;
import net.minecraft.entity.LivingEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.RotationAxis;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static gg.savira.client.MenuType.Face.INTER;
import static gg.savira.client.MenuType.Face.PIXEL;
import static gg.savira.client.MenuType.Face.SILK;

/**
 * Savira's main menu in place of the vanilla title screen, built after the design "Im Spiel · Startbildschirm":
 * the logo with Einzelspieler, Mehrspieler, Realms, Mods and Optionen in the middle, the quick join
 * card with a live player count, Freunde and the account top right, your player on the dotted floor,
 * the news pill at the bottom and the version line along the bottom edge.
 *
 * Laid out in the design's CSS pixels for a 900 high screen; u is gui units per design pixel.
 * Colours, accent, light/dark, animations and blur follow the Right-Shift menu's settings.
 * Controls are drawn directly and register their click areas each frame.
 */
public final class SaviraTitleScreen extends Screen {
    private static final long NEWS_INTERVAL = 6500;

    /** The news pill's entries, the same as the launcher's bundled news (src/news.ts). */
    private record News(String title) {}
    private static final List<News> NEWS = List.of(
        new News("Skins und Capes im Launcher."),
        new News("Neues Logo, neues Gesicht."),
        new News("Mehrere Konten und Discord."),
        new News("Jedes HUD-Element nach deinem Stil."));

    /** Quick join: real servers, pinged for their player count and latency. */
    private record Server(String name, String address, int tile) {}
    private static final List<Server> SERVERS = List.of(
        new Server("Hypixel", "mc.hypixel.net", DesignTheme.oklch(.62f, .16f, 60, 1)),
        new Server("GommeHD", "gommehd.net", DesignTheme.oklch(.55f, .14f, 25, 1)),
        new Server("Cytooxien", "cytooxien.de", DesignTheme.oklch(.55f, .15f, 250, 1)));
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
    /** The title screen's own glass: a little denser than the Right-Shift menu's, as in the design. */
    private record Look(int glass, int line, int hi, int mu, int veil) {}

    private final String modVersion = FabricLoader.getInstance().getModContainer("savira").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
    private final long openedAt = Util.getMeasuringTimeMs();
    private float u = 1, sw, sh, dt;
    private long lastFrame;
    private double mouseX, mouseY;
    private int newsIndex;
    private long newsSince = Util.getMeasuringTimeMs(), newsPausedAt = -1;
    private boolean newsHover;
    private final List<Hit> hits = new ArrayList<>();
    private List<Hit> lastHits = List.of();
    private final Map<String, Float> anims = new HashMap<>();
    private float alpha = 1;

    public SaviraTitleScreen() { super(Text.literal("Savira")); }

    private Backdrop backdrop() {
        String id = SaviraClient.config.menuBackground;
        return backdrops.stream().filter(b -> b.id().equals(id)).findFirst().orElse(CURRENT);
    }
    private String launcherVersion() {
        String v = SaviraClient.config.launcherVersion;
        return v == null || v.isBlank() ? modVersion : v;
    }
    private DesignTheme t() { return DesignTheme.current(); }
    private Look look() {
        return SaviraClient.config.menuDark
            ? new Look(DesignTheme.oklch(.16f, .012f, 268, .72f), DesignTheme.oklch(.32f, .015f, 268, .9f), DesignTheme.oklch(.24f, .016f, 268, .88f), DesignTheme.oklch(.72f, .012f, 268, 1), 0x38000000)
            : new Look(DesignTheme.oklch(.975f, .004f, 268, .78f), DesignTheme.oklch(.86f, .01f, 268, 1), DesignTheme.oklch(.99f, .004f, 268, .92f), DesignTheme.oklch(.47f, .015f, 268, 1), 0x1FF0F2F8);
    }
    private boolean anim() { return SaviraClient.config.menuAnimations; }
    private float px() { return Paint.pixels(u); }
    private static float ease(float t) { t = Math.clamp(t, 0f, 1f); return 1 - (1 - t) * (1 - t) * (1 - t); }

    @Override
    protected void init() {
        // Laid out like the design, 1600 × 900.
        u = Math.max(.2f, Math.min(height / 900f, width / 1600f));
        sw = width / u; sh = height / u;
        List<Backdrop> list = new ArrayList<>(List.of(CURRENT));
        SaviraPanoramas.list().forEach(entry -> list.add(new Backdrop(entry.id(), entry.label())));
        backdrops = list;
        if (serverInfos.isEmpty()) for (Server s : SERVERS) serverInfos.add(new ServerInfo(s.name(), s.address(), ServerInfo.ServerType.OTHER));
    }

    private void toast(String title, String text) { SaviraToasts.show(title, text); }
    private void showNews(int index) { newsIndex = Math.floorMod(index, NEWS.size()); newsSince = Util.getMeasuringTimeMs(); }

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
    private void join(int index) {
        SaviraSounds.play(SaviraSounds.Sound.CLICK);
        Server s = SERVERS.get(index);
        toast(s.name(), "Verbinde mit " + s.address() + " …");
        ConnectScreen.connect(this, client, ServerAddress.parse(s.address()), serverInfos.get(index), false, null);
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
    private void frame(DrawContext c, float x, float y, float w, float h, int color) { HudScreen.frame(c, x, y, w, h, color, px()); }
    private boolean over(float x, float y, float w, float h) { return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h; }
    private void hit(float x, float y, float w, float h, String label, Runnable action) { hits.add(new Hit(x, y, w, h, label, action)); }
    private void icon(DrawContext c, char glyph, float cx, float cy, float size, int color, boolean fill) { MenuType.icon(c, glyph, cx, cy, size, color, fill, u); }
    private void caps(DrawContext c, String s, float x, float middle, float size, int color, float spacing) { MenuType.middle(c, SILK, s, x, middle, size, color, spacing, u); }
    private void inter(DrawContext c, String s, float x, float middle, float size, int color) { MenuType.middle(c, INTER, s, x, middle, size, color, u); }
    private float width(MenuType.Face face, String s, float size, float spacing) { return MenuType.width(face, s, size, spacing, u); }
    /** The design's svIn: fades in and rises 8 px, group by group 60 ms apart. */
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
    /** Lift on hover, eased: returns the hover amount (0..1). */
    private float hover(DrawContext c, String key, float x, float y, float w, float h) {
        float k = approach("h:" + key, over(x, y, w, h) ? 1 : 0);
        c.getMatrices().push();
        c.getMatrices().translate(0, -2 * k, 0);
        return k;
    }
    private void unhover(DrawContext c) { c.getMatrices().pop(); }

    // ---------- Rendering ----------
    @Override
    public void renderBackground(DrawContext c, int mouseX, int mouseY, float delta) {
        // The chosen panorama turns like Minecraft's own one, blurred; a light veil for readability.
        Backdrop current = backdrop();
        RotatingCubeMapRenderer custom = current == CURRENT ? null : SaviraPanoramas.renderer(current.id());
        if (custom != null) custom.render(c, width, height, 1f, delta);
        else renderPanoramaBackground(c, delta);
        if (SaviraClient.config.menuBlur) applyBlur(delta);
        c.fill(0, 0, width, height, look().veil());
        c.fillGradient(0, Math.round(height * .78f), width, height, 0, 0x73000000);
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

        renderStage(c);
        renderCentre(c);
        renderAccountBar(c);
        renderNewsPill(c);
        renderFooter(c);
        c.draw();
        c.getMatrices().pop();
        SaviraToasts.render(c, width, 76, true);
    }



    // ---------- Main menu of the design (2026-11, "Im Spiel · Startbildschirm") ----------
    private static final float COL_W = 440;
    private static final int GLASS = 0x9E121317, GLASS_HOVER = 0xC7222329, EDGE = 0x17FFFFFF, EDGE_HOVER = 0x38FFFFFF;
    private static final int TEXT = 0xFFE9EAEC, MUTED = 0xFF9A9DA4, SOFT = 0xFFA9ACB3, LIME = 0xFFD4F45C, ON_LIME = 0xFF1A1F05;
    private float columnLeft() { return Math.max(48, Math.min(120, sw * .075f)); }
    /** Height of the left column: logo, quick join, four rows of buttons, the utility row. */
    private static final float COLUMN_H = 64 + 40 + 72 + 14 + 60 + 8 + 56 + 8 + 56 + 8 + 56 + 14 + 44;
    private float columnTop() { return Math.max(96, (sh - COLUMN_H) / 2f); }

    private void glass(DrawContext c, float x, float y, float w, float h, float hv) {
        box(c, x, y, w, h, Paint.lerp(GLASS, GLASS_HOVER, hv));
        frame(c, x, y, w, h, Paint.lerp(EDGE, EDGE_HOVER, hv));
    }
    /** The design's menu button: glass pill, icon disc left, label, arrow right (or a count). */
    private void pill(DrawContext c, String label, char glyph, float x, float y, float w, float h, boolean primary, String right, Runnable run) {
        float hv = hover(c, label, x, y, w, h);
        if (primary) box(c, x, y, w, h, hv > 0 ? 0xFFF1F2F3 : DesignTheme.WHITE);
        else glass(c, x, y, w, h, hv);
        float disc = primary ? 40 : 38, dx = x + 10;
        box(c, dx, y + (h - disc) / 2f, disc, disc, primary ? DesignTheme.INK : 0x14FFFFFF);
        icon(c, glyph, dx + disc / 2f, y + h / 2f, primary ? 17 : 16, primary ? LIME : TEXT, false);
        int fg = primary ? DesignTheme.INK : TEXT;
        MenuType.middle(c, primary ? PIXEL : INTER, label, dx + disc + 14, y + h / 2f, primary ? 16 : 15, fg, u);
        if (right == null) icon(c, MenuType.CARET_RIGHT, x + w - 22 - 7, y + h / 2f, 14, primary ? fg : DesignTheme.alpha(TEXT, .45f + .55f * hv), false);
        else if (!right.isEmpty()) caps(c, right, x + w - 18 - width(SILK, right, 9, .08f), y + h / 2f, 9, MUTED, .08f);
        unhover(c);
        hit(x, y, w, h, label, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); run.run(); });
    }
    private void round(DrawContext c, String label, char glyph, float x, float y, int color, Runnable run) {
        float hv = hover(c, label, x, y, 44, 44);
        glass(c, x, y, 44, 44, hv);
        icon(c, glyph, x + 22, y + 22, 17, color, glyph == MenuType.LIGHTNING);
        unhover(c);
        hit(x, y, 44, 44, label, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); run.run(); });
    }

    private void renderCentre(DrawContext c) {
        float x = columnLeft(), y = columnTop();
        // Logo: the bolt in a white 64 px tile, "Savira" beside it, the splash text tilted in lime.
        float k = group(c, 0);
        box(c, x, y, 64, 64, DesignTheme.WHITE);
        icon(c, MenuType.LIGHTNING, x + 32, y + 32, 30, DesignTheme.INK, true);
        MenuType.baseline(c, PIXEL, "Savira", x + 80, y + 46, 56, TEXT, -.045f, u);
        caps(c, "PvP Client · " + SharedConstants.getGameVersion().getName(), x + 82, y + 59, 10, SOFT, .08f);
        float pulse = anim() ? 1 + .035f * (float) Math.sin(Util.getMeasuringTimeMs() / 1000f * Math.PI * 2 / .9f) : 1;
        c.getMatrices().push();
        c.getMatrices().translate(x + 300, y + 12, 0);
        c.getMatrices().multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-12));
        c.getMatrices().scale(pulse, pulse, 1);
        caps(c, SPLASH, 0, 0, 11, LIME, .08f);
        c.getMatrices().pop();
        endGroup(c, k);
        y += 64 + 40;
        float kj = group(c, 1);
        renderQuickJoinCard(c, x, y);
        endGroup(c, kj);
        y += 72 + 14;
        float k1 = group(c, 2);
        pill(c, "Mehrspieler", MenuType.GLOBE, x, y, COL_W, 60, true, null, () -> client.setScreen(new MultiplayerScreen(this)));
        y += 60 + 8;
        pill(c, "Einzelspieler", MenuType.CUBE, x, y, COL_W, 56, false, null, () -> client.setScreen(new SelectWorldScreen(this)));
        y += 56 + 8;
        pill(c, "Minecraft Realms", MenuType.CLOUD, x, y, COL_W, 56, false, null, () -> client.setScreen(new net.minecraft.client.realms.gui.screen.RealmsMainScreen(this)));
        y += 56 + 8;
        float half = (COL_W - 8) / 2;
        String mods = String.valueOf(Arrays.stream(HudModule.values()).filter(HudModule::enabled).count());
        pill(c, "Mods", MenuType.LIGHTNING, x, y, half, 56, false, mods, () -> client.setScreen(new HudScreen()));
        pill(c, "Optionen", MenuType.SLIDERS, x + half + 8, y, half, 56, false, "", () -> client.setScreen(new OptionsScreen(this, client.options)));
        endGroup(c, k1);
        y += 56 + 14;
        // Language, accessibility, Savira's settings; quitting on the right.
        float k2 = group(c, 3);
        round(c, "Sprache", MenuType.TRANSLATE, x, y, 0xFFC9CBD0, () -> client.setScreen(new LanguageOptionsScreen(this, client.options, client.getLanguageManager())));
        round(c, "Barrierefreiheit", MenuType.PERSON, x + 52, y, 0xFFC9CBD0, () -> client.setScreen(new AccessibilityOptionsScreen(this, client.options)));
        round(c, "Savira-Einstellungen", MenuType.LIGHTNING, x + 104, y, LIME, () -> client.setScreen(new HudScreen()));
        String quit = "Spiel beenden";
        float qw = 16 + 14 + 8 + width(INTER, quit, 13, 0) + 16, qx = x + COL_W - qw;
        boolean qh = over(qx, y, qw, 44);
        box(c, qx, y, qw, 44, qh ? 0x1AFF5A46 : 0x0AFFFFFF);
        int qc = qh ? 0xFFFF8A7D : SOFT;
        icon(c, MenuType.POWER, qx + 16 + 7, y + 22, 14, qc, false);
        inter(c, quit, qx + 16 + 14 + 8, y + 22, 13, qc);
        hit(qx, y, qw, 44, quit, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); client.scheduleStop(); });
        endGroup(c, k2);
    }
    private static final String SPLASH = "Neues Logo, neues Gesicht!";

    /** "Zuletzt gespielt": the first quick join server with its live player count, and Joinen. */
    private void renderQuickJoinCard(DrawContext c, float x, float y) {
        Server s = SERVERS.get(0);
        glass(c, x, y, COL_W, 72, 0);
        box(c, x + 14, y + 12, 48, 48, s.tile());
        MenuType.centered(c, PIXEL, s.name().substring(0, 2), x + 38, y + 36, 15, TEXT, 0, u);
        icon(c, MenuType.LIGHTNING, x + 76 + 5, y + 21, 10, LIME, true);
        caps(c, "Zuletzt gespielt", x + 76 + 16, y + 21, 8, MUTED, .08f);
        inter(c, s.name(), x + 76, y + 37, 15, TEXT);
        ServerInfo info = serverInfos.isEmpty() ? null : serverInfos.get(0);
        String status = info != null && info.getStatus() == ServerInfo.Status.SUCCESSFUL && info.players != null
            ? info.ping + " ms   " + String.format(Locale.GERMANY, "%,d", info.players.online()) + " online"
            : info != null && (info.getStatus() == ServerInfo.Status.UNREACHABLE || info.getStatus() == ServerInfo.Status.INCOMPATIBLE) ? "Nicht erreichbar" : "Wird abgefragt …";
        box(c, x + 76, y + 53 - 2.5f, 5, 5, status.endsWith("online") ? LIME : MUTED);
        caps(c, status, x + 76 + 11, y + 53, 8, MUTED, .08f);
        String join = "Joinen";
        float jw = 16 + 10 + 8 + width(PIXEL, join, 13, 0) + 18, jx = x + COL_W - 12 - jw, jy = y + 14;
        boolean jh = over(jx, jy, jw, 44);
        box(c, jx, jy, jw, 44, jh ? Paint.lerp(LIME, DesignTheme.INK, .05f) : LIME);
        icon(c, MenuType.PLAY, jx + 16 + 5, jy + 22, 10, ON_LIME, true);
        MenuType.middle(c, PIXEL, join, jx + 16 + 10 + 8, jy + 22, 13, ON_LIME, u);
        hit(jx, jy, jw, 44, "Beitreten: " + s.name(), () -> join(0));
    }

    /** Friends and the account, top right. */
    private void renderAccountBar(DrawContext c) {
        float k = group(c, 4);
        String name = client.getSession().getUsername();
        float aw = 5 + 34 + 10 + Math.max(width(PIXEL, name, 13, 0), width(SILK, "Microsoft · Online", 8, .08f)) + 16, ax = sw - 40 - aw, y = 34;
        float ha = hover(c, "Konto", ax, y, aw, 44);
        glass(c, ax, y, aw, 44, ha);
        c.draw();
        PlayerSkinDrawer.draw(c, client.getSkinProvider().getSkinTextures(client.getGameProfile()), Math.round(ax + 5), Math.round(y + 5), 34);
        MenuType.middle(c, PIXEL, name, ax + 5 + 34 + 10, y + 16, 13, TEXT, u);
        caps(c, "Microsoft · Online", ax + 5 + 34 + 10, y + 30, 8, LIME, .08f);
        unhover(c);
        String friends = "Freunde", soon = "Bald";
        float fw = 14 + 16 + 10 + width(INTER, friends, 13, 0) + 10 + 6 + 6 + width(SILK, soon, 9, .08f) + 16, fx = ax - 8 - fw;
        float hf = hover(c, friends, fx, y, fw, 44);
        glass(c, fx, y, fw, 44, hf);
        icon(c, MenuType.USERS, fx + 14 + 8, y + 22, 16, TEXT, false);
        inter(c, friends, fx + 14 + 16 + 10, y + 22, 13, TEXT);
        float sx = fx + 14 + 16 + 10 + width(INTER, friends, 13, 0) + 10;
        box(c, sx, y + 19, 6, 6, MUTED);
        caps(c, soon, sx + 12, y + 22, 9, MUTED, .08f);
        unhover(c);
        hit(fx, y, fw, 44, friends, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); toast("Freunde", "Freunde, Einladungen und Partys kommen bald."); });
        endGroup(c, k);
    }

    /** Your player on the right with its name pill, standing on the dotted floor of the design. */
    private void renderStage(DrawContext c) {
        float cx = Math.max(columnLeft() + COL_W + 220, sw * .75f);
        if (cx + 140 > sw) return;
        float k = group(c, 2);
        // The dotted floor, fading out from the middle.
        for (float gx = cx - 240; gx <= cx + 240; gx += 13) for (float gy = sh * .44f; gy <= sh * .81f; gy += 13) {
            float dx = (gx - cx) / 240f, dy = (gy - sh * .75f) / (sh * .37f);
            float a = 1 - (dx * dx + dy * dy);
            if (a > .05f) box(c, gx - 1.3f, gy - 1.3f, 2.6f, 2.6f, DesignTheme.alpha(0xFFFFFFFF, .22f * Math.min(1, a * 1.6f)));
        }
        for (int i = 0; i < 8; i++) box(c, cx - 105 + i * 6, sh * .77f + i * .8f, 210 - i * 12, 28 - i * 1.6f, 0x14000000);
        String name = client.getSession().getUsername();
        float nw = width(SILK, name, 10, .08f) + 22 + 13, ny = sh * .213f;
        box(c, cx - nw / 2, ny, nw, 22, DesignTheme.WHITE);
        box(c, cx - nw / 2 + 11, ny + 8, 6, 6, DesignTheme.INK);
        caps(c, name, cx - nw / 2 + 24, ny + 11, 10, DesignTheme.INK, .08f);
        box(c, cx - .5f, ny + 22, 1, 18, 0x99FFFFFF);
        float size = sh * .2f, neck = ny + 40 + size * .62f;
        bannerPlayer(c, cx, neck, 0, size);
        endGroup(c, k);
    }

    /** The news pill at the bottom: the newest entry, turning by itself; a click shows the next. */
    private void renderNewsPill(DrawContext c) {
        News n = NEWS.get(newsIndex);
        String tag = "Neu in " + launcherVersion();
        float tw = width(SILK, tag, 9, .08f) + 20, title = width(INTER, n.title(), 13, 0);
        float w = 6 + tw + 12 + title + 12 + 28 + 6, x = sw / 2 - w / 2, y = sh - 32 - 40;
        float hv = hover(c, "News", x, y, w, 40);
        newsHover = hv > .5f;
        glass(c, x, y, w, 40, hv);
        box(c, x + 6, y + 6, tw, 28, LIME);
        caps(c, tag, x + 16, y + 20, 9, ON_LIME, .08f);
        inter(c, n.title(), x + 6 + tw + 12, y + 20, 13, TEXT);
        box(c, x + w - 6 - 28, y + 6, 28, 28, 0x14FFFFFF);
        icon(c, MenuType.CARET_RIGHT, x + w - 6 - 14, y + 20, 12, TEXT, false);
        unhover(c);
        hit(x, y, w, 40, "Nächste Neuigkeit", () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); showNews(newsIndex + 1); });
    }

    private void renderFooter(DrawContext c) {
        float y = sh - 30 - 4.5f, x = 40;
        String[] parts = {"Minecraft " + SharedConstants.getGameVersion().getName(), net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("fabricloader").map(m -> "Fabric " + m.getMetadata().getVersion().getFriendlyString()).orElse("Fabric"), "Savira " + launcherVersion()};
        for (int i = 0; i < parts.length; i++) {
            caps(c, parts[i], x, y, 9, i == 2 ? LIME : MUTED, .08f);
            x += width(SILK, parts[i], 9, .08f) + 14;
        }
        String copy = "Copyright Mojang AB";
        caps(c, copy, sw - 40 - width(SILK, copy, 9, .08f), y, 9, MUTED, .08f);
    }

    private PlayerEntityModel<LivingEntity> wideModel, slimModel;
    /** Your skin as a 3D figure: breathing, head following the mouse; waving while hovered. */
    private void bannerPlayer(DrawContext c, float x, float neck, float wave) { bannerPlayer(c, x, neck, wave, 62); }
    private void bannerPlayer(DrawContext c, float x, float neck, float wave, float size) {
        SkinTextures skin = client.getSkinProvider().getSkinTextures(client.getGameProfile());
        if (wideModel == null) {
            wideModel = new PlayerEntityModel<>(client.getEntityModelLoader().getModelPart(EntityModelLayers.PLAYER), false);
            slimModel = new PlayerEntityModel<>(client.getEntityModelLoader().getModelPart(EntityModelLayers.PLAYER_SLIM), true);
        }
        PlayerEntityModel<LivingEntity> model = skin.model() == SkinTextures.Model.SLIM ? slimModel : wideModel;
        float t = Util.getMeasuringTimeMs() / 1000f;
        model.child = false;
        model.head.resetTransform(); model.body.resetTransform();
        model.rightArm.resetTransform(); model.leftArm.resetTransform();
        model.rightLeg.resetTransform(); model.leftLeg.resetTransform();
        model.head.yaw = -Math.clamp((float) (mouseX - x) / 300f, -.5f, .5f) * (1 - wave * .5f);
        model.head.pitch = Math.clamp((float) (mouseY - neck) / 300f, -.3f, .3f) * (1 - wave) - .12f * wave;
        model.head.roll = -.08f * wave;
        float breath = (float) Math.sin(t * 1.7f);
        model.rightArm.roll = .07f + breath * .03f;
        model.leftArm.roll = -.07f - breath * .03f;
        // Waving with the arm turned towards the viewer: raised, swinging from the shoulder.
        model.rightArm.roll += (2.5f - .07f + (float) Math.sin(t * 9) * .32f) * wave;
        model.rightArm.yaw = .2f * wave;
        model.leftArm.pitch = .1f * wave;
        model.hat.copyTransform(model.head);
        model.jacket.copyTransform(model.body);
        model.leftSleeve.copyTransform(model.leftArm); model.rightSleeve.copyTransform(model.rightArm);
        model.leftPants.copyTransform(model.leftLeg); model.rightPants.copyTransform(model.rightLeg);

        c.draw();
        c.getMatrices().push();
        c.getMatrices().translate(x, neck + breath * .5f, 120);
        c.getMatrices().scale(size, size, -size);
        c.getMatrices().multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-22 + 10 * wave));
        DiffuseLighting.method_34742();
        model.render(c.getMatrices(), c.getVertexConsumers().getBuffer(RenderLayer.getEntityTranslucent(skin.texture())), 0xF000F0, OverlayTexture.DEFAULT_UV, -1);
        c.draw();
        DiffuseLighting.enableGuiDepthLighting();
        c.getMatrices().pop();
    }





    // ---------- Input ----------
    @Override
    public boolean mouseClicked(double x, double y, int button) {
        double mx = x / u, my = y / u;
        mouseX = mx; mouseY = my;
        for (int i = lastHits.size() - 1; i >= 0; i--) {
            Hit h = lastHits.get(i);
            if (!h.contains(mx, my)) continue;
            if (button == 0) h.action().run();
            return true;
        }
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
