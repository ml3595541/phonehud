#!/usr/bin/env python3
"""PhoneHUD 3.5.33 all-elements demo video.

30 秒，15 fps：
  每 5 秒切换一次 里程/用时 与 胎压/剩余油量；
  前 10 秒无红绿灯，10-15 红，15-20 绿，20-25 黄，25-30 绿；
  20-30 秒叠加摄像头提示；
  全程使用当前 3.5.33 的 RPM、设置按钮、小号路况条和右下信息行。
"""
import math
import os
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render_3530 as R
import render_chassis_preview as P

W, H = 2400, 1080
FPS = 15
DURATION = 30
TOTAL = FPS * DURATION
OUT = "PhoneHUD-3.5.33-demo.mp4"


def frame_at(t):
    seg = int(t // 5)
    show_time = (seg % 2) == 1
    R.draw_trip_and_tires = P.original_trip if show_time else P.draw_tire_trip

    # 车速/RPM 做轻微连续变化，避免画面完全静止
    phase = t * 0.55
    speed = int(round(72 + 5 * math.sin(phase)))
    rpm = int(round(1850 + 300 * math.sin(phase + 0.5)))

    light = None
    if seg == 2:
        light = ("red", max(0, 32 - int(t - 10)), "直行")
    elif seg == 3:
        light = ("green", max(0, 15 - int(t - 15)), "直行")
    elif seg == 4:
        light = ("amber", max(0, 4 - int(t - 20)), "直行")
    elif seg == 5:
        light = ("green", max(0, 10 - int(t - 25)), "直行")

    camera = None
    if seg >= 4:
        camera = (60, max(20, int(120 - (t - 20) * 3)), True)

    return R.build(speed=speed, rpm=rpm, clock="18:45",
                   show_time=show_time, light=light, camera=camera)


def main():
    cmd = [
        "ffmpeg", "-y", "-loglevel", "error",
        "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}",
        "-r", str(FPS), "-i", "-", "-an",
        "-c:v", "libx264", "-preset", "medium", "-crf", "19",
        "-pix_fmt", "yuv420p", "-movflags", "+faststart", OUT,
    ]
    proc = subprocess.Popen(cmd, stdin=subprocess.PIPE)
    try:
        for i in range(TOTAL):
            t = i / FPS
            img = frame_at(t)
            if i == 0:
                # README / 视频封面，使用当前状态
                img.save("PhoneHUD-3.5.33-demo-poster.png")
            proc.stdin.write(img.tobytes())
            if i % 75 == 0:
                print(f"{i}/{TOTAL} t={t:.1f}s seg={int(t // 5)}", flush=True)
    finally:
        if proc.stdin:
            proc.stdin.close()
    rc = proc.wait()
    if rc != 0:
        raise SystemExit(f"ffmpeg failed: {rc}")
    print("done", OUT)


if __name__ == "__main__":
    main()
