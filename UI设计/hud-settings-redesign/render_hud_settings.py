#!/usr/bin/env python3
# PhoneHUD settings concept — six category pages, 20:9 landscape.
# Design-only mockups; does not modify the Android app.
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import os, math

W, H = 1920, 864
SIDE = 250
OUT = os.path.dirname(os.path.abspath(__file__))

F_CN = "/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf"
F_BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
F_REG = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
F_MONO = "/usr/share/fonts/truetype/hack/Hack-Bold.ttf"

BG = (4, 7, 11, 255)
SIDEBG = (6, 12, 18, 255)
CARD = (10, 18, 26, 255)
CARD2 = (13, 24, 33, 255)
LINE = (28, 58, 74, 255)
WHITE = (236, 246, 255, 255)
MUTED = (126, 148, 168, 255)
DIM = (78, 100, 118, 255)
CYAN = (58, 226, 255, 255)
GREEN = (0, 214, 120, 255)
AMBER = (255, 186, 40, 255)
RED = (255, 74, 66, 255)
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
    if f is CJK and any(not is_cjk(ch) for ch in s):
        total = text_width(d, s, size, f)
        cx = x
        if anchor[0] == "m": cx = x - total / 2
        elif anchor[0] == "r": cx = x - total
        for ch in s:
            d.text((cx, y), ch, font=char_font(ch, size, f), fill=color, anchor=anchor)
            cx += d.textlength(ch, font=char_font(ch, size, f))
    else:
        d.text((x, y), s, font=font(f, size), fill=color, anchor=anchor)

def spaced(d, s, x, y, size, color, tracking=0.18):
    cx = x
    for ch in s:
        d.text((cx, y), ch, font=font(F_MONO, size), fill=color)
        cx += d.textlength(ch, font=font(F_MONO, size)) + size * tracking

def pill(d, x, y, label, color, h=32, fill=None):
    w = int(text_width(d, label, 14) + 26)
    d.rounded_rectangle([x, y, x+w, y+h], radius=h//2,
                        fill=fill if fill else (10, 30, 38, 255), outline=color, width=1)
    text(d, label, x+w/2, y+h/2+1, 14, color, CJK, "mm")
    return w

def dot(d, x, y, color, r=5):
    d.ellipse([x-r, y-r, x+r, y+r], fill=color)

def button(d, x, y, w, h, label, primary=False, color=CYAN):
    if primary:
        d.rounded_rectangle([x, y, x+w, y+h], radius=12, fill=color)
        text(d, label, x+w/2, y+h/2+1, 15, (3, 15, 22, 255), CJK, "mm")
    else:
        d.rounded_rectangle([x, y, x+w, y+h], radius=12, fill=(10, 22, 30, 255), outline=color, width=2)
        text(d, label, x+w/2, y+h/2+1, 14, color, CJK, "mm")

def switch(d, x, y, on=False):
    d.rounded_rectangle([x, y, x+48, y+26], radius=13,
                        fill=(10, 45, 56, 255) if on else (26, 38, 48, 255),
                        outline=(36, 80, 96, 255), width=1)
    c = GREEN if on else DIM
    d.ellipse([x+22 if on else x+3, y+3, x+41 if on else x+22, y+23], fill=c)

def radio(d, x, y, checked=False):
    d.ellipse([x, y, x+22, y+22], fill=(8, 20, 28, 255), outline=CYAN if checked else (40, 78, 96, 255), width=2)
    if checked:
        d.ellipse([x+6, y+6, x+16, y+16], fill=CYAN)

def card(d, x, y, w, h, title=None):
    d.rounded_rectangle([x, y, x+w, y+h], radius=18, fill=CARD, outline=LINE, width=2)
    if title:
        text(d, title, x+22, y+18, 20, WHITE)

def icon(d, kind, x, y, color=CYAN):
    if kind == "display":
        d.rounded_rectangle([x+2, y+4, x+22, y+18], radius=3, outline=color, width=2)
        d.line([(x+12, y+18), (x+12, y+22)], fill=color, width=2)
        d.line([(x+7, y+22), (x+17, y+22)], fill=color, width=2)
    elif kind == "source":
        d.arc([x+3, y+2, x+21, y+23], 205, 335, fill=color, width=2)
        d.arc([x+7, y+7, x+17, y+18], 205, 335, fill=color, width=2)
        d.ellipse([x+10, y+17, x+14, y+21], fill=color)
    elif kind == "cal":
        for i in range(3):
            yy = y + 5 + i*7
            d.line([(x+2, yy), (x+22, yy)], fill=color, width=2)
            d.ellipse([x+7+i*4, yy-3, x+13+i*4, yy+3], fill=(4,7,11,255), outline=color, width=2)
    elif kind == "power":
        d.arc([x+5, y+1, x+19, y+16], 290, 70, fill=color, width=2)
        d.arc([x+5, y+1, x+19, y+16], 110, 250, fill=color, width=2)
        d.line([(x+12, y-1), (x+12, y+9)], fill=color, width=2)
        d.arc([x+2, y+8, x+22, y+24], 200, 340, fill=color, width=2)
    elif kind == "shield":
        d.polygon([(x+12, y+1), (x+22, y+6), (x+21, y+16), (x+12, y+24), (x+3, y+16), (x+2, y+6)],
                  outline=color, width=2)
        d.line([(x+7, y+12), (x+11, y+16), (x+17, y+9)], fill=color, width=2)
    elif kind == "maint":
        d.arc([x+3, y+4, x+21, y+22], 220, 40, fill=color, width=2)
        d.line([(x+14, y+13), (x+22, y+5)], fill=color, width=3)
        d.arc([x+7, y+9, x+15, y+17], 220, 40, fill=color, width=2)

def background():
    img = Image.new("RGBA", (W, H), BG)
    glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.ellipse([-300, 50, 1150, 1050], fill=(18, 78, 105, 50))
    gd.ellipse([1200, -300, 2200, 650], fill=(12, 92, 126, 42))
    glow = glow.filter(ImageFilter.GaussianBlur(130))
    img.alpha_composite(glow)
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
    icon_path = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                              "..", "..", "App", "res", "drawable", "ic_launcher.png"))
    try:
        ico = Image.open(icon_path).convert("RGBA").resize((62, 62), Image.LANCZOS)
        img.alpha_composite(ico, (22, 22))
    except Exception:
        d.rounded_rectangle([22, 22, 84, 84], radius=16, outline=CYAN, width=2)
    spaced(d, "PHONE HUD", 102, 30, 11, CYAN, 0.16)
    text(d, "设置", 102, 51, 24, WHITE)
    text(d, "3.5.37", 102, 84, 12, DIM, F_MONO)
    d.line([(22, 126), (226, 126)], fill=(25, 50, 64, 255), width=1)

    items = [("显示", "display"), ("数据源", "source"), ("校准", "cal"),
             ("启动与电源", "power"), ("权限", "shield"), ("日志", "maint"),
             ("维护", "maint")]
    for i, (label, kind) in enumerate(items):
        y = 142 + i * 58
        on = i == active
        if on:
            d.rounded_rectangle([14, y, 232, y+48], radius=12, fill=(10, 37, 47, 255), outline=(24, 78, 94, 255), width=1)
            d.rectangle([14, y+9, 18, y+39], fill=CYAN)
        ic = WHITE if on else MUTED
        icon(d, kind, 32, y+12, ic)
        text(d, label, 68, y+24, 17, WHITE if on else MUTED, CJK, "lm")
    d.line([(22, 744), (226, 744)], fill=(25, 50, 64, 255), width=1)
    button(d, 22, 764, 204, 44, "← 返回 HUD", color=CYAN)
    text(d, "PhoneHUD 3.5.37", 22, 830, 11, DIM, F_MONO)

def header(d, kicker, title, subtitle, status="HUD 运行中"):
    spaced(d, kicker, 280, 28, 11, CYAN, 0.2)
    text(d, title, 280, 44, 36, WHITE)
    text(d, subtitle, 280, 98, 17, MUTED)
    label = status
    w = int(text_width(d, label, 14) + 48)
    x = 1880 - w
    d.rounded_rectangle([x, 48, x+w, 84], radius=18, fill=(7, 30, 26, 255), outline=(0, 150, 95, 255), width=1)
    dot(d, x+18, 66, GREEN)
    text(d, label, x+32, 67, 14, GREEN, CJK, "lm")
    d.line([(280, 130), (1880, 130)], fill=(28, 58, 74, 255), width=1)

def page_display():
    img, d = background(); sidebar(img, d, 0)
    header(d, "PHONE HUD // DISPLAY", "显示", "镜像模式、调试显示与 HUD 预览")
    card(d, 280, 145, 820, 150, "镜像模式")
    text(d, "前挡风反射", 302, 200, 16, WHITE)
    text(d, "内容上下翻转，适合挡风玻璃反射显示。", 302, 230, 13, MUTED)
    switch(d, 1020, 205, False)
    card(d, 1120, 145, 760, 150, "调试显示")
    text(d, "显示红绿灯原始数据", 1142, 200, 16, WHITE)
    text(d, "在 HUD 上叠加红绿灯调试数据，日常建议关闭。", 1142, 230, 13, MUTED)
    switch(d, 1800, 205, False)
    card(d, 280, 315, 1600, 340, "HUD 预览")
    # mini HUD
    d.rounded_rectangle([310, 365, 1080, 600], radius=16, fill=(2, 5, 8, 255), outline=(24, 62, 78, 255), width=2)
    # lane guide
    d.line([(520, 570), (520, 500), (550, 470), (690, 470)], fill=CYAN, width=4)
    d.polygon([(690, 470), (675, 460), (675, 480)], fill=CYAN)
    d.line([(465, 570), (465, 535)], fill=(40, 90, 110, 255), width=2)
    d.line([(575, 570), (575, 535)], fill=(40, 90, 110, 255), width=2)
    text(d, "60", 340, 390, 34, WHITE, F_MONO)
    text(d, "km/h", 470, 412, 13, MUTED)
    text(d, "0", 760, 385, 88, WHITE, F_MONO)
    text(d, "km/h", 860, 462, 17, MUTED)
    # traffic light
    d.rounded_rectangle([925, 390, 1015, 510], radius=14, fill=(16, 8, 8, 255), outline=(90, 38, 38, 255), width=2)
    for i, c in enumerate([RED, AMBER, (30, 65, 42, 255)]):
        d.ellipse([945, 400+i*36, 995, 450+i*36], fill=c)
    text(d, "23s", 1018, 444, 25, RED, F_MONO)
    text(d, "HUD 预览示意", 310, 626, 12, DIM)
    # summary
    text(d, "当前数据源", 1120, 370, 14, DIM)
    text(d, "自动（WiFi + 蓝牙）", 1120, 398, 21, WHITE)
    text(d, "镜像模式", 1120, 450, 14, DIM)
    text(d, "关闭", 1120, 478, 19, MUTED)
    text(d, "调试显示", 1120, 520, 14, DIM)
    text(d, "关闭", 1120, 548, 19, MUTED)
    pill(d, 1120, 590, "设置立即生效", CYAN, h=28)
    card(d, 280, 675, 1600, 150, "说明")
    text(d, "镜像模式会翻转整个 HUD；红绿灯原始数据仅用于调试。", 302, 730, 14, MUTED)
    text(d, "显示设置保存后立即应用，不需要重启 HUD。", 302, 764, 14, MUTED)
    return img

def page_source():
    img, d = background(); sidebar(img, d, 1)
    header(d, "PHONE HUD // SOURCE", "数据源", "接入方式、导航来源与连接")
    card(d, 280, 145, 1050, 545, "接入方式")
    options = [
        ("自动（WiFi + 蓝牙）", "有 WiFi 用 WiFi，没有则走蓝牙", True),
        ("本机猴哥魔改高德", "直连本机 TCP 45231", False),
        ("演示数据", "无需高德，直接演示 HUD", False),
        ("车机版广播", "同机高德广播", False),
        ("蓝牙车机", "CarBridge 蓝牙 SPP", False),
        ("WiFi 车机", "CarBridge WiFi 19800", False),
        ("高德 LinkSDK", "原版高德 LinkSDK", False),
        ("不接入", "只显示等待/离线状态", False),
    ]
    for i, (name, desc, on) in enumerate(options):
        col = i % 2
        row = i // 2
        x = 302 + col * 510
        y = 190 + row * 110
        d.rounded_rectangle([x, y, x+490, y+96], radius=12,
                            fill=(8, 22, 30, 255),
                            outline=(38, 92, 108, 255) if on else (26, 52, 66, 255),
                            width=2 if on else 1)
        radio(d, x+18, y+22, on)
        text(d, name, x+52, y+18, 17, WHITE if on else MUTED)
        text(d, desc, x+52, y+50, 12, DIM)
    card(d, 1360, 145, 520, 250, "导航数据来源")
    navs = [("自动识别", "原版 / 魔改都接", True), ("高德原版", "标准 LinkSDK", False), ("猴哥魔改版高德", "TCP 45231", False)]
    for i, (name, desc, on) in enumerate(navs):
        y = 190 + i*58
        radio(d, 1384, y+8, on)
        text(d, name, 1418, y, 15, WHITE if on else MUTED)
        text(d, desc, 1418, y+24, 11, DIM)
    card(d, 1360, 415, 520, 275, "演示与连接")
    text(d, "无 GPS 时演示车速", 1382, 466, 14, WHITE)
    switch(d, 1810, 462, True)
    button(d, 1382, 510, 210, 40, "选择车机蓝牙")
    button(d, 1608, 510, 210, 40, "设置车机 WiFi")
    text(d, "蓝牙", 1382, 580, 13, DIM)
    text(d, "未配对", 1460, 580, 14, AMBER)
    text(d, "WiFi", 1382, 612, 13, DIM)
    text(d, "监听 19800", 1460, 612, 14, GREEN)
    card(d, 280, 710, 1050, 140, "自动模式")
    text(d, "自动模式会同时打开 WiFi 服务和蓝牙，有哪个数据就用哪个。", 302, 760, 14, MUTED)
    text(d, "手机开热点，HUD 监听 19800；CarBridge 里填手机 IP + 19800。", 302, 792, 14, DIM)
    return img

def page_calibration():
    img, d = background(); sidebar(img, d, 2)
    header(d, "PHONE HUD // CALIBRATION", "校准", "红绿灯读秒与 OBD 车速补偿")
    card(d, 280, 145, 760, 260, "红绿灯补偿")
    text(d, "调整 HUD 红绿灯读秒的提前或延后量。", 302, 198, 14, MUTED)
    text(d, "-3 s", 336, 238, 62, CYAN, F_MONO)
    button(d, 620, 252, 54, 48, "-", False)
    button(d, 688, 252, 54, 48, "+", False)
    text(d, "范围 -10 ～ +10 秒", 336, 330, 13, DIM)
    text(d, "只改变 HUD 显示，不改车机数据。", 336, 362, 13, DIM)
    card(d, 280, 425, 1600, 405, "OBD 车速补偿")
    text(d, "仅作用于 OBD 表显；边界值 30 / 60 / 90 / 120 归入前一档；平均油耗仍用原始车速。", 302, 470, 13, MUTED)
    ranges = [("10-30 km/h", "+2"), ("30-60 km/h", "+3"), ("60-90 km/h", "+4"), ("90-120 km/h", "+5"), ("120-150 km/h", "+6")]
    for i, (label, val) in enumerate(ranges):
        y = 510 + i * 60
        text(d, label, 302, y+8, 14, WHITE)
        # slider
        sx, sw = 620, 820
        d.line([(sx, y+18), (sx+sw, y+18)], fill=(32, 62, 78, 255), width=3)
        pos = sx + sw * (0.58 + (i-2)*0.07)
        pos = max(sx+10, min(sx+sw-10, pos))
        d.line([(sx, y+18), (pos, y+18)], fill=CYAN, width=3)
        d.ellipse([pos-10, y+8, pos+10, y+28], fill=CYAN)
        text(d, val, 1520, y+2, 25, CYAN, F_MONO)
        text(d, "km/h", 1624, y+12, 12, DIM)
    text(d, "校准值保存后立即应用，建议逐档小幅调整。", 302, 786, 13, DIM)
    return img

def page_power():
    img, d = background(); sidebar(img, d, 3)
    header(d, "PHONE HUD // POWER", "启动与电源", "开机启动、自动熄屏与设备权限")
    card(d, 280, 145, 760, 250, "开机自动启动 HUD")
    text(d, "开机后自动打开 HUD，适合固定放在车里的备用机。", 302, 198, 14, MUTED)
    text(d, "开机自启需要「显示在其他应用上层」权限。", 302, 230, 13, DIM)
    switch(d, 985, 200, True)
    pill(d, 302, 280, "已开启", GREEN, h=28)
    card(d, 1080, 145, 800, 250, "自动熄屏")
    text(d, "WiFi + 蓝牙都断开后自动熄屏。", 1102, 198, 14, MUTED)
    text(d, "需要授予设备管理员权限。", 1102, 230, 13, DIM)
    switch(d, 1800, 200, False)
    text(d, "断开后等待", 1102, 286, 13, DIM)
    d.rounded_rectangle([1220, 276, 1410, 316], radius=8, fill=(7, 16, 23, 255), outline=(40, 78, 96, 255), width=1)
    text(d, "60 秒", 1308, 296, 14, WHITE, CJK, "mm")
    card(d, 280, 425, 1600, 405, "启动流程")
    steps = [
        ("01", "开机", "系统开机后检查开机自启开关"),
        ("02", "权限检查", "检查后台弹出/悬浮窗权限"),
        ("03", "启动 HUD", "启动主界面并保持常亮"),
        ("04", "自动熄屏", "连接断开后按等待时间熄屏"),
    ]
    for i, (num, name, desc) in enumerate(steps):
        x = 310 + i * 390
        d.rounded_rectangle([x, 490, x+350, 700], radius=14, fill=CARD2, outline=(26, 62, 78, 255), width=1)
        text(d, num, x+18, 506, 14, CYAN, F_MONO)
        text(d, name, x+18, 540, 22, WHITE)
        text(d, desc, x+18, 590, 13, MUTED)
        if i < 3:
            d.line([(x+360, 595), (x+390, 595)], fill=CYAN, width=2)
            d.polygon([(x+390, 595), (x+378, 588), (x+378, 602)], fill=CYAN)
    text(d, "设备管理员：已授权    悬浮窗：已授权    维持 HUD 运行中。", 310, 760, 14, DIM)
    return img

def page_permissions():
    img, d = background(); sidebar(img, d, 4)
    header(d, "PHONE HUD // PERMISSIONS", "权限", "定位、蓝牙、悬浮窗、设备管理员与更新安装")
    card(d, 280, 145, 1600, 110)
    text(d, "权限状态", 302, 165, 18, WHITE)
    text(d, "4 / 5 已授权", 302, 202, 14, GREEN)
    pill(d, 1720, 178, "需要处理", AMBER, h=28)
    rows = [
        ("定位权限", "GPS 速度兜底 / 系统定位", "已授权", GREEN),
        ("蓝牙权限", "连接车机 HUD 蓝牙 SPP", "已授权", GREEN),
        ("后台弹出 / 悬浮窗", "开机自启 HUD 必需", "已授权", GREEN),
        ("设备管理员", "自动熄屏 / 锁定屏幕", "已授权", GREEN),
        ("安装未知应用", "从 CarBridge 接收 HUD 更新包", "未授权", AMBER),
    ]
    for i, (name, desc, state, col) in enumerate(rows):
        y = 280 + i * 92
        d.rounded_rectangle([280, y, 1880, y+78], radius=14, fill=CARD, outline=LINE, width=1)
        d.ellipse([304, y+23, 340, y+59], outline=col, width=2)
        dot(d, 322, y+41, col, 4)
        text(d, name, 356, y+16, 16, WHITE)
        text(d, desc, 356, y+44, 12, DIM)
        text(d, state, 1600, y+40, 14, col, CJK, "rm")
        button(d, 1690, y+20, 150, 38, "去设置", color=col)
    text(d, "开机自启依赖悬浮窗；自动熄屏依赖设备管理员；更新安装需要允许未知应用。", 280, 800, 13, DIM)
    return img

def page_log():
    img, d = background(); sidebar(img, d, 5)
    header(d, "PHONE HUD // LOG", "日志", "HUD 日志获取、文件夹与分享")
    card(d, 280, 145, 800, 250, "HUD 日志获取")
    text(d, "开启 HUD 日志获取", 302, 198, 16, WHITE)
    text(d, "勾选后选择日志文件夹，HUD 写入 PhoneHUD-*.log。", 302, 230, 13, MUTED)
    switch(d, 1020, 200, True)
    pill(d, 302, 280, "已开启", GREEN, h=28)
    button(d, 302, 330, 220, 40, "选择日志文件夹")
    card(d, 1100, 145, 780, 250, "日志分享")
    button(d, 1122, 205, 260, 44, "日志分享", primary=True)
    text(d, "点击后选择「进入日志文件夹」或「分享给桥接端」。", 1122, 278, 13, MUTED)
    text(d, "桥接端接收后保存到自己的日志目录。", 1122, 310, 12, DIM)
    card(d, 280, 425, 1600, 170, "崩溃 / 闪退日志")
    button(d, 302, 492, 280, 44, "查看 / 分享崩溃日志")
    text(d, "HUD 崩溃堆栈会写入日志，同时保留 crash.txt。", 616, 514, 13, MUTED, CJK, "lm")
    card(d, 280, 615, 1600, 220, "说明")
    text(d, "HUD 日志：PhoneHUD-<日期-时间>.log", 302, 666, 15, WHITE)
    text(d, "桥接端自身日志：CarBridge-<日期-时间>.log", 302, 704, 15, WHITE)
    text(d, "两边日志名称不同；桥接端收到 HUD 日志后按原文件名保存。", 302, 754, 13, DIM)
    return img

def page_maintenance():
    img, d = background(); sidebar(img, d, 5)
    header(d, "PHONE HUD // MAINTENANCE", "维护", "日志、导出、更新与诊断")
    card(d, 280, 145, 800, 260, "导出与调试")
    button(d, 302, 230, 310, 44, "导出车机广播采集")
    button(d, 302, 306, 310, 44, "下一个路口（调试）")
    text(d, "导出采集用于保存车机广播原始数据。", 302, 372, 12, DIM)
    card(d, 1100, 145, 780, 260, "HUD 更新")
    text(d, "由 CarBridge 通过 WiFi 推送 HUD 更新包。", 1122, 198, 14, MUTED)
    text(d, "接收端口 19802", 1122, 230, 18, WHITE)
    text(d, "校验 SHA-256、包名、签名、版本后，HUD 弹窗选择是否更新。", 1122, 270, 12, DIM)
    pill(d, 1122, 326, "允许安装未知应用：未授权", AMBER, h=28)
    card(d, 280, 435, 1600, 205, "诊断")
    text(d, "最近帧", 302, 480, 13, DIM)
    text(d, "ICON=0  NEW_ICON=0  NEXT=--  LIMIT=--", 302, 510, 15, WHITE, F_MONO)
    text(d, "LANE_N=0", 302, 555, 14, MUTED, F_MONO)
    text(d, "LIGHT_N=0  LIGHT_DATA=--", 930, 555, 14, MUTED, F_MONO)
    card(d, 280, 660, 1600, 150, "关于")
    text(d, "PhoneHUD 3.5.37", 302, 704, 23, CYAN, F_MONO)
    text(d, "HUD 设置 · 横屏 20:9 · 六类分页", 302, 748, 13, MUTED)
    text(d, "设置修改会立即保存；需要重启的项目会在页面内提示。", 1150, 712, 13, DIM)
    return img

def main():
    pages = [
        ("显示", page_display(), "hud-settings-display.png"),
        ("数据源", page_source(), "hud-settings-source.png"),
        ("校准", page_calibration(), "hud-settings-calibration.png"),
        ("启动与电源", page_power(), "hud-settings-power.png"),
        ("权限", page_permissions(), "hud-settings-permissions.png"),
        ("日志", page_log(), "hud-settings-log.png"),
        ("维护", page_maintenance(), "hud-settings-maintenance.png"),
    ]
    for title, img, name in pages:
        img.save(os.path.join(OUT, name))
        print("saved", name)
    sheet = Image.new("RGB", (1920, 1728), (4, 7, 11))
    sd = ImageDraw.Draw(sheet)
    for i, (title, img, name) in enumerate(pages):
        x = (i % 2) * 960
        y = (i // 2) * 432
        thumb = img.convert("RGB").resize((960, 432), Image.LANCZOS)
        sheet.paste(thumb, (x, y))
        sd.rectangle([x, y, x+959, y+431], outline=(20, 48, 62), width=1)
        sd.rounded_rectangle([x+16, y+14, x+162, y+50], radius=8, fill=(4, 7, 11, 230), outline=(58, 226, 255, 160), width=1)
        sd.text((x+89, y+32), title, font=font(CJK, 16), fill=(236, 246, 255), anchor="mm")
    sheet.save(os.path.join(OUT, "hud-settings-overview.png"))
    print("saved hud-settings-overview.png")

if __name__ == "__main__":
    main()
