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


def draw_light(d, x, y, state="red", seconds=32, direction="直行"):
    w, h = 400, 86
    d.rounded_rectangle([x, y, x + w, y + h], radius=16,
                        fill=(15, 21, 29, 238), outline=R.CYAN + (90,), width=2)
    colors = {"red": R.RED, "amber": R.AMBER, "green": R.GREEN}
    active = {"red": 0, "amber": 1, "green": 2}.get(state, -1)
    labels = {"red": "红灯", "amber": "黄灯", "green": "绿灯"}.get(state, "无数据")
    color = colors.get(state, (88, 108, 128))
    for i in range(3):
        cx = x + 44 + i * 38
        cy = y + h / 2
        if i == active:
            d.ellipse([cx - 16, cy - 16, cx + 16, cy + 16], fill=color + (40,))
            d.ellipse([cx - 13, cy - 13, cx + 13, cy + 13], fill=color + (255,))
            d.ellipse([cx - 4, cy - 8, cx + 2, cy - 2], fill=(255, 255, 255, 150))
        else:
            dim = (58, 44, 44) if i == 0 else ((58, 52, 34) if i == 1 else (34, 58, 48))
            d.ellipse([cx - 13, cy - 13, cx + 13, cy + 13], fill=dim + (255,))
    if state == "none":
        d.text((x + 160, y + h / 2 + 2), "—", font=R.fnt(R.F_BOLD, 52),
               fill=(124, 146, 166), anchor="lm")
    else:
        f = R.fnt(R.F_BOLD, 52)
        text = str(seconds)
        d.text((x + 160, y + h / 2 + 2), text, font=f, fill=R.WHITE, anchor="lm")
        d.text((x + 160 + d.textlength(text, font=f) + 6, y + h / 2 + 10), "s",
               font=R.fnt(R.F_REG, 24), fill=(124, 146, 166), anchor="lm")
    R.mixed(d, labels, x + 262, y + h / 2, 24, 24, color)
    R.mixed(d, direction, x + 338, y + h / 2, 22, 22, (124, 146, 166))


def build(light=None, speed="72", limit=80, km="12.4", trip="00:26"):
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
    brand_w = R.spaced(d, "NIGHT HUD", 112, 72, 23, R.MUTED, tracking=0.24)
    R.spaced(d, "BT", 112 + brand_w + 22, 72, 18, R.CYAN + (180,), tracking=0.22)

    d.text((1200, 94), "21:47", font=R.fnt(R.F_MONO, 66),
           fill=(226, 240, 250), anchor="ms")

    R.spaced(d, "GPS", 2038, 72, 21, R.DIM, tracking=0.2)
    d.text((2106, 72), "--/--", font=R.fnt(R.F_MONO, 25),
           fill=(150, 172, 190), anchor="lm")
    bx0, by0 = 2274, 58
    d.rounded_rectangle([bx0, by0, bx0 + 56, by0 + 28], radius=6,
                        outline=(104, 124, 142, 190), width=2)
    d.rounded_rectangle([bx0 + 3, by0 + 3, bx0 + 43, by0 + 25], radius=3,
                        fill=(110, 214, 186, 200))
    d.rectangle([bx0 + 58, by0 + 9, bx0 + 63, by0 + 19], fill=(104, 124, 142, 190))

    # light: top-right, GPS 下方
    if light:
        draw_light(d, 1930, 112, light[0], light[1], light[2])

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
    R.mixed(d, "车速", 92, 164, 32, 32, (156, 178, 196))
    R.spaced(d, "SPEED", 166, 164, 21, (86, 106, 126), tracking=0.26)

    f_speed = R.fnt(R.F_BOLD, 560)
    R.soft_text(img, (64, 690), speed, f_speed, R.WHITE,
                glow_color=R.CYAN, radius=34, glow_alpha=55)
    unit_x = 64 + d.textlength(speed, font=f_speed) + 22
    d.text((unit_x, 688), "km/h", font=R.fnt(R.F_REG, 46),
           fill=(140, 164, 184), anchor="ls")

    # scale
    for i in range(41):
        x = 70 + i * 22.5
        hgt = 16 if i % 5 == 0 else 7
        col = R.CYAN + (130,) if i <= 72 / 5 else (74, 94, 112, 80)
        d.line([(x, 762), (x, 762 - hgt)], fill=col, width=2)
    d.text((64, 774), "0", font=R.fnt(R.F_MONO, 19), fill=(70, 88, 104), anchor="lt")
    d.text((982, 774), "200", font=R.fnt(R.F_MONO, 19), fill=(70, 88, 104), anchor="rt")

    # limit
    scx, scy, sr = 168, 930, 82
    d.ellipse([scx - sr, scy - sr, scx + sr, scy + sr], fill=(10, 14, 20, 255),
              outline=R.RED + (230,), width=12)
    d.ellipse([scx - sr + 19, scy - sr + 19, scx + sr - 19, scy + sr - 19],
              outline=(255, 255, 255, 24), width=1)
    d.text((scx, scy + 2), str(limit), font=R.fnt(R.F_BOLD, 62),
           fill=R.WHITE, anchor="mm")
    R.mixed(d, "限速", scx, scy + 118, 22, 22, (120, 140, 158), anchor="mm")

    # trip
    R.spaced(d, "里程", 320, 860, 38, (110, 130, 150), tracking=0.22)
    km_size = 100
    f_km = R.fnt(R.F_MONO, km_size)
    while d.textlength(km, font=f_km) > 250 and km_size > 64:
        km_size -= 6
        f_km = R.fnt(R.F_MONO, km_size)
    d.text((320, 1010), km, font=f_km, fill=(218, 236, 248), anchor="ls")
    d.text((320 + d.textlength(km, font=f_km) + 14, 1008), "km",
           font=R.fnt(R.F_REG, 46), fill=(124, 146, 166), anchor="ls")

    R.spaced(d, "用时", 660, 860, 38, (110, 130, 150), tracking=0.22)
    time_size = 100
    f_time = R.fnt(R.F_MONO, time_size)
    while d.textlength(trip, font=f_time) > 300 and time_size > 64:
        time_size -= 6
        f_time = R.fnt(R.F_MONO, time_size)
    d.text((660, 1010), trip, font=f_time, fill=(218, 236, 248), anchor="ls")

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
    R.mixed(d, "前方", dx0, 430, 42, 42, (132, 154, 172), anchor="ls")
    num_x = dx0 + w_front + 22
    R.soft_text(img, (num_x, 436), num, f_dist, R.WHITE,
                glow_color=(120, 230, 255), radius=34, glow_alpha=32)
    d.text((num_x + w_num + 18, 432), unit, font=f_unit, fill=(140, 164, 184), anchor="ls")

    # instruction
    label, road = "右转", "中关村大街"
    w1 = R.mixed_width(d, label, 98, 98)
    w2 = R.mixed_width(d, road, 98, 98)
    ix = 2352 - (w1 + 24 + w2)
    R.mixed(d, label, ix, 564, 98, 98, R.WHITE)
    R.mixed(d, road, ix + w1 + 24, 564, 98, 98, R.CYAN)

    R.mixed(d, "然后 直行 2.1 km", 2352, 668, 37, 37, (124, 146, 166), anchor="rm")

    # separator
    d.line([(1102, 726), (2352, 726)], fill=(52, 82, 102, 110), width=2)

    # remaining / ETA (latest layout: bottom right, large)
    eta = "12"
    f_eta = R.fnt(R.F_BOLD, 100)
    s1 = "剩余 5.2 km · "
    w_s1 = R.mixed_width(d, s1, 40, 40)
    w_eta = d.textlength(eta, font=f_eta)
    w_unit = R.mixed_width(d, "分钟", 40, 40)
    x = 2352 - (w_s1 + w_eta + 8 + w_unit)
    R.mixed(d, s1, x, 900, 40, 40, (132, 152, 170))
    d.text((x + w_s1, 900), eta, font=f_eta, fill=R.WHITE, anchor="ls")
    R.mixed(d, "分钟", x + w_s1 + w_eta + 8, 900, 40, 40, (150, 170, 188))

    R.corner_brackets(img)
    R.vignette(img)
    return img.convert("RGB")


if __name__ == "__main__":
    build(light=("red", 32, "直行"), km="5.2", trip="02:21").save("preview-latest-light.png")
    build(light=("green", 15, "直行"), km="5.2", trip="02:21").save("preview-latest-light-green.png")

    # states sheet
    img = Image.new("RGBA", (1600, 560), R.BG + (255,))
    d = ImageDraw.Draw(img)
    R.mixed(d, "红绿灯读秒 · 最新 HUD 状态", 80, 56, 34, 34, R.WHITE)
    draw_light(d, 80, 120, "red", 32, "直行")
    draw_light(d, 80, 230, "green", 15, "直行")
    draw_light(d, 80, 340, "amber", 3, "左转")
    draw_light(d, 80, 450, "none", 0, "—")
    img.convert("RGB").save("preview-latest-light-states.png")
    print("ok")
