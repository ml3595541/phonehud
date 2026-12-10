#!/usr/bin/env python3
"""Latest HUD (1.5.7) layout + traffic-light countdown concept."""
import os
import sys

for _cand in ("../pyenv", "/vol1/@appshare/fn-deepseek-harness/okcar编译/pyenv"):
    if os.path.isdir(_cand):
        sys.path.insert(0, _cand)
        break

from PIL import Image, ImageDraw, ImageFilter
import render as R


CARD_W, CARD_H, CARD_GAP = 164, 190, 10
RED_TOP, RED_BOT = (96, 12, 16), (255, 86, 72)
GREEN_TOP, GREEN_BOT = (6, 70, 40), (0, 214, 120)
AMBER_TOP, AMBER_BOT = (96, 60, 6), (255, 186, 40)
NONE_TOP, NONE_BOT = (24, 30, 38), (50, 60, 72)


def gradient_card(img, x, y, w, h, top, bottom, radius=24):
    layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ld = ImageDraw.Draw(layer)
    for i in range(h):
        t = i / max(1, h - 1)
        color = (int(top[0] + (bottom[0] - top[0]) * t),
                 int(top[1] + (bottom[1] - top[1]) * t),
                 int(top[2] + (bottom[2] - top[2]) * t), 238)
        ld.line([(0, i), (w, i)], fill=color)
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, w - 1, h - 1], radius=radius, fill=255)
    layer.putalpha(mask)
    img.alpha_composite(layer, (x, y))
    return layer


def draw_direction(d, cx, cy, kind, color=(255, 255, 255, 235)):
    w = 11
    if kind == "straight":
        d.line([(cx, cy + 24), (cx, cy - 18)], fill=color, width=w)
        d.polygon([(cx, cy - 48), (cx - 18, cy - 18), (cx + 18, cy - 18)], fill=color)
    elif kind == "left":
        d.line([(cx + 18, cy + 24), (cx + 18, cy - 6), (cx - 18, cy - 6)],
               fill=color, width=w, joint="curve")
        d.polygon([(cx - 44, cy - 6), (cx - 18, cy - 24), (cx - 18, cy + 12)], fill=color)
    else:
        d.line([(cx - 18, cy + 24), (cx - 18, cy - 6), (cx + 18, cy - 6)],
               fill=color, width=w, joint="curve")
        d.polygon([(cx + 44, cy - 6), (cx + 18, cy - 24), (cx + 18, cy + 12)], fill=color)


def draw_phase_card(img, d, x, y, kind, state, seconds, w=CARD_W, h=CARD_H):
    colors = {
        "red": (RED_TOP, RED_BOT, R.RED),
        "green": (GREEN_TOP, GREEN_BOT, R.GREEN),
        "amber": (AMBER_TOP, AMBER_BOT, R.AMBER),
    }
    top, bottom, color = colors.get(state, (NONE_TOP, NONE_BOT, (124, 146, 166)))
    # shadow
    sh = Image.new("RGBA", (w + 24, h + 24), (0, 0, 0, 0))
    ImageDraw.Draw(sh).rounded_rectangle([12, 12, 12 + w, 12 + h], radius=24,
                                         fill=(0, 0, 0, 120))
    img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(10)), (x - 12, y - 12))

    gradient_card(img, x, y, w, h, top, bottom)
    d.rounded_rectangle([x, y, x + w, y + h], radius=24,
                        outline=(255, 255, 255, 36), width=1)

    draw_direction(d, x + w / 2, y + 36, kind)
    num = "—" if state == "none" else str(seconds)
    f = R.fnt(R.F_BOLD, 58 if len(num) <= 2 else 48)
    d.text((x + w / 2, y + 94), num, font=f, fill=(255, 255, 255, 245), anchor="mm")
    d.text((x + w / 2, y + 128), "秒", font=R.fnt(R.F_CN, 17),
           fill=(255, 255, 255, 200), anchor="mm")


def draw_phase_row(d, img, x, y, phases):
    for i, (kind, state, seconds) in enumerate(phases):
        draw_phase_card(img, d, x + i * (CARD_W + CARD_GAP), y, kind, state, seconds)



def gradient_card_h(img, x, y, w, h, top, bottom, radius=22):
    layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ld = ImageDraw.Draw(layer)
    for i in range(w):
        t = i / max(1, w - 1)
        color = (int(top[0] + (bottom[0] - top[0]) * t),
                 int(top[1] + (bottom[1] - top[1]) * t),
                 int(top[2] + (bottom[2] - top[2]) * t), 238)
        ld.line([(i, 0), (i, h)], fill=color)
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, w - 1, h - 1], radius=radius, fill=255)
    layer.putalpha(mask)
    img.alpha_composite(layer, (x, y))


def dim_color(color, factor):
    return (int(color[0] * factor), int(color[1] * factor), int(color[2] * factor))


def draw_phase_card_h(img, d, x, y, kind, state, seconds, w=164, h=190, dim=False):
    colors = {
        "red": (RED_TOP, RED_BOT),
        "green": (GREEN_TOP, GREEN_BOT),
        "amber": (AMBER_TOP, AMBER_BOT),
    }
    top, bottom = colors.get(state, (NONE_TOP, NONE_BOT))
    if dim:
        top = dim_color(top, 0.62)
        bottom = dim_color(bottom, 0.62)
    sh = Image.new("RGBA", (w + 20, h + 20), (0, 0, 0, 0))
    ImageDraw.Draw(sh).rounded_rectangle([10, 10, 10 + w, 10 + h], radius=22,
                                         fill=(0, 0, 0, 110))
    img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(8)), (x - 10, y - 10))

    gradient_card_h(img, x, y, w, h, top, bottom)
    d.rounded_rectangle([x, y, x + w, y + h], radius=22,
                        outline=(255, 255, 255, 40), width=1)
    draw_direction(d, x + w / 2, y + 56, kind)
    num = "—" if state == "none" else str(seconds)
    f = R.fnt(R.F_BOLD, 76 if len(num) <= 2 else 62)
    d.text((x + w / 2, y + 150), num, font=f, fill=(255, 255, 255, 248), anchor="mm")


def draw_phase_row_h(d, img, x, y, phases, dim=False):
    for i, (kind, state, seconds) in enumerate(phases):
        draw_phase_card_h(img, d, x + i * 174, y, kind, state, seconds, dim=dim)

def build(light_style="row", speed="72", limit=80, km="5.2", trip="02:21", dim=False):
    img = Image.new("RGBA", (R.W, R.H), R.BG + (255,))
    R.radial(img, (620, 540), 820, (26, 84, 110), 46)
    R.radial(img, (1700, 300), 720, (18, 96, 130), 40)
    R.radial(img, (2080, 830), 620, (110, 70, 16), 16)

    grid = Image.new("RGBA", (R.W, R.H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(grid)
    for x in range(0, R.W, 120):
        gd.line([(x, 0), (x, R.H)], fill=(90, 160, 190, 6))
    for y in range(0, R.H, 120):
        gd.line([(0, y), (R.W, y)], fill=(90, 160, 190, 6))
    img.alpha_composite(grid)

    d = ImageDraw.Draw(img)

    # top
    hx, hy, hr = 82, 72, 14
    d.regular_polygon((hx, hy, hr), 6, rotation=30, outline=R.CYAN + (190,), width=2)
    d.regular_polygon((hx, hy, 4), 6, rotation=30, fill=R.CYAN + (230,))
    brand_w = R.spaced(d, "NIGHT HUD", 112, 72, 23, (255, 255, 255, 220), tracking=0.24)
    R.spaced(d, "BT", 112 + brand_w + 22, 72, 18, (255, 255, 255, 220), tracking=0.22)

    d.text((1200, 94), "21:47", font=R.fnt(R.F_MONO, 66),
           fill=(226, 240, 250), anchor="ms")

    R.spaced(d, "GPS", 2038, 72, 21, (255, 255, 255, 210), tracking=0.2)
    d.text((2106, 72), "--/--", font=R.fnt(R.F_MONO, 25),
           fill=(255, 255, 255, 225), anchor="lm")
    bx0, by0 = 2274, 58
    d.rounded_rectangle([bx0, by0, bx0 + 56, by0 + 28], radius=6,
                        outline=(104, 124, 142, 190), width=2)
    d.rounded_rectangle([bx0 + 3, by0 + 3, bx0 + 43, by0 + 25], radius=3,
                        fill=(110, 214, 186, 200))
    d.rectangle([bx0 + 58, by0 + 9, bx0 + 63, by0 + 19], fill=(104, 124, 142, 190))

    # Amap 原版分相位胶囊卡片：左/直/右
    # 红框区域：三张横向分相位胶囊
    if light_style == "row":
        draw_phase_row_h(d, img, 1043, 845, [
            ("left", "red", 32),
            ("straight", "red", 45),
            ("right", "green", 12),
        ], dim=dim)
    elif light_style == "single":
        draw_phase_card_h(img, d, 1217, 845, "straight", "red", 32, dim=dim)

    # divider
    div = Image.new("RGBA", (R.W, R.H), (0, 0, 0, 0))
    dd = ImageDraw.Draw(div)
    for i in range(136, 975):
        t = (i - 136) / 839
        a = int(64 * (1 - abs(t - 0.5) * 2) ** 0.8) + 6
        dd.point((1048, i), fill=R.CYAN + (a,))
    img.alpha_composite(div)

    # left: speed
    d.rectangle([64, 146, 70, 184], fill=R.CYAN + (230,))
    R.mixed(d, "车速", 92, 164, 32, 32, (255, 255, 255, 235))
    R.spaced(d, "SPEED", 166, 164, 21, (255, 255, 255, 210), tracking=0.26)

    f_speed = R.fnt(R.F_BOLD, 560)
    R.soft_text(img, (64, 690), speed, f_speed, R.WHITE,
                glow_color=R.CYAN, radius=34, glow_alpha=55)
    unit_x = 64 + d.textlength(speed, font=f_speed) + 22
    d.text((unit_x, 688), "km/h", font=R.fnt(R.F_REG, 46),
           fill=(255, 255, 255, 225), anchor="ls")

    # scale
    for i in range(41):
        x = 70 + i * 22.5
        hgt = 16 if i % 5 == 0 else 7
        col = R.CYAN + (130,) if i <= 72 / 5 else (74, 94, 112, 80)
        d.line([(x, 762), (x, 762 - hgt)], fill=col, width=2)
    d.text((64, 774), "0", font=R.fnt(R.F_MONO, 19), fill=(255, 255, 255, 190), anchor="lt")
    d.text((982, 774), "200", font=R.fnt(R.F_MONO, 19), fill=(255, 255, 255, 190), anchor="rt")

    # limit
    scx, scy, sr = 168, 930, 82
    d.ellipse([scx - sr, scy - sr, scx + sr, scy + sr], fill=(10, 14, 20, 255),
              outline=R.RED + (230,), width=12)
    d.ellipse([scx - sr + 19, scy - sr + 19, scx + sr - 19, scy + sr - 19],
              outline=(255, 255, 255, 24), width=1)
    d.text((scx, scy + 2), str(limit), font=R.fnt(R.F_BOLD, 62),
           fill=R.WHITE, anchor="mm")
    R.mixed(d, "限速", scx, scy + 118, 22, 22, (255, 255, 255, 215), anchor="mm")

    # trip
    R.spaced(d, "里程", 320, 860, 38, (255, 255, 255, 225), tracking=0.22)
    km_size = 100
    f_km = R.fnt(R.F_MONO, km_size)
    while d.textlength(km, font=f_km) > 250 and km_size > 64:
        km_size -= 6
        f_km = R.fnt(R.F_MONO, km_size)
    d.text((320, 1010), km, font=f_km, fill=(255, 255, 255, 245), anchor="ls")
    d.text((320 + d.textlength(km, font=f_km) + 14, 1008), "km",
           font=R.fnt(R.F_REG, 46), fill=(124, 146, 166), anchor="ls")

    R.spaced(d, "用时", 660, 860, 38, (255, 255, 255, 225), tracking=0.22)
    time_size = 100
    f_time = R.fnt(R.F_MONO, time_size)
    while d.textlength(trip, font=f_time) > 300 and time_size > 64:
        time_size -= 6
        f_time = R.fnt(R.F_MONO, time_size)
    d.text((660, 1010), trip, font=f_time, fill=(255, 255, 255, 245), anchor="ls")

    # arrow (right turn, 1.55x)
    d.line([(1168, 760), (1168, 393), (1329, 393)], fill=R.CYAN, width=62, joint="curve")
    d.polygon([(1503, 393), (1329, 285), (1329, 501)], fill=R.CYAN)

    # distance
    num, unit = "300", "m"
    f_dist = R.fnt(R.F_BOLD, 220)
    f_unit = R.fnt(R.F_REG, 84)
    w_front = R.mixed_width(d, "前方", 42, 42)
    w_num = d.textlength(num, font=f_dist)
    w_unit = d.textlength(unit, font=f_unit)
    dist_total = w_front + 22 + w_num + 18 + w_unit
    dx0 = 2352 - dist_total
    R.mixed(d, "前方", dx0, 430, 42, 42, (255, 255, 255, 225), anchor="ls")
    num_x = dx0 + w_front + 22
    R.soft_text(img, (num_x, 436), num, f_dist, R.WHITE,
                glow_color=(120, 230, 255), radius=34, glow_alpha=32)
    d.text((num_x + w_num + 18, 432), unit, font=f_unit, fill=(255, 255, 255, 225), anchor="ls")

    # instruction
    label, road = "右转", "中关村大街"
    w1 = R.mixed_width(d, label, 98, 98)
    w2 = R.mixed_width(d, road, 98, 98)
    ix = 2352 - (w1 + 24 + w2)
    R.mixed(d, label, ix, 564, 98, 98, R.WHITE)
    R.mixed(d, road, ix + w1 + 24, 564, 98, 98, R.CYAN)

    R.mixed(d, "然后 直行 2.1 km", 2352, 668, 46, 46, (255, 255, 255, 235), anchor="rm")

    # separator
    d.line([(1102, 726), (2352, 726)], fill=(52, 82, 102, 110), width=2)

    # 前方路况条（13011 TMC）
    R.mixed(d, "前方路况", 1700, 744, 20, 20, (255, 255, 255, 235))
    bx0, bx1, by0, by1 = 1700, 2352, 758, 798
    d.rounded_rectangle([bx0, by0, bx1, by1], radius=8, fill=(15, 21, 29, 255))
    vals = [3.1, 1.4, 0.7]
    cols = [R.GREEN, R.AMBER, R.RED]
    total = sum(vals)
    gap = 4
    usable = (bx1 - bx0) - gap * 2
    x = bx0
    for v, col in zip(vals, cols):
        w = usable * v / total
        d.rounded_rectangle([x, by0, x + w, by1], radius=6, fill=col + (235,))
        x += w + gap

    # green box: remaining + ETA, two rows, all white and larger
    def info_row(x, y, label, value):
        R.mixed(d, label, x, y, 64, 64, (255, 255, 255, 242))
        lw = R.mixed_width(d, label, 64, 64)
        R.mixed(d, value, x + lw + 24, y, 64, 64, (255, 255, 255, 250))

    info_row(1700, 940, "剩余里程", "5.2 km")
    info_row(1700, 1016, "预计用时", "12 分钟")

    R.corner_brackets(img)
    R.vignette(img)
    return img.convert("RGB")


if __name__ == "__main__":
    build("row").save("preview-amap-light.png")
    build("row", dim=True).save("preview-amap-light-dim.png")
    build("single").save("preview-amap-light-single.png")

    # states sheet
    img = Image.new("RGBA", (900, 560), R.BG + (255,))
    d = ImageDraw.Draw(img)
    R.mixed(d, "高德原版分相位红绿灯 · 红/绿/黄/无数据", 60, 42, 32, 32, R.WHITE)
    draw_phase_row_h(d, img, 60, 100, [("left", "red", 32), ("straight", "green", 15), ("right", "amber", 3)])
    draw_phase_row_h(d, img, 60, 330, [("left", "none", 0), ("straight", "red", 45), ("right", "green", 12)])
    img.convert("RGB").save("preview-amap-light-states.png")
    print("ok")
