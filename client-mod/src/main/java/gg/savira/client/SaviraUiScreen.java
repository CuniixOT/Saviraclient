package gg.savira.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.List;

/**
 * Base for the hub and the shop: everything is laid out in design pixels (1600 × 900, scaled by
 * u), drawn directly and clicked through hit boxes registered while drawing.
 */
abstract class SaviraUiScreen extends Screen {
    protected record Hit(float x, float y, float w, float h, String label, Runnable run) {}
    protected float u = 1, sw, sh, mouseX, mouseY;
    protected final List<Hit> hits = new ArrayList<>();
    private List<Hit> lastHits = new ArrayList<>();
    protected final long openedAt = Util.getMeasuringTimeMs();
    protected static final MenuType.Face PX = MenuType.Face.BLOCK, PXB = MenuType.Face.BLOCK_BOLD, INTER = MenuType.Face.INTER, SEMI = MenuType.Face.PIXEL;
    protected static final int GLASS = 0xB80A0B0E, LINE = 0x1FFFFFFF, TEXT = 0xFFE9EAEC, MUTED = 0xFF9A9DA4, DIM = 0xFF74777E;

    protected SaviraUiScreen(String title) { super(Text.literal(title)); }

    @Override
    protected void init() {
        u = Math.max(.2f, Math.min(width / 1600f, height / 900f));
        sw = width / u; sh = height / u;
    }

    protected int accent() { return MenuStyle.launcherAccent(); }
    protected int onAccent() {
        int c = accent();
        float l = (.2126f * (c >> 16 & 255) + .7152f * (c >> 8 & 255) + .0722f * (c & 255)) / 255f;
        return l > .55f ? 0xFF0B0C0F : 0xFFFFFFFF;
    }
    protected float px() { return Paint.pixels(u); }
    protected void box(DrawContext c, float x, float y, float w, float h, int color) { HudScreen.fill(c, x, y, w, h, color, px()); }
    protected void rect(DrawContext c, float x, float y, float w, float h, float r, int color) { if (w > 0 && h > 0) Paint.round(c, x, y, w, h, r, color, px()); }
    protected void frame(DrawContext c, float x, float y, float w, float h, int color) { HudScreen.frame(c, x, y, w, h, color, px()); }
    protected void outline(DrawContext c, float x, float y, float w, float h, float r, int color) { Paint.outline(c, x, y, w, h, r, color, px()); }
    protected void text(DrawContext c, MenuType.Face f, String s, float x, float mid, float size, int color) { MenuType.middle(c, f, s, x, mid, size, color, f == PX || f == PXB ? .04f : 0, u); }
    protected void center(DrawContext c, MenuType.Face f, String s, float cx, float mid, float size, int color) { MenuType.centered(c, f, s, cx, mid, size, color, f == PX || f == PXB ? .04f : 0, u); }
    protected float width(MenuType.Face f, String s, float size) { return MenuType.width(f, s, size, f == PX || f == PXB ? .04f : 0, u); }
    protected void icon(DrawContext c, char glyph, float cx, float cy, float size, int color) { MenuType.icon(c, glyph, cx, cy, size, color, false, u); }
    protected boolean over(float x, float y, float w, float h) { return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h; }
    protected void hit(float x, float y, float w, float h, String label, Runnable run) { hits.add(new Hit(x, y, w, h, label, run)); }
    protected float fadeIn(float ms) { return SaviraClient.config.menuAnimations ? Math.clamp((Util.getMeasuringTimeMs() - openedAt) / ms, 0f, 1f) : 1; }

    /** A button: filled (primary) or glass, label in pixel caps, optional icon. Returns its width. */
    protected float button(DrawContext c, float x, float y, float h, char glyph, String label, int bg, int fg, String hitLabel, Runnable run) {
        float w = 26 + width(PX, label, 11) + (glyph != 0 ? 20 : 0);
        boolean hover = over(x, y, w, h) && run != null;
        rect(c, x, y, w, h, 6, hover ? Paint.lerp(bg, 0xFFFFFFFF, .12f) : bg);
        float tx = x + 13;
        if (glyph != 0) { icon(c, glyph, tx + 7, y + h / 2f, 14, fg); tx += 20; }
        text(c, PX, label, tx, y + h / 2f, 11, fg);
        if (run != null) hit(x, y, w, h, hitLabel, () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); run.run(); });
        return w;
    }

    protected abstract void draw(DrawContext c, float delta);

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) { }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        mouseX = mx / u; mouseY = my / u;
        lastHits = new ArrayList<>(hits);
        hits.clear();
        if (client.world == null) super.renderBackground(c, mx, my, delta);
        RenderSystem.enableBlend();
        c.getMatrices().push();
        c.getMatrices().scale(u, u, 1);
        draw(c, delta);
        c.getMatrices().pop();
    }

    /** Test hook: whether a control with this label is on screen. */
    public boolean has(String label) { for (Hit h : lastHits) if (h.label().equals(label)) return true; return false; }
    /** Test hook: clicks the control with this label. */
    public boolean click(String label) { for (Hit h : lastHits) if (h.label().equals(label)) { h.run().run(); return true; } return false; }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return super.mouseClicked(mx, my, button);
        float x = (float) mx / u, y = (float) my / u;
        for (int i = lastHits.size() - 1; i >= 0; i--) {
            Hit h = lastHits.get(i);
            if (x >= h.x() && x < h.x() + h.w() && y >= h.y() && y < h.y() + h.h()) { h.run().run(); return true; }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean shouldPause() { return false; }
}
