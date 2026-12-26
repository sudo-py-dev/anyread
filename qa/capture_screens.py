#!/usr/bin/env python3
"""Capture AnyRead's actual Android Views with synthetic data on a CI emulator."""
import argparse
import re
import subprocess
import time
import traceback
from pathlib import Path
from xml.etree import ElementTree

APP = "com.sudopydev.anyread"
START = f"{APP}/.MainActivity"
LOOKS = {
    "light": (411, 891, "1.0", False, False),
    "dark": (411, 891, "1.0", True, False),
    "hebrew": (411, 891, "1.0", False, True),
    "small": (320, 568, "1.0", False, False),
    "landscape": (891, 411, "1.0", False, False),
    "tablet": (800, 1280, "1.0", False, False),
    "large-text": (411, 891, "2.0", False, False),
    "small-hebrew-large": (320, 568, "2.0", True, True),
}
# The app deliberately isolates labels to keep filenames and text in the right order.
BIDI_MARKS = str.maketrans("", "", "\u061c\u200e\u200f\u202a\u202b\u202c\u202d\u202e\u2066\u2067\u2068\u2069")


def adb(*args):
    return subprocess.run(["adb", *args], check=True, stdout=subprocess.PIPE, timeout=45).stdout


def shell(*args):
    return adb("shell", *args)


def text_catalog(hebrew):
    path = Path("res", "values-iw" if hebrew else "values", "strings.xml")
    return {
        el.attrib["name"].removeprefix("copy_"): (el.text or "").removeprefix('"').removesuffix('"')
        for el in ElementTree.parse(path).getroot().findall("string")
    }


class Tour:
    def __init__(self, directory, width, height):
        self.directory = directory
        self.width = width
        self.height = height
        directory.mkdir(parents=True, exist_ok=True)

    def nodes(self):
        shell("uiautomator", "dump", "/data/local/tmp/anyread-view.xml")
        tree = ElementTree.fromstring(adb("exec-out", "cat", "/data/local/tmp/anyread-view.xml"))
        return [node.attrib for node in tree.iter("node") if node.get("package") == APP]

    def find(self, predicate, scroll=False):
        for _ in range(6 if scroll else 4):
            nodes = self.nodes()
            found = next((n for n in nodes if predicate(n)), None)
            if found is not None:
                return found
            if scroll:
                x = str(self.width // 2)
                shell("input", "swipe", x, str(self.height * 3 // 4), x, str(self.height // 3), "300")
            time.sleep(0.3)
        raise AssertionError("Expected AnyRead control is not visible")

    def label(self, value, scroll=False):
        try:
            def matches(node):
                label = node.get("text", "").translate(BIDI_MARKS).strip()
                description = node.get("content-desc", "").translate(BIDI_MARKS).strip()
                return value in (label, description) or description.startswith(value + ", ")

            return self.find(matches, scroll)
        except AssertionError as error:
            raise AssertionError(f"Expected visible label: {value!r}") from error

    def tap_node(self, node, near_top=False):
        bounds = [int(number) for number in re.findall(r"\d+", node["bounds"])]
        left, top, right, bottom = bounds
        assert left < right and top < bottom
        y = top + min(24, (bottom - top) // 2) if near_top else (top + bottom) // 2
        shell("input", "tap", str((left + right) // 2), str(y))

    def tap(self, value, scroll=False):
        self.tap_node(self.label(value, scroll))

    def picture(self, name):
        path = self.directory / f"{name}.png"
        png = adb("exec-out", "screencap", "-p")
        assert png.startswith(b"\x89PNG\r\n\x1a\n"), f"Screenshot {name} is not a PNG"
        path.write_bytes(png)

    @staticmethod
    def back():
        shell("input", "keyevent", "4")

    def settings(self, t):
        self.tap(t["settings"])
        self.label(t["appearance"], scroll=True)
        self.picture("settings")
        for key in ("appearance", "language", "encoding", "whats_new", "help_center", "legal", "crash_reports"):
            self.tap(t[key], scroll=True)
            self.label(t[key])
            self.picture(key)
            self.back()
            self.label(t["settings"])
        self.back()

    def editor(self, t):
        self.tap(t["open"] + " / " + t["new"])
        self.label(t["new"])
        self.picture("open-menu")
        self.tap(t["new"])
        area = self.find(lambda n: n.get("class") == "android.widget.EditText")
        self.picture("editor-empty")
        if area.get("focused") != "true":
            # The keyboard can appear after the empty-state sample. Tap the first
            # line, not the middle of the full-height editor node behind the IME.
            self.tap_node(area, near_top=True)
        self.find(lambda n: n.get("class") == "android.widget.EditText" and n.get("focused") == "true")
        self.picture("editor-keyboard")
        sample = "AnyRead" if self.width > self.height else "AnyRead stays offline."
        shell("input", "text", sample.replace(" ", "%s"))
        self.find(lambda n: sample == n.get("text", ""))
        self.back()  # keyboard
        self.tap(t["more"])
        self.label(t["save"])
        self.picture("editor-menu")
        self.back()  # menu
        self.picture("editor-draft")
        # Dismissing a menu can restore the editor IME. The app's Back button
        # tests the leave guard independently of Android's IME Back handling.
        self.tap(t["back"])
        self.label(t["discard_title"])
        self.picture("discard-dialog")
        self.tap(t["cancel"])
        self.find(lambda n: sample == n.get("text", ""))


def capture(look, out):
    width, height, scale, dark, hebrew = LOOKS[look]
    shell("pm", "clear", APP)
    shell("wm", "density", "160")
    shell("wm", "size", f"{width}x{height}")
    shell("settings", "put", "system", "font_scale", scale)
    shell("settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
    shell("cmd", "uimode", "night", "yes" if dark else "no")
    shell("am", "start", "-W", "-n", START)
    tour = Tour(out / look, width, height)
    if hebrew:
        values = text_catalog(False)
        tour.tap(values["settings"])
        tour.tap(values["language"], scroll=True)
        tour.tap(values["hebrew"])
        tour.label(text_catalog(True)["language"])
        tour.back()
        tour.back()
    values = text_catalog(hebrew)
    tour.label(values["empty_title"])
    tour.picture("home-empty")
    tour.settings(values)
    tour.editor(values)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--look", choices=LOOKS, action="append")
    args = parser.parse_args()
    adb("install", "-r", str(args.apk))
    error_looks = []
    try:
        for name in args.look or LOOKS:
            try:
                capture(name, args.output)
                print(f"Captured {name}", flush=True)
            except Exception:
                error_looks.append(name)
                traceback.print_exc()
                try:
                    directory = args.output / name
                    directory.mkdir(parents=True, exist_ok=True)
                    (directory / "qa-failure.png").write_bytes(adb("exec-out", "screencap", "-p"))
                except Exception:
                    traceback.print_exc()
    finally:
        shell("wm", "size", "reset")
        shell("wm", "density", "reset")
        shell("settings", "put", "system", "font_scale", "1.0")
        shell("cmd", "uimode", "night", "no")
    if error_looks:
        raise SystemExit("Failed to capture: " + ", ".join(error_looks))
