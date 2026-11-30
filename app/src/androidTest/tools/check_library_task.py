"""Verify the real Android task and IME from a separate ADB client on a test emulator."""

import argparse
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree

PACKAGE = "ru.gleb.readingjournal"
ACTIVITY = f"{PACKAGE}/.app.MainActivity"
HIERARCHY = "/sdcard/ui03-task-check.xml"


class Device:
    def __init__(self, serial, evidence):
        self.serial = serial
        self.evidence = evidence
        self.evidence.mkdir(parents=True, exist_ok=True)

    def adb(self, *args):
        return subprocess.check_output(["adb", "-s", self.serial, *args], timeout=50)

    def shell(self, *args):
        return self.adb("shell", *args).decode().strip()

    def until(self, description, probe, timeout=80):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            result = probe()
            if result is not None and result is not False:
                return result
            time.sleep(0.4)
        raise AssertionError(description)

    def nodes(self):
        if "dumped to:" not in self.shell("uiautomator", "dump", "--compressed", HIERARCHY):
            return []
        try:
            return list(ElementTree.fromstring(self.adb("exec-out", "cat", HIERARCHY)).iter("node"))
        except ElementTree.ParseError:
            return []

    def node(self, label, field="text"):
        def probe():
            return next((n for n in self.nodes() if n.get("package") == PACKAGE
                         and n.get(field) == label and bounds(n) != (0, 0, 0, 0)), None)
        return self.until(label, probe)

    def tap(self, label, field="text"):
        self.shell("input", "tap", *center(self.node(label, field)))

    def edit(self):
        def probe():
            return next((n for n in self.nodes() if n.get("package") == PACKAGE
                         and n.get("class") == "android.widget.EditText" and bounds(n) != (0, 0, 0, 0)), None)
        return self.until("search field is missing", probe)

    def screenshot(self, label):
        data = self.adb("exec-out", "screencap", "-p")
        assert data.startswith(b"\x89PNG\r\n\x1a\n")
        (self.evidence / f"{label}.png").write_bytes(data)

    def launch(self, new_task=False):
        flags = "0x10008000" if new_task else "0x10200000"
        self.shell("am", "start", "-a", "android.intent.action.MAIN",
                   "-c", "android.intent.category.LAUNCHER", "-f", flags, "-n", ACTIVITY)

    def task(self):
        output = self.shell("dumpsys", "activity", "activities")
        match = re.search(rf"mResumedActivity:.*{re.escape(ACTIVITY)}.*? t(\d+)", output)
        assert match, "journal task is not resumed"
        return int(match.group(1))

    def pid(self):
        try:
            return self.shell("pidof", PACKAGE)
        except subprocess.CalledProcessError:
            return ""

    def ime(self):
        match = re.search(r"\bmInputShown=(true|false)", self.shell("dumpsys", "input_method"))
        assert match, "this Android build does not report the IME visibility flag"
        return match.group(1) == "true"

    def close_keyboard(self):
        if self.ime():
            self.shell("input", "keyevent", "KEYCODE_BACK")
        self.until("keyboard did not close", lambda: not self.ime())

    def library(self):
        self.tap("Библиотека", "content-desc")
        self.node("Библиотека")

    def covers(self, nodes=None):
        return sorted(
            [(n.get("content-desc"), bounds(n)) for n in (self.nodes() if nodes is None else nodes)
             if (n.get("content-desc") or "").startswith("Обложка: ") and bounds(n) != (0, 0, 0, 0)],
            key=lambda cover: (cover[1][1], cover[1][0]),
        )


def bounds(node):
    return tuple(map(int, re.findall(r"-?\d+", node.get("bounds", ""))))


def center(node):
    left, top, right, bottom = bounds(node)
    return str((left + right) // 2), str((top + bottom) // 2)


def check_ime(device, baseline):
    device.shell("settings", "put", "system", "accelerometer_rotation", "0")
    device.shell("settings", "put", "system", "user_rotation", "0")
    device.shell("wm", "density", "reset")
    device.launch(new_task=True)
    device.library()
    device.shell("input", "tap", *center(device.edit()))
    device.until("touch did not show the IME", device.ime)
    device.shell("input", "text", "2")
    device.until("typed query is missing", lambda: device.edit().get("text") == "2")
    device.close_keyboard()
    before = device.pid()
    try:
        device.shell("wm", "density", "200")
        device.until("wide density not applied", lambda: "Override density: 200" in device.shell("wm", "density"))
        device.node("Библиотека")
        assert device.edit().get("text") == "2"
        assert device.pid() == before, "the density change should recreate the activity in the same process"
        if baseline:
            device.until("baseline did not reproduce automatic IME opening", device.ime, 30)
            device.screenshot("ime-reviewed-head")
        else:
            assert not device.ime(), "the IME opened during restoration"
            device.screenshot("audit-ime-wide-restored")
            device.shell("input", "tap", *center(device.edit()))
            device.until("the IME no longer opens on touch after restore", device.ime)
            device.close_keyboard()
        print(f"IME check PASS (baseline={baseline}, density=200, query=2)", flush=True)
    finally:
        device.close_keyboard()
        device.shell("wm", "density", "reset")


def check_task(device):
    device.launch(new_task=True)
    device.library()
    device.tap("Настройки", "content-desc")
    device.tap("Наборы демонстрации · debug")
    device.tap("Библиотека · 96 книг")
    device.shell("input", "keyevent", "KEYCODE_BACK")
    device.node("Тема")
    device.shell("input", "keyevent", "KEYCODE_BACK")
    device.node("96 книг")

    device.tap("Список", "content-desc")
    device.tap("Сортировка", "content-desc")
    device.tap("Ручной порядок")
    device.tap("Применить")
    first, second = device.until("two book covers required", lambda: items if len(items := device.covers()) >= 2 else None)[:2]
    drag_coordinates = []
    for _, (left, top, right, bottom) in (first, second):
        drag_coordinates.extend([str((left + right) // 2), str((top + bottom) // 2)])
    device.shell("input", "draganddrop", *drag_coordinates, "500")
    device.node("Порядок изменён")
    assert device.covers()[0][0] == second[0], "fixture order did not change"

    device.tap("Читаю")
    device.tap("Теги", "content-desc")
    for label in ("Природа", "История", "Письма"):
        device.tap(label)
    device.tap("Показать 21 книгу")
    device.shell("input", "tap", *center(device.edit()))
    device.until("touch did not show the IME", device.ime)
    device.shell("input", "text", "2")
    device.close_keyboard()
    device.node("5 из 96 книг")
    assert device.edit().get("text") == "2"

    initial_covers = device.covers()
    width, height = (int(value) for value in re.findall(r"(\d+)x(\d+)", device.shell("wm", "size"))[-1])
    x = str(width // 2)
    device.shell("input", "swipe", x, str(height * 3 // 4), x, str(height // 4), "700")
    before = device.until("library scroll position did not change",
                          lambda: covers if (covers := device.covers()) and covers != initial_covers else None)
    old_pid, old_task = device.pid(), device.task()
    device.screenshot("audit-task-before-kill")
    device.shell("input", "keyevent", "KEYCODE_HOME")
    device.until("app did not go to background", lambda: PACKAGE not in
                 next((line for line in device.shell("dumpsys", "activity", "activities").splitlines()
                       if "mResumedActivity:" in line), PACKAGE))

    def kill_background():
        device.shell("am", "kill", PACKAGE)
        return not device.pid()

    device.until("Android did not kill the background application", kill_background)
    device.launch()
    device.node("Библиотека")
    device.until("scroll position not restored", lambda: device.covers() == before)
    new_pid = device.pid()
    assert new_pid and new_pid != old_pid
    assert device.task() == old_task
    device.screenshot("audit-task-after-kill")

    device.shell("input", "swipe", x, str(height // 4), x, str(height * 3 // 4), "600")
    device.node("5 из 96 книг")
    assert device.edit().get("text") == "2"
    device.node("✓ Читаю")
    device.tap("Теги", "content-desc")
    for label in ("Природа", "История", "Письма"):
        device.node(f"✓ {label}")
    device.shell("input", "keyevent", "KEYCODE_BACK")
    print(f"Android task restore PASS (task={old_task}, PID {old_pid} -> {new_pid})", flush=True)

    device.launch(new_task=True)
    device.node("Не количество страниц, а глубина понимания.")
    assert device.task() != old_task
    device.screenshot("audit-cold-reading")
    device.library()
    device.node("24 книги")
    device.node("✓ Все")
    assert device.edit().get("text") != "2"
    assert device.covers()[0][0] == second[0]
    device.tap("Сортировка", "content-desc")
    device.node("✓ Ручной порядок")
    device.shell("input", "keyevent", "KEYCODE_BACK")
    assert device.node("Список", "content-desc").get("selected") == "true"
    device.screenshot("audit-cold-library")
    print("New task PASS (reading root, filters cleared, list and custom manual order retained)", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--evidence", required=True, type=Path)
    parser.add_argument("--baseline-ime", action="store_true")
    args = parser.parse_args()
    device = Device(args.serial, args.evidence)
    assert device.shell("getprop", "ro.kernel.qemu") == "1", "requires a dedicated emulator"
    check_ime(device, args.baseline_ime)
    if not args.baseline_ime:
        check_task(device)


if __name__ == "__main__":
    main()
