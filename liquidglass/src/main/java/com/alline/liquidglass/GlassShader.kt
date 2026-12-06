package com.alline.liquidglass

/**
 * The glass shaders (AGSL, API 33+), modelled on Kyant's backdrop library (which `:app` ships)
 * so the two can be compared pixel by pixel (see design/liquidglass/parity.py):
 *
 *  - BODY: a RenderEffect on the glass's own layer. `content` is the backdrop behind the
 *    glass, already blurred, recorded with a margin. Bends it at the edge exactly as Kyant's
 *    lens does (a quarter-circle profile `refraction` px deep across a `bevel` px rim,
 *    inwards, so the rim magnifies what's under it), splits colour towards the corners as his
 *    chromatic aberration does, then vibrancy, the tint and his inner shadow.
 *  - HIGHLIGHT: Kyant's highlight shader for a stroke along the outline: brightest where the
 *    edge faces the light, in two opposite lobes (Apple's specular rim), over light all the
 *    way round (iOS 27's), set just inside iOS 27's dark outline; the light's angle follows
 *    the device tilt.
 *  - GLOW: Kyant's interactive highlight, round the finger while the glass is touched.
 *  - SHADOW and SURFACE_MULTI: for shapes melting together (GlassContainer), whose outline is
 *    a distance field rather than a path: the same shadow, rim light and glow, from the field.
 *
 * Single pieces of glass are drawn unscaled and then scaled as a whole (rim and lens
 * included), as Kyant's layerBlock does; merged ones carry each shape's stretch.
 *
 * The same sources compile as SkSL; `design/liquidglass/render.py` renders them offline.
 */
internal const val MAX_SHAPES = 8

// Rounded rectangle; smoothing > 0 turns the circular corners into Apple's continuous ones:
// a superellipse quadrant 1.528x as long, which meets the sides without a jump in curvature.
// Circles and capsules stay circular.
private const val SHAPE = """
float sdBox(float2 p, float2 b, float r, float s) {
    float m = min(b.x, b.y);
    r = min(r, m);
    float big = r * (1.0 + 0.528 * s);
    float R = min(big, m);
    float t = clamp((m - r) / max(big - r, 0.001), 0.0, 1.0);
    float e = 2.0 + 1.26 * s * t;
    float2 q = abs(p) - b + R;
    float2 o = max(q, 0.0);
    // circular corners (capsules, circles) skip the superellipse's pows
    float outside = e < 2.001 ? length(o) : pow(pow(o.x + 0.00001, e) + pow(o.y + 0.00001, e), 1.0 / e);
    return outside + min(max(q.x, q.y), 0.0) - R;
}

// The same box's distance in px (.x) and outward normal (.yz), straight from the formula.
float3 sdBoxN(float2 p, float2 b, float r, float s) {
    float m = min(b.x, b.y);
    r = min(r, m);
    float big = r * (1.0 + 0.528 * s);
    float R = min(big, m);
    float t = clamp((m - r) / max(big - r, 0.001), 0.0, 1.0);
    float e = 2.0 + 1.26 * s * t;
    float2 q = abs(p) - b + R;
    float2 sg = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
    if (q.x > 0.0 && q.y > 0.0) {
        if (e < 2.001) {
            float l = length(q);
            return float3(l - R, sg * q / max(l, 0.0001));
        }
        float2 o = q + 0.00001;
        float2 g = float2(pow(o.x, e - 1.0), pow(o.y, e - 1.0));
        float n = pow(pow(o.x, e) + pow(o.y, e), 1.0 / e);
        // the superellipse norm's slope isn't 1; divide it out so the distance reads in px
        float slope = length(g) / pow(n, e - 1.0);
        return float3((n - R) / max(slope, 0.25), sg * normalize(g));
    }
    return float3(max(q.x, q.y) - R, q.x > q.y ? float2(sg.x, 0.0) : float2(0.0, sg.y));
}
"""

private const val SHAPES_UNIFORMS = """
uniform float shapeCount;
uniform float4 shapeBox[8];    // centre x, centre y, half width, half height (unstretched)
uniform float4 shapeStyle[8];  // corner radius, corner smoothing 0..1, press 0..1, magnification
uniform float2 shapeStretch[8]; // stretch about the centre, as a layer scale: a circle turns oval
uniform float merge;           // distance at which shapes start to melt together
"""

private const val FIELD = """
// Smooth union of distances a and b; .y is how much of b the result is made of.
float2 meld(float a, float b, float k) {
    float kk = max(k, 0.0001);
    float h = clamp(0.5 + 0.5 * (a - b) / kk, 0.0, 1.0);
    return float2(mix(a, b, h) - kk * h * (1.0 - h), h);
}

// Distance to a shape (box b, style st) stretched about its centre by s. Scaled by the
// smaller stretch it is never too far; fieldNormal divides out the slope, which makes it
// right at the edge.
float shapeDist(float2 p, float4 b, float4 st, float2 s) {
    return sdBox((p - b.xy) / s, b.zw, st.x, st.y) * min(s.x, s.y);
}

float field(float2 p) {
    float d = 100000.0;
    for (int i = 0; i < 8; i++) {
        if (float(i) < shapeCount) {
            d = meld(d, shapeDist(p, shapeBox[i], shapeStyle[i], shapeStretch[i]), merge).x;
        }
    }
    return d;
}

// Outward normal (.xy) and distance in px (.z) of the merged shapes where the field is d.
float3 fieldNormal(float2 p, float d) {
    float2 g = float2(field(p + float2(0.5, 0.0)) - field(p - float2(0.5, 0.0)),
                      field(p + float2(0.0, 0.5)) - field(p - float2(0.0, 0.5)));
    float gl = length(g);
    return float3(gl > 0.0001 ? g / gl : float2(0.0, -1.0), d / max(gl, 0.25));
}
"""

// One shape stretched about its centre: distance in px (.x) and outward normal (.yz), exact
// at the edge. The shape is worked out unstretched and its slope carried back.
private const val STRETCHED = """
float3 sdStretched(float2 p, float2 centre, float2 ext, float2 s, float r, float corner) {
    float3 dn = sdBoxN((p - centre) / s, ext, r, corner);
    float2 g = dn.yz / s;
    float gl = max(length(g), 0.0001);
    return float3(dn.x / gl, g / gl);
}
"""

private const val BODY_UNIFORMS = """
uniform shader content;
uniform float bevel;           // width of the curved edge
uniform float refraction;      // how far the edge shifts the background: + inwards, - outwards
uniform float dispersion;      // colour split towards the corners: 1 is Kyant's, up to 2
uniform float saturation;
uniform float lift;            // brightness added to the background
uniform float2 inner;          // inner shadow: width px, strength 0..1
uniform float2 edge;           // iOS 27's outline: darkness 0..1, width px
uniform float4 material;       // graphite rgb, share of a glass's fill it takes where the page is dark
uniform float3 page;           // the page's colour where nothing was recorded behind the glass
"""

private const val BODY = """
// Complementary error function, Abramowitz and Stegun 7.1.26 (error under 1.5e-7), x >= 0.
float erfc1(float x) {
    float t = 1.0 / (1.0 + 0.3275911 * x);
    float y = t * (0.254829592 + t * (-0.284496736 + t * (1.421413741 + t * (-1.453152027 + t * 1.061405429))));
    return y * exp(-x * x);
}

// The backdrop seen through the glass at p: bent at the edge, magnified, made vibrant, tinted.
// n is the outward normal, sd the distance to the edge (negative inside), ext the half size.
half4 body(float2 p, float2 n, float sd, float press, float zoom, float2 centre, float2 ext, float4 tint, float fill) {
    float cover = clamp(0.5 - sd, 0.0, 1.0);
    if (cover <= 0.0) {
        return half4(0.0);
    }
    // Bevel: x is 1 at the edge and 0 where the glass turns flat; the edge drops away on a
    // quarter circle, so the background shifts inwards by 1 - sqrt(1 - x^2) of `refraction`.
    float depth = max(-sd, 0.0);
    float x = clamp(1.0 - depth / max(bevel, 0.001), 0.0, 1.0);
    float bend = 1.0 - sqrt(1.0 - x * x);
    float2 q = centre + (p - centre) / max(zoom, 0.01);
    float2 off = -n * bend * refraction;
    float3 col;
    // how much of the backdrop is there: where it is clear (nothing recorded, the page drawn
    // outside it) the page lies under it
    float a;
    if (dispersion > 0.0 && bend > 0.0005) {
        // Kyant's chromatic aberration: each hue bent a little differently, most towards the
        // corners and not at all mid-side, gathered in seven steps across the spectrum.
        float2 c = p - centre;
        float2 dd = off * (min(dispersion, 2.0) * clamp(c.x * c.y / max(ext.x * ext.y, 1.0), -1.0, 1.0));
        float2 o = q + off;
        float3 red = content.eval(o + dd).rgb;
        float3 orange = content.eval(o + dd * 0.6667).rgb;
        float3 yellow = content.eval(o + dd * 0.3333).rgb;
        half4 mid = content.eval(o);
        float3 green = mid.rgb;
        a = mid.a;
        float3 cyan = content.eval(o - dd * 0.3333).rgb;
        float3 blue = content.eval(o - dd * 0.6667).rgb;
        float3 purple = content.eval(o - dd).rgb;
        col = float3((red.r + orange.r + yellow.r) / 3.5 + purple.r / 7.0,
                     orange.g / 7.0 + (yellow.g + green.g + cyan.g) / 3.5,
                     (cyan.b + blue.b + purple.b) / 3.0);
    } else {
        half4 c = content.eval(q + off);
        col = c.rgb;
        a = c.a;
    }
    // The backdrop is premultiplied; laid over the page it is whole. Glass always shows what
    // is behind it, bent and blurred: were it left part clear, the sharp page would show
    // through it, and a blurred edge fading out (a bubble's, a timestamp's), its colour read
    // back from a few bits of alpha, would turn to noise.
    col = clamp(col + page * (1.0 - a), 0.0, 1.0);
    // Kyant's vibrancy: his luma weights
    float luma = dot(col, float3(0.213, 0.715, 0.072));
    col = clamp(mix(float3(luma), col, saturation) + lift, 0.0, 1.0);
    // premultiplied from here on
    float3 pm = col;
    float alpha = 1.0;
    if (fill > 0.0) {
        // Over plain white or black (nothing to bend) the glass takes the page's material:
        // white in light; over black a little graphite, so it reads as smoked glass, lifted
        // just off the page. What isn't near either stays clear.
        float l = dot(col, float3(0.213, 0.715, 0.072));
        float wl = smoothstep(0.78, 0.92, l);
        float wd = 1.0 - smoothstep(0.06, 0.20, l);
        float f = fill * (wl >= wd ? wl : wd * material.w);
        float3 m = wl >= wd ? float3(1.0) : material.rgb;
        pm = m * f + pm * (1.0 - f);
        alpha = f + alpha * (1.0 - f);
    }
    // the tint over that (as before where the backdrop is opaque)
    col = tint.rgb * tint.a + pm * (1.0 - tint.a);
    alpha = tint.a + alpha * (1.0 - tint.a);
    if (inner.y > 0.0) {
        // Kyant's inner shadow: the outside blurred by `inner.x` (as RenderEffect's blur radius,
        // sigma = 0.577 r + 0.5) seen just inside the edge, half strength at the edge itself
        float sigma = 0.57735 * inner.x + 0.5;
        float s = 0.5 * erfc1(depth / (sigma * 1.41421356));
        col *= 1.0 - inner.y * s;
    }
    if (edge.x > 0.0) {
        // iOS 27's outline: black laid over the outermost px, darkest at the sides, where
        // the light from above doesn't reach (along the top and bottom the light covers it)
        float side = 0.15 + 0.85 * n.x * n.x;
        float e = edge.x * side * (1.0 - smoothstep(edge.y, edge.y + 1.0, depth));
        col *= 1.0 - e;
        alpha = e + alpha * (1.0 - e);
    }
    return half4(half3(col * cover), half(alpha * cover));
}
"""

private const val SURFACE_UNIFORMS = """
uniform float bevel;
uniform float2 lightDir;       // unit vector the highlight lobes lie along
uniform float highlight;       // highlight strength (Kyant's highlight alpha)
uniform float rim;             // width of the highlight band, px
uniform float falloff;         // how tightly the light gathers where the edge faces it
uniform float around;          // share of the light all the way round, 0..1
uniform float inset;           // px left dark outside the light (iOS 27's outline)
uniform float4 glow;           // touch x, touch y, radius, strength
"""

private const val SURFACE = """
// Kyant's highlight from a distance field: a band `rim` px wide inside the edge, intensity
// |dot(normal, light)|, half white, added; plus his interactive highlight, lighting the whole
// glass (GlassGlow.ALL) and more round the finger (GlassGlow.SPOT).
half4 surface(float2 p, float cover, float2 n, float depth) {
    float band = 1.0 - smoothstep(rim * 0.5, rim, depth);
    if (inset > 0.0) {
        band *= smoothstep(inset * 0.5, inset + 0.5, depth);
    }
    float lit = around + (1.0 - around) * pow(abs(dot(n, lightDir)), falloff);
    float v = 0.5 * highlight * lit * band;
    if (glow.w > 0.0) {
        float r = max(glow.z, 1.0);
        v += glow.w * (0.12 + 0.15 * smoothstep(r, r * 0.5, length(p - glow.xy)));
    }
    v = min(v, 1.0);
    return half4(half3(v * cover), half(v * cover));
}
"""

/**
 * Kyant's highlight shader for one shape, used as the shader of a stroke along its outline:
 * `color` times |dot(normal, light)|^falloff (two opposite lobes) over `around` all the way
 * round, left dark for `inset` px outside; or with [ambient] his ambient style: white where
 * the edge faces the light, black where it faces away.
 */
internal const val HIGHLIGHT = """
uniform float4 box;            // centre x, centre y, half width, half height
uniform float4 shape;          // corner radius, corner smoothing, unused, unused
uniform float2 lightDir;
uniform float falloff;
uniform float ambient;
uniform float around;
uniform float inset;
layout(color) uniform half4 color;
""" + SHAPE + """
half4 main(float2 p) {
    // normals as Kyant's: from a corner 1.5x rounder, so they turn smoothly
    float r = min(shape.x * 1.5, min(box.z, box.w));
    float2 n = sdBoxN(p - box.xy, box.zw, r, shape.y).yz;
    float d = dot(n, lightDir);
    float k = pow(abs(d), falloff);
    if (ambient > 0.5) {
        float t = step(0.0, d);
        return half4(t, t, t, 1.0) * k;
    }
    k = around + (1.0 - around) * k;
    if (inset > 0.0) {
        float depth = -sdBox(p - box.xy, box.zw, shape.x, shape.y);
        k *= smoothstep(inset * 0.5, inset + 0.5, depth);
    }
    return color * k;
}
"""

/** Kyant's interactive highlight: brightest at the finger, gone at `radius`. */
internal const val GLOW = """
uniform float2 position;
uniform float radius;
layout(color) uniform half4 color;

half4 main(float2 coord) {
    float dist = distance(coord, position);
    float intensity = smoothstep(radius, radius * 0.5, dist);
    return color * intensity;
}
"""

/** BODY for one shape. */
internal const val BODY_SINGLE = BODY_UNIFORMS + """
uniform float4 box;            // centre x, centre y, half width, half height (unstretched)
uniform float4 shape;          // corner radius, corner smoothing, press, magnification
uniform float2 stretch;        // stretch about the centre
uniform float4 tint;           // tint rgb, tint amount
uniform float fill;            // GlassStyle.fill
""" + SHAPE + STRETCHED + BODY + """
half4 main(float2 p) {
    float3 dn = sdStretched(p, box.xy, box.zw, stretch, shape.x, shape.y);
    return body(p, dn.yz, dn.x, shape.z, shape.w, box.xy, box.zw * stretch, tint, fill);
}
"""

/** BODY for shapes melting together. */
internal const val BODY_MULTI = BODY_UNIFORMS + SHAPES_UNIFORMS + """
uniform float4 shapeTint[8];   // tint rgb, tint amount
uniform float shapeFill[8];    // each shape's GlassStyle.fill
""" + SHAPE + FIELD + BODY + """
half4 main(float2 p) {
    float d = 100000.0;
    float press = 0.0;
    float zoom = 1.0;
    float2 centre = float2(0.0);
    float2 ext = float2(1.0);
    float4 tint = float4(0.0);
    float fill = 0.0;
    for (int i = 0; i < 8; i++) {
        if (float(i) < shapeCount) {
            float2 m = meld(d, shapeDist(p, shapeBox[i], shapeStyle[i], shapeStretch[i]), merge);
            d = m.x;
            press = mix(press, shapeStyle[i].z, m.y);
            zoom = mix(zoom, shapeStyle[i].w, m.y);
            centre = mix(centre, shapeBox[i].xy, m.y);
            ext = mix(ext, shapeBox[i].zw * shapeStretch[i], m.y);
            tint = mix(tint, shapeTint[i], m.y);
            fill = mix(fill, shapeFill[i], m.y);
        }
    }
    if (d > 1.5) {
        return half4(0.0);
    }
    // the surface normal only matters near the edge; the flat middle skips it
    float3 ns = d > -bevel - 2.0 ? fieldNormal(p, d) : float3(0.0, -1.0, d);
    return body(p, ns.xy, ns.z, press, zoom, centre, ext, tint, fill);
}
"""

/** SHADOW: the shapes moved down and softened (smoothstep is close to a blurred edge). */
internal const val SHADOW = SHAPES_UNIFORMS + """
uniform float4 shadow;         // y offset, softness, opacity, unused
""" + SHAPE + FIELD + """
half4 main(float2 p) {
    float ds = field(p - float2(0.0, shadow.x));
    return half4(0.0, 0.0, 0.0, half(shadow.z * (1.0 - smoothstep(-shadow.y, shadow.y, ds))));
}
"""

/** COVER: the shapes melted together, solid (for painting what lies on the glass across all of it). */
internal const val COVER = SHAPES_UNIFORMS + SHAPE + FIELD + """
half4 main(float2 p) {
    float c = clamp(0.5 - field(p), 0.0, 1.0);
    return half4(half(c));
}
"""

/** SURFACE for shapes melting together, each with its own press. */
internal const val SURFACE_MULTI = SURFACE_UNIFORMS + SHAPES_UNIFORMS + SHAPE + FIELD + SURFACE + """
half4 main(float2 p) {
    float d = 100000.0;
    float press = 0.0;
    for (int i = 0; i < 8; i++) {
        if (float(i) < shapeCount) {
            float2 m = meld(d, shapeDist(p, shapeBox[i], shapeStyle[i], shapeStretch[i]), merge);
            d = m.x;
            press = mix(press, shapeStyle[i].z, m.y);
        }
    }
    if (d > 1.5) {
        return half4(0.0);
    }
    float3 ns = d > -bevel - 2.0 ? fieldNormal(p, d) : float3(0.0, -1.0, d);
    float cover = clamp(0.5 - ns.z, 0.0, 1.0);
    if (cover <= 0.0) {
        return half4(0.0);
    }
    return surface(p, cover, ns.xy, max(-ns.z, 0.0));
}
"""
