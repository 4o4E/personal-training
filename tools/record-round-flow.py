#!/usr/bin/env python3
"""在独立 Android 应用标识中录制真实设备的计划、训练和编辑流程。"""
import argparse
import os
import json
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import threading
import time
import uuid
from datetime import datetime

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "top.e404.training.e2e"
TEST_PACKAGE = PACKAGE + ".test"
ACTIVITY = PACKAGE + "/top.e404.training.MainActivity"
TEST = "top.e404.training.RoundFlowDeviceTest"


def run(args, *, capture=False, check=True, env=None, cwd=ROOT):
    print("+", " ".join(map(str, args)), flush=True)
    return subprocess.run(args, cwd=cwd, env=env, check=check, text=True,
                          encoding="utf-8", errors="replace",
                          stdout=subprocess.PIPE if capture else None,
                          stderr=subprocess.STDOUT if capture else None)


def ass_time(seconds):
    centiseconds = max(0, round(seconds * 100))
    hours, centiseconds = divmod(centiseconds, 360000)
    minutes, centiseconds = divmod(centiseconds, 6000)
    seconds, centiseconds = divmod(centiseconds, 100)
    return f"{hours}:{minutes:02}:{seconds:02}.{centiseconds:02}"


def write_annotations(path, width, height, duration, events, physical_size):
    bar = 200
    header = f"""[Script Info]
ScriptType: v4.00+
PlayResX: {width}
PlayResY: {height + bar}
WrapStyle: 0

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Caption,Microsoft YaHei,36,&H00FFFFFF,&H000000FF,&H00101010,&H80000000,-1,0,0,0,100,100,0,0,1,1,0,2,30,30,72,1
Style: Touch,Arial,20,&H4000E6FF,&H000000FF,&H000040A0,&H00000000,0,0,0,0,100,100,0,0,1,3,0,7,0,0,0,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
"""
    if not events:
        raise RuntimeError("未取得操作时间与坐标，不能生成带点击标记的视频")
    lines = [header]
    captions = [(0.0, "首次进入独立验证应用")] + [(event[0], event[3]) for event in events]
    for i, (start, text) in enumerate(captions):
        end = captions[i + 1][0] if i + 1 < len(captions) else duration
        if end > start:
            text = text.replace("\\", "＼").replace("{", "（").replace("}", "）")
            lines.append(f"Dialogue: 0,{ass_time(start)},{ass_time(end)},Caption,,0,0,0,,{text}\n")
    physical_width, physical_height = physical_size
    for start, x, y, _ in events:
        if not (0 <= x <= physical_width and 0 <= y <= physical_height):
            raise RuntimeError(f"点击坐标超出屏幕：{x}, {y}")
        px = round(x * width / physical_width) - 20
        py = round(y * height / physical_height) - 20
        shape = r"m 20 0 b 31 0 40 9 40 20 b 40 31 31 40 20 40 b 9 40 0 31 0 20 b 0 9 9 0 20 0"
        lines.append(f"Dialogue: 1,{ass_time(start)},{ass_time(min(start + 0.7, duration))},Touch,,0,0,0,,"
                     + r"{\an7\pos(" + f"{px},{py}" + r")\p1}" + shape + r"{\p0}" + "\n")
    path.write_text("".join(lines), encoding="utf-8")
    return bar


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, help="输出 MP4 路径；默认保存在 .workspace/tmp")
    parser.add_argument("--serial", help="ADB 设备序列号")
    parser.add_argument("--java-home", type=Path, help="JDK 21 路径")
    parser.add_argument("--reset-e2e", action="store_true", help="删除之前由本脚本创建的独立验证应用及其测试数据")
    parser.add_argument("--remove-after", action="store_true", help="结束时删除独立验证应用及其测试数据")
    args = parser.parse_args()
    for binary in ("adb", "scrcpy", "ffmpeg", "ffprobe"):
        if not shutil.which(binary):
            raise RuntimeError(f"找不到 {binary}，请先安装并加入 PATH")
    output = (args.output or ROOT / ".workspace" / "tmp" / f"round-flow-{datetime.now():%Y%m%d-%H%M%S}.mp4").resolve()
    if output.suffix.lower() != ".mp4":
        raise ValueError("输出文件必须是 .mp4")
    raw = output.with_suffix(".recording.mkv")
    if output.exists() or raw.exists():
        raise FileExistsError("输出文件已存在，不会覆盖")
    output.parent.mkdir(parents=True, exist_ok=True)
    adb = ["adb"] + (["-s", args.serial] if args.serial else [])
    serial = run(adb + ["get-serialno"], capture=True).stdout.strip()
    if not serial or serial == "unknown":
        raise RuntimeError("没有可用的 ADB 设备")
    adb = ["adb", "-s", serial]
    sizes = re.findall(r"(\d+)x(\d+)", run(adb + ["shell", "wm", "size"], capture=True).stdout)
    if not sizes:
        raise RuntimeError("无法读取设备屏幕尺寸")
    physical_size = tuple(map(int, sizes[-1]))
    session = uuid.uuid4().hex
    for package in (PACKAGE, TEST_PACKAGE):
        installed = run(adb + ["shell", "pm", "list", "packages", package], capture=True).stdout.splitlines()
        if f"package:{package}" in installed:
            if not args.reset_e2e:
                raise RuntimeError(f"{package} 已存在；如确认丢弃其独立测试数据，请使用 --reset-e2e")
            run(adb + ["uninstall", package])
    env = os.environ.copy()
    java_home = args.java_home or Path(env.get("JAVA_HOME", "D:/Jdk/dragonwell-21.0.4.0.4+7-GA"))
    env["JAVA_HOME"] = str(java_home)
    env["PATH"] = str(java_home / "bin") + os.pathsep + env.get("PATH", "")
    gradle = str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    run([gradle, "-PtrainingE2e", ":android:assembleDebug", ":android:assembleDebugAndroidTest"], env=env)
    app_apk = ROOT / "android/build/outputs/apk/debug/android-debug.apk"
    test_apk = ROOT / "android/build/outputs/apk/androidTest/debug/android-debug-androidTest.apk"
    run(adb + ["install", str(app_apk)])
    try:
        run(adb + ["install", str(test_apk)])
        run(adb + ["shell", "input", "keyevent", "KEYCODE_WAKEUP"])
        run(adb + ["shell", "input", "keyevent", "KEYCODE_HOME"])
        run(adb + ["shell", "am", "start", "-n", ACTIVITY])
        time.sleep(3)
        before = time.time()
        device_time = int(run(adb + ["shell", "date", "+%s%3N"], capture=True).stdout.strip()) / 1000
        clock_offset = (before + time.time()) / 2 - device_time
        flags = subprocess.CREATE_NEW_PROCESS_GROUP if os.name == "nt" else 0
        recorder = subprocess.Popen(["scrcpy", "--serial", serial, "--no-window", "--no-audio",
                                    "--max-size", "1600", "--max-fps", "20", "--video-bit-rate", "3M",
                                    "--record", str(raw)], cwd=ROOT, creationflags=flags,
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    text=True, encoding="utf-8", errors="replace")
        ready = threading.Event()
        recording_started = []

        def read_recorder_log():
            for line in recorder.stdout:
                print(line, end="", flush=True)
                if "Recording started" in line:
                    recording_started.append(time.time())
                    ready.set()

        threading.Thread(target=read_recorder_log, daemon=True).start()
        try:
            if not ready.wait(20) or recorder.poll() is not None:
                raise RuntimeError("scrcpy 未能启动录屏")
            time.sleep(2)
            result = run(adb + ["shell", "am", "instrument", "-w", "-r", "-e", "class", TEST,
                                "-e", "flowSession", session,
                                TEST_PACKAGE + "/androidx.test.runner.AndroidJUnitRunner"], capture=True, check=False)
            print(result.stdout, flush=True)
            if result.returncode != 0 or "OK (1 test)" not in result.stdout:
                raise RuntimeError("设备自动化未通过；原始录屏保留以便排查")
        finally:
            if recorder.poll() is None:
                recorder.send_signal(signal.CTRL_BREAK_EVENT if os.name == "nt" else signal.SIGINT)
                try:
                    recorder.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    recorder.terminate()
                    recorder.wait(timeout=10)
        trace_log = run(adb + ["logcat", "-d", "-v", "raw", "-s", "RoundFlowTrace:I", "*:S"], capture=True).stdout
        events = []
        for line in trace_log.splitlines():
            marker = f"{session}|"
            if marker not in line:
                continue
            fields = line[line.index(marker):].split("|", 4)
            if len(fields) != 5:
                raise RuntimeError("操作记录格式不正确")
            _, timestamp, x, y, description = fields
            start = int(timestamp) / 1000 + clock_offset - recording_started[0]
            events.append((start, float(x), float(y), description))
        info = json.loads(run(["ffprobe", "-v", "error", "-select_streams", "v:0",
                               "-show_entries", "stream=width,height:format=duration",
                               "-of", "json", str(raw)], capture=True).stdout)
        width, height = info["streams"][0]["width"], info["streams"][0]["height"]
        duration = float(info["format"]["duration"])
        if not events or any(start < 0 or start >= duration for start, _, _, _ in events):
            raise RuntimeError("操作记录未与录屏对齐，原始录屏保留以便排查")
        ass_path = output.parent / f".round-flow-{session}.ass"
        try:
            bar = write_annotations(ass_path, width, height, duration, events, physical_size)
            run(["ffmpeg", "-v", "error", "-i", str(raw), "-vf",
                 f"pad=iw:ih+{bar}:0:0:color=black,ass={ass_path.name}",
                 "-c:v", "libx264", "-crf", "18", "-preset", "veryfast",
                 "-an", "-movflags", "+faststart", str(output)], cwd=output.parent)
        finally:
            ass_path.unlink(missing_ok=True)
        raw.unlink()
        print(f"已标注 {len(events)} 个操作；字幕在手机画面下方。", flush=True)
        print(f"视频：{output}", flush=True)
        print(f"独立验证应用：{PACKAGE}（离线测试数据，不是正式 App）", flush=True)
    finally:
        run(adb + ["uninstall", TEST_PACKAGE], check=False)
        if args.remove_after:
            run(adb + ["uninstall", PACKAGE], check=False)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, OSError, subprocess.SubprocessError) as exc:
        print(f"自动化失败：{exc}", file=sys.stderr)
        sys.exit(1)
