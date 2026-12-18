"""Pocket supplies and the Pharmacy tile. The mint plus is the City pharmacy mark."""
from functools import partial
from citykit import Model
from textures import tex, solid, rgb

MODELS = {}
ink, steel, snow, mint, pine, gold, berry, gauze = [
    "med_" + c for c in ("1a2c42", "89aabc", "f9fbf1", "38e1ae", "07746f", "ffad36", "bd2850", "e8d6ae")]
for name in (ink, steel, snow, mint, pine, gold, berry, gauze):
    tex(name)(partial(solid, rgb(name[4:]), n=5))


def plus(m, z, colour):
    m.box((7, 5, z), (9, 11, z+.3), colour)
    for x in (5, 9):
        m.box((x, 7, z), (x+2, 9, z+.3), colour)


m = MODELS["pharmacy"] = Model("pharmacy")
m.box((2, 1, 7), (14, 15, 7.9), ink)
m.box((1, 2, 6.9), (15, 14, 8), ink)
m.box((2, 2, 8), (14, 14, 9), pine)
m.box((3, 3, 9), (13, 13, 9.4), mint)
plus(m, 9.4, snow)

m = MODELS["surgical_kit"] = Model("surgical_kit")
m.box((1, 3, 5), (15, 12, 11), pine)
m.box((.9, 8, 4.9), (15.1, 9, 11), ink)
m.box((2, 4, 11), (14, 11, 11.4), mint)
for x in (2, 12):
    m.box((x, 7, 11.4), (x+2, 10, 12), ink)
    m.box((x, 8, 12), (x+2, 9, 12.2), gold)
for x in (5, 10):
    m.box((x, 12, 7), (x+1, 14, 9), steel)
m.box((5, 14, 7), (11, 15, 9), ink)
plus(m, 11.4, snow)

# Folded gauze with a loose tail and a paper seal.
m = MODELS["field_dressing"] = Model("field_dressing")
m.box((2, 4, 5), (13, 12, 11), gauze)
for y in (4, 7, 10):
    m.box((1, y, 4.9), (14, y+1.7, 11.4), snow)
m.box((12, 2, 9), (15, 5, 11), gauze)
m.box((5, 3.8, 4.8), (11, 12.2, 11.6), pine)
plus(m, 11.6, snow)

# Orange pull tab, webbing, buckle and windlass.
m = MODELS["tourniquet"] = Model("tourniquet")
m.box((1, 4, 6), (15, 10, 10), ink)
m.box((1, 4, 10), (5, 10, 11), gold)
m.box((6, 4, 10), (11, 10, 11), steel)
m.box((7, 5, 11), (10, 9, 11.5), ink)
m.box((8, 7, 11.5), (9, 12, 12), gold)
m.box((3, 11, 10), (14, 13, 12), steel)
for x in (3, 12):
    m.box((x, 10.8, 9.8), (x+2, 13.2, 12.2), ink)

m = MODELS["morphine"] = Model("morphine")
m.box((6, 4, 6), (10, 10, 10), snow)
m.box((6, 2, 6), (10, 4, 10), gold)
m.box((5, 10, 6), (11, 11, 10), pine)
m.box((7, 11, 7), (9, 13, 9), steel)
m.box((6, 13, 6), (10, 14, 10), mint)
for y in (5, 7, 9):
    m.box((6, y, 10), (8, y+.6, 10.2), pine)

m = MODELS["transfusion"] = Model("transfusion")
m.box((3, 4, 6), (13, 14, 10), steel)
m.box((4, 5, 10), (12, 13, 10.2), snow)
m.box((4, 5, 10.2), (12, 11, 10.5), berry)
m.box((5, 6, 10.5), (6, 10, 10.7), snow)
m.box((7, 14, 7), (9, 15, 9), ink)
for x, colour in ((5, pine), (9, gold)):
    m.box((x, 2, 7), (x+2, 4, 9), colour)
