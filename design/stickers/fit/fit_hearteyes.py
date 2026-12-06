"""Replace the traced hearts of 😍 and 😘 with Apple's ❤️ drawing, fitted in place."""
import pickle, sys
import numpy as np
import fitkit as F
from faces import classes, comps, pick
from hearts import init_from_mask, fit_hearts

from paths import WORK
ART = WORK + 'art/'
V2 = WORK
name = sys.argv[1]
d = pickle.load(open(ART + name + '.pkl', 'rb'))
ref = F.apple(name)
s = F.straight(ref)
red = classes(s)['red'] * (s[..., 1] < 0.4)          # the heart's pure red, not the pink blush beside it
R = comps(red)
pts = {'smiling-face-with-heart-eyes': [('heart L', 162, 233), ('heart R', 353, 234)], 'face-blowing-a-kiss': [('heart', 374, 383)]}[name]
parts = [p for p in d['parts'] if not p.name.startswith('heart')]
base = pickle.load(open(V2 + ('face-layers.pkl' if d['disc'] == 'yellow' else 'disc-red.pkl'), 'rb'))
below = list(base) + [l for p in parts for l in p.layers()]
insts = []
for nm, x, y in pts:
    h0 = init_from_mask(nm, pick(R, x, y)['mask'])
    best = None
    for th in (-40, -25, -10, 5, 20, 35):
        for ks in (0.85, 1.0):
            h = init_from_mask(nm, pick(R, x, y)['mask'])
            h.q[0] = h0.q[0] * ks
            h.q[1] = th
            layers = fit_hearts([h], below, [], ref, max_nfev=12)
            e = F.error(F.render_soft(layers), ref)[0]
            if best is None or e < best[0]:
                best = (e, h.q.copy())
    h.q = best[1]
    print(nm, 'start', round(best[0], 2), np.round(h.q[:4], 2).tolist())
    insts.append(h)
layers = fit_hearts(insts, below, [], ref, max_nfev=100)
img = F.render(layers)
print(name, 'error:', [round(x, 2) for x in F.error(img, ref)])
for h in insts:
    print(h.name, np.round(h.q, 3).tolist())
F.compare_big(layers, name, V2 + f'fit-{name}-big.png', 400)
d.update({'parts': parts, 'hearts': insts, 'layers': layers})
pickle.dump(d, open(ART + name + '.pkl', 'wb'))
