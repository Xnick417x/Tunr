<p align="center">
  <img src="docs/media/tunr-icon.png" width="112" alt="Tunr's icon: a white tuning fork with a red sound wave on each side" />
</p>

<h1 align="center">Tunr</h1>

<p align="center">
  <strong>A YouTube Music player for Android, based on <a href="https://github.com/grapedjuice/aeri">Aeri</a></strong> — blurred glass, lyrics that follow every word, 71 themes, music videos, podcasts, downloads and background playback, with no ads and no tracking.
</p>

<p align="center">
  <a href="https://github.com/Xnick417x/Tunr/actions/workflows/android-engine.yml"><img src="https://github.com/Xnick417x/Tunr/actions/workflows/android-engine.yml/badge.svg" alt="Android checks" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue.svg" alt="GPL-3.0 licensed" /></a>
  <img src="https://img.shields.io/badge/Android-12%2B%20(API%2031%2B)-3DDC84?logo=android&logoColor=white" alt="Android 12 or newer" />
  <img src="https://img.shields.io/badge/engine-Rust-B7410E?logo=rust&logoColor=white" alt="Rust engine" />
</p>

<p align="center">
  <a href="https://ko-fi.com/xnick417x"><img src="https://storage.ko-fi.com/cdn/brandasset/v2/support_me_on_kofi_blue.png" width="200" alt="Support me on Ko-fi" /></a>
</p>

<p align="center">
  <a href="#features">Features</a> ·
  <a href="#themes">Themes</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#building-from-source">Build from source</a> ·
  <a href="#based-on-aeri">Based on Aeri</a> ·
  <a href="#support-tunr">Support</a>
</p>

> [!NOTE]
> **Tunr is an independent Android app based on [Aeri](https://github.com/grapedjuice/aeri)** ([aerimusic.app](https://aerimusic.app)), the open-source YouTube Music client for Windows, macOS and Linux. Aeri's Rust code talks to YouTube Music and finds the lyrics; Tunr adds the phone app around it. Please report problems with the Android app here, not to Aeri.

## Download

Get the APK from [Releases](https://github.com/Xnick417x/Tunr/releases/latest) and open it. It needs Android 12 or newer on a 64-bit ARM phone. Android asks you to allow installs from your browser or file manager the first time.

## Features

- **Plays in the background**: controls in the notification, on the lock screen and on headphones. The queue is still there after a restart.
- **Lyrics that follow the song**: word by word, also where only whole lines are timed, with translations and romanization. Tap a line to jump to it. Hold the lyrics button for their size, look, timing, sources and translation, or share a few lines as a picture. Tap the cover or swipe it up to open them, and swipe across or pull down to close them.
- **71 themes**, light and dark. See [Themes](#themes).
- **Blurred glass**: the bars and menus blur what's behind them, over a background that drifts in the cover's colors.
- **Your library**: sign in to see your playlists, albums, artists and liked songs, to like songs, and to make, edit and sort playlists. Browsing and playing work without an account too.
- **Full-size covers**: the player shows the cover edge to edge, fading into the background.
- **Landscape**: the cover or video on one half of the player, lyrics or queue on the other.
- **Music videos**: switch a song to its video and back while it plays. Tap it to see the whole picture, or fill the screen with it.
- **Podcasts**: search shows and episodes, skip back 10 or ahead 30 seconds, and go on where you left off.
- **Home, Explore and search**: recommendations, charts, moods, new releases, and search with filters. **Show more** at the end of a row on Home adds more like it.
- **Not interested**: hold something YouTube Music recommends to see less like it, with undo. Needs an account.
- **Queue**: drag to reorder, play next, radio with other mixes to pick from, repeat, and autoplay of similar songs at the end. Swipe a song to the right to play it next. **Smart shuffle** mixes in similar songs.
- **Live streams**: play them like songs, with the sound going on in the background.
- **Downloads**: keep songs, albums and playlists on the phone and play them without a connection. They're `.opus` or `.m4a` files with the cover inside, and show in Android's Files app, to copy, share or delete.
- **Sound**: 10-band equalizer with your own presets and ready-made curves for headphones, bass boost, crossfade, reverb, volume leveling, speed and pitch, balance, mono, and skipping silence. Tunr can remember them for a song or a headphone.
- **Your own music sources**: add the address of one, and songs play from it when it has them. Tunr comes with none.
- **Recognize a song** that plays nearby.
- **Comments**: read, like, answer and write them, from a song's menu.
- **History and stats**: what you played, for how long, and your year in review. **ListenBrainz** can get what you play.
- **Import playlists** from Spotify or a file, and **back up** Tunr's settings, history and themes to a file.
- **Hide songs and artists** you don't want to hear.
- **Data saver** for mobile data.
- **Skips what isn't music** in music videos, using [SponsorBlock](https://sponsor.ajay.app).
- **Sleep timer**: after 5 to 90 minutes, or at the end of the song.
- **Two home screen widgets**, 4x2 and 2x2, with the playing song and its buttons. Both can be resized. Quick Settings tiles play or pause, and recognize a song.
- **Android Auto**: your lists, search and playback in the car. See [Good to know](#good-to-know).
- **YouTube Music links** open in Tunr, and can be shared to it.
- **23 languages**: most text comes from Aeri's translations. The phone app's own text was translated by AI, so corrections are welcome.

## Themes

**Settings › Themes** has 71 themes. The default is Tunr's own look. Of the others, 29 are Aeri's themes and 28 come from [Aeri's theme site](https://themes.aerimusic.app/), all rebuilt for the phone, one uses the open Catppuccin palette, and twelve are Tunr's own: Light, Drift (soft lights that float behind the player), Lilac (light purple), Blossom (pink), Petal (light pink), Ocean (blue), Sky (light blue), Reef (teal blue), Lagoon (teal), Forest (green), Sunset (orange) and Ruby (red). Each one changes the colors, the font, the background, the shapes, the player and how the lyrics move.

| Theme | By | Theme | By |
|---|---|---|---|
| Classic | Aeri | [Dynamic Background](https://github.com/chengggit/YouTube-Music-Dynamic-Theme) | chengggit |
| [Apple Music](https://github.com/tposejank/blyrics-am-theme) | tposejank | [Darky](https://github.com/ankit008-mishra/Darky) | ankit008-mishra |
| [Apple Music Refine](https://github.com/ankit008-mishra/apple-music-v3) | ankit008-mishra | [Glassy Blur](https://github.com/ankit008-mishra/Glassyblur) | ankit008-mishra |
| [AppleTify](https://github.com/a-dogann/-ADNEXTGEN-THEME) | a-dogann | [Lucid](https://github.com/drago-oo/lucid-theme) | drago-oo |
| [Spicy](https://github.com/olafix52/spicy-for-youtube-music) | olafix52 | [Colorful Vocals](https://github.com/adaliea/blyrics-colorful-vocals) | adaliea |
| [Material 3](https://github.com/adidotzip/Material3) | adidotzip | [Minimal](https://github.com/ramansg/Minimal) | semicolonhope |
| [Expressive](https://github.com/decipher3114/better-lyrics-expressive) | decipher3114 | [Minimalism Music](https://github.com/notacoderlols/Minimalisic-Music) | notacoderlols |
| Fluent | Aeri | [ModernPlayer](https://github.com/snw-mint/better-lyrics-modern-player) | snw-mint |
| [reCover](https://github.com/mukeenanyafiq/recover-theme) | mukeenanyafiq | [Opacity Based Karaoke](https://github.com/ramansg/Max-Performance-BlyricsTheme) | semicolonhope |
| [Spinning Record](https://github.com/Xtremerspro/spinning-record) | Xtremerspro | [Spotifont](https://github.com/mukeenanyafiq/spotifont-theme) | mukeenanyafiq |
| [Clarity](https://github.com/AlFarrizi-Studio/Clarity-Theme) | Al Farrizi | [Spotlight](https://github.com/better-lyrics/theme-spotlight) | boidushya |
| [Lyric Glow](https://github.com/LMatiuxXcd/lyric-glow) | MatiuxXcd | [EqualTweaks](https://github.com/TheJosuep/better-lyrics-equal-tweaks-theme) | thejosuep |
| [Burn](https://github.com/ramansg/Burn-BlyricsTheme) | semicolonhope | [Better-YTM](https://github.com/WolftheE/better-ytm) | WolftheE |
| [Sustain](https://github.com/better-lyrics/theme-sustain) | boidushya | [YouTube TV](https://github.com/mukeenanyafiq/youtube-tv-theme) | mukeenanyafiq |
| [Even Better Lyrics Plus](https://github.com/better-lyrics/theme-eblp) | boidushya, noah | [Catppuccin](https://github.com/catppuccin/catppuccin) | Catppuccin |

Most of these were first made for [Better Lyrics](https://github.com/better-lyrics/themes) by the people named above, then rebuilt for Aeri. The next ones were shared on Aeri's theme site by the people who made them:

| Theme | By | Theme | By |
|---|---|---|---|
| [Aeri](https://themes.aerimusic.app/theme/aeri) | Aeri | [Tiktok tweaks](https://themes.aerimusic.app/theme/tiktok-tweaks) | DEADTUNA4 |
| [Apple Tv](https://themes.aerimusic.app/theme/apple-tv) | huancaromeronillsbrayan12-art | [Minimal Theme](https://themes.aerimusic.app/theme/minimal-theme) | Krishna |
| [CIDR](https://themes.aerimusic.app/theme/cidr) | Mahammad Ismayilov | [Minimalism](https://themes.aerimusic.app/theme/minimalism) | Reinaa-arc1 |
| [Annie](https://themes.aerimusic.app/theme/annie) | Khai | [Opacity Based Karaoke remix](https://themes.aerimusic.app/theme/opacity-based-karaoke-remix) | pedrojuliancolmenares-spec |
| [PixelPlayer-like](https://themes.aerimusic.app/theme/pixelplayer-like) | weizhuangzhe0817 | [Vzz fresh look](https://themes.aerimusic.app/theme/vzz-fresh-look) | Yogi nursamsi |
| [Grayspin](https://themes.aerimusic.app/theme/grayspin) | nekromantik | [Vzz_x_Noir Anthem](https://themes.aerimusic.app/theme/vzz-x-noir-athem) | Yogi nursamsi |
| [Dynamic Background (BOB REMIX)](https://themes.aerimusic.app/theme/dynamic-background-bob-remix) | xiitbob | [Elegant (Akhil)](https://themes.aerimusic.app/theme/elegant-akhil) | AKHIL-4547 |
| [Frost Glass Dynamic Background](https://themes.aerimusic.app/theme/frost-glass-dynamic-background) | Harekrishna Manna | [Catppuccin Mocha](https://themes.aerimusic.app/theme/catppuccin-mocha) | Fabian Dettmer |
| [Frost Glass Dynamic Background remix](https://themes.aerimusic.app/theme/frost-glass-dynamic-background-remix) | Vixium9424 | [Purple Power](https://themes.aerimusic.app/theme/purple-power) | elqiwis |
| [Auroralyst](https://themes.aerimusic.app/theme/auroralyst) | Zolaa | [Dynamic Background Blue (Fanty edit)](https://themes.aerimusic.app/theme/dynamic-background-blue-fanty-edit) | El Fanta |
| [Tuki](https://themes.aerimusic.app/theme/tuki) | Alejo | [Dynamic remix](https://themes.aerimusic.app/theme/dynamic-remix) | NawwafHafizh |
| [GOAT THEAM](https://themes.aerimusic.app/theme/goat-theam) | ishangupta9999z-ui | [Nord](https://themes.aerimusic.app/theme/nord) | Albertus Joubert |
| [Froatia](https://themes.aerimusic.app/theme/froatia) | Abdbyte | [Everforest](https://themes.aerimusic.app/theme/everforest) | nmatic00 |
| [Duet](https://themes.aerimusic.app/theme/duet) | Eyver Gomez | [Ember](https://themes.aerimusic.app/theme/ember) | Eyver Gomez |

Tap a theme from Aeri's site to download it, which counts for its maker there. New ones show up by themselves, the latest first under **New**. Hold a theme in the app to open the original. Some details differ on a phone, and fonts that can't be shared are replaced by similar open ones. Theme names belong to their owners and only say what a look is modeled on.

## Screenshots

<p align="center">
  <img src="docs/media/player.webp" width="200" alt="The player with a large cover, seek bar and controls over a background in the cover's colors" />
  <img src="docs/media/lyrics.webp" width="200" alt="Synced lyrics with the sung line bright and the others blurred" />
  <img src="docs/media/themes.webp" width="200" alt="The Themes page in Settings, with a small preview of each theme" />
  <img src="docs/media/sleep.webp" width="200" alt="The sleep timer in a blurred glass sheet over the player" />
</p>

<p align="center">
  <img src="docs/media/looks.webp" width="820" alt="The player and lyrics in eight of the themes" />
</p>

## Building from source

Tunr has two parts: a Rust engine and a Kotlin app.

1. **Engine.** Needs Rust, the Android NDK and [`cargo-ndk`](https://github.com/bbqsrc/cargo-ndk):

   ```sh
   cd android/engine
   cargo ndk -t arm64-v8a -P 31 -o ../app/src/main/jniLibs build --release --locked
   ```

   GitHub builds it too: every run of the [Android](https://github.com/Xnick417x/Tunr/actions/workflows/android-engine.yml) workflow has the finished library attached. Put it in `android/app/src/main/jniLibs/arm64-v8a/`.

2. **App.** Needs JDK 17 or newer and the Android SDK:

   ```sh
   cd android
   ./gradlew assembleDebug
   ```

The APK is then in `android/app/build/outputs/apk/debug/`. It runs on 64-bit ARM phones with Android 12 or newer.

## How the repo is laid out

| Folder | What it is |
|---|---|
| `android/app` | The Tunr app: Kotlin, Jetpack Compose and Media3 |
| `android/engine` | The Rust library that makes Aeri's code usable from the app |
| `src`, `locales`, `assets` | Aeri's code, translations and fonts. The engine builds parts of `src` as they are, so fixes made in Aeri can be merged |
| `installer`, `linux`, `macos`, `server`, `lyrics-server`, `site`, `vendor` | The rest of Aeri: its desktop packages, servers and website. Tunr doesn't build them |

## Privacy

Tunr has no ads, no analytics and no server of its own. It talks to YouTube Music, to the services that lyrics and SponsorBlock come from, and to GitHub to check for updates. [PRIVACY.md](PRIVACY.md) lists each one and what it receives.

## Good to know

- Tunr is an unofficial app and isn't affiliated with YouTube or Google. If a change at YouTube Music breaks something, we'll fix it as quickly as we can, and Tunr will tell you when the update is ready.
- Android Auto only lists apps from outside Google Play after you turn on **Unknown sources** in its developer settings.
- Some songs need an account, and songs only for Premium members need YouTube Premium.

## Contributing

Bug reports, ideas, fixes and translations are welcome. Start with [CONTRIBUTING.md](CONTRIBUTING.md).

## Based on Aeri

Tunr wouldn't exist without **[Aeri](https://github.com/grapedjuice/aeri)** by [grapedjuice](https://github.com/grapedjuice) and [its contributors](https://github.com/grapedjuice/aeri/graphs/contributors). The code that reaches YouTube Music, the lyrics search, most translations, the themes and the original design all come from there. If you want YouTube Music on a computer, use Aeri, and consider [supporting its developer](https://ko-fi.com/grapedjuice).

Thanks also to:

- [Better Lyrics](https://github.com/better-lyrics) for lyrics, for Kawarp, which the moving background is based on, and to the creators of its themes
- [Unison](https://unison.betterlyrics.org) and [LRCLIB](https://lrclib.net) for more lyrics, NetEase Cloud Music where they have no word times, and [SponsorBlock](https://sponsor.ajay.app) for the parts to skip
- [EJS](https://github.com/yt-dlp/ejs) from yt-dlp, running in [QuickJS](https://github.com/DelSkayn/rquickjs), for signed-in playback
- [Media3](https://github.com/androidx/media), [Jetpack Compose](https://developer.android.com/compose), [Coil](https://github.com/coil-kt/coil) and [OkHttp](https://github.com/square/okhttp)
- [Catppuccin](https://github.com/catppuccin/catppuccin) for the palette of the same name
- Inter, DM Sans, Google Sans Flex, Figtree and Instrument Sans (SIL OFL 1.1), and [Lucide](https://lucide.dev) icons

## License

[GPL-3.0](LICENSE), the same as Aeri.

## Support Tunr

<p align="center">
  <a href="https://ko-fi.com/xnick417x"><img src="https://storage.ko-fi.com/cdn/brandasset/v2/support_me_on_kofi_blue.png" width="260" alt="Support me on Ko-fi" /></a>
</p>

Tunr is free and has no ads. If you like it, you can leave a tip on Ko-fi. It's completely optional and always appreciated.

---

Tunr, an unofficial Android app based on Aeri, is maintained by [Xnick417x](https://github.com/Xnick417x).
