"""Skúšobná fotka: auto z verejnej sady OpenALPR, skutočná ŠPZ je prekrytá vymyslenou."""
import sys, urllib.request, io
from PIL import Image, ImageDraw, ImageFont
B = "https://raw.githubusercontent.com/openalpr/benchmarks/master/endtoend/eu/"
name = sys.argv[1]
get = lambda n: urllib.request.urlopen(B + n).read()
x, y, w, h = map(int, get(name + ".txt").decode().split()[1:5])
im = Image.open(io.BytesIO(get(name + ".jpg"))).convert("RGB")
k = 1920 / im.width
im = im.resize((1920, round(im.height * k)), Image.BICUBIC)
x, y, w, h = [round(v * k) for v in (x - 3, y - 2, w + 6, h + 4)]
p = Image.new("RGB", (520, 112), "white")
d = ImageDraw.Draw(p)
d.rectangle((0, 0, 519, 111), outline="black", width=5)
d.rectangle((0, 0, 44, 111), fill="#2456B8")
f = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSansCondensed-Bold.ttf", 84)
d.text((58, 6), "AA 123BB", font=f, fill="black")
im.paste(p.resize((w, h), Image.LANCZOS), (x, y))
im.save("foto.jpg", quality=92)
