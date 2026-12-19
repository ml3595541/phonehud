#!/usr/bin/env python3
# CarBridge 3.5.32 UI concept — five category pages, landscape head-unit layout.
# This file only renders mockups; it does not modify the Android app.
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import os

W, H = 1600, 900
SIDE = 240
OUT = os.path.dirname(os.path.abspath(__file__))

F_CN = "/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf"
F_BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
F_REG = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
F_MONO = "/usr/share/fonts/truetype/hack/Hack-Bold.ttf"
F_MONOR = "/usr/share/fonts/truetype/hack/Hack-Regular.ttf"

BG = (4, 7, 11, 255)
SIDEBG = (6, 12, 18, 255)
CARD = (10, 18, 26, 255)
CARD2 = (13, 24, 33, 255)
LINE = (28, 58, 74, 255)
LINE2 = (40, 78, 96, 255)
WHITE = (236, 246, 255, 255)
MUTED = (126, 148, 168, 255)
DIM = (78, 100, 118, 255)
CYAN = (58, 226, 255, 255)
GREEN = (0, 214, 120, 255)
AMBER = (255, 186, 40, 255)
RED = (255, 74, 66, 255)
MONO = F_MONO
CJK = F_CN
BOLD = F_BOLD
REG = F_REG

_cache = {}
def font(path, size):
    key = (path, size)
    if key not in _cache:
        _cache[key] = ImageFont.truetype(path, size)
    return _cache[key]

def is_cjk(ch):
    o = ord(ch)
    return (0x4E00 <= o <= 0x9FFF) or (0x3000 <= o <= 0x303F) or (0xFF00 <= o <= 0xFFEF)

def char_font(ch, size, f, latin=F_BOLD):
    return font(f, size) if is_cjk(ch) else font(latin, size)

def text_width(d, s, size, f=CJK, latin=F_BOLD):
    return sum(d.textlength(ch, font=char_font(ch, size, f, latin)) for ch in s)

def text(d, s, x, y, size, color, f=CJK, anchor="la"):
    # DroidSansFallback covers CJK but not Latin glyphs. Use mixed fonts
    # for labels that contain both Chinese and Latin/digits.
    if f is CJK and any(not is_cjk(ch) for ch in s):
        total = text_width(d, s, size, f)
        cx = x
        if anchor[0] == "m":
            cx = x - total / 2
        elif anchor[0] == "r":
            cx = x - total
        for ch in s:
            d.text((cx, y), ch, font=char_font(ch, size, f), fill=color, anchor=anchor)
            cx += d.textlength(ch, font=char_font(ch, size, f))
    else:
        d.text((x, y), s, font=font(f, size), fill=color, anchor=anchor)

def mix(d, s, x, y, size, color, anchor="la", latin=REG):
    """Mixed CJK/Latin label."""
    # draw character by character to use CJK font for Chinese and latin for numbers.
    cx = x
    total = 0
    for ch in s:
        f = CJK if (0x4E00 <= ord(ch) <= 0x9FFF or 0x3000 <= ord(ch) <= 0x303F or 0xFF00 <= ord(ch) <= 0xFFEF) else latin
        total += d.textlength(ch, font=font(f, size))
    if anchor[0] == "m":
        cx = x - total / 2
    elif anchor[0] == "r":
        cx = x - total
    for ch in s:
        f = CJK if (0x4E00 <= ord(ch) <= 0x9FFF or 0x3000 <= ord(ch) <= 0x303F or 0xFF00 <= ord(ch) <= 0xFFEF) else latin
        d.text((cx, y), ch, font=font(f, size), fill=color, anchor=anchor[0] + "a")
        cx += d.textlength(ch, font=font(f, size))

def spaced(d, s, x, y, size, color, tracking=0.18, anchor="la"):
    # simple spaced uppercase, approximate
    cx = x
    for ch in s:
        d.text((cx, y), ch, font=font(F_MONO, size), fill=color, anchor=anchor)
        cx += d.textlength(ch, font=font(F_MONO, size)) + size * tracking

def rrect(d, box, radius=18, fill=CARD, outline=LINE, width=2):
    d.rounded_rectangle(box, radius=radius, fill=fill, outline=outline, width=width)

def card(d, x, y, w, h, title=None, sub=None):
    rrect(d, [x, y, x + w, y + h], 18, CARD, LINE, 2)
    if title:
        text(d, title, x + 22, y + 18, 20, WHITE, CJK)
    if sub:
        text(d, sub, x + 22, y + 48, 13, DIM, CJK)

def pill(d, x, y, text_s, color, w=None, h=34, fill=None):
    f = font(CJK, 14)
    tw = text_width(d, text_s, 14)
    if w is None: w = int(tw + 26)
    d.rounded_rectangle([x, y, x + w, y + h], radius=h // 2,
                        fill=fill if fill else (10, 30, 38, 255),
                        outline=color, width=1)
    text(d, text_s, x + w / 2, y + h / 2 + 1, 14, color, CJK, "mm")
    return w

def dot(d, x, y, color, r=5):
    d.ellipse([x-r, y-r, x+r, y+r], fill=color)

def button(d, x, y, w, h, label, primary=False, color=CYAN):
    if primary:
        d.rounded_rectangle([x, y, x+w, y+h], radius=12, fill=color)
        text(d, label, x+w/2, y+h/2+1, 16, (3, 15, 22, 255), CJK, "mm")
    else:
        d.rounded_rectangle([x, y, x+w, y+h], radius=12, fill=(10, 22, 30, 255), outline=color, width=2)
        text(d, label, x+w/2, y+h/2+1, 15, color, CJK, "mm")

def switch(d, x, y, on=True):
    d.rounded_rectangle([x, y, x+46, y+26], radius=13, fill=(10, 45, 56, 255) if on else (26, 38, 48, 255), outline=(36, 80, 96, 255), width=1)
    c = GREEN if on else DIM
    d.ellipse([x+22 if on else x+3, y+3, x+41 if on else x+22, y+23], fill=c)

def radio(d, x, y, checked=False):
    d.ellipse([x, y, x+24, y+24], fill=(8, 20, 28, 255), outline=CYAN if checked else LINE2, width=2)
    if checked:
        d.ellipse([x+6, y+6, x+18, y+18], fill=CYAN)

def icon(d, kind, x, y, color=CYAN):
    # small line icons in 24x24 logical box
    if kind == "overview":
        for dx in (0, 12):
            for dy in (0, 12):
                d.rounded_rectangle([x+dx, y+dy, x+dx+9, y+dy+9], radius=2, outline=color, width=2)
    elif kind == "link":
        d.arc([x+1, y+4, x+14, y+20], 130, 300, fill=color, width=2)
        d.arc([x+10, y+4, x+23, y+20], -50, 120, fill=color, width=2)
        d.line([(x+8, y+12), (x+16, y+12)], fill=color, width=2)
    elif kind == "obd":
        d.rounded_rectangle([x+1, y+5, x+23, y+19], radius=4, outline=color, width=2)
        for i in range(4):
            d.line([(x+5+i*5, y+5), (x+5+i*5, y+2)], fill=color, width=2)
        text(d, "OBD", x+12, y+12, 8, color, F_MONO, "mm")
    elif kind == "shield":
        d.polygon([(x+12, y+1), (x+22, y+6), (x+21, y+16), (x+12, y+24), (x+3, y+16), (x+2, y+6)],
                  outline=color, width=2)
        d.line([(x+7, y+12), (x+11, y+16), (x+17, y+9)], fill=color, width=2)
    elif kind == "gear":
        d.ellipse([x+4, y+4, x+20, y+20], outline=color, width=2)
        d.ellipse([x+9, y+9, x+15, y+15], fill=color)
        for a in range(8):
            import math
            ang = a * math.pi / 4
            d.line([(x+12+8*math.cos(ang), y+12+8*math.sin(ang)),
                    (x+12+11*math.cos(ang), y+12+11*math.sin(ang))], fill=color, width=2)

def background():
    img = Image.new("RGBA", (W, H), BG)
    # ambient glows
    glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.ellipse([-300, 100, 1000, 1100], fill=(18, 78, 105, 52))
    gd.ellipse([1000, -300, 1900, 700], fill=(12, 92, 126, 44))
    gd.ellipse([1150, 650, 1800, 1100], fill=(100, 65, 15, 20))
    glow = glow.filter(ImageFilter.GaussianBlur(120))
    img.alpha_composite(glow)
    # faint grid
    grid = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(grid)
    for x in range(0, W, 80):
        gd.line([(x, 0), (x, H)], fill=(80, 145, 170, 7), width=1)
    for y in range(0, H, 80):
        gd.line([(0, y), (W, y)], fill=(80, 145, 170, 7), width=1)
    img.alpha_composite(grid)
    return img, ImageDraw.Draw(img)

def sidebar(img, d, active):
    d.rectangle([0, 0, SIDE, H], fill=SIDEBG)
    d.line([(SIDE, 0), (SIDE, H)], fill=(22, 48, 62, 255), width=2)
    icon_path = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "..", "CarBridge", "res", "mipmap-xxxhdpi", "ic_launcher.png")
    # normalize path relative to project root
    icon_path = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "CarBridge", "res", "mipmap-xxxhdpi", "ic_launcher.png"))
    try:
        ico = Image.open(icon_path).convert("RGBA").resize((62, 62), Image.LANCZOS)
        img.alpha_composite(ico, (22, 22))
    except Exception:
        d.rounded_rectangle([22, 22, 84, 84], radius=16, outline=CYAN, width=2)
    spaced(d, "CAR BRIDGE", 100, 30, 11, CYAN, 0.16)
    text(d, "车机桥接", 100, 51, 22, WHITE, CJK)
    text(d, "3.5.35", 100, 82, 12, DIM, F_MONO)
    d.line([(22, 120), (218, 120)], fill=(25, 50, 64, 255), width=1)

    items = [("总览", "overview"), ("连接", "link"), ("OBD", "obd"), ("保活", "shield"), ("设置", "gear")]
    for i, (label, kind) in enumerate(items):
        y = 146 + i * 68
        on = i == active
        if on:
            d.rounded_rectangle([14, y, 224, y+54], radius=12, fill=(10, 37, 47, 255), outline=(24, 78, 94, 255), width=1)
            d.rectangle([14, y+10, 18, y+44], fill=CYAN)
        ic = WHITE if on else MUTED
        icon(d, kind, 34, y+15, ic)
        text(d, label, 74, y+27, 20, WHITE if on else MUTED, CJK, "lm")

    d.line([(22, 806), (218, 806)], fill=(25, 50, 64, 255), width=1)
    dot(d, 34, 838, GREEN)
    text(d, "桥接运行中", 50, 838, 14, WHITE, CJK, "lm")
    text(d, "OBD 已连接 · WiFi 优先", 22, 864, 11, DIM, CJK)

def header(d, kicker, title, subtitle, status="运行中"):
    spaced(d, kicker, 272, 38, 11, CYAN, 0.2)
    text(d, title, 272, 56, 38, WHITE, CJK)
    text(d, subtitle, 272, 108, 17, MUTED, CJK)
    # status pill at far right
    label = status
    w = int(text_width(d, label, 14) + 48)
    x = 1560 - w
    d.rounded_rectangle([x, 54, x+w, 90], radius=18, fill=(7, 30, 26, 255), outline=(0, 150, 95, 255), width=1)
    dot(d, x+18, 72, GREEN)
    text(d, label, x+32, 73, 14, GREEN, CJK, "lm")
    d.line([(272, 144), (1560, 144)], fill=(28, 58, 74, 255), width=1)

def page_overview():
    img, d = background(); sidebar(img, d, 0); header(d, "CAR BRIDGE // OVERVIEW", "总览", "运行状态、双通道与最近数据")
    # bridge status
    card(d, 272, 164, 820, 188)
    spaced(d, "BRIDGE SERVICE", 298, 184, 10, CYAN, 0.18)
    dot(d, 304, 229, GREEN, 8)
    text(d, "桥接运行中", 326, 213, 36, WHITE, CJK)
    text(d, "蓝牙 SPP + WiFi 双通道就绪 · 导航源：自动", 300, 260, 16, MUTED, CJK)
    button(d, 300, 286, 164, 46, "停止桥接", color=RED)
    button(d, 478, 286, 176, 46, "连接设置")
    text(d, "手机 192.168.43.100:19800", 1068, 236, 14, MUTED, CJK, "rm")
    text(d, "OBD 已连接 · 18.5 Hz", 1068, 262, 14, GREEN, CJK, "rm")

    # channels
    card(d, 1114, 164, 446, 188, "通道状态")
    rows = [("蓝牙通道", "已连接 · SPP 监听", GREEN), ("WiFi 通道", "已连接 · 192.168.43.100", GREEN), ("OBD 通道", "已连接 · 18.5 Hz", GREEN)]
    for i, (name, val, col) in enumerate(rows):
        y = 222 + i * 38
        dot(d, 1150, y+7, col, 4)
        text(d, name, 1168, y, 15, WHITE, CJK, "lm")
        text(d, val, 1534, y, 14, MUTED, CJK, "rm")

    # three small cards
    card(d, 272, 374, 414, 188, "手机热点")
    text(d, "192.168.43.100", 294, 422, 26, WHITE, F_MONO)
    text(d, "端口 19800 · 自动搜索", 294, 460, 14, MUTED, CJK)
    pill(d, 294, 492, "手机开热点", GREEN, h=30)

    card(d, 706, 374, 414, 188, "最近帧")
    text(d, "KEY_TYPE=13011", 728, 420, 20, WHITE, F_MONO)
    text(d, "前方路况 / 车道 / 导航", 728, 458, 14, MUTED, CJK)
    text(d, "更新中", 728, 496, 14, CYAN, CJK)

    card(d, 1140, 374, 420, 188, "红绿灯 60073")
    text(d, "12", 1164, 408, 50, WHITE, F_MONO)
    text(d, "帧", 1232, 436, 16, MUTED, CJK)
    text(d, "最近 60073 已接收", 1164, 480, 14, MUTED, CJK)
    pill(d, 1164, 514, "高德广播", CYAN, h=28)

    # flow
    card(d, 272, 586, 1288, 250, "数据链路")
    nodes = [
        ("高德车机版", "导航 / 路况 / 红绿灯", "源", CYAN),
        ("CarBridge", "蓝牙 SPP + WiFi 双通道", "桥接", GREEN),
        ("PhoneHUD", "HUD 显示 / OBD 数据", "输出", CYAN),
    ]
    for i, (name, desc, tag, col) in enumerate(nodes):
        x = 304 + i * 418
        rrect(d, [x, 640, x+330, 742], 14, CARD2, (26, 62, 78, 255), 2)
        text(d, name, x+18, 654, 21, WHITE, CJK)
        text(d, desc, x+18, 690, 14, MUTED, CJK)
        pill(d, x+18, 710, tag, col, h=26)
        if i < 2:
            ax = x + 348
            d.line([(ax, 690), (ax+48, 690)], fill=CYAN, width=2)
            d.polygon([(ax+48, 690), (ax+36, 683), (ax+36, 697)], fill=CYAN)
    text(d, "WiFi 稳定时优先 WiFi，断开后自动切蓝牙；手机开热点时无需手填 IP。", 304, 790, 14, DIM, CJK)
    return img

def page_connection():
    img, d = background(); sidebar(img, d, 1); header(d, "CAR BRIDGE // CONNECTION", "连接", "手机热点、蓝牙、WiFi 与自动发现")
    # hotspot
    card(d, 272, 164, 800, 330)
    spaced(d, "PHONE HOTSPOT", 298, 182, 10, CYAN, 0.18)
    text(d, "手机热点", 298, 204, 24, WHITE, CJK)
    text(d, "手机 HUD 监听地址", 300, 248, 14, MUTED, CJK)
    text(d, "192.168.43.100", 298, 270, 34, WHITE, F_MONO)
    text(d, "端口 19800 · 自动搜索", 300, 312, 14, MUTED, CJK)
    pill(d, 458, 246, "自动", GREEN, h=28)
    button(d, 300, 368, 190, 44, "修改 IP / 端口")
    text(d, "需要手机先开热点；车机连上后桥接自动发现手机 HUD。", 300, 430, 13, DIM, CJK)
    # bluetooth
    card(d, 1090, 164, 480, 330, "蓝牙通道")
    pill(d, 1114, 212, "SPP 监听中", GREEN, h=28)
    text(d, "车机蓝牙", 1114, 268, 22, WHITE, CJK)
    text(d, "00:1A:7D:DA:71:13", 1114, 302, 14, MUTED, F_MONO)
    text(d, "手机端通过经典蓝牙 SPP 接收 HUD 数据", 1114, 336, 13, MUTED, CJK)
    button(d, 1114, 374, 172, 44, "蓝牙权限")
    button(d, 1302, 374, 208, 44, "配对注意事项")
    # wifi
    card(d, 272, 514, 800, 300)
    spaced(d, "WIFI LINK", 298, 504, 10, CYAN, 0.18)
    text(d, "WiFi 通道", 298, 526, 24, WHITE, CJK)
    text(d, "已连接", 300, 570, 22, GREEN, CJK)
    text(d, "手机 HUD 192.168.43.100:19800", 300, 612, 15, MUTED, CJK)
    text(d, "自动发现：开", 300, 642, 14, WHITE, CJK)
    text(d, "错误：无", 300, 670, 14, DIM, CJK)
    # steps
    card(d, 1090, 514, 480, 300, "连接顺序")
    steps = ["手机开启热点", "车机连接该热点", "启动桥接", "自动发现手机 HUD"]
    for i, s in enumerate(steps):
        y = 568 + i * 36
        d.ellipse([1114, y, 1140, y+24], outline=CYAN, width=1)
        text(d, str(i+1), 1127, y+12, 12, CYAN, F_MONO, "mm")
        text(d, s, 1152, y+12, 15, WHITE, CJK, "lm")
    text(d, "WiFi 不通时自动回退蓝牙 SPP。", 1114, 722, 13, DIM, CJK)
    text(d, "热点 IP 可留空或填 auto，由桥接自动扫描。", 300, 840, 13, DIM, CJK)
    return img

def metric(d, x, y, label, value, unit="", color=WHITE, vw=0):
    text(d, label, x, y, 13, DIM, CJK)
    val = str(value)
    text(d, val, x, y+22, 27, color, F_MONO)
    if unit:
        vw = vw or d.textlength(val, font=font(F_MONO, 27))
        text(d, unit, x + vw + 8, y+34, 13, MUTED, CJK)

def tpms_tile(d, x, y, name, pressure, temp):
    rrect(d, [x, y, x+206, y+102], 12, CARD2, (28, 92, 74, 255), 2)
    text(d, name, x+14, y+12, 13, MUTED, CJK)
    text(d, pressure + " bar", x+14, y+38, 24, WHITE, F_MONO)
    text(d, temp + "°C", x+14, y+73, 14, GREEN, CJK)

def page_obd():
    img, d = background(); sidebar(img, d, 2); header(d, "CAR BRIDGE // OBD", "OBD", "车辆数据、适配器与胎压监测", "OBD 已连接")
    # drive card
    card(d, 272, 164, 780, 200, "行驶 / 发动机")
    text(d, "车速/转速 18.5 Hz", 1030, 184, 13, DIM, CJK, "rm")
    xs = [294, 450, 606, 762, 918]
    vals = [("车速", "0", "km/h"), ("转速", "769", "RPM"), ("水温", "95", "°C"), ("机油", "81", "°C"), ("电压", "12.37", "V")]
    for x, (lab, val, unit) in zip(xs, vals):
        metric(d, x, 218, lab, val, unit)
    # intake card
    card(d, 272, 384, 780, 208, "进气 / 环境")
    labels = [("进气压力", "45", "kPa"), ("进气温度", "44", "°C"), ("负荷", "22.7", "%"),
              ("节气门", "14.9", "%"), ("车外", "22", "°C"), ("车内", "25.5", "°C")]
    for i, (lab, val, unit) in enumerate(labels):
        col = i % 3
        row = i // 3
        metric(d, 294 + col*250, 432 + row*78, lab, val, unit)
    # fuel card
    card(d, 272, 612, 780, 226, "油耗 / 燃油")
    labels = [("燃油液位", "71.4", "%"), ("燃油率", "1.10", "L/h"), ("瞬时", "--", ""),
              ("平均", "7.8", "L/100km"), ("累计里程", "5.2", "km")]
    xs = [294, 444, 594, 744, 900]
    for x, (lab, val, unit) in zip(xs, labels):
        metric(d, x, 660, lab, val, unit)
    # connection card
    card(d, 1076, 164, 494, 332, "OBD 连接")
    text(d, "OBDII ELM327", 1098, 214, 17, WHITE, F_MONO)
    pill(d, 1098, 244, "已连接", GREEN, h=28)
    text(d, "18.5 Hz", 1262, 250, 14, MUTED, F_MONO)
    button(d, 1098, 286, 116, 40, "断开", color=RED)
    button(d, 1226, 286, 132, 40, "重选设备")
    switch(d, 1370, 294, True)
    text(d, "启动后自动连接", 1426, 294, 13, MUTED, CJK)
    d.line([(1098, 342), (1546, 342)], fill=(26, 58, 74, 255), width=1)
    text(d, "最大转速", 1098, 358, 13, DIM, CJK)
    d.rounded_rectangle([1170, 350, 1270, 386], radius=8, fill=(7, 16, 23, 255), outline=LINE2, width=1)
    text(d, "6500", 1186, 368, 16, WHITE, F_MONO, "lm")
    button(d, 1284, 350, 92, 36, "保存")
    button(d, 1098, 402, 166, 38, "平均油耗清零", color=AMBER)
    text(d, "FAST  0D 0000  0C 0000", 1098, 456, 11, DIM, F_MONO)
    text(d, "RAW   00000000", 1098, 478, 11, DIM, F_MONO)
    # tpms
    card(d, 1076, 512, 494, 326, "胎压 / 胎温")
    text(d, "bar = kPa / 100", 1546, 532, 12, DIM, CJK, "rm")
    tpms_tile(d, 1098, 566, "左前", "2.4", "22")
    tpms_tile(d, 1330, 566, "右前", "2.2", "21")
    tpms_tile(d, 1098, 682, "左后", "2.1", "18")
    tpms_tile(d, 1330, 682, "右后", "2.2", "19")
    text(d, "TPMS 原始值：0.2 psi/bit，0.65°C/bit", 1098, 802, 12, DIM, CJK)
    return img

def page_keepalive():
    img, d = background(); sidebar(img, d, 3); header(d, "CAR BRIDGE // KEEPALIVE", "保活", "权限、后台运行与系统白名单")
    card(d, 272, 164, 800, 144)
    spaced(d, "KEEP ALIVE", 298, 182, 10, CYAN, 0.18)
    text(d, "保活链路", 298, 204, 22, WHITE, CJK)
    chips = ["前台服务", "常驻通知", "开机自启", "闹钟兜底", "唤醒锁"]
    for i, c in enumerate(chips):
        x = 298 + i * 142
        d.rounded_rectangle([x, 246, x+130, 278], radius=16, fill=(7, 28, 24, 255), outline=(0, 130, 86, 255), width=1)
        dot(d, x+17, 262, GREEN, 4)
        text(d, c, x+28, 262, 12, GREEN, CJK, "lm")
    card(d, 1090, 164, 480, 144, "开机自动启动桥接")
    text(d, "开机后自动恢复桥接服务", 1114, 216, 14, MUTED, CJK)
    switch(d, 1480, 220, True)
    rows = [
        ("蓝牙权限", "连接手机 / 监听蓝牙 SPP 必需", "已授权", GREEN),
        ("通知权限", "常驻通知 / 前台服务保活", "已授权", GREEN),
        ("电池优化白名单", "防止车机系统清理后台", "已加入", GREEN),
        ("自启动 / 后台运行", "部分车机需要手动允许", "需要时允许", AMBER),
        ("无障碍保活", "让系统把桥接作为辅助功能常驻", "已开启", GREEN),
    ]
    y = 330
    for title, desc, state, col in rows:
        rrect(d, [272, y, 1560, y+80], 14, CARD, (24, 52, 67, 255), 1)
        d.ellipse([296, y+22, 334, y+60], outline=col, width=2)
        dot(d, 315, y+41, col, 4)
        text(d, title, 352, y+20, 17, WHITE, CJK)
        text(d, desc, 352, y+48, 13, DIM, CJK)
        text(d, state, 1310, y+40, 14, col, CJK, "rm")
        button(d, 1390, y+22, 134, 38, "去设置", color=col)
        y += 90
    text(d, "保活：前台服务 + 常驻通知 + 开机自启 + 两分钟闹钟兜底 + 唤醒锁。", 272, 810, 13, DIM, CJK)
    text(d, "如果车机仍杀进程，请优先允许自启动，并关闭电池优化。", 272, 836, 13, DIM, CJK)
    return img

def page_settings():
    img, d = background(); sidebar(img, d, 4); header(d, "CAR BRIDGE // SETTINGS", "设置", "导航源、启动行为与版本信息")
    card(d, 272, 164, 820, 366, "导航数据源")
    opts = [
        ("自动", "先试魔改 TCP 45231，再走原版广播", True),
        ("高德原版", "标准广播 AUTONAVI_STANDARD_BROADCAST_SEND", False),
        ("猴哥魔改版高德", "TCP 45231", False),
    ]
    for i, (title, desc, on) in enumerate(opts):
        y = 212 + i * 100
        rrect(d, [294, y, 1058, y+80], 12, (8, 22, 30, 255), (38, 92, 108, 255) if on else (26, 52, 66, 255), 2 if on else 1)
        radio(d, 314, y+28, on)
        text(d, title, 360, y+18, 18, WHITE if on else MUTED, CJK)
        text(d, desc, 360, y+47, 13, DIM, CJK)
    card(d, 1112, 164, 460, 366, "启动行为")
    text(d, "打开 App 自动启动桥接", 1136, 218, 15, WHITE, CJK)
    switch(d, 1500, 222, True)
    text(d, "热点需在车机系统中手动开启", 1136, 272, 13, DIM, CJK)
    text(d, "手机 IP / 端口在「连接」中设置", 1136, 306, 13, DIM, CJK)
    text(d, "开机自动启动在「保活」中设置", 1136, 338, 13, DIM, CJK)
    text(d, "导航源切换后需重启桥接", 1136, 386, 13, AMBER, CJK)
    update = card(d, 272, 552, 620, 286, "HUD 更新")
    text(d, "选择手机端 HUD 的 APK，通过 WiFi 推送到 HUD。", 300, 608, 14, MUTED, CJK)
    text(d, "HUD 校验 SHA-256、包名、签名和版本后，", 300, 638, 13, DIM, CJK)
    text(d, "再弹窗确认是否更新。", 300, 660, 13, DIM, CJK)
    button(d, 300, 700, 190, 44, "推送 HUD 更新包", primary=True)
    text(d, "尚未选择更新包", 516, 722, 13, DIM, CJK, "lm")
    card(d, 912, 552, 660, 286, "关于")
    versions = [("CarBridge", "3.5.35", "车机端桥接"), ("PhoneHUD", "3.5.36", "手机端 HUD"), ("OBD 数据", "3.5.33", "采集/转发")]
    for i, (name, ver, desc) in enumerate(versions):
        y = 610 + i * 52
        text(d, name, 940, y, 15, WHITE, CJK)
        text(d, ver, 1080, y, 18, CYAN, F_MONO)
        text(d, desc, 1240, y+2, 12, DIM, CJK)
    text(d, "OBD 采集只读；更新仍需用户在 HUD 和系统中确认。", 940, 786, 12, DIM, CJK)
    return img

def main():
    pages = [
        ("总览", page_overview(), "bridge-overview.png"),
        ("连接", page_connection(), "bridge-connection.png"),
        ("OBD", page_obd(), "bridge-obd.png"),
        ("保活", page_keepalive(), "bridge-keepalive.png"),
        ("设置", page_settings(), "bridge-settings.png"),
    ]
    for title, img, name in pages:
        img.save(os.path.join(OUT, name))
        print("saved", name)
    # contact sheet 2 columns x 3 rows, 800x450 thumbnails
    sheet = Image.new("RGB", (1600, 1350), (4, 7, 11))
    sd = ImageDraw.Draw(sheet)
    for i, (title, img, name) in enumerate(pages):
        x = 0 if i % 2 == 0 else 800
        y = (i // 2) * 450
        thumb = img.convert("RGB").resize((800, 450), Image.LANCZOS)
        sheet.paste(thumb, (x, y))
        sd.rectangle([x, y, x+799, y+449], outline=(20, 48, 62), width=1)
        sd.rounded_rectangle([x+16, y+14, x+116, y+48], radius=8, fill=(4, 7, 11, 220), outline=(58, 226, 255, 160), width=1)
        sd.text((x+66, y+31), title, font=font(CJK, 16), fill=(236, 246, 255), anchor="mm")
    sheet.save(os.path.join(OUT, "bridge-ui-overview.png"))
    print("saved bridge-ui-overview.png")

if __name__ == "__main__":
    main()
