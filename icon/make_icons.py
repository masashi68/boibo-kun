from PIL import Image
import os

SRC = "icon/boibo-kun-icon.png"
BASE = "."
img = Image.open(SRC).convert("RGBA")
print("source", img.size)
# 原画はリポジトリ同梱の icon/boibo-kun-icon.png そのもの。
# SRC自身への再保存は自己上書きになるため行わない。
# 角の白を避けるため中央92%を切り取る
w, h = img.size
m = int(min(w, h) * 0.04)
sq = img.crop((m, m, w - m, h - m))
# legacy mipmap
for name, size in [("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)]:
    d = os.path.join(BASE, "app/src/main/res", f"mipmap-{name}")
    os.makedirs(d, exist_ok=True)
    sq.resize((size,size), Image.LANCZOS).save(os.path.join(d,"ic_launcher.png"))
    sq.resize((size,size), Image.LANCZOS).save(os.path.join(d,"ic_launcher_round.png"))
# adaptive foreground: 108dp canvas, image at 80% centered (safe zone)
for name, size in [("mdpi",108),("hdpi",162),("xhdpi",216),("xxhdpi",324),("xxxhdpi",432)]:
    d = os.path.join(BASE, "app/src/main/res", f"mipmap-{name}")
    canvas = Image.new("RGBA",(size,size),(0,0,0,0))
    inner = int(size*0.80)
    canvas.alpha_composite(sq.resize((inner,inner), Image.LANCZOS), ((size-inner)//2,(size-inner)//2))
    canvas.save(os.path.join(d,"ic_launcher_foreground.png"))
# 背景色サンプル (外周の緑)
print("corner-ish pixel", img.getpixel((int(w*0.5), int(h*0.03))))
print("done")
