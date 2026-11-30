package gg.savira.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

import java.io.File;

/**
 * The Shift menu (design "InGameMenu"): over the game, "SAVIRA CLIENT", the big MOD MENÜ button
 * and a row of round shortcuts: Cosmetics-Shop, Garderobe, Emotes, Season Pass and Screenshots.
 */
public class SaviraHubScreen extends SaviraUiScreen {
    private record Shortcut(String label, char glyph, Runnable run, boolean hot) {}

    public SaviraHubScreen() { super("Savira"); }

    @Override
    protected void init() {
        super.init();
        // A little smaller than the design: the hub sits over the game.
        u *= .72f; sw = width / u; sh = height / u;
        if (!SaviraCosmetics.loaded() && !SaviraCosmetics.loading()) SaviraCosmetics.refresh(null);
    }

    @Override
    protected void draw(DrawContext c, float delta) {
        float k = fadeIn(220), e = 1 - (1 - k) * (1 - k) * (1 - k);
        c.fill(0, 0, (int) sw + 1, (int) sh + 1, Paint.lerp(0x00000000, 0x66000000, k));
        float cx = sw / 2f, cy = sh / 2f + (1 - e) * 14;
        // Title: SAVIRA · lightning · CLIENT
        float tw = width(PXB, "SAVIRA", 30), gap = 44, cw = width(PXB, "CLIENT", 30);
        float tx = cx - (tw + gap + cw) / 2f, ty = cy - 120;
        text(c, PXB, "SAVIRA", tx, ty, 30, 0xFFFFFFFF);
        rect(c, tx + tw + 8, ty - 14, 28, 28, 7, accent());
        icon(c, MenuType.LIGHTNING, tx + tw + 22, ty, 16, onAccent());
        text(c, PXB, "CLIENT", tx + tw + gap, ty, 30, 0xFFFFFFFF);

        // MOD MENÜ
        float bw = 360, bh = 64, bx = cx - bw / 2f, by = cy - 70;
        boolean hover = over(bx, by, bw, bh);
        rect(c, bx, by, bw, bh, 10, hover ? 0xE6181A20 : GLASS);
        outline(c, bx, by, bw, bh, 10, hover ? accent() : 0x2EFFFFFF);
        float lw = 26 + width(PXB, "MOD MENÜ", 18);
        icon(c, MenuType.SLIDERS, cx - lw / 2f + 9, by + bh / 2f, 20, hover ? accent() : TEXT);
        text(c, PXB, "MOD MENÜ", cx - lw / 2f + 26, by + bh / 2f, 18, TEXT);
        hit(bx, by, bw, bh, "Mod-Menü", () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); client.setScreen(new HudScreen()); });

        // Shortcuts
        Shortcut[] list = {
            new Shortcut("Cosmetics-Shop", MenuType.SHIRT, () -> client.setScreen(new SaviraShopScreen(SaviraShopScreen.Nav.FEATURED)), true),
            new Shortcut("Garderobe", MenuType.USERS, () -> client.setScreen(new SaviraShopScreen(SaviraShopScreen.Nav.OWNED)), false),
            new Shortcut("Emotes", MenuType.SMILEY, () -> client.setScreen(new EmoteWheelScreen()), false),
            new Shortcut("Season Pass", MenuType.SPARKLE, () -> SaviraToasts.show("Season Pass", "Den Season Pass findest du im Launcher."), false),
            new Shortcut("Screenshots", MenuType.CAMERA, () -> Util.getOperatingSystem().open(new File(client.runDirectory, "screenshots")), false),
        };
        float size = 64, sp = 18, rw = list.length * size + (list.length - 1) * sp, rx = cx - rw / 2f, ry = by + bh + 22;
        for (int i = 0; i < list.length; i++) {
            Shortcut s = list[i];
            float x = rx + i * (size + sp);
            boolean h = over(x, ry, size, size);
            rect(c, x, ry, size, size, 12, s.hot() ? DesignTheme.alpha(accent(), h ? .32f : .2f) : (h ? 0xE6181A20 : GLASS));
            outline(c, x, ry, size, size, 12, s.hot() ? accent() : (h ? 0x55FFFFFF : 0x1FFFFFFF));
            icon(c, s.glyph(), x + size / 2f, ry + size / 2f, 24, s.hot() ? Paint.lerp(accent(), 0xFFFFFFFF, .45f) : TEXT);
            if (h) {
                float w = width(PX, s.label(), 10) + 16;
                rect(c, x + size / 2f - w / 2f, ry + size + 10, w, 22, 5, 0xF0101114);
                center(c, PX, s.label(), x + size / 2f, ry + size + 21, 10, TEXT);
            }
            hit(x, ry, size, size, s.label(), () -> { SaviraSounds.play(SaviraSounds.Sound.CLICK); s.run().run(); });
        }
        center(c, PX, "[SHIFT] zum Schließen · Klick auf das Shirt öffnet den Shop", cx, ry + size + 58, 11, 0xB3FFFFFF);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (SaviraClient.menuKey.matchesKey(key, scan) || key == GLFW.GLFW_KEY_RIGHT_SHIFT) { close(); return true; }
        return super.keyPressed(key, scan, mods);
    }
}
