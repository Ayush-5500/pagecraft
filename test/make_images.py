"""python make_images.py outDir: TIFF, TGA, QOI and PNM files written by Pillow (needs Pillow), each with the
pixels it should decode to in <name>.ref. Check them with: java TestImageIn outDir outDir"""
import os
import random
import struct
import sys

from PIL import Image, ImageDraw

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
random.seed(1)


def picture(w, h):
    """Flat areas, a ramp and noise, so runs, repeats and long tables all happen."""
    im = Image.new("RGB", (w, h), (255, 255, 255))
    d = ImageDraw.Draw(im)
    for x in range(w):
        d.line([(x, h // 3), (x, h // 2)], fill=(x * 255 // w, 128, 255 - x * 255 // w))
    d.ellipse([5, 5, w // 2, h // 3], fill=(200, 30, 30), outline=(0, 0, 0))
    d.text((w // 2, 10), "Pagecraft 123", fill=(0, 0, 0))
    for y in range(h // 2, h):
        for x in range(w):
            im.putpixel((x, y), (random.randrange(256), random.randrange(256), random.randrange(256)))
    return im


def ref(name, expect, tolerance=0):
    e = expect.convert("RGBA")
    with open(os.path.join(out, name + ".ref"), "wb") as f:
        f.write(struct.pack(">iii", e.width, e.height, tolerance) + e.tobytes())


def save(name, im, expect=None, tolerance=0, **kw):
    im.save(os.path.join(out, name), **kw)
    ref(name, im if expect is None else expect, tolerance)


rgb = picture(317, 243)  # odd sizes catch row padding mistakes
rgba = rgb.copy()
rgba.putalpha(Image.linear_gradient("L").resize(rgb.size))
grey = rgb.convert("L")
bw = grey.point(lambda v: 255 if v > 128 else 0).convert("1", dither=Image.Dither.NONE)
pal = rgb.convert("P", palette=Image.Palette.ADAPTIVE, colors=200)

for c in ["raw", "packbits", "tiff_lzw", "tiff_adobe_deflate"]:
    for label, im in [("rgb", rgb), ("rgba", rgba), ("grey", grey), ("pal", pal), ("bw", bw)]:
        save(f"{label}_{c}.tif", im, compression=c)
save("predictor.tif", rgb, compression="tiff_lzw", tiffinfo={317: 2})
save("lzw_big.tif", picture(900, 700), compression="tiff_lzw")
save("grey16.tif", Image.frombytes("I;16", grey.size, bytes(b for v in grey.tobytes() for b in (0, v))), expect=grey)
save("cmyk.tif", rgb.convert("CMYK"), expect=rgb, tolerance=2)
save("jpeg.tif", rgb.crop((0, 0, 317, 120)), tolerance=40, compression="jpeg", quality=95)
save("jpeg_grey.tif", grey.crop((0, 0, 317, 120)), tolerance=12, compression="jpeg", quality=95)
top = rgb.crop((0, 0, 317, 120))  # scanners usually store colour JPEG as YCbCr
save("jpeg_ycbcr.tif", top.convert("YCbCr"), expect=top, tolerance=60, compression="jpeg", quality=95)
save("fax_rle.tif", bw, compression="tiff_ccitt")
save("fax3.tif", bw, compression="group3")
save("fax3_2d.tif", bw, compression="group3", tiffinfo={292: 1})
save("fax4.tif", bw, compression="group4")
save("turned.tif", rgb, tiffinfo={274: 6})  # the reader reports the turn and leaves the pixels alone

for label, im in [("rgb", rgb), ("rgba", rgba), ("grey", grey), ("pal", pal)]:
    save(f"{label}.tga", im)
    save(f"{label}_rle.tga", im, compression="tga_rle")
save("topdown.tga", rgb, orientation=1)

for label, im in [("rgb", rgb), ("rgba", rgba)]:
    save(f"{label}.qoi", im)

save("colour.ppm", rgb)
save("grey.pgm", grey)
save("bw.pbm", bw)

small = rgb.crop((0, 0, 13, 7))
px = list(small.getdata())
with open(os.path.join(out, "plain.ppm"), "w") as f:
    f.write("P3\n# a comment\n13 7\n255\n" + " ".join(str(v) for p in px for v in p) + "\n")
ref("plain.ppm", small)
with open(os.path.join(out, "plain.pgm"), "w") as f:
    f.write("P2 13 7 255 " + " ".join(str(p[0]) for p in px))
ref("plain.pgm", small.getchannel("R"))
with open(os.path.join(out, "plain.pbm"), "w") as f:
    f.write("P1\n13 7\n" + "".join("1" if p[0] < 128 else "0" for p in px))
ref("plain.pbm", small.getchannel("R").point(lambda v: 0 if v < 128 else 255))
with open(os.path.join(out, "deep.ppm"), "wb") as f:
    f.write(b"P6\n13 7\n65535\n" + b"".join(struct.pack(">H", v * 257) for p in px for v in p))
ref("deep.ppm", small)


def tiff(name, order, w, h, tags, chunks, offset_tag, count_tag):
    """A TIFF by hand, for the forms Pillow won't write."""
    data = bytearray((b"MM" if order == ">" else b"II") + struct.pack(order + "HI", 42, 0))
    offsets = []
    for c in chunks:
        offsets.append(len(data))
        data += c
    tags = dict(tags)
    tags[offset_tag] = (4, offsets)
    tags[count_tag] = (4, [len(c) for c in chunks])
    where = {}
    for tag, (kind, values) in tags.items():
        raw = struct.pack(order + ("H" if kind == 3 else "I") * len(values), *values)
        if len(raw) > 4:
            where[tag] = struct.pack(order + "I", len(data))
            data += raw
        else:
            where[tag] = raw.ljust(4, b"\0")
    data[4:8] = struct.pack(order + "I", len(data))
    data += struct.pack(order + "H", len(tags))
    for tag in sorted(tags):
        kind, values = tags[tag]
        data += struct.pack(order + "HHI", tag, kind, len(values)) + where[tag]
    data += b"\0\0\0\0"
    with open(os.path.join(out, name), "wb") as f:
        f.write(data)


base = {256: (4, [rgb.width]), 257: (4, [rgb.height]), 258: (3, [8, 8, 8]), 259: (3, [1]), 262: (3, [2]), 277: (3, [3])}
for name, order in [("motorola.tif", ">"), ("intel.tif", "<")]:
    rows = 50
    strips = [rgb.crop((0, y, rgb.width, min(y + rows, rgb.height))).tobytes() for y in range(0, rgb.height, rows)]
    tiff(name, order, rgb.width, rgb.height, {**base, 278: (4, [rows])}, strips, 273, 279)
    ref(name, rgb)
tiles = [rgb.crop((x, y, x + 64, y + 48)).tobytes() for y in range(0, rgb.height, 48) for x in range(0, rgb.width, 64)]
tiff("tiled.tif", "<", rgb.width, rgb.height, {**base, 322: (4, [64]), 323: (4, [48])}, tiles, 324, 325)
ref("tiled.tif", rgb)
deep = b"".join(struct.pack(">H", v * 257) for v in rgb.tobytes())
tiff("deep_motorola.tif", ">", rgb.width, rgb.height, {**base, 258: (3, [16, 16, 16])}, [deep], 273, 279)
ref("deep_motorola.tif", rgb)
print(len([n for n in os.listdir(out) if n.endswith(".ref")]), "pictures")
