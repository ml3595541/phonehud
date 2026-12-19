#!/usr/bin/env python3
import sys
sys.path.insert(0, '.')
import render_3530 as R
from PIL import Image, ImageDraw

# 简易纵置底盘：前轴在上，后轴在下，中央车身/传动轴。
def draw_chassis(d, x, values):
    # 竖版：数字进一步放大到 38px，左右内收，结构保持居中连接。
    tire_pos = [(x + 152, 850), (x + 278, 850), (x + 152, 970), (x + 278, 970)]
    for (tx, ty), (txt, bar) in zip(tire_pos, values):
        d.rounded_rectangle([tx, ty, tx + 36, ty + 70], radius=9,
                            fill=R.tire_color(bar), outline=(8, 16, 22, 220), width=2)
        for yy in range(int(ty + 11), int(ty + 61), 8):
            d.line([(tx + 7, yy), (tx + 29, yy)], fill=(8, 16, 22, 80), width=1)

    # 前后轴
    d.line([(x + 188, 885), (x + 278, 885)], fill=(49, 90, 110, 235), width=8)
    d.line([(x + 188, 1005), (x + 278, 1005)], fill=(49, 90, 110, 235), width=8)

    # 中央车身、传动轴、后差速器
    d.rounded_rectangle([x + 211, 860, x + 255, 920], radius=10,
                        fill=(15, 29, 39, 255), outline=(62, 112, 136, 230), width=3)
    d.line([(x + 233, 920), (x + 233, 1005)], fill=(49, 90, 110, 235), width=6)
    d.ellipse([x + 217, 989, x + 249, 1021], fill=(20, 38, 50, 255),
              outline=(49, 90, 110, 235), width=3)

    # 大号数字胶囊：左右外侧
    label_pos = [(x + 30, 861), (x + 336, 861), (x + 30, 981), (x + 336, 981)]
    for (lx, ly), (txt, bar) in zip(label_pos, values):
        color = R.tire_color(bar)
        d.rounded_rectangle([lx, ly, lx + 100, ly + 48], radius=12,
                            fill=(7, 14, 20, 245), outline=color, width=2)
        d.text((lx + 50, ly + 24), txt, font=R.fnt(R.F_MONO, 38),
               fill=R.WHITE, anchor="mm")


CHASSIS_VALUES = [("2.80", 2.80), ("2.54", 2.54), ("2.45", 2.45), ("2.48", 2.48)]


def draw_tire_trip(d, show_time=False):
    # 与当前 HUD 3.5.33 的“里程 + 胎压”状态一致
    R.spaced(d, "里程", 320, 905, 76, R.WHITE, anchor="ls", tracking=0.09)
    fv = R.fnt(R.F_MONO, 100)
    d.text((320, 1010), "5.2", font=fv, fill=R.WHITE, anchor="ls")
    d.text((320 + d.textlength("5.2", font=fv) + 14, 1008), "km",
           font=R.fnt(R.F_REG, 46), fill=R.WHITE, anchor="ls")
    draw_chassis(d, 610, CHASSIS_VALUES)


def render_state(show_time):
    if show_time:
        R.draw_trip_and_tires = original_trip
    else:
        R.draw_trip_and_tires = draw_tire_trip
    return R.build(clock="18:45", show_time=show_time)


original_trip = R.draw_trip_and_tires

if __name__ == "__main__":

    # 两个轮换状态
    render_state(False).save("preview-hud-3.5.33-final-mileage-tire.png")
    render_state(True).save("preview-hud-3.5.33-final-time-fuel.png")

    # 胎压细节 / 颜色测试
    img = render_state(False)
    img.crop((600, 810, 1080, 1080)).resize((1440, 810), Image.LANCZOS).save(
        "preview-hud-3.5.33-final-tire-closeup.png")
    CHASSIS_VALUES = [("2.80", 2.80), ("2.10", 2.10), ("1.90", 1.90), ("2.90", 2.90)]
    img = render_state(False)
    img.save("preview-hud-3.5.33-final-tire-colors.png")
    img.crop((600, 810, 1080, 1080)).resize((1440, 810), Image.LANCZOS).save(
        "preview-hud-3.5.33-final-tire-colors-closeup.png")
    print("ok")
