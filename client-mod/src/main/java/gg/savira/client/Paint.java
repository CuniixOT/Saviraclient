package gg.savira.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.GlUniform;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Smooth rounded boxes for the main menu: drawn in real screen pixels instead of GUI pixels,
 * with the corner pixels faded by how much of them the rounding covers (simple anti-aliasing).
 * Coordinates are in the caller's units; {@code unit} is screen pixels per caller unit.
 */
public final class Paint {
    private Paint() {}

    /**
     * The rounded-rectangle shader (assets/savira/shaders/core/rounded_rect): every rounded box
     * and outline is one quad whose edge the GPU smooths from the signed distance, like the big
     * clients draw their menus. Without it (not loaded yet) the pixel-by-pixel way below is used.
     */
    private static ShaderProgram shader;

    public static void init() {
        CoreShaderRegistrationCallback.EVENT.register(context ->
            context.register(Identifier.of("savira", "rounded_rect"), VertexFormats.POSITION_COLOR, program -> shader = program));
    }

    /** Draws the box (thickness 0) or its outline with the shader; false if the shader is missing. */
    private static boolean shaded(DrawContext c, float x, float y, float w, float h, float r, int top, int bottom, float thickness) {
        ShaderProgram program = shader;
        if (program == null || w <= 0 || h <= 0) return false;
        GlUniform rect = program.getUniform("Rect"), radius = program.getUniform("Radius"), thick = program.getUniform("Thickness");
        if (rect == null || radius == null || thick == null) return false;
        c.draw();
        Matrix4f m = c.getMatrices().peek().getPositionMatrix();
        Vector3f a = m.transformPosition(x, y, 0, new Vector3f()), b = m.transformPosition(x + w, y + h, 0, new Vector3f());
        var window = MinecraftClient.getInstance().getWindow();
        float scale = (float) window.getScaleFactor();
        float x0 = Math.min(a.x, b.x) * scale, x1 = Math.max(a.x, b.x) * scale, y0 = Math.min(a.y, b.y) * scale, y1 = Math.max(a.y, b.y) * scale;
        float perUnit = (x1 - x0) / w;
        // gl_FragCoord counts from the bottom of the framebuffer.
        rect.set(x0, window.getFramebufferHeight() - y1, x1 - x0, y1 - y0);
        radius.set(r * perUnit);
        thick.set(thickness);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(() -> program);
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        buf.vertex(m, x, y, 0).color(top);
        buf.vertex(m, x, y + h, 0).color(bottom);
        buf.vertex(m, x + w, y + h, 0).color(bottom);
        buf.vertex(m, x + w, y, 0).color(top);
        BufferRenderer.drawWithGlobalProgram(buf.end());
        return true;
    }

    /** Screen pixels per reference unit, for a layout scaled by u gui units per unit. */
    public static float pixels(float u) { return u * (float) MinecraftClient.getInstance().getWindow().getScaleFactor(); }

    public static void round(DrawContext c, float x, float y, float w, float h, float r, int color, float unit) { gradient(c, x, y, w, h, r, color, color, unit); }

    /**
     * Rounded box with a vertical gradient from top to bottom colour. Drawn in screen pixels:
     * straight parts as plain fills, every pixel on a curve with its real coverage (4 × 4 samples)
     * as alpha, so the corners look smooth although Minecraft has no anti-aliasing.
     */
    public static void gradient(DrawContext c, float x, float y, float w, float h, float r, int top, int bottom, float unit) {
        if (r > 0 && shaded(c, x, y, w, h, r, top, bottom, 0)) return;
        c.getMatrices().push();
        c.getMatrices().translate(x, y, 0);
        c.getMatrices().scale(1 / unit, 1 / unit, 1);
        int W = Math.max(1, Math.round(w * unit)), H = Math.max(1, Math.round(h * unit));
        float R = Math.min(r * unit, Math.min(W, H) / 2f);
        int ri = (int) Math.ceil(R);
        for (int row = 0; row < H; row++) {
            int color = top == bottom ? top : lerp(top, bottom, H == 1 ? 0 : row / (float) (H - 1));
            boolean corner = row < ri || row >= H - ri;
            if (!corner) {
                // Straight part: the run of plain rows in one go.
                int end = top == bottom ? H - ri : row + 1;
                c.fill(0, row, W, end, color);
                row = end - 1;
                continue;
            }
            // Curved rows: the partly covered corner pixels one by one (mirrored to the right),
            // from the first fully covered pixel on one fill across the row.
            int solidFrom = ri;
            for (int col = 0; col < ri; col++) {
                float cover = cover(col, row, W, H, R);
                if (cover >= .999f) { solidFrom = col; break; }
                if (cover > .004f) {
                    int faded = alpha(color, cover);
                    c.fill(col, row, col + 1, row + 1, faded);
                    c.fill(W - 1 - col, row, W - col, row + 1, faded);
                }
            }
            c.fill(solidFrom, row, W - solidFrom, row + 1, color);
        }
        c.getMatrices().pop();
    }

    /** Share (0..1) of the pixel (px, py) inside a W × H box with corner radius R, from 4 × 4 samples. */
    private static float cover(int px, int py, int W, int H, float R) {
        if (R <= 0) return 1;
        int inside = 0;
        for (int sy = 0; sy < 4; sy++) for (int sx = 0; sx < 4; sx++) {
            float x = px + (sx + .5f) / 4f, y = py + (sy + .5f) / 4f;
            if (inRounded(x, y, 0, 0, W, H, R)) inside++;
        }
        return inside / 16f;
    }

    private static boolean inRounded(float x, float y, float x0, float y0, float x1, float y1, float R) {
        if (x < x0 || y < y0 || x > x1 || y > y1) return false;
        float cx = x < x0 + R ? x0 + R : x > x1 - R ? x1 - R : x;
        float cy = y < y0 + R ? y0 + R : y > y1 - R ? y1 - R : y;
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= R * R;
    }

    private static int alpha(int color, float share) { return Math.round((color >>> 24) * Math.clamp(share, 0f, 1f)) << 24 | color & 0xFFFFFF; }

    /**
     * A 1 pixel rounded outline: the straight sides as fills, the corners pixel by pixel with the
     * share that lies between the outer shape and the shape 1 pixel inside it.
     */
    public static void outline(DrawContext c, float x, float y, float w, float h, float r, int color, float unit) {
        // One screen pixel wide, like the pixel way below.
        if (r > 0 && shaded(c, x, y, w, h, r, color, color, 1)) return;
        c.getMatrices().push();
        c.getMatrices().translate(x, y, 0);
        c.getMatrices().scale(1 / unit, 1 / unit, 1);
        int W = Math.round(w * unit), H = Math.round(h * unit);
        float R = Math.min(r * unit, Math.min(W, H) / 2f);
        int ri = (int) Math.ceil(R);
        c.fill(ri, 0, W - ri, 1, color);
        c.fill(ri, H - 1, W - ri, H, color);
        c.fill(0, ri, 1, H - ri, color);
        c.fill(W - 1, ri, W, H - ri, color);
        float Ri = Math.max(0, R - 1);
        for (int py = 0; py < ri; py++) for (int px = 0; px < ri; px++) {
            int outer = 0, inner = 0;
            for (int sy = 0; sy < 4; sy++) for (int sx = 0; sx < 4; sx++) {
                float sxp = px + (sx + .5f) / 4f, syp = py + (sy + .5f) / 4f;
                if (inRounded(sxp, syp, 0, 0, W, H, R)) outer++;
                if (inRounded(sxp, syp, 1, 1, W - 1, H - 1, Ri)) inner++;
            }
            float share = (outer - inner) / 16f;
            if (share <= .004f) continue;
            int col = alpha(color, share);
            c.fill(px, py, px + 1, py + 1, col);
            c.fill(W - 1 - px, py, W - px, py + 1, col);
            c.fill(px, H - 1 - py, px + 1, H - py, col);
            c.fill(W - 1 - px, H - 1 - py, W - px, H - py, col);
        }
        c.getMatrices().pop();
    }

    public static int lerp(int a, int b, float t) {
        t = Math.clamp(t, 0f, 1f);
        int aa = a >>> 24, ar = a >> 16 & 0xFF, ag = a >> 8 & 0xFF, ab = a & 0xFF;
        int ba = b >>> 24, br = b >> 16 & 0xFF, bg = b >> 8 & 0xFF, bb = b & 0xFF;
        return Math.round(aa + (ba - aa) * t) << 24 | Math.round(ar + (br - ar) * t) << 16 | Math.round(ag + (bg - ag) * t) << 8 | Math.round(ab + (bb - ab) * t);
    }
}
