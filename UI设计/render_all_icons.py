#!/usr/bin/env python3
import os, sys
from PIL import Image, ImageDraw, ImageFont

W,H=2400,1800
BG=(4,7,11,255); CYAN=(58,226,255,255); WHITE=(236,246,255,255)
MUTED=(110,135,150,255); DIM=(48,80,96,255)
CN_FONT='/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf'
LATIN_FONT='/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf'
font_paths=[CN_FONT]
def font(sz, path=None):
    p = path or CN_FONT
    if os.path.exists(p):
        return ImageFont.truetype(p,sz)
    return ImageFont.load_default()

def text(d, s, x, y, sz, fill):
    cx=x
    for ch in s:
        f=font(sz, CN_FONT if ord(ch)>127 else LATIN_FONT)
        d.text((cx,y),ch,font=f,fill=fill)
        cx += d.textlength(ch,font=f)

def head(d, tip, base_c, half, color):
    # triangle pointing in tip direction; base_c is center of base
    if tip[0] != base_c[0]:
        # horizontal
        side = 1 if tip[0] > base_c[0] else -1
        d.polygon([tip, (base_c[0], base_c[1]-half), (base_c[0], base_c[1]+half)], fill=color)
    else:
        side = 1 if tip[1] > base_c[1] else -1
        d.polygon([tip, (base_c[0]-half, base_c[1]), (base_c[0]+half, base_c[1])], fill=color)

def draw_icon(d, kind, cx, cy, width=78, length=300, color=CYAN):
    half=length/2; stroke=max(10,int(width*0.60)); hl=length*0.44; hh=hl*0.46630766
    if kind=='straight':
        d.line([(cx,cy+half),(cx,cy-half+hl)],fill=color,width=stroke)
        d.polygon([(cx,cy-half),(cx-hh,cy-half+hl),(cx+hh,cy-half+hl)],fill=color)
    elif kind in ('left','right'):
        side=-1 if kind=='left' else 1
        sx=cx-side*width*.55; top=cy-length*.24; arm=cx+side*width*1.15; head_len=width*2.20; head_half=head_len*0.46630766
        d.line([(sx,cy+half),(sx,top),(arm,top)],fill=color,width=stroke,joint='curve')
        d.polygon([(arm+side*head_len,top),(arm,top-head_half),(arm,top+head_half)],fill=color)
    elif kind in ('uturn_left','uturn_right'):
        side=-1 if kind=='uturn_left' else 1
        rx=cx-side*width*.85; lx=cx+side*width*.85; top=cy-half*.82; bottom=cy+half*.72
        # draw U path as lines/quadratics approximated
        pts=[]
        for i in range(21):
            t=i/20
            # right side up
            if t<0.25: x,y=rx,bottom+(top-bottom)*(t/0.25)
            elif t<0.5:
                u=(t-0.25)/0.25; x=rx+(cx-rx)*u; y=top
            elif t<0.75:
                u=(t-0.5)/0.25; x=cx+(lx-cx)*u; y=top
            else:
                u=(t-0.75)/0.25; x=lx; y=top+(cy+half*.12-top)*u
            pts.append((x,y))
        d.line(pts,fill=color,width=stroke,joint='curve')
        d.polygon([(lx,cy+half*.12+hl),(lx-hh,cy+half*.12),(lx+hh,cy+half*.12)],fill=color)
    elif kind=='unlined':
        d.line([(cx-width*.75,cy-half),(cx-width*.75,cy+half)],fill=(58,226,255,110),width=2)
        d.line([(cx+width*.75,cy-half),(cx+width*.75,cy+half)],fill=(58,226,255,110),width=2)
        for j,ch in enumerate('未划线'):
            f=font(19,CN_FONT)
            d.text((cx,cy-22+j*22),ch,font=f,fill=(160,210,225),anchor='mm')
    else:
        # combined: straight plus branches
        has_straight='straight' in kind
        dirs=[]
        if 'left' in kind: dirs.append(-1)
        if 'right' in kind: dirs.append(1)
        branchY=cy+length*.18; arm=width*1.60
        if has_straight:
            d.line([(cx,cy+half),(cx,cy-half+hl)],fill=color,width=stroke)
            d.polygon([(cx,cy-half),(cx-hh,cy-half+hl),(cx+hh,cy-half+hl)],fill=color)
        else:
            d.line([(cx,cy+half),(cx,branchY)],fill=color,width=stroke)
        branch_head_half = width*2.20*0.46630766
        for side in dirs:
            d.line([(cx,branchY),(cx+side*arm,branchY)],fill=color,width=stroke,joint='curve')
            d.polygon([(cx+side*(arm+width*2.20),branchY),(cx+side*arm,branchY-branch_head_half),(cx+side*arm,branchY+branch_head_half)],fill=color)

def main():
    img=Image.new('RGBA',(W,H),BG); d=ImageDraw.Draw(img)
    for x in range(0,W,120): d.line([(x,0),(x,H)],fill=(90,160,190,10))
    for y in range(0,H,120): d.line([(0,y),(W,y)],fill=(90,160,190,10))
    text(d,'PhoneHUD  车道箭头图标总览',70,55,46,WHITE)
    text(d,'2.1.22 - 50度三角 / 线宽加粗 / 组合箭头单图标',70,115,24,(110,180,205))
    items=[
        ('straight','直行'),('left','左转'),('right','右转'),
        ('uturn_left','左掉头'),('uturn_right','右掉头'),
        ('straight_left','直行+左转'),('straight_right','直行+右转'),
        ('left_right','左转+右转'),('straight_left_right','直行+左转+右转'),
        ('unlined','未划线'),
    ]
    cell_w=440; cell_h=430; x0=90; y0=190
    for i,(kind,label) in enumerate(items):
        col=i%5; row=i//5
        x=x0+col*cell_w; y=y0+row*cell_h
        d.rounded_rectangle([x,y,x+cell_w-24,y+cell_h-26],radius=18,fill=(7,16,24,255),outline=(40,110,135,160),width=2)
        draw_icon(d,kind,x+cell_w//2-12,y+150,width=46,length=215)
        text(d,label,x+24,y+cell_h-88,25,WHITE)
    # launcher icons
    y=y0+2*cell_h+20
    text(d,'应用图标',90,y,30,WHITE)
    paths=[('手机端 HUD','/vol1/1000/Ai文件夹/手机HUD软件/App/res/drawable/ic_launcher.png'),
           ('车机桥接插件','/vol1/1000/Ai文件夹/手机HUD软件/CarBridge/res/mipmap-xxxhdpi/ic_launcher.png')]
    for i,(label,p) in enumerate(paths):
        x=110+i*360
        try:
            ic=Image.open(p).convert('RGBA'); ic.thumbnail((170,170),Image.LANCZOS)
            img.alpha_composite(ic,(x+(180-ic.width)//2,y+55+(180-ic.height)//2))
        except Exception as e:
            d.text((x+20,y+120),'missing',font=font(20),fill=MUTED)
        text(d,label,x,y+255,23,WHITE)
    text(d,'图标类型：直行 / 左转 / 右转 / 左右掉头 / 直行+转向 / 左+右 / 三向 / 未划线',90,H-80,22,(120,150,170))
    img.convert('RGB').save('lane-icons-all.png')
    print('saved')

if __name__=='__main__': main()
