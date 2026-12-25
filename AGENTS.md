# Notes for coding agents

Read [CONTRIBUTING.md](CONTRIBUTING.md) before you change anything or open a pull request. In short:

- Tunr is the Android app in `android/`. Everything else comes from Aeri. Change it only when the engine needs it, in the style of the file, so that Aeri's fixes still merge.
- One pull request, one change. Fill in the [pull request template](.github/pull_request_template.md).
- Text people see is American English. Text the desktop app already has comes from `locales/` through `python3 android/strings.py`; text only the phone app has goes in `android/app/src/main/res/values/strings.xml`.
- Try the change on a phone and say what you tried. A build alone is not a check.
- Never print, log or commit a cookie, key or password.
