#!/usr/bin/env python3
"""
Health Access - an accessible daily health journal for GTK3 desktops.

* An encouraging message every day (spoken out loud).
* A daily check-in: mood, weight, pulse, blood pressure, sleep, water,
  plus any trackers you add yourself (blood sugar, pain level, steps...).
* A journal box for notes.
* History you can read with a screen reader or hear spoken, with a
  plain-language weekly summary instead of charts. Export to CSV.

Built for blind and sighted people: works with Orca, speaks on its own through
Speech Dispatcher or eSpeak NG, every control has a keyboard shortcut,
large text and high contrast options.
"""

import csv
import datetime as dt
import json
import os
import shutil
import subprocess
import sys

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("Gdk", "3.0")
from gi.repository import Gdk, GLib, Gtk  # noqa: E402

APP_NAME = "Health Access"
APP_ID = "local.healthaccess.HealthAccess"

MOODS = [  # value, word, symbol
    (1, "Very low", "😢"),
    (2, "Low", "🙁"),
    (3, "Okay", "😐"),
    (4, "Good", "🙂"),
    (5, "Great", "😄"),
]
MOOD_WORD = {v: w for v, w, _ in MOODS}

MESSAGES = [
    "You showed up today, and that matters.",
    "Small steps still move you forward.",
    "Be as kind to yourself as you would be to a good friend.",
    "You have made it through every hard day so far.",
    "Rest is not quitting. Rest is part of the work.",
    "Progress, not perfection.",
    "Drink some water and take a slow breath. You are doing fine.",
    "Your feelings are real, and they are allowed.",
    "One good thing today is enough.",
    "You are stronger than you feel right now.",
    "It is okay to ask for help. Asking is brave.",
    "Today is a new page. Write whatever you need on it.",
    "Notice one thing you can hear, one thing you can feel, and one thing you are grateful for.",
    "Taking care of yourself is not selfish.",
    "You do not have to do everything today. Just the next thing.",
    "Every check-in is a gift to your future self.",
    "Slow progress is still progress.",
    "You are worth the effort you put into yourself.",
    "Hard days do not last forever.",
    "Celebrate the small wins. They add up.",
    "Your body works hard for you. Thank it today.",
    "Breathe in for four, hold for four, breathe out for four.",
    "You are not alone, even when it feels that way.",
    "Mistakes mean you are trying.",
    "It is a good day to be gentle with yourself.",
    "Keeping track is a way of caring. Well done for doing it.",
    "Whatever today brings, you can take it one moment at a time.",
    "Someone is glad you are here.",
    "You have done hard things before. You can do this too.",
    "A short walk, a stretch, or a song can change a whole day.",
    "Healing is not a straight line, and that is okay.",
    "You deserve good things, including rest.",
    "Your effort counts, even when no one sees it.",
    "Today, try to do one kind thing for yourself.",
    "Courage can be quiet. Getting up today was courage.",
    "Be proud of how far you have come.",
]

BUILT_IN_FIELDS = [  # key, label, unit, min, max, step, digits
    ("pulse", "P_ulse", "beats per minute", 0, 250, 1, 0),
    ("bp_sys", "Blood pressure, _top number", "systolic", 0, 300, 1, 0),
    ("bp_dia", "Blood pressure, _bottom number", "diastolic", 0, 200, 1, 0),
    ("sleep", "S_leep", "hours", 0, 24, 0.5, 1),
    ("water", "W_ater", "glasses", 0, 30, 1, 0),
]

DEFAULT_SETTINGS = {
    "weight_unit": "lb",
    "speak": True,
    "screen_reader_mode": None,
    "font_size": 14,
    "high_contrast": False,
    "speech_rate": 0,
    "custom_trackers": [],
}

HELP_TEXT = """Health Access keyboard keys.

Anywhere:
F1: this help.  Escape: stop talking.
Control plus 1: Today, the message of the day.
Control plus 2: Check-in, to record mood, weight, pulse and your journal.
Control plus 3: History.  Control plus 4: Settings.
F5: hear the message of the day.  F6: hear your weekly summary.

Check-in tab:
Choose your mood with the arrow keys, then Tab through the boxes.
Leave a number at 0 to skip it.
Control plus S: save.  Alt plus P: previous day.  Alt plus N: next day.
Alt plus Y: back to today.  Alt plus R: read this entry out loud.

History tab:
Use the arrow keys to move through days. Enter opens the day in Check-in.
Alt plus R reads the chosen day out loud."""


# --------------------------------------------------------------------------
# Speech
# --------------------------------------------------------------------------

class Speaker:
    """Talks through Speech Dispatcher (the system Orca uses) or eSpeak NG."""

    def __init__(self):
        self.enabled = True
        self.rate = 0
        self._client = None
        self._proc = None
        self.method = "none"
        try:
            import speechd
            self._client = speechd.SSIPClient("health-access")
            self._client.set_priority(speechd.Priority.MESSAGE)
            self.method = "Speech Dispatcher"
        except Exception:
            for prog in ("spd-say", "espeak-ng", "espeak"):
                if shutil.which(prog):
                    self.method = prog
                    break

    def say(self, text, interrupt=True):
        if not self.enabled or not text or self.method == "none":
            return
        text = text.lstrip("-")
        try:
            if self._client is not None:
                if interrupt:
                    self._client.cancel()
                self._client.set_rate(int(self.rate))
                self._client.speak(text)
            elif self.method == "spd-say":
                subprocess.Popen(["spd-say", "-P", "message", "-r", str(int(self.rate)), text],
                                 stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            else:
                if interrupt:
                    self.stop()
                self._proc = subprocess.Popen(
                    [self.method, "-s", str(int(175 + self.rate * 1.2)), text],
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        except Exception as exc:
            print("Speech error:", exc, file=sys.stderr)

    def stop(self):
        try:
            if self._client is not None:
                self._client.cancel()
            elif self.method == "spd-say":
                subprocess.Popen(["spd-say", "-S"], stdout=subprocess.DEVNULL,
                                 stderr=subprocess.DEVNULL)
            elif self._proc and self._proc.poll() is None:
                self._proc.terminate()
        except Exception:
            pass

    def close(self):
        if self._client is not None:
            try:
                self._client.close()
            except Exception:
                pass


def orca_is_running():
    try:
        return subprocess.run(["pgrep", "-x", "orca"], stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL).returncode == 0
    except OSError:
        return False


# --------------------------------------------------------------------------
# Data
# --------------------------------------------------------------------------

class Journal:
    def __init__(self, path=None):
        base = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
        self.path = path or os.path.join(base, "health-access", "journal.json")
        self.entries = {}
        self.settings = dict(DEFAULT_SETTINGS)
        try:
            with open(self.path, encoding="utf-8") as fh:
                data = json.load(fh)
            self.entries = data.get("entries", {})
            self.settings.update(data.get("settings", {}))
        except (OSError, ValueError):
            pass

    def save(self):
        os.makedirs(os.path.dirname(self.path), exist_ok=True)
        tmp = self.path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump({"entries": self.entries, "settings": self.settings},
                      fh, indent=2, ensure_ascii=False)
        os.replace(tmp, self.path)
        try:
            os.chmod(self.path, 0o600)  # health data is private
        except OSError:
            pass

    def dates(self):
        return sorted(self.entries, reverse=True)

    def export_csv(self, path):
        trackers = self.settings["custom_trackers"]
        cols = ["date", "mood", "mood_word", "weight", "weight_unit", "pulse",
                "bp_sys", "bp_dia", "sleep", "water"] + trackers + ["journal"]
        with open(path, "w", newline="", encoding="utf-8") as fh:
            w = csv.writer(fh)
            w.writerow(cols)
            for d in sorted(self.entries):
                e = self.entries[d]
                row = [d, e.get("mood", ""), MOOD_WORD.get(e.get("mood"), ""),
                       e.get("weight", ""), e.get("weight_unit", ""), e.get("pulse", ""),
                       e.get("bp_sys", ""), e.get("bp_dia", ""), e.get("sleep", ""),
                       e.get("water", "")]
                row += [e.get("custom", {}).get(t, "") for t in trackers]
                row.append(e.get("journal", ""))
                w.writerow(row)


def message_of_the_day(day=None):
    day = day or dt.date.today()
    return MESSAGES[day.toordinal() % len(MESSAGES)]


def fmt_num(x):
    return ("%g" % round(x, 1)) if isinstance(x, (int, float)) else str(x)


def describe_entry(date_str, e):
    """A plain-language sentence summary of one day, for speech and Orca."""
    day = dt.date.fromisoformat(date_str)
    parts = ["%s." % day.strftime("%A, %B %-d, %Y")]
    if e.get("mood"):
        parts.append("Mood: %s." % MOOD_WORD[e["mood"]])
    if e.get("weight"):
        parts.append("Weight: %s %s." % (fmt_num(e["weight"]), e.get("weight_unit", "")))
    if e.get("pulse"):
        parts.append("Pulse: %s beats per minute." % fmt_num(e["pulse"]))
    if e.get("bp_sys") and e.get("bp_dia"):
        parts.append("Blood pressure: %s over %s." % (fmt_num(e["bp_sys"]), fmt_num(e["bp_dia"])))
    if e.get("sleep"):
        parts.append("Sleep: %s hours." % fmt_num(e["sleep"]))
    if e.get("water"):
        parts.append("Water: %s glasses." % fmt_num(e["water"]))
    for name, val in e.get("custom", {}).items():
        if val:
            parts.append("%s: %s." % (name, val))
    if e.get("journal"):
        parts.append("Journal: %s" % e["journal"])
    if len(parts) == 1:
        parts.append("Nothing recorded.")
    return " ".join(parts)


def weekly_summary(journal, today=None):
    today = today or dt.date.today()
    start = today - dt.timedelta(days=6)
    days = sorted(d for d in journal.entries if start.isoformat() <= d <= today.isoformat())
    if not days:
        return "You have no check-ins in the last 7 days yet. Your first one is just a few keys away."
    es = [journal.entries[d] for d in days]
    out = ["In the last 7 days you checked in %d time%s. Well done." % (
        len(days), "" if len(days) == 1 else "s")]
    moods = [e["mood"] for e in es if e.get("mood")]
    if moods:
        avg = sum(moods) / len(moods)
        out.append("Your average mood was %s." % MOOD_WORD[int(round(avg))].lower())
        if len(moods) >= 3:
            half = len(moods) // 2
            first, last = sum(moods[:half]) / half, sum(moods[-half:]) / half
            if last - first >= 0.5:
                out.append("Your mood has been going up.")
            elif first - last >= 0.5:
                out.append("Your mood has been lower lately. Be gentle with yourself, "
                           "and reach out to someone if you need to.")
            else:
                out.append("Your mood has been steady.")
    weights = [(d, journal.entries[d]["weight"]) for d in days if journal.entries[d].get("weight")]
    if weights:
        unit = journal.entries[weights[-1][0]].get("weight_unit", "")
        if len(weights) >= 2:
            change = weights[-1][1] - weights[0][1]
            if abs(change) < 0.05:
                out.append("Your weight stayed the same at %s %s." % (fmt_num(weights[-1][1]), unit))
            else:
                out.append("Your weight went %s by %s %s, from %s to %s." % (
                    "up" if change > 0 else "down", fmt_num(abs(change)), unit,
                    fmt_num(weights[0][1]), fmt_num(weights[-1][1])))
        else:
            out.append("Your weight was %s %s." % (fmt_num(weights[0][1]), unit))
    for key, label, unit in [("pulse", "pulse", "beats per minute"),
                             ("sleep", "sleep", "hours a night"),
                             ("water", "water", "glasses a day")]:
        vals = [e[key] for e in es if e.get(key)]
        if vals:
            out.append("Average %s: %s %s." % (label, fmt_num(sum(vals) / len(vals)), unit))
    return " ".join(out)


# --------------------------------------------------------------------------
# User interface helpers
# --------------------------------------------------------------------------

def a11y(widget, name, description=None):
    acc = widget.get_accessible()
    if acc is not None:
        acc.set_name(name)
        if description:
            acc.set_description(description)
    if description:
        widget.set_tooltip_text(description)


def mnemonic_label(text, widget):
    label = Gtk.Label.new_with_mnemonic(text)
    label.set_mnemonic_widget(widget)
    label.set_xalign(0)
    return label


def button(text, callback, description=None):
    b = Gtk.Button.new_with_mnemonic(text)
    b.connect("clicked", lambda *_: callback())
    a11y(b, text.replace("_", "").rstrip("…"), description)
    return b


class HealthWindow(Gtk.ApplicationWindow):
    PAGES = ["Today", "Check-in", "History", "Settings"]

    def __init__(self, app, journal, speaker):
        super().__init__(application=app, title=APP_NAME)
        self.journal, self.speaker = journal, speaker
        s = journal.settings
        if s.get("screen_reader_mode") is None:
            s["screen_reader_mode"] = orca_is_running()
        speaker.enabled = s["speak"]
        speaker.rate = s["speech_rate"]
        self.set_default_size(860, 680)
        self._msg_offset = 0
        self._loading = False
        self._dirty = False

        self.css = Gtk.CssProvider()
        Gtk.StyleContext.add_provider_for_screen(
            Gdk.Screen.get_default(), self.css, Gtk.STYLE_PROVIDER_PRIORITY_USER)

        outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        outer.set_border_width(8)
        self.add(outer)
        self.notebook = Gtk.Notebook()
        a11y(self.notebook, "Health Access sections")
        outer.pack_start(self.notebook, True, True, 0)
        self.notebook.append_page(self._build_today(), Gtk.Label(label="1 Today"))
        self.notebook.append_page(self._build_checkin(), Gtk.Label(label="2 Check-in"))
        self.notebook.append_page(self._build_history(), Gtk.Label(label="3 History"))
        self.notebook.append_page(self._build_settings(), Gtk.Label(label="4 Settings"))
        self.notebook.connect("switch-page", self._on_switch_page)

        self.status = Gtk.Label(xalign=0, selectable=True)
        self.status.set_line_wrap(True)
        a11y(self.status, "Status message")
        outer.pack_start(self.status, False, False, 0)

        self.connect("key-press-event", self._on_key)
        self.connect("delete-event", self._on_close)
        self.connect("destroy", lambda *_: self.speaker.close())
        self._apply_style()
        self.load_date(dt.date.today())
        self.show_all()
        self.today_focus.grab_focus()

        greeting = self._greeting()
        self.announce("%s Today's message: %s %s Press F1 for help." % (
            greeting, message_of_the_day(), self._checked_in_note()),
            "Welcome. Press F1 for help.")

    # ------------------------------------------------------------ helpers
    def announce(self, text, visual=None, speak=True):
        self.status.set_text(visual or text)
        if speak:
            self.speaker.say(text)

    def _sr(self):
        return bool(self.journal.settings.get("screen_reader_mode"))

    @staticmethod
    def _greeting():
        h = dt.datetime.now().hour
        return "Good morning." if h < 12 else "Good afternoon." if h < 18 else "Good evening."

    def _checked_in_note(self):
        if dt.date.today().isoformat() in self.journal.entries:
            return "You have already checked in today."
        return "You have not checked in yet today. Press Control 2 to check in."

    def _apply_style(self):
        s = self.journal.settings
        css = "* { font-size: %dpt; }\n" % int(s["font_size"])
        css += "*:focus { outline: 3px solid #1c71d8; outline-offset: 2px; }\n"
        css += ".motd { font-size: %dpt; font-weight: bold; }\n" % int(s["font_size"] * 1.6)
        if s["high_contrast"]:
            css += """
            window, box, notebook, notebook header, notebook stack, scrolledwindow,
            viewport, textview, textview text, entry, treeview, label, list, row,
            dialog, grid, frame, checkbutton, radiobutton, spinbutton, scale {
                background-color: #000000; color: #ffffff; background-image: none; }
            notebook tab, notebook tab label { color: #ffff00; background-color: #000; }
            notebook tab:checked { border-bottom: 4px solid #ffff00; }
            button { background-image: none; background-color: #000; color: #ffff00;
                     border: 2px solid #ffff00; }
            treeview:selected, row:selected, text selection, entry selection {
                background-color: #ffff00; color: #000000; }
            *:focus { outline: 4px solid #00ffff; }
            .motd { color: #ffff00; }
            """
        self.css.load_from_data(css.encode())

    def _on_switch_page(self, _nb, _page, num):
        if num == 2:
            self._refresh_history()
        if not self._sr():
            self.speaker.say(self.PAGES[num] + " tab")

    def _on_key(self, _w, event):
        key = event.keyval
        ctrl = bool(event.state & Gdk.ModifierType.CONTROL_MASK)
        if ctrl and key in (Gdk.KEY_1, Gdk.KEY_2, Gdk.KEY_3, Gdk.KEY_4):
            num = key - Gdk.KEY_1
            self.notebook.set_current_page(num)
            target = [self.today_focus, self.mood_buttons[2], self.history_view,
                      self.settings_focus][num]
            if num == 1:
                target = next((b for b in self.mood_buttons if b.get_active()), self.mood_buttons[2])
            GLib.idle_add(target.grab_focus)
            return True
        if ctrl and key in (Gdk.KEY_s, Gdk.KEY_S):
            self.save_entry()
            return True
        if key == Gdk.KEY_F1:
            self.show_help()
            return True
        if key == Gdk.KEY_F5:
            self.say_message()
            return True
        if key == Gdk.KEY_F6:
            self.say_summary()
            return True
        if key == Gdk.KEY_Escape:
            self.speaker.stop()
            return True
        return False

    def _on_close(self, *_):
        if not self._dirty:
            return False
        dlg = Gtk.MessageDialog(transient_for=self, modal=True,
                                message_type=Gtk.MessageType.QUESTION,
                                buttons=Gtk.ButtonsType.NONE,
                                text="Save your check-in before closing?")
        dlg.add_buttons("_Don't save", Gtk.ResponseType.NO, "_Cancel", Gtk.ResponseType.CANCEL,
                        "_Save", Gtk.ResponseType.YES)
        dlg.set_default_response(Gtk.ResponseType.YES)
        self.speaker.say("You have changes that are not saved. Save before closing?")
        resp = dlg.run()
        dlg.destroy()
        if resp == Gtk.ResponseType.YES:
            self.save_entry()
            return False
        return resp != Gtk.ResponseType.NO

    def show_help(self):
        self.speaker.say(HELP_TEXT.replace("\n", " "))
        dlg = Gtk.MessageDialog(transient_for=self, modal=True,
                                message_type=Gtk.MessageType.INFO,
                                buttons=Gtk.ButtonsType.CLOSE, text="Health Access help")
        dlg.format_secondary_text(HELP_TEXT)
        dlg.run()
        dlg.destroy()
        self.speaker.stop()

    # ------------------------------------------------------------ Today tab
    def _build_today(self):
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=14)
        box.set_border_width(20)
        self.date_heading = Gtk.Label(xalign=0)
        self.date_heading.set_text(dt.date.today().strftime("%A, %B %-d, %Y"))
        box.pack_start(self.date_heading, False, False, 0)
        box.pack_start(Gtk.Label(label="Your message for today:", xalign=0), False, False, 0)

        self.motd = Gtk.Label(xalign=0, selectable=True)
        self.motd.set_line_wrap(True)
        self.motd.get_style_context().add_class("motd")
        self.motd.set_text(message_of_the_day())
        a11y(self.motd, "Message of the day")
        box.pack_start(self.motd, False, False, 0)

        row = Gtk.Box(spacing=6)
        self.today_focus = button("_Hear message", self.say_message, "Hear today's message. F5.")
        row.pack_start(self.today_focus, False, False, 0)
        row.pack_start(button("_Another message", self.another_message,
                              "Show a different encouraging message."), False, False, 0)
        row.pack_start(button("_Check in now", self._go_checkin,
                              "Record your mood, weight and more for today."), False, False, 0)
        row.pack_start(button("Hear my _week", self.say_summary,
                              "Hear a summary of the last 7 days. F6."), False, False, 0)
        box.pack_start(row, False, False, 0)

        self.summary_label = Gtk.Label(xalign=0, selectable=True)
        self.summary_label.set_line_wrap(True)
        a11y(self.summary_label, "Weekly summary")
        box.pack_start(self.summary_label, False, False, 10)
        self.summary_label.set_text(weekly_summary(self.journal))
        return box

    def say_message(self):
        self.speaker.say(self.motd.get_text())

    def another_message(self):
        self._msg_offset += 1
        idx = (dt.date.today().toordinal() + self._msg_offset) % len(MESSAGES)
        self.motd.set_text(MESSAGES[idx])
        self.announce(MESSAGES[idx])

    def say_summary(self):
        text = weekly_summary(self.journal)
        self.summary_label.set_text(text)
        self.announce(text, "Weekly summary updated on the Today tab.")

    def _go_checkin(self):
        self.load_date(dt.date.today())
        self.notebook.set_current_page(1)
        GLib.idle_add(self.mood_buttons[2].grab_focus)

    # ------------------------------------------------------------ Check-in tab
    def _build_checkin(self):
        scroller = Gtk.ScrolledWindow()
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        box.set_border_width(14)
        scroller.add(box)

        # Date navigation
        drow = Gtk.Box(spacing=6)
        self.date_entry = Gtk.Entry()
        self.date_entry.set_width_chars(12)
        self.date_entry.connect("activate", lambda *_: self._date_typed())
        a11y(self.date_entry, "Date, year dash month dash day",
             "Type a date like 2026-12-05 and press Enter to open that day.")
        drow.pack_start(mnemonic_label("Dat_e:", self.date_entry), False, False, 0)
        drow.pack_start(self.date_entry, False, False, 0)
        drow.pack_start(button("_Previous day", lambda: self._shift_day(-1)), False, False, 0)
        drow.pack_start(button("_Next day", lambda: self._shift_day(1)), False, False, 0)
        drow.pack_start(button("Toda_y", lambda: self.load_date(dt.date.today(), speak=True)),
                        False, False, 0)
        box.pack_start(drow, False, False, 0)
        self.day_label = Gtk.Label(xalign=0)
        box.pack_start(self.day_label, False, False, 0)

        # Mood: a radio group, operated with arrow keys
        mood_frame = Gtk.Frame(label="How is your mood?")
        a11y(mood_frame, "How is your mood?")
        mbox = Gtk.Box(spacing=12)
        mbox.set_border_width(8)
        self.mood_none = Gtk.RadioButton()  # hidden "not chosen" member of the group
        self.mood_buttons = []
        for value, word, symbol in MOODS:
            rb = Gtk.RadioButton.new_with_label_from_widget(self.mood_none, "%s  %d %s" % (symbol, value, word))
            rb.mood = value
            a11y(rb, "%d, %s" % (value, word))
            rb.connect("toggled", self._on_mood_toggled)
            mbox.pack_start(rb, False, False, 0)
            self.mood_buttons.append(rb)
        mood_frame.add(mbox)
        box.pack_start(mood_frame, False, False, 0)

        grid = Gtk.Grid(column_spacing=10, row_spacing=8)
        self.spins = {}
        unit = self.journal.settings["weight_unit"]
        fields = [("weight", "_Weight", unit, 0, 1000, 0.1, 1)] + BUILT_IN_FIELDS
        for row, (key, label, unit_text, lo, hi, step, digits) in enumerate(fields):
            sp = Gtk.SpinButton.new_with_range(lo, hi, step)
            sp.set_digits(digits)
            sp.set_numeric(True)
            sp.connect("value-changed", self._mark_dirty)
            name = label.replace("_", "")
            a11y(sp, "%s in %s" % (name, unit_text), "Leave at 0 to skip.")
            unit_lbl = Gtk.Label(label=unit_text, xalign=0)
            grid.attach(mnemonic_label(label + ":", sp), 0, row, 1, 1)
            grid.attach(sp, 1, row, 1, 1)
            grid.attach(unit_lbl, 2, row, 1, 1)
            self.spins[key] = sp
            if key == "weight":
                self.weight_unit_label = unit_lbl
        box.pack_start(grid, False, False, 0)
        self.pulse_note = Gtk.Label(xalign=0)
        self.pulse_note.set_line_wrap(True)
        box.pack_start(self.pulse_note, False, False, 0)

        # Custom trackers ("anything else")
        self.custom_frame = Gtk.Frame(label="My own trackers")
        self.custom_box = Gtk.Grid(column_spacing=10, row_spacing=8)
        self.custom_box.set_border_width(8)
        self.custom_frame.add(self.custom_box)
        box.pack_start(self.custom_frame, False, False, 0)
        self.custom_entries = {}
        self._build_custom_fields()

        # Journal
        self.journal_view = Gtk.TextView()
        self.journal_view.set_wrap_mode(Gtk.WrapMode.WORD_CHAR)
        self.journal_view.set_left_margin(8)
        self.journal_view.set_right_margin(8)
        self.journal_view.get_buffer().connect("changed", self._mark_dirty)
        a11y(self.journal_view, "Journal",
             "Write anything about your day. Press Control Tab to leave this box.")
        box.pack_start(mnemonic_label("_Journal - how was your day? (Control+Tab leaves the box)",
                                      self.journal_view), False, False, 0)
        jsc = Gtk.ScrolledWindow()
        jsc.set_min_content_height(150)
        jsc.add(self.journal_view)
        box.pack_start(jsc, True, True, 0)

        brow = Gtk.Box(spacing=6)
        brow.pack_start(button("_Save check-in", self.save_entry, "Save this day. Control S."),
                        False, False, 0)
        brow.pack_start(button("_Read this day aloud", self.read_current), False, False, 0)
        brow.pack_start(button("Clear _form", self.clear_form), False, False, 0)
        box.pack_start(brow, False, False, 0)
        return scroller

    def _build_custom_fields(self):
        for child in self.custom_box.get_children():
            self.custom_box.remove(child)
        self.custom_entries = {}
        trackers = self.journal.settings["custom_trackers"]
        if not trackers:
            self.custom_box.attach(Gtk.Label(
                label="Add your own trackers, like blood sugar or pain level, in Settings.",
                xalign=0), 0, 0, 1, 1)
        for i, name in enumerate(trackers):
            ent = Gtk.Entry()
            ent.connect("changed", self._mark_dirty)
            a11y(ent, name)
            lbl = Gtk.Label(label=name + ":", xalign=0)
            lbl.set_mnemonic_widget(ent)
            self.custom_box.attach(lbl, 0, i, 1, 1)
            self.custom_box.attach(ent, 1, i, 1, 1)
            self.custom_entries[name] = ent
        self.custom_box.show_all()

    def _mark_dirty(self, *_):
        if not self._loading:
            self._dirty = True
        pulse = self.spins["pulse"].get_value() if hasattr(self, "spins") else 0
        if pulse and (pulse < 40 or pulse > 120):
            self.pulse_note.set_text("Note: a resting pulse of %d is outside the usual range. "
                                     "If you feel unwell, please contact a doctor." % pulse)
        elif hasattr(self, "pulse_note"):
            self.pulse_note.set_text("")

    def _on_mood_toggled(self, rb):
        self._mark_dirty()
        if rb.get_active() and not self._loading and not self._sr():
            self.speaker.say(MOOD_WORD[rb.mood])

    def _current_date(self):
        try:
            return dt.date.fromisoformat(self.date_entry.get_text().strip())
        except ValueError:
            return None

    def _date_typed(self):
        d = self._current_date()
        if d is None:
            self.announce("That date was not understood. Please type it like 2026-12-05.")
            return
        self.load_date(d, speak=True)

    def _shift_day(self, n):
        d = self._current_date() or dt.date.today()
        self.load_date(d + dt.timedelta(days=n), speak=True)

    def load_date(self, day, speak=False):
        if self._dirty and not self._confirm_discard():
            return
        self._loading = True
        key = day.isoformat()
        e = self.journal.entries.get(key, {})
        self.date_entry.set_text(key)
        self.mood_none.set_active(True)
        for rb in self.mood_buttons:
            if rb.mood == e.get("mood"):
                rb.set_active(True)
        unit = e.get("weight_unit", self.journal.settings["weight_unit"])
        self.weight_unit_label.set_text(unit)
        for k, sp in self.spins.items():
            sp.set_value(float(e.get(k, 0) or 0))
        for name, ent in self.custom_entries.items():
            ent.set_text(str(e.get("custom", {}).get(name, "")))
        self.journal_view.get_buffer().set_text(e.get("journal", ""))
        label = day.strftime("%A, %B %-d, %Y")
        if day == dt.date.today():
            label = "Today, " + label
        self.day_label.set_text(label + (" - saved" if e else " - no check-in yet"))
        self._loading = False
        self._dirty = False
        self._mark_dirty()
        self._dirty = False
        if speak:
            self.announce("%s. %s" % (label, "There is a saved check-in. Press Alt R to hear it."
                                      if e else "No check-in yet."))

    def _confirm_discard(self):
        dlg = Gtk.MessageDialog(transient_for=self, modal=True,
                                message_type=Gtk.MessageType.QUESTION,
                                buttons=Gtk.ButtonsType.NONE,
                                text="You have changes that are not saved.")
        dlg.add_buttons("_Discard changes", Gtk.ResponseType.NO, "_Cancel", Gtk.ResponseType.CANCEL,
                        "_Save first", Gtk.ResponseType.YES)
        dlg.set_default_response(Gtk.ResponseType.YES)
        self.speaker.say("You have changes that are not saved. Save first?")
        resp = dlg.run()
        dlg.destroy()
        if resp == Gtk.ResponseType.YES:
            self.save_entry()
            return True
        if resp == Gtk.ResponseType.NO:
            self._dirty = False
            return True
        return False

    def _form_entry(self):
        e = {}
        for rb in self.mood_buttons:
            if rb.get_active():
                e["mood"] = rb.mood
        for k, sp in self.spins.items():
            v = round(sp.get_value(), 1)
            if v:
                e[k] = v
        if "weight" in e:
            e["weight_unit"] = self.weight_unit_label.get_text()
        custom = {n: ent.get_text().strip() for n, ent in self.custom_entries.items()
                  if ent.get_text().strip()}
        if custom:
            e["custom"] = custom
        buf = self.journal_view.get_buffer()
        text = buf.get_text(buf.get_start_iter(), buf.get_end_iter(), False).strip()
        if text:
            e["journal"] = text
        return e

    def save_entry(self):
        day = self._current_date()
        if day is None:
            self.announce("Please fix the date first. Type it like 2026-12-05.")
            return
        e = self._form_entry()
        key = day.isoformat()
        if not e:
            self.announce("Nothing to save yet. Choose a mood or fill in a box first.")
            return
        old = self.journal.entries.get(key, {})
        # Keep values from trackers that were removed from Settings.
        if old.get("custom"):
            merged = dict(old["custom"])
            for name in self.custom_entries:
                merged.pop(name, None)
            merged.update(e.get("custom", {}))
            if merged:
                e["custom"] = merged
        e["saved_at"] = dt.datetime.now().isoformat(timespec="seconds")
        self.journal.entries[key] = e
        try:
            self.journal.save()
        except OSError as exc:
            self.announce("Could not save: %s" % exc.strerror)
            return
        self._dirty = False
        self.day_label.set_text(self.day_label.get_text().split(" - ")[0] + " - saved")
        self.summary_label.set_text(weekly_summary(self.journal))
        cheer = "Saved. Thank you for checking in."
        if e.get("mood") and e["mood"] <= 2:
            cheer += (" I'm sorry today is hard. You matter. If you are struggling, "
                      "please reach out to someone you trust or a support line.")
        elif e.get("mood") and e["mood"] >= 4:
            cheer += " It's good to hear you're doing well!"
        self.announce(cheer)

    def read_current(self):
        day = self._current_date()
        if day:
            self.announce(describe_entry(day.isoformat(), self._form_entry()),
                          "Reading this day aloud… Escape stops.")

    def clear_form(self):
        self._loading = True
        self.mood_none.set_active(True)
        for sp in self.spins.values():
            sp.set_value(0)
        for ent in self.custom_entries.values():
            ent.set_text("")
        self.journal_view.get_buffer().set_text("")
        self._loading = False
        self._dirty = True
        self.announce("Form cleared. Nothing is deleted until you save.")

    # ------------------------------------------------------------ History tab
    def _build_history(self):
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.set_border_width(12)
        # date, mood, weight, pulse, bp, sleep, water, notes, spoken description
        self.history_store = Gtk.ListStore(str, str, str, str, str, str, str, str)
        self.history_view = Gtk.TreeView(model=self.history_store)
        for i, title in enumerate(["Date", "Mood", "Weight", "Pulse", "Blood pressure",
                                   "Sleep", "Water", "Journal"]):
            cell = Gtk.CellRendererText()
            if i == 7:
                cell.set_property("ellipsize", 3)  # Pango.EllipsizeMode.END
            col = Gtk.TreeViewColumn(title, cell, text=i)
            col.set_resizable(True)
            if i == 7:
                col.set_expand(True)
            self.history_view.append_column(col)
        a11y(self.history_view, "History of check-ins, newest first")
        self.history_view.connect("row-activated", lambda *_: self._open_selected())
        self.history_view.get_selection().connect("changed", self._on_history_selected)
        box.pack_start(mnemonic_label("_History, newest first (Control+3). Enter opens a day:",
                                      self.history_view), False, False, 0)
        sc = Gtk.ScrolledWindow()
        sc.set_vexpand(True)
        sc.add(self.history_view)
        box.pack_start(sc, True, True, 0)

        row = Gtk.Box(spacing=6)
        row.pack_start(button("_Read day aloud", self._read_selected), False, False, 0)
        row.pack_start(button("_Open in check-in", self._open_selected), False, False, 0)
        row.pack_start(button("_Delete day…", self._delete_selected), False, False, 0)
        row.pack_start(button("Hear my _week", self.say_summary), False, False, 0)
        row.pack_start(button("E_xport to spreadsheet (CSV)…", self._export), False, False, 0)
        box.pack_start(row, False, False, 0)
        return box

    def _refresh_history(self):
        self.history_store.clear()
        for d in self.journal.dates():
            e = self.journal.entries[d]
            bp = "%s/%s" % (fmt_num(e["bp_sys"]), fmt_num(e["bp_dia"])) \
                if e.get("bp_sys") and e.get("bp_dia") else ""
            self.history_store.append([
                d, MOOD_WORD.get(e.get("mood"), ""),
                "%s %s" % (fmt_num(e["weight"]), e.get("weight_unit", "")) if e.get("weight") else "",
                fmt_num(e["pulse"]) if e.get("pulse") else "", bp,
                "%s h" % fmt_num(e["sleep"]) if e.get("sleep") else "",
                fmt_num(e["water"]) if e.get("water") else "",
                (e.get("journal") or "").replace("\n", " ")[:80]])

    def _selected_date(self):
        model, it = self.history_view.get_selection().get_selected()
        return model[it][0] if it else None

    def _on_history_selected(self, _sel):
        # Sighted users see the row; non-Orca listeners hear a short summary.
        d = self._selected_date()
        if d and not self._sr():
            e = self.journal.entries.get(d, {})
            mood = MOOD_WORD.get(e.get("mood"), "no mood")
            self.speaker.say("%s, %s" % (dt.date.fromisoformat(d).strftime("%A %B %-d"), mood))

    def _read_selected(self):
        d = self._selected_date()
        if not d:
            self.announce("Choose a day in the list first.")
            return
        self.announce(describe_entry(d, self.journal.entries[d]), "Reading… Escape stops.")

    def _open_selected(self):
        d = self._selected_date()
        if d:
            self.load_date(dt.date.fromisoformat(d), speak=True)
            self.notebook.set_current_page(1)

    def _delete_selected(self):
        d = self._selected_date()
        if not d:
            self.announce("Choose a day in the list first.")
            return
        nice = dt.date.fromisoformat(d).strftime("%A, %B %-d, %Y")
        dlg = Gtk.MessageDialog(transient_for=self, modal=True,
                                message_type=Gtk.MessageType.WARNING,
                                buttons=Gtk.ButtonsType.NONE,
                                text="Delete the check-in for %s?" % nice)
        dlg.format_secondary_text("This cannot be undone.")
        dlg.add_buttons("_Keep it", Gtk.ResponseType.CANCEL, "_Delete", Gtk.ResponseType.OK)
        dlg.set_default_response(Gtk.ResponseType.CANCEL)
        self.speaker.say("Delete the check-in for %s? This cannot be undone." % nice)
        resp = dlg.run()
        dlg.destroy()
        if resp == Gtk.ResponseType.OK:
            del self.journal.entries[d]
            self.journal.save()
            self._refresh_history()
            if self.date_entry.get_text() == d:
                self._dirty = False
                self.load_date(dt.date.fromisoformat(d))
            self.announce("Deleted %s." % nice)

    def _export(self):
        dlg = Gtk.FileChooserDialog(title="Export to spreadsheet", transient_for=self,
                                    action=Gtk.FileChooserAction.SAVE)
        dlg.add_buttons("_Cancel", Gtk.ResponseType.CANCEL, "_Export", Gtk.ResponseType.OK)
        dlg.set_do_overwrite_confirmation(True)
        dlg.set_current_name("health-journal.csv")
        if dlg.run() == Gtk.ResponseType.OK:
            path = dlg.get_filename()
            try:
                self.journal.export_csv(path)
                self.announce("Exported %d days to %s. It opens in any spreadsheet program."
                              % (len(self.journal.entries), os.path.basename(path)))
            except OSError as exc:
                self.announce("Could not export: %s" % exc.strerror)
        dlg.destroy()

    # ------------------------------------------------------------ Settings tab
    def _build_settings(self):
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.set_border_width(12)
        s = self.journal.settings

        def check(text, key, desc):
            cb = Gtk.CheckButton.new_with_mnemonic(text)
            cb.set_active(bool(s.get(key)))
            a11y(cb, text.replace("_", ""), desc)

            def toggled(btn):
                s[key] = btn.get_active()
                self.journal.save()
                if key == "speak":
                    self.speaker.enabled = s[key]
                if key == "high_contrast":
                    self._apply_style()
                self.announce("%s %s." % (text.replace("_", ""), "on" if s[key] else "off"),
                              speak=not self._sr())
            cb.connect("toggled", toggled)
            box.pack_start(cb, False, False, 0)
            return cb

        self.settings_focus = check("_Speak messages out loud", "speak",
                                    "Health Access talks using Speech Dispatcher. Works with Orca.")
        check("I use a screen _reader such as Orca (don't repeat what it says)",
              "screen_reader_mode", "Only speak things the screen reader cannot tell you.")
        check("_High contrast colours", "high_contrast", "Yellow and white on black.")

        urow = Gtk.Box(spacing=12)
        urow.pack_start(Gtk.Label(label="Weight unit:"), False, False, 0)
        lb = Gtk.RadioButton.new_with_mnemonic_from_widget(None, "_Pounds (lb)")
        kg = Gtk.RadioButton.new_with_mnemonic_from_widget(lb, "_Kilograms (kg)")
        st = Gtk.RadioButton.new_with_mnemonic_from_widget(lb, "S_tone (st)")
        for rb, unit in ((lb, "lb"), (kg, "kg"), (st, "st")):
            rb.set_active(s["weight_unit"] == unit)
            rb.connect("toggled", self._unit_toggled, unit)
            urow.pack_start(rb, False, False, 0)
        box.pack_start(urow, False, False, 0)

        size = Gtk.SpinButton.new_with_range(10, 48, 1)
        size.set_value(s["font_size"])
        a11y(size, "Text size in points")

        def size_changed(sp):
            s["font_size"] = int(sp.get_value())
            self.journal.save()
            self._apply_style()
        size.connect("value-changed", size_changed)
        row = Gtk.Box(spacing=6)
        row.pack_start(mnemonic_label("Text si_ze:", size), False, False, 0)
        row.pack_start(size, False, False, 0)
        box.pack_start(row, False, False, 0)

        rate = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, -80, 80, 10)
        rate.set_value(s["speech_rate"])
        a11y(rate, "Speech speed. Left is slower, right is faster.")

        def rate_changed(sc):
            s["speech_rate"] = int(sc.get_value())
            self.speaker.rate = s["speech_rate"]
            self.journal.save()
        rate.connect("value-changed", rate_changed)
        rate.connect("key-release-event", lambda *_: self.speaker.say("This is my speed.") and False)
        rate.connect("button-release-event", lambda *_: self.speaker.say("This is my speed.") and False)
        row = Gtk.Box(spacing=6)
        row.pack_start(mnemonic_label("Speech spee_d:", rate), False, False, 0)
        row.pack_start(rate, True, True, 0)
        box.pack_start(row, False, False, 0)

        # Custom trackers
        self.tracker_store = Gtk.ListStore(str)
        self.tracker_view = Gtk.TreeView(model=self.tracker_store)
        self.tracker_view.append_column(Gtk.TreeViewColumn("Tracker", Gtk.CellRendererText(), text=0))
        a11y(self.tracker_view, "My own trackers")
        box.pack_start(mnemonic_label(
            "My own _trackers (for example blood sugar, pain level, steps, medicine taken):",
            self.tracker_view), False, False, 6)
        tsc = Gtk.ScrolledWindow()
        tsc.set_min_content_height(110)
        tsc.add(self.tracker_view)
        box.pack_start(tsc, False, True, 0)
        trow = Gtk.Box(spacing=6)
        self.tracker_entry = Gtk.Entry()
        self.tracker_entry.connect("activate", lambda *_: self._add_tracker())
        a11y(self.tracker_entry, "New tracker name")
        trow.pack_start(mnemonic_label("New tracker _name:", self.tracker_entry), False, False, 0)
        trow.pack_start(self.tracker_entry, True, True, 0)
        trow.pack_start(button("_Add tracker", self._add_tracker), False, False, 0)
        trow.pack_start(button("Re_move tracker", self._remove_tracker), False, False, 0)
        box.pack_start(trow, False, False, 0)
        self._refresh_trackers()

        info = Gtk.Label(xalign=0, selectable=True)
        info.set_line_wrap(True)
        info.set_text("Your journal is private and stays on this computer: %s\nSpeech: %s"
                      % (self.journal.path, self.speaker.method))
        box.pack_start(info, False, False, 12)
        return box

    def _unit_toggled(self, rb, unit):
        if rb.get_active():
            self.journal.settings["weight_unit"] = unit
            self.journal.save()
            if "weight" not in self.journal.entries.get(self.date_entry.get_text(), {}):
                self.weight_unit_label.set_text(unit)
                a11y(self.spins["weight"], "Weight in %s" % unit, "Leave at 0 to skip.")

    def _refresh_trackers(self):
        self.tracker_store.clear()
        for t in self.journal.settings["custom_trackers"]:
            self.tracker_store.append([t])

    def _add_tracker(self):
        name = self.tracker_entry.get_text().strip()
        trackers = self.journal.settings["custom_trackers"]
        if not name:
            self.announce("Type a name for the tracker first, like blood sugar.")
            return
        if name.lower() in (t.lower() for t in trackers):
            self.announce("You already have a tracker called %s." % name)
            return
        trackers.append(name)
        self.journal.save()
        self.tracker_entry.set_text("")
        self._refresh_trackers()
        self._rebuild_custom_keep_values()
        self.announce("Added tracker %s. It is now on the Check-in tab." % name)

    def _remove_tracker(self):
        model, it = self.tracker_view.get_selection().get_selected()
        if not it:
            self.announce("Choose a tracker in the list first.")
            return
        name = model[it][0]
        self.journal.settings["custom_trackers"].remove(name)
        self.journal.save()
        self._refresh_trackers()
        self._rebuild_custom_keep_values()
        self.announce("Removed tracker %s. Values you already saved are kept." % name)

    def _rebuild_custom_keep_values(self):
        values = {n: e.get_text() for n, e in self.custom_entries.items()}
        was_loading, self._loading = self._loading, True
        self._build_custom_fields()
        for n, ent in self.custom_entries.items():
            ent.set_text(values.get(n) or str(
                self.journal.entries.get(self.date_entry.get_text(), {}).get("custom", {}).get(n, "")))
        self._loading = was_loading


class HealthApp(Gtk.Application):
    def __init__(self):
        super().__init__(application_id=APP_ID)
        self.window = None

    def do_activate(self):
        if self.window is None:
            self.window = HealthWindow(self, Journal(), Speaker())
        self.window.present()


def self_test():
    import tempfile
    with tempfile.TemporaryDirectory() as tmp:
        j = Journal(os.path.join(tmp, "j.json"))
        today = dt.date(2026, 12, 5)
        for i, (mood, w, p) in enumerate([(2, 180.0, 72), (3, 179.4, 70), (4, 179.0, 68), (5, 178.6, 66)]):
            d = (today - dt.timedelta(days=3 - i)).isoformat()
            j.entries[d] = {"mood": mood, "weight": w, "weight_unit": "lb", "pulse": p,
                            "custom": {"Blood sugar": "5.6"}, "journal": "Day %d" % i}
        j.settings["custom_trackers"] = ["Blood sugar"]
        j.save()
        j2 = Journal(j.path)
        assert len(j2.entries) == 4
        summary = weekly_summary(j2, today)
        print(summary)
        assert "4 times" in summary and "going up" in summary and "down by 1.4 lb" in summary
        print(describe_entry(today.isoformat(), j2.entries[today.isoformat()]))
        csv_path = os.path.join(tmp, "out.csv")
        j2.export_csv(csv_path)
        with open(csv_path) as fh:
            lines = fh.read().splitlines()
        assert len(lines) == 5 and "Blood sugar" in lines[0]
        print("message of the day:", message_of_the_day(today))
    print("ALL OK")
    return 0


if __name__ == "__main__":
    if "--self-test" in sys.argv:
        sys.exit(self_test())
    sys.exit(HealthApp().run([sys.argv[0]]))
