#!/usr/bin/env python3
"""Lane-guidance HUD concept."""
import os, sys
for _cand in ("../pyenv", "/vol1/@appshare/fn-deepseek-harness/okcar编译/pyenv"):
    if os.path.isdir(_cand):
        sys.path.insert(0, _cand)
        break
from PIL import Image, ImageDraw, ImageFilter
import render as R


def lane_arrow(d, cx, cy, kind, color=(58,226,255,255), width=95, length=540):
    half = length/2
    head_len = length*0.22
    head_half = width*0.72
    stroke = max(11, width*0.30)
    if kind == "left":
        shaft_x = cx + width*0.55
        top_y = cy - length*0.24
        arm_x = cx - width*1.15
        head_len = width*0.82
        d.line([(shaft_x, cy+half), (shaft_x, top_y), (arm_x, top_y)], fill=color, width=int(stroke), joint="curve")
        d.polygon([(arm_x-head_len, top_y), (arm_x, top_y-head_half),
                   (arm_x, top_y+head_half)], fill=color)
    elif kind == "right":
        shaft_x = cx - width*0.55
        top_y = cy - length*0.24
        arm_x = cx + width*1.15
        head_len = width*0.82
        d.line([(shaft_x, cy+half), (shaft_x, top_y), (arm_x, top_y)], fill=color, width=int(stroke), joint="curve")
        d.polygon([(arm_x+head_len, top_y), (arm_x, top_y-head_half),
                   (arm_x, top_y+head_half)], fill=color)
    else:
        d.line([(cx, cy+half), (cx, cy-half+head_len)], fill=color, width=int(stroke))
        d.polygon([(cx, cy-half), (cx-head_half, cy-half+head_len),
                   (cx+head_half, cy-half+head_len)], fill=color)


def build():
    img = Image.new("RGBA", (R.W, R.H), R.BG + (255,))
    R.radial(img, (620, 540), 820, (26, 84, 110), 46)
    R.radial(img, (1700, 300), 720, (18, 96, 130), 40)
    grid = Image.new("RGBA", (R.W, R.H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(grid)
    for x in range(0, R.W, 120): gd.line([(x,0),(x,R.H)], fill=(90,160,190,6))
    for y in range(0, R.H, 120): gd.line([(0,y),(R.W,y)], fill=(90,160,190,6))
    img.alpha_composite(grid)
    d = ImageDraw.Draw(img)

    # top
    d.regular_polygon((82,72,14), 6, rotation=30, outline=R.CYAN+(190,), width=2)
    d.regular_polygon((82,72,4), 6, rotation=30, fill=R.CYAN+(230,))
    R.spaced(d,"NIGHT HUD",112,72,23,(255,255,255,220),tracking=0.24)
    R.spaced(d,"BT",292,72,18,(255,255,255,220),tracking=0.22)
    d.text((1200,94),"11:35",font=R.fnt(R.F_MONO,66),fill=(226,240,250),anchor="ms")
    R.spaced(d,"GPS",2038,72,21,(255,255,255,210),tracking=0.2)
    d.text((2106,72),"12/9",font=R.fnt(R.F_MONO,25),fill=(255,255,255,225),anchor="lm")
    d.rounded_rectangle([2274,58,2330,86],radius=6,outline=(104,124,142,190),width=2)
    d.rounded_rectangle([2277,61,2317,83],radius=3,fill=(110,214,186,200))
    d.rectangle([2332,67,2337,77],fill=(104,124,142,190))

    # speed
    d.rectangle([64,146,70,184],fill=R.CYAN+(230,))
    R.mixed(d,"车速",92,164,32,32,(255,255,255,235))
    R.spaced(d,"SPEED",166,164,21,(255,255,255,210),tracking=0.26)
    # settings chip
    d.rounded_rectangle([270,146,402,184],radius=10,fill=(11,22,32,220),outline=R.CYAN+(170,),width=2)
    R.mixed(d,"设置",336,165,21,21,R.CYAN,anchor="mm")
    f=R.fnt(R.F_BOLD,560)
    R.soft_text(img,(64,690),"72",f,R.WHITE,glow_color=R.CYAN,radius=34,glow_alpha=55)
    d.text((64+d.textlength("72",font=f)+22,688),"km/h",font=R.fnt(R.F_REG,46),fill=(255,255,255,225),anchor="ls")
    # flow scale
    d.rounded_rectangle([67,746,973,772],radius=11,fill=(26,58,74,120))
    d.rounded_rectangle([70,750,970,768],radius=9,fill=(15,166,200,255))
    d.rounded_rectangle([70,750,720,768],radius=9,fill=(26,196,224,255))
    # limit
    d.ellipse([86,848,250,1012],fill=(10,14,20,255),outline=R.RED+(230,),width=12)
    d.text((168,932),"80",font=R.fnt(R.F_BOLD,62),fill=R.WHITE,anchor="mm")
    R.mixed(d,"限速",168,1048,22,22,(255,255,255,215),anchor="mm")
    R.spaced(d,"里程",320,860,38,(255,255,255,225),tracking=0.22)
    d.text((320,1010),"5.2",font=R.fnt(R.F_MONO,100),fill=R.WHITE,anchor="ls")
    d.text((320+d.textlength("5.2",font=R.fnt(R.F_MONO,100))+14,1008),"km",font=R.fnt(R.F_REG,46),fill=(255,255,255,225),anchor="ls")
    R.spaced(d,"用时",660,860,38,(255,255,255,225),tracking=0.22)
    d.text((660,1010),"02:21",font=R.fnt(R.F_MONO,100),fill=R.WHITE,anchor="ls")

    # two lanes: straight + combined straight-right
    y = 452
    width, length = 96, 560
    centers = [1300, 1950]
    # straight
    lane_arrow(d, centers[0], y, "straight", (58,226,255,255), width, length)
    # combined straight + right: one glyph, branch lower, longer connector
    cx = centers[1]
    half = length/2
    head_len = length*0.44
    head_half = width*1.44
    stroke = max(20, width*0.60)
    branch_y = y + length*0.02
    arm = width*2.20
    d.line([(cx, y+half), (cx, y-half+head_len)], fill=(58,226,255,255), width=int(stroke))
    d.polygon([(cx, y-half), (cx-head_half, y-half+head_len),
               (cx+head_half, y-half+head_len)], fill=(58,226,255,255))
    d.line([(cx, branch_y), (cx+arm, branch_y)], fill=(58,226,255,255), width=int(stroke), joint="curve")
    d.polygon([(cx+arm+width*1.64, branch_y), (cx+arm, branch_y-head_half),
               (cx+arm, branch_y+head_half)], fill=(58,226,255,255))

    # compact instruction row: lower, same size
    y=850
    x=1110
    f=48
    R.mixed(d,"前方",x,y,f,f,(255,255,255,235)); x+=R.mixed_width(d,"前方",f,f)+10
    R.mixed(d,"1.0",x,y,f,f,R.WHITE); x+=R.mixed_width(d,"1.0",f,f)+8
    R.mixed(d,"km",x,y,f,f,(255,255,255,235)); x+=R.mixed_width(d,"km",f,f)+24
    R.mixed(d,"直行",x,y,f,f,R.WHITE); x+=R.mixed_width(d,"直行",f,f)+18
    R.mixed(d,"贵遵高速",x,y,f,f,R.CYAN)

    # traffic bar
    R.mixed(d,"前方路况",1100,950,20,20,(255,255,255,235))
    d.rounded_rectangle([1100,966,2352,1006],radius=8,fill=(15,21,29,255))
    vals=[3.1,1.4,0.7]; cols=[R.GREEN,R.AMBER,R.RED]; total=sum(vals); xx=1100
    for v,c in zip(vals,cols):
        w=(1252)*v/total
        d.rounded_rectangle([xx,966,xx+w,1006],radius=5,fill=c+(235,))
        xx+=w

    R.corner_brackets(img)
    R.vignette(img)
    return img.convert("RGB")


if __name__ == "__main__":
    build().save("preview-lane-guidance-v11.png")
    print("ok")
