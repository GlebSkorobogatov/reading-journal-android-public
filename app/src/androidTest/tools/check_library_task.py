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

    def nodes(self, compressed=True):
        option = ("--compressed",) if compressed else ()
        if "dumped to:" not in self.shell("uiautomator", "dump", *option, HIERARCHY):
            return []
        try:
            return list(ElementTree.fromstring(self.adb("exec-out", "cat", HIERARCHY)).iter("node"))
        except ElementTree.ParseError:
            return []

    def node(self, label, field="text", allow_selected=False, compressed=True):
        labels = (label, f"✓ {label}") if allow_selected else (label,)

        def probe():
            return next((n for n in self.nodes(compressed) if n.get("package") == PACKAGE
                         and n.get(field) in labels and bounds(n) != (0, 0, 0, 0)), None)

        return self.until(label, probe)

    def tap(self, label, field="text", allow_selected=False):
        self.shell("input", "tap", *center(self.node(label, field, allow_selected)))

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
        self.shell("am", "start", "-W", "-a", "android.intent.action.MAIN",
                   "-c", "android.intent.category.LAUNCHER", "-f", flags, "-n", ACTIVITY)

    def resumed_activity(self):
        return next((line for line in self.shell("dumpsys", "activity", "activities").splitlines()
                     if "mResumedActivity:" in line), "")

    def task(self):
        match = re.search(rf"{re.escape(ACTIVITY)}.*? t(\d+)", self.resumed_activity())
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
    portrait = re.findall(r"(\d+)x(\d+)", device.shell("wm", "size"))[-1]
    landscape = "x".join(reversed(portrait))
    try:
        device.shell("settings", "put", "system", "user_rotation", "1")
        device.until("landscape was not applied",
                     lambda: f"cur={landscape}" in device.shell("dumpsys", "window", "displays"))
        device.node("Библиотека")
        if not baseline or not device.ime():
            device.shell("wm", "density", "200")
            device.until("wide density not applied", lambda: "Override density: 200" in device.shell("wm", "density"))
            device.node("Библиотека")
        assert device.edit().get("text") == "2"
        assert device.pid() == before, "display changes should recreate the activity in the same process"
        if baseline:
            device.until("baseline did not reproduce automatic IME opening", device.ime, 30)
            device.screenshot("ime-reviewed-head")
        else:
            assert not device.ime(), "the IME opened during restoration"
            device.screenshot("audit-ime-wide-restored")
            device.shell("input", "tap", *center(device.edit()))
            device.until("the IME no longer opens on touch after restore", device.ime)
            device.close_keyboard()
        print(f"IME check PASS (baseline={baseline}, landscape, query=2)", flush=True)
    finally:
        device.close_keyboard()
        device.shell("wm", "density", "reset")
        device.shell("settings", "put", "system", "user_rotation", "0")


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
    print("96-book fixture is active", flush=True)

    device.tap("Список", "content-desc")
    device.tap("Сортировка", "content-desc")
    device.tap("Ручной порядок", allow_selected=True)
    device.tap("Применить")
    first, second = device.until("two book covers required", lambda: items if len(items := device.covers()) >= 2 else None)[:2]
    drag_coordinates = []
    for _, (left, top, right, bottom) in (first, second):
        drag_coordinates.extend([str((left + right) // 2), str((top + bottom) // 2)])
    # API 26 counts the long-press interval as part of the command duration.
    device.shell("input", "draganddrop", *drag_coordinates, "1400")
    device.until("fixture order did not change",
                 lambda: bool(items := device.covers()) and items[0][0] == second[0])
    print("Custom manual order is visible", flush=True)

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
    device.until("app did not go to background", lambda: "launcher" in device.resumed_activity().lower())
    # API 26 protects the previous app from am kill. Visit a system screen first, so
    # the journal becomes a cached background app while its task stays in Recents.
    device.shell("am", "start", "-a", "android.settings.SETTINGS")
    device.until("system settings did not open", lambda: "com.android.settings/" in device.resumed_activity())
    device.shell("input", "keyevent", "KEYCODE_HOME")
    device.until("launcher did not resume", lambda: "launcher" in device.resumed_activity().lower())

    def kill_background():
        device.shell("am", "kill", "--user", "0", PACKAGE)
        return not device.pid()

    device.until("Android did not kill the background application", kill_background)
    print(f"ActivityManager killed PID {old_pid} with task {old_task} in Recents", flush=True)
    device.launch()
    device.node("Библиотека")
    restored = device.until("scroll position not restored",
                            lambda: nodes if device.covers(nodes := device.nodes()) == before else None)
    new_pid = device.pid()
    assert new_pid and new_pid != old_pid
    assert device.task() == old_task
    device.screenshot("audit-task-after-kill")

    # Choose the gap between cards. On slow emulators a swipe starting on a card
    # can arrive as a tap while the resumed activity is drawing its first frames.
    cards = []
    for node in restored:
        if node.get("clickable") != "true" or node.get("package") != PACKAGE:
            continue
        left, top, right, bottom = bounds(node)
        if any(left <= cover_left and top <= cover_top and right >= cover_right and bottom >= cover_bottom
               for _, (cover_left, cover_top, cover_right, cover_bottom) in before):
            cards.append((top, bottom))
    (_, upper_bottom), (lower_top, _) = sorted(cards)[:2]
    assert upper_bottom < lower_top, "visible cards must have a gap"
    gap = (upper_bottom + lower_top) // 2
    device.shell("input", "swipe", x, str(gap), x, str(min(height * 3 // 4, gap + height // 2)), "400")
    device.node("5 из 96 книг")
    assert device.edit().get("text") == "2"
    device.node("✓ Читаю")
    device.tap("Теги", "content-desc")
    for label in ("Природа", "История", "Письма"):
        device.node(f"✓ {label}")
    device.shell("input", "keyevent", "KEYCODE_BACK")
    print(f"Android task restore PASS (task={old_task}, PID {old_pid} -> {new_pid})", flush=True)

    device.shell("am", "force-stop", PACKAGE)
    device.until("previous process did not stop", lambda: not device.pid())
    device.launch(new_task=True)
    # A new API 26 window can be drawn before UiAutomator finds its active root.
    # Move focus within that window, then inspect the full accessibility tree.
    device.shell("input", "keyevent", "KEYCODE_TAB")
    device.node("Не количество страниц, а глубина понимания.", compressed=False)
    assert device.pid() and device.pid() != new_pid
    device.screenshot("audit-cold-reading")
    device.library()
    device.node("24 книги")
    device.node("✓ Все")
    assert device.edit().get("text") != "2"
    assert device.covers()[0][0] == second[0]
    device.tap("Сортировка", "content-desc")
    device.node("✓ Ручной порядок")
    device.shell("input", "keyevent", "KEYCODE_BACK")
    first, next_book = device.covers()[:2]
    assert first[1][0] == next_book[1][0] and first[1][1] < next_book[1][1], "list layout was not retained"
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
