"""生成 Android TV launcher banner 320x180（xhdpi），用现有的启动图标缩放合成。

用法：python _gen_tv_banner.py
输出：android/app/src/main/res/drawable-xhdpi/banner.png
"""
import os
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "android", "app", "src", "main", "res")
ICON = os.path.join(RES, "mipmap-xhdpi", "ic_launcher.png")
OUT_DIR = os.path.join(RES, "drawable-xhdpi")
OUT = os.path.join(OUT_DIR, "banner.png")

W, H = 320, 180
BG = (17, 19, 23)          # #111317 与主题 bg 一致
ACCENT = (138, 180, 255)   # #8AB4FF 主题强调色

os.makedirs(OUT_DIR, exist_ok=True)

banner = Image.new("RGB", (W, H), BG)
draw = ImageDraw.Draw(banner, "RGBA")

# 背景：从左上角散开的暖/冷环境光，与首页 AmbientGlow 呼应
for i in range(90, 0, -1):
    a = int(6 * (1 - i / 90.0) + 1)
    r = int(150 * i / 90.0)
    draw.ellipse([90 - r, 40 - r, 90 + r, 40 + r], fill=(70, 104, 168, a))

icon = Image.open(ICON).convert("RGBA")
side = 116
icon = icon.resize((side, side), Image.LANCZOS)
banner.paste(icon, (24, (H - side) // 2), icon)

# 应用名：有中文字体就用，没有就只留图标
text = "i短剧"
font = None
for candidate in (
    r"C:\Windows\Fonts\msyhbd.ttc",
    r"C:\Windows\Fonts\msyh.ttc",
    r"C:\Windows\Fonts\simhei.ttf",
    "/System/Library/Fonts/PingFang.ttc",
):
    if os.path.exists(candidate):
        try:
            font = ImageFont.truetype(candidate, 44)
            break
        except Exception:
            font = None

if font is not None:
    bbox = draw.textbbox((0, 0), text, font=font)
    tw, th = bbox[2] - bbox[0], bbox[3] - bbox[1]
    tx = 24 + side + 22
    ty = (H - th) // 2 - bbox[1]
    draw.text((tx, ty), text, font=font, fill=(238, 240, 243, 255))
    sub = "短剧 · 影视 · 直播"
    subfont = ImageFont.truetype(font.path, 16)
    sb = draw.textbbox((0, 0), sub, font=subfont)
    draw.text((tx, ty + th + 10), sub, font=subfont, fill=(173, 181, 191, 255))

banner.save(OUT, "PNG", optimize=True)
print("wrote", OUT, banner.size)
