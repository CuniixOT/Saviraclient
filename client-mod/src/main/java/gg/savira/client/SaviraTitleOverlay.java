package gg.savira.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static gg.savira.client.MenuType.Face.BLOCK;
import static gg.savira.client.MenuType.Face.PIXEL;
import static gg.savira.client.MenuType.Face.SILK;

/**
 * Minecraft's own main menu with Savira's additions (design "Startbildschirm v2 copy"): Discord
 * with its members online and the running sale top left, the version top right, the news card
 * bottom right. Everything else is vanilla. Laid out in design pixels of a 1600 × 900 screen.
 */
public final class SaviraTitleOverlay {
    private record News(String tag, int tagColor, String date, String title, String art) {
        Identifier texture() { return Identifier.of("savira", "textures/gui/news/" + art + ".png"); }
    }
    /** The launcher's bundled news (src/news.ts); tag colour 0 is the accent. */
    private static final List<News> NEWS = List.of(
        new News("Update", 0, "12. Okt", "Neues Logo, neues Gesicht.", "brand"),
        new News("Garderobe", 0xFFB48CFF, "12. Okt", "Skins und Capes im Launcher.", "wardrobe"),
        new News("Launcher", 0xFF6FB8FF, "11. Okt", "Mehrere Konten und Discord.", "accounts"),
        new News("Mod-Menü", 0xFFF2C94C, "07. Okt", "Jedes HUD-Element nach deinem Stil.", "modmenu"));
    private static final int ART_W = 640, ART_H = 360;
    private static final long NEWS_INTERVAL = 6000;
    private static final float NEWS_W = 300, NEWS_IMG = 150, NEWS_H = 150 + 56;
    private static final int CHIP = 0x7308090B, CHIP_HOVER = 0xB308090B, WHITE = 0xFFFFFFFF, MUTED = 0xFF8A8D94, GOLD = 0xFFF2C94C;

    private record Hit(float x, float y, float w, float h, String label, Runnable run) {}
    private static final List<Hit> hits = new ArrayList<>();
    private static float u = 1, sw, sh, mouseX, mouseY;
    private static int newsIndex;
    private static long newsSince = Util.getMeasuringTimeMs(), pausedAt = -1;
    private static boolean saleHidden;
    private static int discordOnline = -1;
    private static long discordAsked;

    private SaviraTitleOverlay() {}

    public static void init() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!(screen instanceof TitleScreen)) return;
            if (!SaviraCosmetics.loaded() && !SaviraCosmetics.loading() && SaviraApi.available()) SaviraCosmetics.refresh(null);
            askDiscord();
            ScreenEvents.afterRender(screen).register((s, c, mx, my, delta) -> render(c, mx, my));
            ScreenMouseEvents.allowMouseClick(screen).register((s, mx, my, button) -> !(button == 0 && click((float) mx / u, (float) my / u)));
        });
    }

    // ---------- Test hooks ----------
    public static int newsIndex() { return newsIndex; }
    public static boolean has(String label) { return hits.stream().anyMatch(h -> h.label().equals(label)); }
    public static boolean click(String label) { for (Hit h : List.copyOf(hits)) if (h.label().equals(label)) { h.run().run(); return true; } return false; }

    private static boolean click(float x, float y) {
        for (Hit h : List.copyOf(hits)) if (x >= h.x() && x < h.x() + h.w() && y >= h.y() && y < h.y() + h.h()) { SaviraSounds.play(SaviraSounds.Sound.CLICK); h.run().run(); return true; }
        return false;
    }

    private static float px() { return Paint.pixels(u); }
    private static boolean over(float x, float y, float w, float h) { return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h; }
    private static void rr(DrawContext c, float x, float y, float w, float h, float r, int color) { Paint.round(c, x, y, w, h, r, color, px()); }
    private static void ring(DrawContext c, float x, float y, float w, float h, float r, int color) { Paint.outline(c, x, y, w, h, r, color, px()); }
    private static void block(DrawContext c, String s, float x, float mid, float size, int color) { MenuType.middle(c, BLOCK, s, x, mid, size, color, .02f, u); }
    private static void mono(DrawContext c, String s, float x, float mid, float size, int color) { MenuType.middle(c, SILK, s, x, mid, size, color, .08f, u); }
    private static float width(MenuType.Face f, String s, float size, float sp) { return MenuType.width(f, s, size, sp, u); }
    private static int accent() { return MenuStyle.launcherAccent(); }

    private static void render(DrawContext c, int mx, int my) {
        MinecraftClient mc = MinecraftClient.getInstance();
        u = Math.max(.2f, Math.min(mc.getWindow().getScaledHeight() / 900f, mc.getWindow().getScaledWidth() / 1600f)) * .9f;
        sw = mc.getWindow().getScaledWidth() / u; sh = mc.getWindow().getScaledHeight() / u;
        mouseX = mx / u; mouseY = my / u;
        hits.clear();
        RenderSystem.enableBlend();
        c.getMatrices().push();
        c.getMatrices().translate(0, 0, 300);
        c.getMatrices().scale(u, u, 1);
        float y = 18;
        y = discord(c, 20, y) + 8;
        sale(c, 20, y);
        version(c);
        news(c);
        c.getMatrices().pop();
    }

    // ---------- Top left: Discord with members online ----------
    private static float discord(DrawContext c, float x, float y) {
        String online = discordOnline >= 0 ? String.format(Locale.GERMANY, "%,d online", discordOnline) : "";
        float w = 6 + 26 + 10 + width(BLOCK, "Discord", 13, .02f) + (online.isEmpty() ? 0 : 10 + 11 + width(SILK, online, 8.5f, .08f)) + 14, h = 36;
        boolean hv = over(x, y, w, h);
        rr(c, x, y, w, h, 6, hv ? CHIP_HOVER : CHIP);
        ring(c, x, y, w, h, 6, 0x14FFFFFF);
        rr(c, x + 6, y + 5, 26, 26, 5, 0xFF5865F2);
        MenuType.icon(c, MenuType.DISCORD, x + 19, y + 18, 16, WHITE, true, u);
        block(c, "Discord", x + 42, y + 18, 13, WHITE);
        if (!online.isEmpty()) {
            float ox = x + 42 + width(BLOCK, "Discord", 13, .02f) + 10;
            rr(c, ox, y + 15, 6, 6, 3, 0xFF5FD38A);
            mono(c, online, ox + 11, y + 18, 8.5f, 0xFFA9ACB3);
        }
        hit(x, y, w, h, "Discord", () -> {
            String url = SaviraClient.config.discordUrl;
            if (url != null && (url.startsWith("https://discord.gg/") || url.startsWith("https://discord.com/"))) Util.getOperatingSystem().open(url);
            else SaviraToasts.show("Discord", "Der Discord-Link kommt aus dem Launcher.");
        });
        return y + h;
    }

    /** Members online from Discord's public invite info, asked at most every 5 minutes. */
    private static void askDiscord() {
        String url = SaviraClient.config.discordUrl;
        if (url == null || Util.getMeasuringTimeMs() - discordAsked < 300_000 && discordAsked != 0) return;
        String code = url.replaceAll("^https://(discord\\.gg|(www\\.)?discord\\.com/invite)/", "");
        if (!code.matches("[A-Za-z0-9-]{2,32}")) return;
        discordAsked = Util.getMeasuringTimeMs();
        HttpClient.newHttpClient().sendAsync(HttpRequest.newBuilder(URI.create("https://discord.com/api/v10/invites/" + code + "?with_counts=true")).timeout(Duration.ofSeconds(8)).header("User-Agent", "Savira-Mod").build(), HttpResponse.BodyHandlers.ofString())
            .thenAccept(res -> {
                if (res.statusCode() != 200) return;
                JsonObject json = JsonParser.parseString(res.body()).getAsJsonObject();
                if (json.has("approximate_presence_count")) discordOnline = json.get("approximate_presence_count").getAsInt();
            }).exceptionally(e -> null);
    }

    // ---------- Below: the running sale with its countdown ----------
    private static void sale(DrawContext c, float x, float y) {
        SaviraCosmetics.Sale sale = SaviraCosmetics.sale();
        if (sale == null || saleHidden) return;
        int best = SaviraCosmetics.items().stream().mapToInt(SaviraCosmetics.Item::discount).max().orElse(0);
        String title = sale.name() + (best > 0 ? " −" + best + " %" : ""), rest = " · Heute: Flügel";
        long left = Math.max(0, (sale.endsAt() - System.currentTimeMillis()) / 1000);
        String time = (left >= 86400 ? left / 86400 + "T " : "") + String.format("%02d:%02d:%02d", left / 3600 % 24, left / 60 % 60, left % 60);
        float tw = width(BLOCK, title, 13, .02f), rw = width(BLOCK, rest, 13, .02f), cw = width(SILK, time, 8.5f, .08f);
        float w = 6 + 26 + 10 + tw + rw + 10 + cw + 8 + 24 + 6, h = 36;
        boolean hv = over(x, y, w, h);
        rr(c, x, y, w, h, 6, hv ? CHIP_HOVER : CHIP);
        ring(c, x, y, w, h, 6, 0x4DF2C94C);
        rr(c, x + 6, y + 5, 26, 26, 5, GOLD);
        MenuType.icon(c, MenuType.TAG, x + 19, y + 18, 15, 0xFF2A1C02, false, u);
        block(c, title, x + 42, y + 18, 13, GOLD);
        block(c, rest, x + 42 + tw, y + 18, 13, WHITE);
        float blink = .65f + .35f * (float) Math.cos(Util.getMeasuringTimeMs() / 1600.0 * Math.PI * 2);
        mono(c, time, x + 42 + tw + rw + 10, y + 18, 8.5f, DesignTheme.alpha(GOLD, blink));
        float bx = x + w - 30;
        rr(c, bx, y + 6, 24, 24, 4, over(bx, y + 6, 24, 24) ? 0x1FFFFFFF : 0x0FFFFFFF);
        MenuType.icon(c, MenuType.X, bx + 12, y + 18, 10, MUTED, false, u);
        hit(x, y, w - 34, h, "Black Week", () -> MinecraftClient.getInstance().setScreen(new SaviraShopScreen(SaviraShopScreen.Nav.FEATURED)));
        hit(bx, y + 6, 24, 24, "Angebot ausblenden", () -> saleHidden = true);
    }

    // ---------- Top right: version ----------
    private static void version(DrawContext c) {
        String v = SaviraClient.config.launcherVersion;
        if (v == null || v.isBlank()) v = FabricLoader.getInstance().getModContainer("savira").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
        String label = "Savira " + v;
        float w = 26 + width(BLOCK, label, 13, .02f), x = sw - 20 - w, mid = 18 + 18;
        rr(c, x, mid - 9, 18, 18, 4, WHITE);
        MenuType.icon(c, MenuType.LIGHTNING, x + 9, mid, 11, DesignTheme.INK, true, u);
        block(c, label, x + 26, mid, 13, WHITE);
    }

    // ---------- Bottom right: news ----------
    private static void news(DrawContext c) {
        float x = sw - 20 - NEWS_W, y = sh - 46 - NEWS_H; // above Minecraft's copyright line
        boolean hover = over(x, y, NEWS_W, NEWS_H);
        long now = Util.getMeasuringTimeMs();
        if (hover) { if (pausedAt < 0) pausedAt = now; }
        else if (pausedAt >= 0) { newsSince += now - pausedAt; pausedAt = -1; }
        long shown = (pausedAt >= 0 ? pausedAt : now) - newsSince;
        if (shown >= NEWS_INTERVAL) { show(newsIndex + 1); shown = 0; }
        rr(c, x - 6, y + 14, NEWS_W + 12, NEWS_H + 12, 16, 0x26000000);
        rr(c, x, y, NEWS_W, NEWS_H, 10, 0xBF0C0D11);
        News n = NEWS.get(newsIndex);
        float fade = SaviraClient.config.menuAnimations ? Math.clamp((now - newsSince) / 300f, 0f, 1f) : 1;
        art(c, n, x, y, fade);
        Paint.gradient(c, x, y, NEWS_W, NEWS_IMG * .35f, 0, 0x40000000, 0x00000000, px());
        Paint.gradient(c, x, y + NEWS_IMG * .35f, NEWS_W, NEWS_IMG * .65f, 0, 0x00000000, 0xBF000000, px());
        float bw = (NEWS_W - 20 - 4 * (NEWS.size() - 1)) / NEWS.size();
        for (int i = 0; i < NEWS.size(); i++) {
            float bx = x + 10 + i * (bw + 4);
            rr(c, bx, y + 9, bw, 3, 1.5f, 0x4DFFFFFF);
            float part = i < newsIndex ? 1 : i == newsIndex ? Math.clamp(shown / (float) NEWS_INTERVAL, 0f, 1f) : 0;
            if (part > 0) rr(c, bx, y + 9, Math.max(3, bw * part), 3, 1.5f, WHITE);
        }
        int tag = n.tagColor() == 0 ? accent() : n.tagColor();
        float tagW = width(BLOCK, n.tag(), 10, .02f) + 14;
        rr(c, x + 10, y + NEWS_IMG - 29, tagW, 20, 0, tag);
        block(c, n.tag(), x + 17, y + NEWS_IMG - 19, 10, 0xFF111111);
        float ty = y + NEWS_IMG + 11;
        mono(c, "Neuigkeiten · " + n.date(), x + 13, ty + 5, 7.5f, MUTED);
        MenuType.middle(c, PIXEL, MenuType.fit(PIXEL, n.title(), 14, NEWS_W - 26, u), x + 13, ty + 23, 14, WHITE, u);
        ring(c, x, y, NEWS_W, NEWS_H, 10, 0x1FFFFFFF);
        hit(x, y, NEWS_W, NEWS_H, "Nächste Neuigkeit", () -> show(newsIndex + 1));
    }

    private static void show(int index) { newsIndex = Math.floorMod(index, NEWS.size()); newsSince = Util.getMeasuringTimeMs(); if (pausedAt >= 0) pausedAt = newsSince; }

    /** The picture covering the card's top 300 × 150 (cut from the middle of the 16:9 art). */
    private static void art(DrawContext c, News n, float x, float y, float alpha) {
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

    private static void hit(float x, float y, float w, float h, String label, Runnable run) { hits.add(new Hit(x, y, w, h, label, run)); }
}
