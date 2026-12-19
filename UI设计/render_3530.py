#!/usr/bin/env python3
"""Phone HUD UI concept renderer — 2400x1080 landscape.

Left: speed. Right: turn arrow + traffic.
"""
import os
import sys

for _cand in ("../pyenv", "/vol1/@appshare/fn-deepseek-harness/okcar编译/pyenv"):
    if os.path.isdir(_cand):
        sys.path.insert(0, _cand)
        break

from PIL import Image, ImageDraw, ImageFont, ImageFilter

W, H = 2400, 1080

F_BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
F_REG = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
F_CN = "/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf"
F_MONO = "/usr/share/fonts/truetype/hack/Hack-Bold.ttf"

BG = (4, 7, 11)
WHITE = (236, 246, 255)
CYAN = (58, 226, 255)
MUTED = (126, 148, 168)
DIM = (88, 108, 128)
GREEN = (0, 214, 120)
AMBER = (255, 186, 40)
RED = (255, 74, 66)

_cache = {}


def fnt(path, px):
    key = (path, int(px))
    if key not in _cache:
        _cache[key] = ImageFont.truetype(path, int(px))
    return _cache[key]


def is_cjk(ch):
    o = ord(ch)
    return (0x4E00 <= o <= 0x9FFF) or (0x3000 <= o <= 0x303F) or (0xFF00 <= o <= 0xFFEF)


def pick(ch, size, latin=F_BOLD):
    return fnt(F_CN, size) if is_cjk(ch) else fnt(latin, size)


def mixed_width(d, text, cn_px, lat_px, spacing=0, latin=F_BOLD):
    return sum(d.textlength(ch, font=pick(ch, cn_px if is_cjk(ch) else lat_px, latin)) + spacing
               for ch in text)


def mixed(d, text, x, y, cn_px, lat_px, fill, anchor="lm", spacing=0, latin=F_BOLD):
    total = mixed_width(d, text, cn_px, lat_px, spacing, latin)
    if anchor[0] == "m":
        x -= total / 2
    elif anchor[0] == "r":
        x -= total
    cur = x
    for ch in text:
        f = pick(ch, cn_px if is_cjk(ch) else lat_px, latin)
        d.text((cur, y), ch, font=f, fill=fill, anchor="l" + anchor[1])
        cur += d.textlength(ch, font=f) + spacing
    return total


def spaced(d, text, x, y, px, fill, anchor="lm", tracking=0.18, latin=F_BOLD):
    fonts = [pick(ch, px, latin) for ch in text]
    widths = [d.textlength(ch, font=f) for ch, f in zip(text, fonts)]
    total = sum(widths) + tracking * px * (len(text) - 1)
    if anchor[0] == "m":
        x -= total / 2
    elif anchor[0] == "r":
        x -= total
    cur = x
    for ch, w, f in zip(text, widths, fonts):
        d.text((cur, y), ch, font=f, fill=fill, anchor="l" + anchor[1])
        cur += w + tracking * px
    return total


def soft_text(img, xy, text, f, fill, anchor="ls", glow_color=None, radius=26, glow_alpha=110):
    if glow_color is None:
        ImageDraw.Draw(img).text(xy, text, font=f, fill=fill, anchor=anchor)
        return
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(layer).text(xy, text, font=f, fill=glow_color + (glow_alpha,), anchor=anchor)
    b = layer.filter(ImageFilter.GaussianBlur(radius))
    img.alpha_composite(b)
    img.alpha_composite(b)
    ImageDraw.Draw(img).text(xy, text, font=f, fill=fill, anchor=anchor)


def radial(img, center, radius, color, peak_alpha=60):
    size = radius * 2
    g = Image.radial_gradient("L").resize((size, size), Image.LANCZOS)
    a = Image.eval(g, lambda v: int((255 - v) * peak_alpha / 255))
    solid = Image.new("RGBA", (size, size), color + (255,))
    solid.putalpha(a)
    img.alpha_composite(solid, (int(center[0] - radius), int(center[1] - radius)))


def arrow_layer(kind, box, width, color):
    """Glowing navigation arrow centred in box."""
    x0, y0, x1, y1 = box
    s = min(x1 - x0, y1 - y0)
    cx = (x0 + x1) / 2
    cy = (y0 + y1) / 2
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)

    def P(nx, ny):
        return (cx + (nx - 0.5) * s, cy + (ny - 0.5) * s)

    lw = width
    if kind == "straight":
        p0 = P(0.5, 0.94)
        p1 = P(0.5, 0.34)
        d.line([p0, p1], fill=color, width=lw)
        d.ellipse([p0[0] - lw / 2, p0[1] - lw / 2, p0[0] + lw / 2, p0[1] + lw / 2], fill=color)
        head = [P(0.5, 0.03), P(0.14, 0.40), P(0.86, 0.40)]
        d.polygon(head, fill=color)
        d.ellipse([p1[0] - lw / 2, p1[1] - lw / 2, p1[0] + lw / 2, p1[1] + lw / 2], fill=color)
    else:
        sign = 1 if kind == "right" else -1
        sx = 0.5 - 0.20 * sign
        elbow = (cx + (sx - 0.5) * s, cy + (0.34 - 0.5) * s)
        p0 = (cx + (sx - 0.5) * s, cy + (0.94 - 0.5) * s)
        p1 = (cx + (sx - 0.5) * s, cy + (0.34 - 0.5) * s)
        p2 = (cx + (0.10 * sign - 0.5) * s + 0.5 * s, cy + (0.34 - 0.5) * s)
        # vertical + horizontal with rounded elbow
        d.line([p0, p1], fill=color, width=lw)
        d.line([p1, p2], fill=color, width=lw)
        d.ellipse([p1[0] - lw / 2, p1[1] - lw / 2, p1[0] + lw / 2, p1[1] + lw / 2], fill=color)
        d.ellipse([p0[0] - lw / 2, p0[1] - lw / 2, p0[0] + lw / 2, p0[1] + lw / 2], fill=color)
        base = p2[0]
        tip = base + 0.34 * s * sign
        d.polygon([(tip, p2[1]), (base, p2[1] - 0.25 * s), (base, p2[1] + 0.25 * s)], fill=color)

    b = layer.filter(ImageFilter.GaussianBlur(width * 0.8))
    out = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    out.alpha_composite(b)
    out.alpha_composite(b)
    out.alpha_composite(layer)
    return out


def corner_brackets(img, inset=46, length=78, color=CYAN, alpha=80, width=3):
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    c = color + (alpha,)
    for x, y, dx, dy in [(inset, inset, 1, 1), (W - inset, inset, -1, 1),
                         (inset, H - inset, 1, -1), (W - inset, H - inset, -1, -1)]:
        d.line([(x, y), (x + dx * length, y)], fill=c, width=width)
        d.line([(x, y), (x, y + dy * length)], fill=c, width=width)
    img.alpha_composite(layer)


def vignette(img, strength=0.82):
    mask = Image.new("L", (W, H), 255)
    ImageDraw.Draw(mask).ellipse([-W * 0.18, -H * 0.42, W * 1.18, H * 1.42], fill=0)
    mask = mask.filter(ImageFilter.GaussianBlur(190))
    dark = Image.new("RGBA", (W, H), (0, 0, 0, 255))
    dark.putalpha(mask.point(lambda v: int(v * strength)))
    img.alpha_composite(dark)


def draw_light(d, x, y, state="red", seconds=32, direction="直行"):
    """红绿灯读秒胶囊。"""
    w, h = 400, 86
    d.rounded_rectangle([x, y, x + w, y + h], radius=16,
                        fill=(15, 21, 29, 238), outline=CYAN + (90,), width=2)
    colors = {"red": RED, "amber": AMBER, "green": GREEN}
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
        d.text((x + 160, y + h / 2 + 2), "—", font=fnt(F_BOLD, 52),
               fill=(124, 146, 166), anchor="lm")
    else:
        f = fnt(F_BOLD, 52)
        text = str(seconds)
        d.text((x + 160, y + h / 2 + 2), text, font=f, fill=WHITE, anchor="lm")
        d.text((x + 160 + d.textlength(text, font=f) + 6, y + h / 2 + 10), "s",
               font=fnt(F_REG, 24), fill=(124, 146, 166), anchor="lm")
    mixed(d, labels, x + 262, y + h / 2, 24, 24, color)
    mixed(d, direction, x + 338, y + h / 2, 22, 22, (124, 146, 166))


def light_sheet():
    img = Image.new("RGBA", (1600, 560), BG + (255,))
    d = ImageDraw.Draw(img)
    mixed(d, "红绿灯读秒 · 状态预览", 80, 56, 34, 34, WHITE)
    draw_light(d, 80, 120, "red", 32, "直行")
    draw_light(d, 80, 230, "green", 15, "直行")
    draw_light(d, 80, 340, "amber", 3, "左转")
    draw_light(d, 80, 450, "none", 0, "—")
    img.convert("RGB").save("preview-light-states.png")


def build(speed=72, limit=80, distance="300 m", kind="right", road="中关村大街",
          eta="12", remain="5.2", incident="前方 1.2 km 事故 · 占用右侧车道",
          traffic=(3.1, 1.4, 0.7), clock="21:47", next="然后 直行 2.1 km",
          light=None, show_time=False, rpm=1850, rpm_max=6500):
    img = Image.new("RGBA", (W, H), BG + (255,))

    # ambient light
    radial(img, (620, 540), 820, (26, 84, 110), 46)
    radial(img, (1700, 300), 720, (18, 96, 130), 40)
    radial(img, (2080, 830), 620, (110, 70, 16), 16)

    # faint grid
    grid = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    dg = ImageDraw.Draw(grid)
    for x in range(0, W, 120):
        dg.line([(x, 0), (x, H)], fill=(90, 160, 190, 6))
    for y in range(0, H, 120):
        dg.line([(0, y), (W, y)], fill=(90, 160, 190, 6))
    img.alpha_composite(grid)

    d = ImageDraw.Draw(img)

    # ---------------- top status bar ----------------
    hx, hy, hr = 82, 72, 14
    d.regular_polygon((hx, hy, hr), 6, rotation=30, outline=CYAN + (190,), width=2)
    d.regular_polygon((hx, hy, 4), 6, rotation=30, fill=CYAN + (230,))
    spaced(d, "NIGHT HUD", 112, 79, 23, MUTED, tracking=0.24)

    # 顶部时间行：时间 / 车内、车外温度 / 剩余油量 / 油耗 / 电压 / 水温
    draw_new_top_bar(d, clock)

    spaced(d, "GPS", 2038, 79, 21, DIM, tracking=0.2)
    d.text((2106, 80), "12/9", font=fnt(F_MONO, 25), fill=(150, 172, 190), anchor="lm")
    bx0, by0 = 2274, 58
    d.rounded_rectangle([bx0, by0, bx0 + 56, by0 + 28], radius=6, outline=(104, 124, 142, 190), width=2)
    d.rounded_rectangle([bx0 + 3, by0 + 3, bx0 + 43, by0 + 25], radius=3, fill=(110, 214, 186, 200))
    d.rectangle([bx0 + 58, by0 + 9, bx0 + 63, by0 + 19], fill=(104, 124, 142, 190))

    # ---------------- divider ----------------
    div = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    dd = ImageDraw.Draw(div)
    xdiv = 1048
    for i in range(136, 975):
        t = (i - 136) / 839
        a = int(64 * (1 - abs(t - 0.5) * 2) ** 0.8) + 6
        dd.point((xdiv, i), fill=CYAN + (a,))
    img.alpha_composite(div)

    # ---------------- LEFT: speed ----------------
    # 当前 HUD 3.5.33 在导航界面也绘制“设置”按钮。
    d.rounded_rectangle([270, 108, 534, 184], radius=10,
                        fill=(11, 22, 32, 204), outline=CYAN + (170,), width=2)
    spaced(d, "设置", 402, 146, 42, CYAN, anchor="mm", tracking=0.1667)
    d.rectangle([64, 146, 70, 184], fill=CYAN + (230,))
    mixed(d, "车速", 92, 176, 32, 32, (156, 178, 196))
    spaced(d, "SPEED", 166, 176, 21, (86, 106, 126), tracking=0.26)

    value = str(int(speed))
    size = 560
    f_speed = fnt(F_BOLD, size)
    while d.textlength(value, font=f_speed) > 820:
        size -= 10
        f_speed = fnt(F_BOLD, size)
    baseline = 690
    soft_text(img, (64, baseline), value, f_speed, WHITE,
              glow_color=CYAN, radius=34, glow_alpha=55)
    unit_x = 64 + d.textlength(value, font=f_speed) + 22
    d.text((unit_x, baseline - 2), "km/h", font=fnt(F_REG, 46), fill=(140, 164, 184), anchor="ls")

    # RPM gauge (current HUD: 0..rpm_max, green/amber/red zones).
    frac = max(0.0, min(1.0, rpm / float(rpm_max)))
    if frac < 0.5:
        zone_dark, zone, zone_light = (6, 59, 44), (34, 214, 122), (155, 255, 208)
    elif frac < 0.75:
        zone_dark, zone, zone_light = (74, 58, 6), (255, 192, 46), (255, 231, 160)
    else:
        zone_dark, zone, zone_light = (74, 16, 20), (255, 74, 66), (255, 163, 154)
    x0, x1, y0, y1 = 70, 970, 748, 776
    for i in range(9):
        x = x0 + (x1 - x0) * i / 8
        major = i in (0, 4, 8)
        d.line([(x, 706 if major else 714), (x, 732)],
               fill=(58, 226, 255, 204) if major else (58, 142, 170, 85), width=1)
    d.rounded_rectangle([x0, y0, x1, y1], radius=14, fill=(7, 20, 30, 255))
    fill_x = x0 + (x1 - x0) * frac
    if fill_x > x0 + 2:
        d.rounded_rectangle([x0, y0, fill_x, y1], radius=14,
                            fill=zone_dark + (255,))
        d.rounded_rectangle([x0 + int((fill_x - x0) * 0.25), y0, fill_x, y1],
                            radius=14, fill=zone + (255,))
        cy = (y0 + y1) / 2
        d.ellipse([fill_x - 24, cy - 24, fill_x + 24, cy + 24],
                  fill=zone_light + (80,))
        d.ellipse([fill_x - 10, cy - 14, fill_x + 10, cy + 14],
                  fill=zone_light + (255,))
        d.ellipse([fill_x - 3, cy - 4, fill_x + 3, cy + 4],
                  fill=(255, 255, 255, 255))
    d.rounded_rectangle([x0, y0, x1, y1], radius=14,
                        outline=zone + (255,), width=2)
    d.text((64, 802), "0", font=fnt(F_MONO, 22), fill=(255, 255, 255), anchor="ls")
    d.text((982, 802), str(int(rpm_max)), font=fnt(F_MONO, 22),
           fill=(255, 255, 255), anchor="rs")
    rpm_text = str(int(round(rpm)))
    f_rpm = fnt(F_MONO, 42)
    f_rpm_unit = fnt(F_BOLD, 18)
    rw = d.textlength(rpm_text, font=f_rpm)
    uw = d.textlength("RPM", font=f_rpm_unit)
    total_w = rw + 10 + uw
    tx = max(x0, min(x1 - total_w, fill_x - total_w / 2))
    d.text((tx, 818), rpm_text, font=f_rpm, fill=(255, 255, 255), anchor="ls")
    d.text((tx + rw + 10, 818), "RPM", font=f_rpm_unit,
           fill=(168, 192, 208), anchor="ls")

    # speed limit sign
    scx, scy, sr = 168, 930, 82
    d.ellipse([scx - sr, scy - sr, scx + sr, scy + sr], fill=(10, 14, 20, 255),
              outline=RED + (230,), width=12)
    d.ellipse([scx - sr + 17, scy - sr + 17, scx + sr - 17, scy + sr - 17],
              outline=(255, 255, 255, 24), width=1)
    d.text((scx, scy + 3), str(limit),
           font=fnt(F_BOLD, 62 if limit < 100 else 52), fill=WHITE, anchor="mm")
    mixed(d, "限速", scx, scy + 118, 22, 22, (120, 140, 158), anchor="mm")

    def stat(x, label, val, unit):
        spaced(d, label, x, 832, 24, (110, 130, 150), tracking=0.22)
        fv = fnt(F_MONO, 66)
        d.text((x, 920), val, font=fv, fill=(218, 236, 248), anchor="ls")
        if unit:
            d.text((x + d.textlength(val, font=fv) + 10, 920), unit,
                   font=fnt(F_REG, 30), fill=(124, 146, 166), anchor="ls")

    draw_trip_and_tires(d, show_time)

    # ---------------- RIGHT: incident banner (top) ----------------
    if incident:
        cx0, cy0, cx1, cy1 = 1102, 140, 2352, 234
        chip = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        cd = ImageDraw.Draw(chip)
        cd.rounded_rectangle([cx0, cy0, cx1, cy1], radius=14, fill=AMBER + (20,),
                             outline=AMBER + (110,), width=2)
        tx, ty = cx0 + 56, (cy0 + cy1) / 2
        cd.polygon([(tx, ty - 21), (tx + 23, ty + 18), (tx - 23, ty + 18)],
                   outline=AMBER + (235,), width=4)
        cd.line([(tx, ty - 8), (tx, ty + 5)], fill=AMBER + (235,), width=4)
        cd.ellipse([tx - 2, ty + 10, tx + 2, ty + 14], fill=AMBER + (235,))
        mixed(cd, incident, cx0 + 106, ty, 34, 34, (255, 198, 88))
        cd.text((cx1 - 38, ty), "建议减速", font=fnt(F_CN, 27), fill=(184, 144, 72), anchor="rm")
        img.alpha_composite(chip)

    if light:
        draw_light(d, 1930, 112, light[0], light[1], light[2])

    # ---------------- arrow ----------------
    img.alpha_composite(arrow_layer(kind, (1110, 262, 1530, 682), 40, CYAN + (255,)))

    # distance : 前方 300 m — right aligned
    num, _, unit = distance.partition(" ")
    f_dist = fnt(F_BOLD, 220)
    f_unit = fnt(F_REG, 84)
    w_front = mixed_width(d, "前方", 42, 42)
    w_num = d.textlength(num, font=f_dist)
    w_unit = d.textlength(unit, font=f_unit)
    dist_total = w_front + 22 + w_num + 18 + w_unit
    dx0 = 2352 - dist_total
    mixed(d, "前方", dx0, 430, 42, 42, (132, 154, 172), anchor="ls")
    num_x = dx0 + w_front + 22
    soft_text(img, (num_x, 436), num, f_dist, WHITE,
              glow_color=(120, 230, 255), radius=34, glow_alpha=32)
    d.text((num_x + w_num + 18, 432), unit, font=f_unit, fill=(140, 164, 184), anchor="ls")

    # instruction — right aligned, same right edge
    label = "右转" if kind == "right" else ("左转" if kind == "left" else "直行")
    w1 = mixed_width(d, label, 98, 98)
    w2 = mixed_width(d, road, 98, 98)
    ix = 2352 - (w1 + 24 + w2)
    mixed(d, label, ix, 564, 98, 98, WHITE)
    mixed(d, road, ix + w1 + 24, 564, 98, 98, CYAN)

    # next instruction — right aligned
    ny = 668
    mixed(d, next, 2352, ny, 37, 37, (124, 146, 166), anchor="rm", latin=F_REG)

    # ---------------- traffic block ----------------
    sep_y = 726
    d.line([(1102, sep_y), (2352, sep_y)], fill=(52, 82, 102, 110), width=2)

    spaced(d, "路况", 1102, 786, 21, (120, 142, 162), tracking=0.3)
    spaced(d, "TRAFFIC", 1160, 786, 19, (72, 92, 110), tracking=0.24)

    # ETA: "剩余 5.2 km · 12 分钟"
    eta_f = fnt(F_BOLD, 60)
    tw = mixed_width(d, "剩余 " + remain + " km · ", 25, 25, latin=F_REG)
    nw = d.textlength(eta, font=eta_f)
    mw = mixed_width(d, "分钟", 27, 27)
    total_w = tw + nw + 6 + mw
    sx = 2352 - total_w
    mixed(d, "剩余 " + remain + " km · ", sx, 788, 25, 25, (132, 152, 170), latin=F_REG)
    d.text((sx + tw, 786), eta, font=eta_f, fill=WHITE, anchor="lm")
    mixed(d, "分钟", sx + tw + nw + 8, 790, 27, 27, (150, 170, 188))

    # bar
    bx0, bx1 = 1102, 2352
    by0, by1 = 836, 932
    total = sum(traffic)
    gap = 6
    labels = [("畅通", GREEN), ("缓行", AMBER), ("拥堵", RED)]
    cur = bx0
    segs = []
    for v in traffic:
        w = (bx1 - bx0 - gap * 2) * v / total
        segs.append((cur, cur + w))
        cur += w + gap
    bar = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    bd = ImageDraw.Draw(bar)
    bd.rounded_rectangle([bx0, by0, bx1, by1], radius=12, fill=(15, 21, 29, 255),
                         outline=(44, 64, 80, 190), width=2)
    for i, (sx0, sx1) in enumerate(segs):
        color = labels[i][1]
        bd.rounded_rectangle([sx0, by0, sx1, by1], radius=10, fill=color + (232,))
        n = max(1, int((sx1 - sx0) / 26))
        for k in range(1, n):
            xx = sx0 + (sx1 - sx0) * k / n
            bd.line([(xx, by0 + 10), (xx, by1 - 10)], fill=(0, 0, 0, 14), width=1)
    # labels on top, after ticks
    for i, (sx0, sx1) in enumerate(segs):
        label = labels[i][0]
        if (sx1 - sx0) > 300:
            label = f"{label} · {traffic[i]:.1f} km"
        w = mixed_width(bd, label, 28, 28, latin=F_BOLD)
        mixed(bd, label, (sx0 + sx1 - w) / 2, (by0 + by1) / 2 - 1, 28, 28,
              (8, 14, 18, 255), anchor="lm")
    img.alpha_composite(bar)
    d.text((bx0, by1 + 12), "起点", font=fnt(F_CN, 19), fill=(78, 96, 112), anchor="lt")
    d.text((bx1, by1 + 12), "终点", font=fnt(F_CN, 19), fill=(78, 96, 112), anchor="rt")

    # frame + vignette
    corner_brackets(img)
    vignette(img)

    return img.convert("RGB")


def draw_new_top_bar(d, clock):
    tokens = [
        (clock, 58, 58, WHITE, F_MONO),
        ("/", 58, 58, CYAN, F_MONO),
        ("内31° 外21°", 58, 58, WHITE, F_BOLD),
        ("/", 58, 58, CYAN, F_MONO),
        ("7.8", 58, 58, WHITE, F_MONO),
        ("L/100km", 26, 26, MUTED, F_BOLD),
        ("/", 58, 58, CYAN, F_MONO),
        ("13.9V", 58, 58, WHITE, F_MONO),
        ("/", 58, 58, CYAN, F_MONO),
        ("95°C", 58, 58, WHITE, F_BOLD),
        ("/", 58, 58, CYAN, F_MONO),
    ]
    gap_after = [10, 10, 10, 10, 10, 10, 10, 10, 10, 10, 0]
    widths = [mixed_width(d, t, cn, lat, latin=font) for t, cn, lat, col, font in tokens]
    total = sum(widths) + sum(gap_after)
    x = 1200 - total / 2
    for (t, cn, lat, col, font), gw in zip(tokens, gap_after):
        mixed(d, t, x, 108, cn, lat, col, anchor="ls", latin=font)
        x += mixed_width(d, t, cn, lat, latin=font) + gw


def tire_color(bar):
    if bar < 2.0 or bar > 2.8:
        return RED
    if bar < 2.2:
        return AMBER
    return GREEN


TIRE_PREVIEW = [("2.80", 2.80), ("2.54", 2.54), ("2.45", 2.45), ("2.48", 2.48)]


def draw_trip_and_tires(d, show_time=False):
    # 里程/时间在同一位置每 15 秒轮换
    label = "用时" if show_time else "里程"
    spaced(d, label, 320, 905, 76, WHITE, anchor="ls", tracking=0.09)
    value = "02:21" if show_time else "5.2"
    fv = fnt(F_MONO, 100)
    d.text((320, 1010), value, font=fv, fill=WHITE, anchor="ls")
    if not show_time:
        d.text((320 + d.textlength(value, font=fv) + 14, 1008), "km",
               font=fnt(F_REG, 46), fill=WHITE, anchor="ls")

    # 原“行驶时间”位置：胎压 / 剩余油量交替
    if show_time:
        spaced(d, "剩余油量", 660, 905, 76, WHITE, anchor="ls", tracking=0.09)
        d.text((660, 1010), "71%", font=fnt(F_MONO, 100), fill=WHITE, anchor="ls")
    else:
        spaced(d, "胎压", 660, 905, 76, WHITE, anchor="ls", tracking=0.09)
        tires = TIRE_PREVIEW
        positions = [(680, 948), (910, 948), (680, 1008), (910, 1008)]
        for (x, y), (txt, bar) in zip(positions, tires):
            d.rounded_rectangle([x, y, x + 100, y + 34], radius=10, fill=tire_color(bar))
            d.text((x + 50, y + 17), txt, font=fnt(F_MONO, 22), fill=WHITE, anchor="mm")

if __name__ == "__main__":
    build().save("preview-main.png")
    build(kind="left", distance="1.2 km", road="学清路", eta="18", remain="8.4",
          speed=45, incident="前方 3.0 km 施工 · 车道变窄", traffic=(1.2, 3.4, 3.8),
          next="然后 右转 800 m", clock="21:48").save("preview-left.png")
    build(kind="straight", distance="200 m", road="京藏高速", eta="26", remain="21",
          speed=98, incident="前方 5 km 区间测速 · 限速 100", traffic=(12.0, 6.4, 2.6),
          next="然后 靠右 1.2 km", clock="21:52", limit=100).save("preview-straight.png")
    build(incident="", light=("red", 32, "直行")).save("preview-light.png")
    build(incident="", light=("green", 15, "直行")).save("preview-light-green.png")
    light_sheet()
    print("ok")
