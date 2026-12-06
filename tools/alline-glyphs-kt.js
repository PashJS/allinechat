#!/usr/bin/env node
/**
 * Android's icons, drawn by Alline Glyphs.
 *
 *   npm i canvaskit-wasm            (anywhere; point CANVASKIT at it if not on the path)
 *   node tools/alline-glyphs-kt.js
 *
 * Rewrites, for every app/src/main/res/drawable/ic_sf_*.xml:
 *   - the drawable itself (notifications, shortcuts and anything else that
 *     needs a real resource), and
 *   - app/src/main/java/com/alline/chat/SFIcons.kt — the same icons as Compose
 *     ImageVectors, under the SAME property names, so no call site changes.
 *
 * Names: the Android file name (ic_sf_bell_slash → bellSlash) is looked up in
 * tools/alline-glyphs-map.json — the web's map — so both platforms draw the
 * same glyph for the same icon. ANDROID_ONLY below covers the few the web
 * doesn't use.
 *
 * Masks: Alline Glyphs cut details out of a shape with SVG masks (the slash
 * through a bell, the lid line on an archive box). Android vectors can't
 * mask, so each glyph is flattened here with Skia — the library Android draws
 * with — strokes turned into outlines, masked groups intersected with their
 * mask, knock-outs subtracted, all unioned into one filled path.
 *
 * Size: the 24-unit glyph grid is padded so the ink fills the same median
 * share of the box (0.69) as the previous set did, which keeps every existing
 * icon size in the app right.
 */
'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.join(__dirname, '..');
const DRAWABLES = path.join(ROOT, 'app/src/main/res/drawable');
const KT = path.join(ROOT, 'app/src/main/java/com/alline/chat/SFIcons.kt');
const AG = require('../design/alline-glyphs/src');
const map = require('./alline-glyphs-map.json');
const WEIGHT = map.weight || 'regular';
const TARGET_SHARE = 0.69;

/** Android icons the web doesn't have, by Android name. */
const ANDROID_ONLY = {
  battery100percent: 'battery.100',
};

/** Where Android draws a different glyph from the web, by Android name. */
const ANDROID_OVERRIDES = {
  // The Chats tab: two filled bubbles (the web's map uses one).
  bubbles: 'bubble.2.fill',
};

// CANVASKIT = path to an installed canvaskit-wasm package, if it isn't resolvable.
const CanvasKitInit = require(process.env.CANVASKIT || 'canvaskit-wasm');

const camel = (f) => {
  const p = f.replace(/^ic_sf_/, '').replace(/\.xml$/, '').split('_');
  return p[0] + p.slice(1).map((w) => w[0].toUpperCase() + w.slice(1)).join('');
};
const pascal = (c) => c[0].toUpperCase() + c.slice(1);

function specFor(name) {
  const s = ANDROID_OVERRIDES[name] || map.glyphs[name] || map.glyphs[(map.aliases || {})[name]] || ANDROID_ONLY[name];
  if (!s) throw new Error(`no Alline Glyph mapped for Android icon "${name}"`);
  const [glyph, weight] = s.split('@');
  if (!AG.has(glyph)) throw new Error(`${name}: no Alline Glyph named ${glyph}`);
  return { glyph, weight: weight || WEIGHT };
}

/** The SVG as a tree: {tag, attrs, children}. Only what the engine emits. */
function parseSvg(svg) {
  const root = { tag: 'root', attrs: {}, children: [] };
  const stack = [root];
  for (const m of svg.matchAll(/<(\/?)([a-zA-Z]+)([^>]*?)(\/?)>/g)) {
    const [, close, tag, rawAttrs, selfClose] = m;
    if (close) { stack.pop(); continue; }
    const attrs = {};
    for (const a of rawAttrs.matchAll(/([a-zA-Z-:]+)="([^"]*)"/g)) attrs[a[1]] = a[2];
    const node = { tag, attrs, children: [] };
    stack[stack.length - 1].children.push(node);
    if (!selfClose) stack.push(node);
  }
  return root.children[0];
}

async function main() {
  const CK = await CanvasKitInit();
  const Op = CK.PathOp;

  const union = (a, b) => { if (!a) return b; if (!b) return a; a.op(b, Op.Union); b.delete(); return a; };

  /** One element's ink (its fill and its stroke outline) as a filled path. */
  function outline(node) {
    if (node.tag === 'rect') {
      const a = node.attrs;
      const p = new CK.Path();
      p.addRect(CK.XYWHRect(+a.x || 0, +a.y || 0, +a.width, +a.height));
      return p;
    }
    if (node.tag !== 'path') return null;
    const a = node.attrs;
    const src = CK.Path.MakeFromSVGString(a.d);
    if (!src) throw new Error('bad path ' + a.d);
    let out = null;
    if (a.fill && a.fill !== 'none') out = src.copy();
    const w = parseFloat(a['stroke-width'] || '0');
    if (a.stroke && a.stroke !== 'none' && w > 0) {
      const s = src.copy();
      const cap = { round: CK.StrokeCap.Round, square: CK.StrokeCap.Square }[a['stroke-linecap']] || CK.StrokeCap.Butt;
      const join = { round: CK.StrokeJoin.Round, bevel: CK.StrokeJoin.Bevel }[a['stroke-linejoin']] || CK.StrokeJoin.Miter;
      s.stroke({ width: w, cap, join, miter_limit: 4 });
      out = union(out, s);
    }
    src.delete();
    return out;
  }

  // A group's colour inside a mask: that of the first thing it draws.
  const colourOf = (n) => {
    if (n.attrs.fill && n.attrs.fill !== 'none') return n.attrs.fill;
    if (n.attrs.stroke && n.attrs.stroke !== 'none') return n.attrs.stroke;
    for (const c of n.children) { const k = colourOf(c); if (k) return k; }
    return null;
  };
  const isWhite = (n) => /^(#fff|#ffffff|white)$/i.test(colourOf(n) || '');

  /**
   * One element as a filled path: a shape's outline, or a group's flattened
   * contents — either one clipped to its own mask when it has one. Masks
   * nest (the eye: its iris is cut out, then its pupil put back), so this
   * and maskRegion call each other all the way down.
   */
  function shapeOf(node, masks) {
    let part = node.tag === 'g' ? flatten(node, masks) : outline(node);
    if (part && node.attrs.mask) {
      const id = /url\(#([^)]+)\)/.exec(node.attrs.mask)[1];
      const region = maskRegion(masks[id], masks);
      if (region) part.op(region, Op.Intersect); else { part.delete(); part = null; }
      if (region) region.delete();
    }
    return part;
  }

  /** A mask's visible region: white adds, black removes, in document order. */
  function maskRegion(mask, masks) {
    let keep = null;
    for (const c of mask.children) {
      const o = shapeOf(c, masks);
      if (!o) continue;
      if (isWhite(c)) keep = union(keep, o);
      else if (keep) { keep.op(o, Op.Difference); o.delete(); } else o.delete();
    }
    return keep;
  }

  function flatten(node, masks) {
    let ink = null;
    for (const c of node.children) {
      if (c.tag === 'defs' || c.tag === 'mask') continue;
      ink = union(ink, shapeOf(c, masks));
    }
    return ink;
  }

  const files = fs.readdirSync(DRAWABLES).filter((f) => f.startsWith('ic_sf_') && f.endsWith('.xml')).sort();
  const icons = [];
  for (const f of files) {
    const name = camel(f);
    const { glyph, weight } = specFor(name);
    const svg = parseSvg(AG.svg(glyph, { weight, mode: 'mono' }));
    const masks = {};
    const collect = (n) => { if (n.tag === 'mask') masks[n.attrs.id] = n; n.children.forEach(collect); };
    collect(svg);
    const p = flatten(svg, masks);
    if (!p) throw new Error(name + ': nothing drawn');
    p.simplify();
    const b = p.computeTightBounds();
    icons.push({ f, name, glyph, p, extent: Math.max(b[2] - b[0], b[3] - b[1]) / 24 });
  }

  const sorted = icons.map((i) => i.extent).sort((a, b) => a - b);
  const box = Math.round((24 * sorted[sorted.length >> 1] / TARGET_SHARE) * 100) / 100;
  const pad = (box - 24) / 2;

  const fmt = (n) => String(Math.round(n * 1000) / 1000);
  const kt = [];
  for (const i of icons) {
    i.p.transform([1, 0, pad, 0, 1, pad, 0, 0, 1]);
    const d = i.p.toSVGString().replace(/-?\d*\.?\d+(?:e-?\d+)?/g, (n) => fmt(parseFloat(n)));
    const evenOdd = i.p.getFillType() === CK.FillType.EvenOdd;
    i.p.delete();

    fs.writeFileSync(path.join(DRAWABLES, i.f), `<?xml version="1.0" encoding="utf-8"?>
<!-- Alline Glyphs "${i.glyph}". Generated by tools/alline-glyphs-kt.js. Do not edit. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="${box}"
    android:viewportHeight="${box}">
    <path
        android:fillColor="#FF000000"${evenOdd ? '\n        android:fillType="evenOdd"' : ''}
        android:pathData="${d}"/>
</vector>
`);

    const prop = pascal(i.name);
    kt.push(`    /** Alline Glyphs "${i.glyph}". */
    val ${prop}: ImageVector by lazy {
        ImageVector.Builder(
            name = "${prop}",
            defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = ${box}f, viewportHeight = ${box}f
        ).apply {
            addPath(
                pathData = addPathNodes("${d}"),
                fill = SolidColor(Color.Black),
                pathFillType = PathFillType.${evenOdd ? 'EvenOdd' : 'NonZero'}
            )
        }.build()
    }
`);
  }

  fs.writeFileSync(KT, `package com.alline.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * GENERATED FILE — DO NOT EDIT.
 *
 * The app's icons, drawn by Alline Glyphs (design/alline-glyphs/src) — the
 * same set the web uses, glyph for glyph. The property names are the ones the
 * app always used, so call sites don't change; the map from these names to
 * glyphs is tools/alline-glyphs-map.json (shared with the web).
 *
 * Regenerate with:
 *   node tools/alline-glyphs-kt.js
 * which also rewrites the matching res/drawable/ic_sf_*.xml.
 *
 * Each icon is \`by lazy\` so a screen only pays for the ones it draws.
 */
object SFIcons {
${kt.join('\n')}}
`);
  console.log(`${icons.length} icons → ${path.relative(ROOT, KT)} and res/drawable (viewport ${box}, pad ${pad.toFixed(2)})`);
}

main().catch((e) => { console.error(e); process.exit(1); });
