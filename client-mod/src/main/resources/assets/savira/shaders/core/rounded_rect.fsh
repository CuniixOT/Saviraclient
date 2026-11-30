#version 150

// Savira: a rounded rectangle (or its outline) with smooth edges, from its signed distance.
// Rect: x, y of the lower left corner and width, height, in framebuffer pixels.
uniform vec4 ColorModulator;
uniform vec4 Rect;
uniform float Radius;
uniform float Thickness;

in vec4 vertexColor;
out vec4 fragColor;

float roundedBox(vec2 p, vec2 halfSize, float r) {
    vec2 q = abs(p) - halfSize + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

void main() {
    vec2 halfSize = Rect.zw * 0.5;
    vec2 p = gl_FragCoord.xy - (Rect.xy + halfSize);
    float r = min(Radius, min(halfSize.x, halfSize.y));
    float alpha = clamp(0.5 - roundedBox(p, halfSize, r), 0.0, 1.0);
    if (Thickness > 0.0) {
        float inner = roundedBox(p, halfSize - Thickness, max(r - Thickness, 0.0));
        alpha *= clamp(0.5 + inner, 0.0, 1.0);
    }
    if (alpha <= 0.0) discard;
    vec4 color = vertexColor * ColorModulator;
    fragColor = vec4(color.rgb, color.a * alpha);
}
