# Health Access

An accessible GTK3 daily health journal for blind and sighted people.

- **Today**: an encouraging message of the day, spoken out loud (F5), plus a plain-language summary of your week (F6).
- **Check-in**: mood (1 Very low to 5 Great, chosen with arrow keys), weight (lb, kg or stone), pulse, blood pressure, sleep, water, **your own trackers** (blood sugar, pain level, steps…) and a free-text **journal**. Control+S saves. Alt+P and Alt+N move between days.
- **History**: every day in a list that screen readers can read. Read a day aloud, edit it, delete it, or export everything to CSV for a spreadsheet.
- **Accessible**: works with Orca, speaks through Speech Dispatcher or eSpeak NG, a shortcut for every control, large text, high contrast and a strong focus outline.

Your data stays on your computer in `~/.local/share/health-access/journal.json`, readable only by you.

## Run
```sh
./health-access
python3 health_access.py --self-test
```
Press **F1** in the app for all the keys.

## License

This project is licensed under the GNU Affero General Public License v3.0 (AGPL-3.0). See the LICENSE file.

## Voices

The desktop app can speak with any English voice in Speech Dispatcher (such as OpenEVV and RHVoice) or
with classic eSpeak. Choose one in the "Voice for all my apps" list. Your choice works in all the apps.

## Android

The Android app is in `mobile/`. Build it with `cd mobile/android && nix-shell sdk.nix --run ./build.sh`.
Keep `mobile/android/release.keystore` and its password file safe. They are not in git, and updates must be signed with the same key.
