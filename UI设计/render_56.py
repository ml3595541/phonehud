#!/usr/bin/env python3
from PIL import Image, ImageDraw, ImageFont
W,H=1200,760
BG=(4,7,11,255); CYAN=(58,226,255,255); WHITE=(236,246,255,255)
CN='/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf'
LAT='/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf'
def font(sz,path=CN): return ImageFont.truetype(path,sz)
def text(d,s,x,y,sz,fill):
    cx=x
    for ch in s:
        f=font(sz,CN if ord(ch)>127 else LAT)
        d.text((cx,y),ch,font=f,fill=fill); cx+=d.textlength(ch,font=f)
def head(d,tip,bc,half,color):
    d.polygon([tip,(bc[0]-half,bc[1]),(bc[0]+half,bc[1])],fill=color)
img=Image.new('RGBA',(W,H),BG); d=ImageDraw.Draw(img)
for x in range(0,W,100): d.line([(x,0),(x,H)],fill=(90,160,190,10))
for y in range(0,H,100): d.line([(0,y),(W,y)],fill=(90,160,190,10))
text(d,'56  直行 + 左转 + 掉头',60,50,38,WHITE)
text(d,'单一组合图标 - 50度/65度/65度三角',60,100,22,(110,180,205))
cx,cy,width,length=500,420,90,480
half=length/2; stroke=max(20,int(width*0.60)); hl=length*.44; hh=hl*.46630766
# main straight
d.line([(cx,cy+half),(cx,cy-half+hl)],fill=CYAN,width=stroke)
d.polygon([(cx,cy-half),(cx-hh,cy-half+hl),(cx+hh,cy-half+hl)],fill=CYAN)
# left branch
branchY=cy-length*.10
arm=width*1.15
d.line([(cx,branchY),(cx-arm,branchY)],fill=CYAN,width=stroke,joint='curve')
d.polygon([(cx-arm-hl,branchY),(cx-arm,branchY-hh),(cx-arm,branchY+hh)],fill=CYAN)
# U-turn branch lower
uY=branchY+length*.30
hookX=cx-arm
# simple U: from shaft to hook, down, head down
d.line([(cx,uY),(hookX,uY),(hookX,uY+length*.12)],fill=CYAN,width=stroke,joint='curve')
d.polygon([(hookX,uY+length*.12+hl),(hookX-hh,uY+length*.12),(hookX+hh,uY+length*.12)],fill=CYAN)
# labels
text(d,'直行',cx-30,cy+half+30,24,WHITE)
text(d,'左转分叉',850,branchY-15,24,(150,210,225))
text(d,'掉头分叉',850,uY+20,24,(150,210,225))
d.line([(820,branchY),(cx-arm-20,branchY)],fill=(90,160,190,150),width=2)
d.line([(820,uY+10),(cx-arm-20,uY+10)],fill=(90,160,190,150),width=2)
img.convert('RGB').save('lane-56-preview.png')
