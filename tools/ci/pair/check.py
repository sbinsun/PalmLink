"""End-to-end smoke test on two fresh AVDs. Never attach to a physical device."""
import os
import sys
import re
import subprocess
import time
import xml.etree.ElementTree as ET


class Device:
    def __init__(self, port):
        self.serial = f"emulator-{port}"
        assert self.shell("getprop", "ro.kernel.qemu") == "1"

    def adb(self, *args):
        out = subprocess.check_output(["adb", "-s", self.serial, *map(str, args)],
                                      timeout=30, stderr=subprocess.STDOUT)
        return out.decode().strip()

    def shell(self, *args):
        return self.adb("shell", *args)

    def screen(self):
        time.sleep(.45)
        try:
            path = "/data/local/tmp/lab.xml"
            if "dumped" in self.shell("uiautomator", "dump", path):
                data = self.adb("exec-out", "cat", path)
                self.shell("rm", "-f", path)
                return [n.attrib for n in ET.fromstring(data).iter("node")]
        except (subprocess.CalledProcessError, ET.ParseError):
            pass
        return []

    def find(self, *labels, tries=5, scroll=False):
        for attempt in range(tries):
            nodes = self.screen()
            # Never dismiss PalmLink errors or mistake a launcher dialog for consent.
            if any(n.get("text") == "Pixel Launcher isn't responding" for n in nodes):
                wait = next(n for n in nodes if n.get("text") == "Wait" and n.get("package") == "android")
                x, y, r, b = map(int, re.findall(r"\d+", wait["bounds"]))
                self.shell("input", "tap", (x + r) // 2, (y + b) // 2)
                continue
            for label in labels:
                for n in nodes:
                    if label in (n.get("text"), n.get("resource-id", "").split("/")[-1]):
                        print(self.serial, label, n.get("enabled"))
                        return n
            # Scroll only inside PalmLink. Alternate downward and upward searches
            # because Compose can retain the scroll position after a state change.
            if scroll and attempt < tries - 1 and any(
                    n.get("package") == "com.palmlink.app" and n.get("scrollable") == "true"
                    for n in nodes):
                start, end = (1010, 380) if attempt < 2 else (380, 1010)
                self.shell("input", "swipe", 355, start, 355, end, 420)
        raise AssertionError("Expected " + " or ".join(labels))

    def tap(self, *labels, scroll=False):
        n = self.find(*labels, scroll=scroll)
        assert n["enabled"] == "true", "Disabled button: " + labels[0]
        x, y, r, b = map(int, re.findall(r"\d+", n["bounds"]))
        assert r > x and b > y, "Empty target: " + labels[0]
        self.shell("input", "tap", (x + r) // 2, (y + b) // 2)

    def input_text(self, label, text):
        self.tap(label)
        time.sleep(.8)
        try:
            self.shell("input", "text", text)
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            raise AssertionError("Text input failed") from None
        time.sleep(.5)
        if "mInputShown=true" in self.shell("dumpsys", "input_method"):
            self.shell("input", "keyevent", 4)

    def wait_lab(self, state):
        for _ in range(30):
            if state in self.adb("logcat", "-d", "-s", "PalmLab"):
                return
            time.sleep(.5)
        raise AssertionError("Emulator fixture did not start")

    def lab(self, host):
        self.shell("am", "start", "-W", "-n", "dev.palmlink.lab/.Lab", "--ez", "host", str(host).lower())
        self.tap("OK", "button1")
        self.wait_lab("Listening" if host else "Ready")

    def open(self):
        self.shell("am", "start", "-W", "-n", "com.palmlink.app/.MainActivity")


def diagnostics(kind, exc, trace):
    # Report only known milestones. Aliases, QR contents and form data are private.
    milestones = {"我的设备", "开启共享", "一次性配对码", "请求连接", "直接连接",
                  "未能连接", "有设备请求查看", "允许查看", "信任并允许查看", "正在连接画面",
                  "正在共享本机", "仅查看", "仅查看 · 已连接", "撤销信任", "确认撤销"}
    for device in (host, client):
        try:
            print(device.serial, sorted(milestones.intersection(n.get("text") for n in device.screen())))
        except Exception:
            print("Unable to read test UI")
    if kind == subprocess.CalledProcessError:
        print("adb test command failed")
    else:
        sys.__excepthook__(kind, exc, trace)


def record(result):
    print(result)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as f:
        print("- " + result, file=f)


host, client = Device(5554), Device(5556)
sys.excepthook = diagnostics
host.lab(True)
client.lab(False)
host.wait_lab("Ready")
record("两台模拟器建立隔离的测试网络，限定 PalmLink 和两个测试地址。")
host.open()
client.open()


def start_sharing(first):
    if first:
        host.tap("共享本机")
    host.tap("开启共享", scroll=True)
    if first:
        host.tap("permission_allow_button")
        host.tap("开启共享")
    host.tap("Start now", "Start recording", "Start sharing", "button1")


def pair(first):
    client.tap("配对并保存" if first else "连接临时设备", scroll=True)
    client.input_text("Tailscale IPv4", "100.64.0.1")
    start_sharing(first)
    # The countdown can change during a UI dump. Require one complete snapshot
    # and never join partial codes from different frames.
    for _ in range(6):
        nodes = host.screen()
        if not any(n.get("text") == "一次性配对码" for n in nodes):
            continue
        rows = [n["text"] for n in nodes if re.fullmatch(r"[A-F0-9]{4}(?: [A-F0-9]{4}){3}", n.get("text", ""))]
        if len(rows) == 2:
            break
    else:
        raise AssertionError("Expected title and two pairing code rows in one snapshot")
    del nodes
    code = "".join(rows).replace(" ", "").lower()
    client.input_text("当次配对码", code)
    for _ in range(4):
        fields = [n["text"].replace(" ", "").lower() for n in client.screen()
                  if n.get("class") == "android.widget.EditText"]
        if len(fields) >= 2:
            break
    assert "100.64.0.1" in fields, "Unexpected address on client"
    assert code in fields, "Typing the code changed its value"
    record("已核对逐字符输入的配对码，原始顺序和目标地址完全一致。")
    del rows, fields, code
    client.tap("请求连接", scroll=True)
    host.find("有设备请求查看")
    record("经 Android 通知和录屏对话框授权后，手动配对已到达共享端本次确认页。")
    host.tap("信任并允许查看" if first else "允许查看", scroll=True)


def assert_view_only():
    client.find("仅查看", tries=9)
    host.find("正在共享本机", scroll=True)
    host.find("仅查看 · 已连接", scroll=True)
    record("控制端收到视频帧并进入仅查看，共享端确认首帧。")


def stop_locally():
    host.tap("立即停止共享")
    client.find("我的设备")
    host.find("开启共享", scroll=True)
    record("共享端主动停止，双方退出会话。未授权无障碍操作，未使用外部 Tailscale 网络。")


pair(True)
assert_view_only()
# The fixture logs each traffic class only once per tunnel, not per session.
for label in ("STUN on tunnel", "DTLS on tunnel", "Media on tunnel"):
    host.wait_lab(label)
record("测试 VPN 接口观察到 STUN、DTLS 及媒体流量。")
host.tap("返回本机桌面", scroll=True)
time.sleep(1)
assert not any("com.palmlink.app/.MainActivity" in line and "ResumedActivity" in line
               for line in host.shell("dumpsys", "activity", "activities").splitlines())
client.find("仅查看")
host.open()
host.find("正在共享本机", scroll=True)
record("共享端从受保护页面切回桌面后仍处于仅查看，再次打开可停止共享。")
stop_locally()

# The host still accepts the Android projection prompt. Do not read another
# pairing code or press any PalmLink confirmation button on this second session.
for device in (host, client):
    device.shell("am", "force-stop", "com.palmlink.app")
    device.open()
host.tap("共享本机")
client.find("直接连接")
record("重新启动两端应用后，已保存设备仍显示直连入口。")
start_sharing(False)
host.find("停止等待")
client.tap("直接连接", scroll=True)
assert_view_only()
record("共享端重新授权系统录屏后，控制端通过已保存设备直连，未输入新码或再次确认查看。")

if os.environ.get("PALMLINK_TEST_FRESH_CODE") == "1":
    stop_locally()
    pair(False)
    assert_view_only()
    record("临时连接使用新配对码并由共享端手动确认后再次收到首帧。")

client.shell("am", "force-stop", "dev.palmlink.lab")
client.find("我的设备")
host.find("开启共享", scroll=True)
assert "ServiceRecord" not in host.shell("dumpsys", "activity", "services", "com.palmlink.app/.ShareService")
record("断开测试 VPN 后两端均退出会话，共享服务已停止。")
host.tap("撤销信任", scroll=True)
host.tap("确认撤销")
host.find("已撤销该设备的直连权限", scroll=True)
record("共享端在断网后可本地撤销信任，界面确认已撤销该设备的直连权限。")
