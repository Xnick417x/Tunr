# Contributing to Tunr

Bug reports, ideas, fixes and translations are all welcome.

## Bugs and ideas

[Open an issue](https://github.com/Xnick417x/Tunr/issues/new/choose) with the bug report or feature request form. Search the open ones first: yours may be there already.

Tunr is based on [Aeri](https://github.com/grapedjuice/ytm-rs), a desktop app. Problems with the Android app belong here. Problems with Aeri on a computer belong [in Aeri's repository](https://github.com/grapedjuice/ytm-rs/issues).

## Where things go

- **How the phone app looks and works:** `android/app`.
- **What the app can ask YouTube Music for:** `android/engine`.
- **A fix in `src/`:** this is Aeri's code, which the engine uses as it is. If the fix helps Aeri too, please offer it there first. Tunr gets it with the next merge, and the two stay close.
- **A theme:** `android/app/src/main/assets/themes.json`. Anything a theme leaves out looks like Tunr's own. `Theme` in `android/app/src/main/kotlin/io/github/xnick417x/tunr/ui/Themes.kt` lists everything it can set. Name the creator and link to the original.

For anything large, open an issue before you start.

## Before you open a pull request

See [Building from source](README.md#building-from-source). Then:

- For the app, `./gradlew assembleDebug lintDebug testDebugUnitTest` in `android/` has to pass.
- For the engine, `cargo ndk -t arm64-v8a -P 31 clippy --release --locked -- -D warnings` in `android/engine/` has to pass. GitHub also runs the engine's tests on an Android emulator, and checks all of this on every pull request.
- Run the app on a phone and try what you changed. Say in the pull request what you tried.

## Writing the change

- One pull request, one change. Keep it small, and reuse what's there.
- Text people see is American English ("color", "canceled") and short. See [TRANSLATING.md](TRANSLATING.md).
- Comments say why, on one line.
- Titles and commit messages say what changes for someone using the app, for example "Queue: dragging a song no longer opens its menu".
- Never commit keys, passwords or cookies.

## License

By contributing, you agree that your contribution is licensed under the project's [GPL-3.0](LICENSE) license.
