package gg.savira.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cosmetics shop in game (design "InGameShop"): a 1360 × 760 window over the game with the
 * header (back, search, sale countdown, coins, creator code), categories on the left, the banner
 * and item cards in the middle and on the right a preview of the own player wearing what was
 * clicked, turnable in every direction (drag), zoomable (wheel) or spinning on its own.
 */
public class SaviraShopScreen extends SaviraUiScreen {
    public enum Nav { FEATURED, COSMETICS, BUNDLES, EMOTES, WISH, OWNED }
    private static final String[][] SUBS = { { "all", "Alle" }, { "back", "Flügel & Rücken" }, { "hat", "Hüte" } };
    private static final Map<String, Integer> RAR_COL = Map.of("L", 0xFFF2A93B, "E", 0xFFB48CFF, "R", 0xFF6FB8FF, "U", 0xFF5FD38A, "C", 0xFFA9ACB3);
    private static final Map<String, String> RAR_NAME = Map.of("L", "Legendär", "E", "Episch", "R", "Selten", "U", "Ungewöhnlich", "C", "Gewöhnlich");
    private static final Identifier BANNER = Identifier.of("savira", "textures/gui/shop/banner.png");
    private static final int BANNER_W = 1280, BANNER_H = 624;
    private static final char HEART = '';
    /** Window of the design and its parts; the whole window is drawn a bit smaller than the design. */
    private static final float W = 1360, H = 760, HEAD = 58, SIDE = 220, PREV = 380, SHRINK = .74f;
    private static final int WINDOW = 0xD016181E, HAIR = 0x14FFFFFF, CARD = 0xFF191B21, ART = 0xFF15171C, GOLD = 0xFFF2C94C, GOLD_TEXT = 0xFFF2D06B, SALE = 0xFFFF5A5F;

    private Nav nav;
    private String sub = "all", query = "", creator = "", toast = "", status = "";
    private boolean searching, typingCreator, auto = true, busy;
    private long toastAt;
    private final Map<String, String> preview = new HashMap<>();
    private float yaw = 200, pitch = -10, zoom = 1, scroll;
    private boolean dragging;
    private long lastFrame;
    private SaviraCosmetics.Item buying;
    private float wx, wy;

    public SaviraShopScreen(Nav nav) { super("Cosmetics-Shop"); this.nav = nav; }

    @Override
    protected void init() {
        super.init();
        u *= SHRINK; sw = width / u; sh = height / u;
        if (!SaviraCosmetics.loaded() && !SaviraCosmetics.loading()) SaviraCosmetics.refresh(this::resetPreview);
        else if (preview.isEmpty()) resetPreview();
    }

    private void resetPreview() { preview.clear(); preview.putAll(SaviraCosmetics.equipped()); }
    private void say(String text) { toast = text; toastAt = Util.getMeasuringTimeMs(); }
    private static String fmt(int n) { return String.format(Locale.GERMANY, "%,d", n); }
    private String kind(SaviraCosmetics.Item it) { return RAR_NAME.getOrDefault(it.rarity(), "") + " · " + ("back".equals(it.slot()) ? "Flügel" : "Hut"); }
    private boolean onSale() { return SaviraCosmetics.sale() != null; }

    private List<SaviraCosmetics.Item> list() {
        List<SaviraCosmetics.Item> out = new ArrayList<>();
        String q = query.trim().toLowerCase(Locale.ROOT);
        for (SaviraCosmetics.Item it : SaviraCosmetics.items()) {
            if (!q.isEmpty()) { if (it.name().toLowerCase(Locale.ROOT).contains(q)) out.add(it); continue; }
            switch (nav) {
                case FEATURED -> { if (it.featured()) out.add(it); }
                case COSMETICS -> { if (sub.equals("all") || sub.equals(it.slot())) out.add(it); }
                case WISH -> { if (SaviraCosmetics.wishlist().contains(it.id())) out.add(it); }
                case OWNED -> { if (SaviraCosmetics.owns(it.id())) out.add(it); }
                default -> { }
            }
        }
        return out;
    }

    // ---------- Drawing ----------

    @Override
    protected void draw(DrawContext c, float delta) {
        long now = Util.getMeasuringTimeMs();
        float dt = lastFrame == 0 ? 0 : Math.min(.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        if (auto && !dragging) yaw += dt * 26;
        float k = fadeIn(200);
        c.fill(0, 0, (int) sw + 1, (int) sh + 1, Paint.lerp(0x00000000, 0x40000000, k));
        wx = (sw - W) / 2f; wy = (sh - H) / 2f;
        rect(c, wx, wy, W, H, 0, WINDOW);
        outline(c, wx, wy, W, H, 0, 0x1AFFFFFF);
        header(c);
        float top = wy + HEAD, bodyH = H - HEAD;
        sidebar(c, wx, top, bodyH);
        content(c, wx + SIDE, top, W - SIDE - PREV, bodyH);
        previewPanel(c, wx + W - PREV, top, PREV, bodyH);
        if (buying != null) buyDialog(c);
        if (!toast.isEmpty() && now - toastAt < 2400) {
            float w = width(PX, toast, 12) + 40;
            rect(c, sw / 2f - w / 2f, wy + H - 64, w, 40, 3, accent());
            center(c, PX, toast, sw / 2f, wy + H - 44, 12, onAccent());
        }
    }

    private void header(DrawContext c) {
        float x = wx, y = wy, h = 38, my = y + HEAD / 2f, by = my - h / 2f;
        rect(c, x, y, W, HEAD, 0, 0x05FFFFFF);
        rect(c, x, y + HEAD - 1, W, 1, 0, HAIR);
        float bx = x + 12;
        boolean hb = over(bx, by, h, h);
        rect(c, bx, by, h, h, 3, hb ? 0x1FFFFFFF : 0x0DFFFFFF);
        icon(c, MenuType.CARET_LEFT, bx + h / 2f, my, 16, 0xFFC9CBD0);
        hit(bx, by, h, h, "Zurück", () -> client.setScreen(new SaviraHubScreen()));
        // Search
        float sx = bx + h + 10, swd = 280;
        rect(c, sx, by, swd, h, 3, 0x59000000);
        outline(c, sx, by, swd, h, 3, searching ? accent() : 0x1FFFFFFF);
        icon(c, MenuType.SEARCH, sx + 19, my, 14, 0xFF8A8D94);
        boolean blink = (Util.getMeasuringTimeMs() / 500) % 2 == 0;
        text(c, PX, query.isEmpty() && !searching ? "Tippen zum Suchen …" : query + (searching && blink ? "_" : ""), sx + 34, my, 12, query.isEmpty() && !searching ? 0xFF74777E : TEXT);
        hit(sx, by, swd, h, "Suchen", () -> { searching = true; typingCreator = false; });
        // Sale with its countdown
        SaviraCosmetics.Sale sale = SaviraCosmetics.sale();
        if (sale != null) {
            long left = Math.max(0, (sale.endsAt() - System.currentTimeMillis()) / 1000);
            long days = left / 86400;
            String time = (days > 0 ? days + "T " : "") + String.format("%02d:%02d:%02d", left / 3600 % 24, left / 60 % 60, left % 60);
            String label = sale.name() + " · endet in " + time;
            float tw = width(PX, label, 11) + 24, tx = sx + swd + 10;
            rect(c, tx, by, tw, h, 3, 0x1FFF5A5F);
            outline(c, tx, by, tw, h, 3, 0x66FF5A5F);
            text(c, PX, label, tx + 12, my, 11, 0xFFFF8A8D);
        }
        // Creator code
        float ccw = 12 + 14 + 8 + 150 + 12, ccx = x + W - 12 - ccw;
        rect(c, ccx, by, ccw, h, 3, 0x4D000000);
        boolean ok = creator.trim().length() > 2;
        outline(c, ccx, by, ccw, h, 3, typingCreator ? accent() : ok ? 0x995FD38A : DesignTheme.alpha(accent(), .45f));
        icon(c, MenuType.STAR_ICON, ccx + 19, my, 13, Paint.lerp(accent(), 0xFFFFFFFF, .4f));
        text(c, PX, creator.isEmpty() && !typingCreator ? "CREATOR CODE" : creator.toUpperCase(Locale.ROOT) + (typingCreator && blink ? "_" : ""), ccx + 34, my, 12, creator.isEmpty() && !typingCreator ? 0xFF74777E : TEXT);
        hit(ccx, by, ccw, h, "Creator-Code", () -> { typingCreator = true; searching = false; });
        // Coins with the gold plus
        String coins = SaviraCosmetics.loaded() ? fmt(SaviraCosmetics.coins()) : "…";
        float cw = 12 + 12 + 8 + width(PX, coins, 13) + 8 + 30 + 4, cx = ccx - 10 - cw;
        rect(c, cx, by, cw, h, 3, 0x0DFFFFFF);
        outline(c, cx, by, cw, h, 3, 0x1AFFFFFF);
        coin(c, cx + 18, my, 12);
        text(c, PX, coins, cx + 32, my, 13, GOLD_TEXT);
        float px = cx + cw - 34;
        rect(c, px, my - 15, 30, 30, 3, GOLD);
        icon(c, MenuType.PLUS, px + 15, my, 13, 0xFF2A1C02);
        hit(px, my - 15, 30, 30, "Coins aufladen", () -> say("Coins gibt es aus Kisten und dem Season Pass"));
    }

    private void coin(DrawContext c, float cx, float cy, float d) {
        rect(c, cx - d / 2f, cy - d / 2f, d, d, d / 2f, 0xFFD29F1F);
        rect(c, cx - d / 2f + 2.5f, cy - d / 2f + 2.5f, d - 5, d - 5, (d - 5) / 2f, GOLD);
    }

    private void sidebar(DrawContext c, float x, float y, float h) {
        rect(c, x + SIDE - 1, y, 1, h, 0, HAIR);
        float ry = y + 10, iw = SIDE - 16, ix = x + 8;
        Object[][] items = { { Nav.FEATURED, "Angebote" }, { Nav.COSMETICS, "Cosmetics" }, { Nav.BUNDLES, "Bundles" }, { Nav.EMOTES, "Emotes" }, { Nav.WISH, "Wunschliste" }, { Nav.OWNED, "Meine Items" } };
        for (Object[] it : items) {
            Nav n = (Nav) it[0]; String label = (String) it[1];
            int count = n == Nav.WISH ? SaviraCosmetics.wishlist().size() : n == Nav.OWNED ? SaviraCosmetics.owned().size() : 0;
            boolean sel = nav == n && query.isEmpty(), hov = over(ix, ry, iw, 44);
            rect(c, ix, ry, iw, 44, 2, sel ? DesignTheme.alpha(accent(), .12f) : hov ? 0x0AFFFFFF : 0x00000000);
            rect(c, ix, ry + 43, iw, 1, 0, 0x0DFFFFFF);
            if (sel) rect(c, ix, ry + 8, 3, 28, 0, accent());
            text(c, PX, label, ix + 16, ry + 22, 14, sel ? 0xFFFFFFFF : 0xFFA9ACB3);
            if (count > 0) { String num = String.valueOf(count); text(c, PX, num, ix + iw - 12 - width(PX, num, 10), ry + 22, 10, Paint.lerp(accent(), 0xFFFFFFFF, .4f)); }
            hit(ix, ry, iw, 44, label, () -> { nav = n; query = ""; scroll = 0; });
            ry += 46;
            if (n == Nav.COSMETICS && nav == Nav.COSMETICS && query.isEmpty()) {
                ry += 6;
                for (String[] sb : SUBS) {
                    boolean on = sub.equals(sb[0]);
                    int col = on ? Paint.lerp(accent(), 0xFFFFFFFF, .45f) : over(ix + 18, ry, iw - 18, 26) ? 0xFFFFFFFF : 0xFFA9ACB3;
                    rect(c, ix + 18, ry + 11, 4, 4, 0, on ? accent() : 0x40FFFFFF);
                    text(c, on ? PXB : PX, sb[1], ix + 30, ry + 13, 11, col);
                    long num = SaviraCosmetics.items().stream().filter(i -> sb[0].equals("all") || sb[0].equals(i.slot())).count();
                    String ns = String.valueOf(num);
                    text(c, PX, ns, ix + iw - 10 - width(PX, ns, 9), ry + 13, 9, 0x73FFFFFF);
                    String id = sb[0];
                    hit(ix + 18, ry, iw - 18, 26, sb[1], () -> { sub = id; scroll = 0; });
                    ry += 26;
                }
                ry += 8;
            }
        }
    }

    private void content(DrawContext c, float x, float y, float w, float h) {
        float cx = x + 16, cw = w - 32;
        List<SaviraCosmetics.Item> list = list();
        boolean featured = nav == Nav.FEATURED && query.isEmpty();
        int cols = 3;
        float gap = 14, colW = (cw - gap * (cols - 1)) / cols, artH = featured ? 170 : 150, ch = artH + 101;
        int rows = (list.size() + cols - 1) / cols;
        float headH = featured ? 300 + 16 + 46 + 12 : 22;
        float total = 14 + headH + (rows > 0 ? rows * (ch + gap) - gap : 120) + 18;
        scroll = Math.clamp(scroll, 0, Math.max(0, total - h));
        c.enableScissor((int) Math.floor(x * u), (int) Math.floor(y * u), (int) Math.ceil((x + w - 1) * u), (int) Math.ceil((y + h) * u));
        float cy = y + 14 - scroll;
        if (featured) {
            // Banner picture, cropped to fill 300 px like "cover"
            c.getMatrices().push();
            c.getMatrices().translate(cx, cy, 0);
            float scale = Math.max(cw / BANNER_W, 300f / BANNER_H);
            float srcW = cw / scale, srcH = 300 / scale;
            c.getMatrices().scale(scale, scale, 1);
            c.drawTexture(BANNER, 0, 0, Math.round(srcW), Math.round(srcH), (BANNER_W - srcW) / 2f, (BANNER_H - srcH) / 2f, Math.round(srcW), Math.round(srcH), BANNER_W, BANNER_H);
            c.getMatrices().pop();
            outline(c, cx, cy, cw, 300, 0, 0x14FFFFFF);
            // "✦ BLACK WEEK SPECIALS ✦" between two fading lines
            String t = onSale() ? "✦ " + SaviraCosmetics.sale().name().toUpperCase(Locale.ROOT) + " SPECIALS ✦" : "✦ ANGEBOTE ✦";
            float tw = width(PXB, t, 26) + 32, mid = cy + 300 + 16 + 23;
            Paint.gradient(c, cx, mid - 1.5f, (cw - tw) / 2f - 10, 3, 0, 0x00FFFFFF, 0x59FFFFFF, px());
            rect(c, cx + (cw - tw) / 2f, mid - 23, tw, 46, 0, 0xFF0F1015);
            outline(c, cx + (cw - tw) / 2f, mid - 23, tw, 46, 0, 0x40FFFFFF);
            center(c, PXB, t, cx + cw / 2f, mid, 26, 0xFFFFFFFF);
            Paint.gradient(c, cx + (cw + tw) / 2f + 10, mid - 1.5f, (cw - tw) / 2f - 10, 3, 0, 0x59FFFFFF, 0x00FFFFFF, px());
        } else {
            String title = !query.isEmpty() ? "Suche: „" + query + "“" : switch (nav) {
                case BUNDLES -> "Bundles"; case EMOTES -> "Emotes"; case WISH -> "Wunschliste"; case OWNED -> "Meine Items";
                default -> SUBS[sub.equals("back") ? 1 : sub.equals("hat") ? 2 : 0][1];
            };
            float mid = cy + 6;
            rect(c, cx, mid, 16, 1, 0, 0x4DFFFFFF);
            text(c, PX, title, cx + 26, mid, 12, 0xFFA9ACB3);
            float tw = width(PX, title, 12);
            String n = list.size() + " Items";
            float nw = width(PX, n, 10);
            rect(c, cx + 36 + tw, mid, cw - 46 - tw - nw, 1, 0, 0x1AFFFFFF);
            text(c, PX, n, cx + cw - nw, mid, 10, 0xFF74777E);
        }
        float gridTop = cy + headH;
        if (!SaviraCosmetics.loaded()) {
            String msg = SaviraCosmetics.loading() ? "Shop wird geladen …" : SaviraCosmetics.error();
            center(c, SEMI, msg, cx + cw / 2f, gridTop + 60, 14, 0xFF8A8D94);
            if (!SaviraCosmetics.loading()) button(c, cx + cw / 2f - 60, gridTop + 90, 34, MenuType.RESET, "Erneut", 0x14FFFFFF, TEXT, "Erneut laden", () -> SaviraCosmetics.refresh(this::resetPreview));
        } else if (list.isEmpty()) {
            String empty = switch (nav) {
                case BUNDLES -> "Bundles kommen bald."; case EMOTES -> "Emotes zum Kaufen kommen bald.";
                case WISH -> "Noch nichts auf der Wunschliste – tipp auf das Herz."; case OWNED -> "Du besitzt noch keine Items aus dem Shop.";
                default -> "Nichts gefunden.";
            };
            center(c, PX, empty, cx + cw / 2f, gridTop + 70, 12, 0xFF74777E);
        } else {
            for (int i = 0; i < list.size(); i++) {
                float ix = cx + (i % cols) * (colW + gap), iy = gridTop + (i / cols) * (ch + gap);
                if (iy + ch < y || iy > y + h) continue;
                card(c, list.get(i), ix, iy, colW, ch, artH, y, y + h);
            }
        }
        c.disableScissor();
    }

    private void card(DrawContext c, SaviraCosmetics.Item it, float x, float y, float w, float h, float ah, float clipTop, float clipBottom) {
        int rc = RAR_COL.getOrDefault(it.rarity(), MUTED);
        boolean on = it.id().equals(preview.get(it.slot())), own = SaviraCosmetics.owns(it.id()), worn = it.id().equals(SaviraCosmetics.equipped().get(it.slot()));
        boolean visible = mouseY >= clipTop && mouseY < clipBottom;
        if (on) { rect(c, x - 2, y - 2, w + 4, h + 4, 10, accent()); rect(c, x - 6, y + 4, w + 12, h + 6, 12, DesignTheme.alpha(accent(), .08f)); }
        rect(c, x, y, w, h, 8, CARD);
        if (!on) outline(c, x, y, w, h, 8, 0x0FFFFFFF);
        // Picture: the rarity's soft glow behind the turning model
        rect(c, x, y, w, ah, 8, ART);
        rect(c, x, y + ah - 8, w, 8, 0, ART);
        for (int ring = 0; ring < 16; ring++) {
            float f = 1 - ring / 16f, gw = w * .78f * f, gh = ah * .85f * f;
            rect(c, x + w / 2f - gw / 2f, y + ah * .55f - gh / 2f, gw, gh, Math.min(gw, gh) / 2f, DesignTheme.alpha(rc, .016f));
        }
        boolean hov = over(x, y, w, ah) && visible;
        float spin = hov || on ? (Util.getMeasuringTimeMs() % 6000) / 6000f * 360 - 32 : -32;
        SaviraCosmetics.drawMini(c, it.id(), x + w / 2f, y + ah / 2f + 2, ah * .62f, spin);
        if (it.discount() > 0) {
            String d = "−" + it.discount() + " %";
            float dw = width(SEMI, d, 10.5f) + 14;
            rect(c, x + 10, y + 10, dw, 20, 4, SALE);
            text(c, SEMI, d, x + 17, y + 20, 10.5f, 0xFFFFFFFF);
        }
        if (on) {
            String label = "Angezogen";
            float bw = width(SEMI, label, 10.5f) + 32;
            rect(c, x + w / 2f - bw / 2f, y + ah - 32, bw, 22, 11, accent());
            icon(c, MenuType.CHECK, x + w / 2f - bw / 2f + 13, y + ah - 21, 10, onAccent());
            text(c, SEMI, label, x + w / 2f - bw / 2f + 23, y + ah - 21, 10.5f, onAccent());
        }
        if (visible) hit(x, y, w, ah, it.name() + " anprobieren", () -> togglePreview(it));
        // Heart (wishlist)
        boolean wish = SaviraCosmetics.wishlist().contains(it.id());
        float hx = x + w - 36, hy = y + 8;
        rect(c, hx, hy, 28, 28, 14, 0x8C0A0B0E);
        MenuType.icon(c, HEART, hx + 14, hy + 14, 14, wish ? 0xFFFF6B9A : 0xFFC9CBD0, wish, u);
        if (visible) hit(hx, hy, 28, 28, it.name() + " auf die Wunschliste", () -> SaviraCosmetics.toggleWish(it.id()));
        // Name and kind
        text(c, SEMI, it.name(), x + 12, y + ah + 20, 14, 0xFFF1F2F4);
        rect(c, x + 12, y + ah + 36, 7, 7, 3.5f, rc);
        text(c, INTER, kind(it), x + 25, y + ah + 40, 11.5f, 0xFF8A8D94);
        // Buttons: Euro (white) and coins, or owned (green)
        float by = y + h - 44, bh = 32, bx = x + 12, bw = w - 24;
        if (!own) {
            float half = (bw - 6) / 2f;
            boolean eh = over(bx, by, half, bh) && visible;
            rect(c, bx, by, half, bh, 5, eh ? 0xFFFFFFFF : 0xFFF1F2F4);
            center(c, SEMI, "€ · bald", bx + half / 2f, by + bh / 2f, 12.5f, 0xFF0B0C0F);
            if (visible) hit(bx, by, half, bh, it.name() + " mit Euro", () -> say("Bezahlen mit Euro kommt bald"));
            float kx = bx + half + 6;
            boolean kh = over(kx, by, half, bh) && visible;
            rect(c, kx, by, half, bh, 5, kh ? 0x1FFFFFFF : 0x12FFFFFF);
            String price = fmt(it.price());
            float tw = 17 + width(SEMI, price, 12.5f);
            coin(c, kx + half / 2f - tw / 2f + 5.5f, by + bh / 2f, 11);
            text(c, SEMI, price, kx + half / 2f - tw / 2f + 17, by + bh / 2f, 12.5f, GOLD_TEXT);
            if (visible) hit(kx, by, half, bh, it.name() + " kaufen", () -> buying = it);
        } else {
            boolean oh = over(bx, by, bw, bh) && visible;
            rect(c, bx, by, bw, bh, 5, oh ? 0x2E5FD38A : 0x1A5FD38A);
            String label = oh ? (worn ? "Ablegen" : "Anlegen") : worn ? "Angelegt" : "Im Besitz";
            float tw = width(SEMI, label, 12.5f) + 18;
            icon(c, MenuType.CHECK, bx + bw / 2f - tw / 2f + 6, by + bh / 2f, 12, 0xFF5FD38A);
            text(c, SEMI, label, bx + bw / 2f - tw / 2f + 18, by + bh / 2f, 12.5f, 0xFF5FD38A);
            if (visible) hit(bx, by, bw, bh, it.name() + (worn ? " ablegen" : " anlegen"), () -> equip(it, !worn));
        }
    }

    private void togglePreview(SaviraCosmetics.Item it) {
        if (it.id().equals(preview.get(it.slot()))) preview.remove(it.slot()); else preview.put(it.slot(), it.id());
        SaviraSounds.play(SaviraSounds.Sound.CLICK);
    }

    private void equip(SaviraCosmetics.Item it, boolean on) {
        if (busy) return;
        busy = true;
        SaviraCosmetics.equip(it.slot(), on ? it.id() : null, () -> {
            busy = false;
            if (on) preview.put(it.slot(), it.id()); else preview.remove(it.slot());
            say(on ? it.name() + " angelegt" : it.name() + " abgelegt");
        }, e -> { busy = false; say(e); });
    }

    private void previewPanel(DrawContext c, float x, float y, float w, float h) {
        rect(c, x, y, 1, h, 0, HAIR);
        float right = x + w - 16;
        String head = "Vorschau · aktiv";
        text(c, PX, head, right - width(PX, head, 9), y + 18, 9, 0xFF74777E);
        float cy = y + 32;
        if (preview.isEmpty()) { String t = "Klick ein Item an"; text(c, PX, t, right - width(PX, t, 14), cy + 14, 14, 0xFF6F727A); }
        float cx = right;
        for (Map.Entry<String, String> e : new ArrayList<>(preview.entrySet())) {
            SaviraCosmetics.Item it = SaviraCosmetics.item(e.getValue());
            if (it == null) continue;
            float bw = width(PX, it.name(), 11) + 40;
            if (cx - bw < x + 16) { cx = right; cy += 31; }
            float bx = cx - bw;
            boolean hov = over(bx, cy, bw, 26);
            rect(c, bx, cy, bw, 26, 2, DesignTheme.alpha(accent(), hov ? .24f : .14f));
            outline(c, bx, cy, bw, 26, 2, DesignTheme.alpha(accent(), .6f));
            rect(c, bx + 8, cy + 10, 6, 6, 0, RAR_COL.getOrDefault(it.rarity(), MUTED));
            text(c, PX, it.name(), bx + 21, cy + 13, 11, 0xFFFFFFFF);
            icon(c, MenuType.X, bx + bw - 11, cy + 13, 10, 0xFFFFFFFF);
            String slot = e.getKey();
            hit(bx, cy, bw, 26, it.name() + " ausziehen", () -> preview.remove(slot));
            cx = bx - 5;
        }
        // The figure
        List<SaviraCosmetics.Item> unowned = unowned();
        float fy = Math.max(y + 86, cy + 36), bottomBar = 10 + 34 + 12 + (unowned.isEmpty() && !wearable() ? 0 : 48);
        float fh = y + h - bottomBar - fy;
        hit(x + 1, fy, w - 1, fh, "Vorschau drehen", () -> dragging = true);
        ClientPlayerEntity player = client.player;
        if (player == null) center(c, SEMI, "Betritt eine Welt für die Vorschau.", x + w / 2f, fy + fh / 2f, 13, MUTED);
        else {
            float size = Math.min(fh / 2.25f, 150) * zoom, feet = fy + fh * .52f + size * .9f;
            // Soft shadow on the floor
            for (int ring = 0; ring < 5; ring++) { float f = 1 - ring / 5f; rect(c, x + w / 2f - 80 * f, feet - 9 * f, 160 * f, 18 * f, 9 * f, 0x18000000); }
            c.enableScissor((int) Math.floor((x + 1) * u), (int) Math.floor(fy * u), (int) Math.ceil((x + w) * u), (int) Math.ceil((fy + fh) * u));
            drawPlayer(c, player, x + w / 2f, fy + fh * .52f, size);
            c.disableScissor();
        }
        float ay = fy + fh / 2f - 18;
        for (int side = 0; side < 2; side++) {
            float bx = side == 0 ? x + 10 : x + w - 46;
            boolean hov = over(bx, ay, 36, 36);
            icon(c, side == 0 ? MenuType.CARET_LEFT : MenuType.CARET_RIGHT, bx + 18, ay + 18, 20, hov ? 0xFFFFFFFF : 0xD9FFFFFF);
            float turn = side == 0 ? -45 : 45;
            hit(bx, ay, 36, 36, side == 0 ? "Nach links drehen" : "Nach rechts drehen", () -> { auto = false; yaw += turn; });
        }
        text(c, PX, "Ziehen = drehen · Mausrad = Zoom", x + 12, fy + fh - 14, 9, 0x73FFFFFF);
        float by = fy + fh;
        rect(c, x + 1, by, w - 1, 1, 0, HAIR);
        by += 10;
        float half = (w - 24 - 6) / 2f;
        boolean ah = over(x + 12, by, half, 34);
        rect(c, x + 12, by, half, 34, 2, auto ? DesignTheme.alpha(accent(), ah ? .24f : .16f) : (ah ? 0x1AFFFFFF : 0x0FFFFFFF));
        center(c, PX, "360° Drehen", x + 12 + half / 2f, by + 17, 11, auto ? Paint.lerp(accent(), 0xFFFFFFFF, .45f) : 0xFFC9CBD0);
        hit(x + 12, by, half, 34, "360° drehen", () -> auto = !auto);
        float rx = x + 18 + half;
        boolean rh = over(rx, by, half, 34);
        rect(c, rx, by, half, 34, 2, rh ? 0x1AFFFFFF : 0x0FFFFFFF);
        center(c, PX, "Zurücksetzen", rx + half / 2f, by + 17, 11, 0xFFC9CBD0);
        hit(rx, by, half, 34, "Zurücksetzen", () -> { resetPreview(); yaw = 200; pitch = -10; zoom = 1; auto = true; });
        by += 42;
        if (!unowned.isEmpty()) {
            int sum = unowned.stream().mapToInt(SaviraCosmetics.Item::price).sum();
            boolean kh = over(x + 12, by, w - 24, 40);
            rect(c, x + 12, by, w - 24, 40, 2, kh ? Paint.lerp(accent(), 0xFFFFFFFF, .1f) : accent());
            center(c, PX, "Vorschau kaufen", x + w / 2f, by + 14, 12, onAccent());
            center(c, PX, unowned.size() + (unowned.size() == 1 ? " Item · " : " Items · ") + fmt(sum) + " Coins", x + w / 2f, by + 29, 8, DesignTheme.alpha(onAccent(), .8f));
            hit(x + 12, by, w - 24, 40, "Vorschau kaufen", () -> buyAll(unowned, sum));
        } else if (wearable()) {
            boolean kh = over(x + 12, by, w - 24, 40);
            rect(c, x + 12, by, w - 24, 40, 2, kh ? Paint.lerp(accent(), 0xFFFFFFFF, .1f) : accent());
            center(c, PX, "So anlegen", x + w / 2f, by + 20, 12, onAccent());
            hit(x + 12, by, w - 24, 40, "So anlegen", this::wearPreview);
        }
    }

    private List<SaviraCosmetics.Item> unowned() {
        List<SaviraCosmetics.Item> out = new ArrayList<>();
        for (String id : preview.values()) { SaviraCosmetics.Item it = SaviraCosmetics.item(id); if (it != null && !SaviraCosmetics.owns(id)) out.add(it); }
        return out;
    }
    private boolean wearable() { return !preview.equals(SaviraCosmetics.equipped()) && unowned().isEmpty(); }

    /** The own player in the preview, turned by yaw and pitch around its middle. */
    private void drawPlayer(DrawContext c, ClientPlayerEntity p, float cx, float cy, float size) {
        float by = p.bodyYaw, pby = p.prevBodyYaw, hy = p.headYaw, phy = p.prevHeadYaw, py = p.getYaw(), pp = p.getPitch(), ppp = p.prevPitch;
        p.bodyYaw = p.prevBodyYaw = 180; p.headYaw = p.prevHeadYaw = 180; p.setYaw(180); p.setPitch(0); p.prevPitch = 0;
        Quaternionf rot = new Quaternionf().rotateZ((float) Math.PI).rotateX((float) Math.toRadians(pitch)).rotateY((float) Math.toRadians(yaw));
        Vector3f middle = rot.transform(new Vector3f(0, p.getHeight() / 2f, 0)).negate();
        SaviraCosmetics.preview(preview);
        try {
            InventoryScreen.drawEntity(c, cx, cy, size, middle, rot, null, p);
        } finally {
            SaviraCosmetics.preview(null);
            p.bodyYaw = by; p.prevBodyYaw = pby; p.headYaw = hy; p.prevHeadYaw = phy; p.setYaw(py); p.setPitch(pp); p.prevPitch = ppp;
        }
    }

    private void buyDialog(DrawContext c) {
        SaviraCosmetics.Item it = buying;
        rect(c, wx, wy, W, H, 0, 0x99040507);
        hit(wx, wy, W, H, "Kauf schließen", () -> buying = null);
        float w = 440, h = 330, x = sw / 2f - w / 2f, y = sh / 2f - h / 2f;
        rect(c, x, y, w, h, 4, 0xFF16171C);
        outline(c, x, y, w, h, 4, 0x1AFFFFFF);
        hit(x, y, w, h, "Kaufdialog", () -> { });
        int rc = RAR_COL.getOrDefault(it.rarity(), MUTED);
        rect(c, x + 20, y + 20, 110, 110, 6, ART);
        rect(c, x + 35, y + 35, 80, 80, 40, DesignTheme.alpha(rc, .14f));
        SaviraCosmetics.drawMini(c, it.id(), x + 75, y + 75, 76, (Util.getMeasuringTimeMs() % 6000) / 6000f * 360);
        text(c, PX, RAR_NAME.getOrDefault(it.rarity(), ""), x + 146, y + 42, 10, rc);
        text(c, PXB, it.name(), x + 146, y + 66, 16, TEXT);
        text(c, INTER, "Wird sofort freigeschaltet und kann", x + 146, y + 92, 12, MUTED);
        text(c, INTER, "hier oder im Launcher angelegt werden.", x + 146, y + 108, 12, MUTED);
        float my = y + 148;
        rect(c, x + 20, my, w - 40, 48, 3, 0x08FFFFFF);
        outline(c, x + 20, my, w - 40, 48, 3, 0x1AFFFFFF);
        text(c, PX, "Mit Euro", x + 38, my + 18, 11, DIM);
        text(c, INTER, "PayPal · Karte · paysafecard", x + 38, my + 34, 11, DIM);
        text(c, PX, "bald", x + w - 40 - width(PX, "bald", 11), my + 24, 11, DIM);
        my += 56;
        rect(c, x + 20, my, w - 40, 48, 3, DesignTheme.alpha(accent(), .08f));
        outline(c, x + 20, my, w - 40, 48, 3, accent());
        text(c, PX, "Mit Coins", x + 38, my + 18, 11, TEXT);
        text(c, INTER, "Guthaben: " + fmt(SaviraCosmetics.coins()), x + 38, my + 34, 11, MUTED);
        String price = fmt(it.price()) + " Coins";
        text(c, PX, price, x + w - 40 - width(PX, price, 11), my + 24, 11, TEXT);
        if (it.oldPrice() > 0) { String old = fmt(it.oldPrice()); float ow = width(INTER, old, 11); float ox = x + w - 40 - ow; text(c, INTER, old, ox, my + 38, 11, DIM); rect(c, ox, my + 38, ow, 1, 0, DIM); }
        boolean short_ = it.price() > SaviraCosmetics.coins();
        if (short_) text(c, INTER, "Dir fehlen " + fmt(it.price() - SaviraCosmetics.coins()) + " Coins.", x + 22, y + h - 72, 12, 0xFFFF8A6B);
        else if (!status.isEmpty()) text(c, INTER, status, x + 22, y + h - 72, 12, 0xFFFF8A6B);
        else if (creator.trim().length() > 2) text(c, INTER, "Creator-Code „" + creator.trim().toUpperCase(Locale.ROOT) + "“ wird unterstützt ♥", x + 22, y + h - 72, 12, 0xFF5FD38A);
        float bw = (w - 48) / 2f, by = y + h - 56;
        boolean ch = over(x + 20, by, bw, 40);
        rect(c, x + 20, by, bw, 40, 2, ch ? 0x26FFFFFF : 0x14FFFFFF);
        center(c, PX, "Abbrechen", x + 20 + bw / 2f, by + 20, 11, TEXT);
        hit(x + 20, by, bw, 40, "Abbrechen", () -> { buying = null; status = ""; });
        float kx = x + 28 + bw;
        boolean kh = over(kx, by, bw, 40) && !short_;
        rect(c, kx, by, bw, 40, 2, short_ || busy ? 0x14FFFFFF : kh ? Paint.lerp(accent(), 0xFFFFFFFF, .12f) : accent());
        center(c, PX, busy ? "Kaufe …" : "Für " + fmt(it.price()) + " Coins kaufen", kx + bw / 2f, by + 20, 11, short_ || busy ? DIM : onAccent());
        if (!short_ && !busy) hit(kx, by, bw, 40, "Kaufen bestätigen", () -> buy(it));
    }

    private void buy(SaviraCosmetics.Item it) {
        busy = true; status = "";
        SaviraCosmetics.buy(it.id(), creator.trim(), () -> {
            busy = false; buying = null;
            preview.put(it.slot(), it.id());
            SaviraSounds.play(SaviraSounds.Sound.CLICK);
            say(it.name() + " gehört jetzt dir!");
        }, e -> { busy = false; status = e; });
    }

    private void buyAll(List<SaviraCosmetics.Item> list, int sum) {
        if (busy) return;
        if (sum > SaviraCosmetics.coins()) { say("Nicht genug Coins"); return; }
        busy = true;
        buyNext(new ArrayList<>(list), 0);
    }
    private void buyNext(List<SaviraCosmetics.Item> list, int done) {
        if (list.isEmpty()) { busy = false; say(done + (done == 1 ? " Item" : " Items") + " gekauft!"); return; }
        SaviraCosmetics.Item it = list.remove(0);
        SaviraCosmetics.buy(it.id(), creator.trim(), () -> buyNext(list, done + 1), e -> { busy = false; say(e); });
    }

    private void wearPreview() {
        if (busy) return;
        busy = true;
        List<String[]> steps = new ArrayList<>();
        for (String slot : new String[] { "back", "hat" }) {
            String want = preview.get(slot), has = SaviraCosmetics.equipped().get(slot);
            if (want == null ? has != null : !want.equals(has)) steps.add(new String[] { slot, want });
        }
        equipNext(steps);
    }
    private void equipNext(List<String[]> steps) {
        if (steps.isEmpty()) { busy = false; say("Angelegt"); return; }
        String[] s = steps.remove(0);
        SaviraCosmetics.equip(s[0], s[1], () -> equipNext(steps), e -> { busy = false; say(e); });
    }

    /** Test hook: turns the preview to a fixed view. */
    public void viewForTest(float yaw, float pitch) { auto = false; this.yaw = yaw; this.pitch = pitch; }

    // ---------- Input ----------

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragging && button == 0) {
            auto = false;
            yaw += (float) dx / u * .6f;
            pitch += (float) dy / u * .6f;
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) { dragging = false; return super.mouseReleased(mx, my, button); }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        searching = false; typingCreator = false;
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        float x = (float) mx / u;
        if (x >= wx + W - PREV) zoom = Math.clamp(zoom + (float) v * .08f, .6f, 1.6f);
        else scroll -= (float) v * 60;
        return true;
    }

    @Override
    public boolean charTyped(char chr, int mods) {
        if (searching && query.length() < 24 && chr >= ' ' && chr != 127) { query += chr; scroll = 0; return true; }
        if (typingCreator && creator.length() < 16 && Character.isLetterOrDigit(chr)) { creator += chr; return true; }
        return super.charTyped(chr, mods);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (searching || typingCreator) {
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                if (searching && !query.isEmpty()) query = query.substring(0, query.length() - 1);
                if (typingCreator && !creator.isEmpty()) creator = creator.substring(0, creator.length() - 1);
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_ESCAPE) { searching = typingCreator = false; return true; }
            return true;
        }
        if (buying != null && key == GLFW.GLFW_KEY_ESCAPE) { buying = null; return true; }
        if (SaviraClient.menuKey.matchesKey(key, scan)) { close(); return true; }
        return super.keyPressed(key, scan, mods);
    }
}
