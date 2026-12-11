#!/usr/bin/env python3
from PIL import Image, ImageDraw, ImageFont
import os
W,H=1800,620
BG=(4,7,11,255); CYAN=(58,226,255,255); WHITE=(236,246,255,255)
CN='/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf'
LAT='/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf'
def font(sz,path=CN): return ImageFont.truetype(path,sz) if os.path.exists(path) else ImageFont.load_default()
def mixed_text(d,s,x,y,sz,fill):
    cx=x
    for ch in s:
        f=font(sz,CN if ord(ch)>127 else LAT)
        d.text((cx,y),ch,font=f,fill=fill); cx+=d.textlength(ch,font=f)
def draw_special(d,label,cx,cy,h=410,width=120):
    for dx in (-width,width):
        y=cy-h/2
        while y<cy+h/2:
            d.line([(cx+dx,y),(cx+dx,min(y+24,cy+h/2))],fill=(58,226,255,110),width=3)
            y+=42
    sz=54; step=sz*1.16
    start=cy-(len(label)-1)*step/2
    for i,ch in enumerate(label):
        f=font(sz,CN if ord(ch)>127 else LAT)
        d.text((cx,start+i*step),ch,font=f,fill=(160,210,225),anchor='mm')
def main():
    img=Image.new('RGBA',(W,H),BG); d=ImageDraw.Draw(img)
    for x in range(0,W,100): d.line([(x,0),(x,H)],fill=(90,160,190,10))
    for y in range(0,H,100): d.line([(0,y),(W,y)],fill=(90,160,190,10))
    mixed_text(d,'高德特殊车道图标',60,40,42,WHITE)
    mixed_text(d,'2.1.21 - 62 可变 / 71 ETC / 85 潮汐 / 88 专用 / 89 未划线',60,96,22,(110,180,205))
    items=[('可变','62 可变车道'),('ETC','71 ETC车道'),('潮汐','85 潮汐车道'),('专用','88 专用车道'),('未划线','89 未划线')]
    cw=340
    for i,(label,desc) in enumerate(items):
        x=80+i*cw
        d.rounded_rectangle([x,180,x+cw-24,540],radius=18,fill=(7,16,24,255),outline=(40,110,135,160),width=2)
        draw_special(d,label,x+cw//2-12,360)
        mixed_text(d,desc,x+24,570,22,WHITE)
    img.convert('RGB').save('lane-special-icons.png')
if __name__=='__main__': main()
