"""Export fitted art (fitkit layers) as plain JSON for the repo's emoji builder.

  python3 export_art.py <apple name> <short name>      ->  design/stickers/emoji-art/<short>.json

Each layer: its part (the feature it belongs to, so the builder can move and morph a feature as one),
its role in the part, its path (anchors, in and out handles, in Apple's 512 px space), its paints
bottom first (gradients and gradient strokes, exactly as fitted) and its opacity."""
import json, os, pickle, sys
import numpy as np
import fitkit as F

from paths import WORK, ART as REPO
ART = WORK + 'art/'
ROLES = ('shade', 'light', 'interior', 'glow', 'shadow', 'rim', 'fade')


def r(x, nd=2):
    return [round(float(v), nd) for v in np.ravel(x)]


def grad_json(g):
    d = {'kind': g.kind, 'p0': r(g.p0), 'p1': r(g.p1),
         'stops': [[round(p, 4)] + r(c, 4) for p, c in g.stops]}
    if g.alphas:
        d['alphas'] = [[round(p, 4), round(a, 4)] for p, a in g.alphas]
    if abs(g.opacity - 1) > 1e-4:
        d['opacity'] = round(g.opacity, 4)
    if g.kind == 'radial' and (abs(g.sx - 1) > 1e-4 or abs(g.sy - 1) > 1e-4 or abs(g.angle) > 1e-4):
        d['sx'], d['sy'], d['angle'] = round(g.sx, 4), round(g.sy, 4), round(g.angle, 3)
    return d


def path_json(p):
    return {'v': [r(x) for x in p.v], 'i': [r(x) for x in p.i], 'o': [r(x) for x in p.o], 'c': bool(p.closed)}


def part_and_role(name, parts):
    for pn in sorted(parts, key=len, reverse=True):
        if name == pn:
            return pn, 'body'
        if name.startswith(pn + ' '):
            rest = name[len(pn) + 1:]
            role = rest.split(' ')[0]
            return pn, role if role in ROLES else rest
    return name, 'body'


def export(apple, short, layers, parts, extra=None):
    out = []
    for L in layers:
        part, role = part_and_role(L.name, parts)
        paints = []
        for g in L.paints:
            if isinstance(g, F.Stroke):
                paints.append({'stroke': round(g.width, 3), **grad_json(g.grad)})
            else:
                paints.append(grad_json(g))
        rec = {'name': L.name, 'part': part, 'role': role, 'path': path_json(L.path), 'paints': paints}
        if abs(L.opacity - 1) > 1e-4:
            rec['opacity'] = round(L.opacity, 4)
        out.append(rec)
    doc = {'apple': apple, 'space': 512, 'parts': list(dict.fromkeys(rec['part'] for rec in out)), 'layers': out}
    if extra:
        doc.update(extra)
    os.makedirs(REPO, exist_ok=True)
    with open(REPO + short + '.json', 'w') as f:
        json.dump(doc, f, separators=(',', ':'))
    return doc


if __name__ == '__main__':
    apple, short = sys.argv[1], sys.argv[2]
    if apple == 'red-heart':                       # the heart is its own model (hearts.py, heart-model.json)
        from hearts import heart_layers
        doc = export(apple, short, heart_layers(), ['heart'])
        print(short, len(doc['layers']), 'layers')
        sys.exit()
    d = pickle.load(open(ART + apple + '.pkl', 'rb'))
    layers = d['layers']
    names = [p.name for p in d.get('parts', [])] + [h.name for h in d.get('hearts', [])] + ['face', 'highlight', 'heart']
    # the disc's two layers belong to the part 'disc'
    for L in layers:
        if L.name in ('face', 'highlight'):
            L.name = 'disc ' + L.name
    doc = export(apple, short, layers, names + ['disc'])
    print(short, len(doc['layers']), 'layers', len(json.dumps(doc)) // 1024, 'KB', doc['parts'])
