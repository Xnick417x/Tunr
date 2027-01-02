# Privacy

Tunr has no accounts of its own, no ads and no analytics, and sends nothing about crashes by itself. It has no server. It only talks to the services below, for the features that need them. Each of them sees your IP address, as any website does.

- **YouTube Music and Google** (`music.youtube.com`, `youtube.com`, `youtubei.googleapis.com`, `googlevideo.com`, `googleusercontent.com`, `accounts.google.com`): browsing, playback, covers, likes, playlists and sign-in. Like counts and upload dates are asked for without your account. When you're signed in, the songs you play count toward your YouTube Music history. **Settings › Keep YouTube Music history** turns that off. If you pick a Google account that's on your phone, Tunr learns only its address, and fills it in on Google's sign-in page.
- **Better Lyrics and Unison** (`lyrics.api.dacubeking.com`, `unison.betterlyrics.org`): receive the same details to find synced lyrics, and lines of the lyrics for translation or romanization. About once a day, Tunr opens Better Lyrics' check page out of sight to get a pass. That page uses Cloudflare Turnstile (`challenges.cloudflare.com`) to tell people from bots.
- **LRCLIB** (`lrclib.net`): receives the song's title, artist, album and length.
- **NetEase Cloud Music** (`music.163.com`, in China), when none of the others has lyrics timed word by word for a song, when you put it first under **Settings › Lyrics › Lyrics sources**, or when you search for lyrics by hand: receives the title and artist. Switched off there, it's never asked.
- **Google Translate** (`translate.googleapis.com`, `clients5.google.com`): receives lyric lines that Better Lyrics couldn't translate, only while **Settings › Lyrics › Translate all lyrics** is on (it's off unless you turn it on).
- **GitHub** (`raw.githubusercontent.com`): gives AutoEq's list of headphones and the curve of the one you pick, only when you open **Equalizer › Headphones**. It receives nothing about you or your music beyond the request itself.
- **Your own music sources**, only if you add any under **Settings › Sound › Sources**: receive the title and artist of the songs you play, the ones up next, and the ones you download if you switch that on, and can see your IP address. Tunr comes with none. Their addresses are kept encrypted on your phone.
- **SponsorBlock** (`sponsor.ajay.app`), while **Skip non-music parts** is on: receives the first four characters of a hash of the video's ID. It never sees which video is playing.
- **Shazam** (`amp.shazam.com`, run by Apple), only when you use **Recognize a song**: receives a fingerprint of up to 12 seconds of what the microphone hears, which can't be played back, with a random ID and a fixed placeholder location, not yours. The recording itself never leaves your phone.
- **Spotify** (`spotify.com`), only when you use **Import playlists** with a Spotify link or sign-in: is asked for the playlists you pick. Your Spotify sign-in is kept encrypted on your phone. The songs' titles and artists are then searched for on YouTube Music.
- **Last.fm** (`ws.audioscrobbler.com`), only after you connect it: receives the songs you play, with their artist, album, length and when you played them.
- **ListenBrainz** (`api.listenbrainz.org`, or the server you enter), only after you connect it: receives the same, and the song's YouTube Music link.
- **Aeri's theme site** (`themes.aerimusic.app`), only on the **Themes** page: is asked for its list of themes, and for a theme's file when you tap one that isn't on your phone yet or has an update. A download counts for the theme's maker. To count each visitor once a day, the site keeps a shortened one-way hash made from your IP address and the app's name.
- **GitHub** (`api.github.com`, `raw.githubusercontent.com`), while **Check for updates** is on: is asked once a day for the newest version's number and for small fixes, and up to once an hour while songs don't play. The fixes are settings signed by Tunr's developer, never code. Nothing about you is sent.

## TVs, speakers and computers

With **Play on**, Tunr looks for TVs and speakers on your own network while that list is open, and for computers with Aeri while that list or the pairing page is open. A TV or speaker you pick receives the music from your phone, with the song's title, artist, album and cover. A computer is only connected to after you pair it with the code it shows. It and your phone then tell each other what they play, over an encrypted connection in your own network. What a TV, or Aeri on the computer, does with this is up to them.

## Crash reports

If Tunr crashes, it saves the technical details, its version, your Android version and your phone's model on the phone. Web and email addresses are taken out. Nothing is sent. **Settings › Report a problem** shows you the text, and you choose whether to post it as a public issue on GitHub or delete it.

## Android Auto and other apps

A connected car, a watch and Google's assistant can read your lists through Tunr to show and play them. Other apps only see what's playing, as with any music player.

## What stays on your phone

Your sign-in, queue, listening and search history, settings, downloads and the cache are kept in the app's private storage, which other apps can't read. Downloaded songs also show in Android's Files app, and another app only gets one that you pick for it. The sign-in is also encrypted with a key kept in Android's keystore. Android's backup is off for Tunr, so none of it is copied to the cloud. You can clear the history and the cache in the app. Uninstalling Tunr removes everything.

## Permissions

- **Internet and network state**: to stream, and to follow your choice about downloads over mobile data.
- **Notifications**: to show the player's controls and download progress. Tunr works without it.
- **Microphone**: only while **Recognize a song** listens. Android asks you first, and Tunr works without it.
- **Foreground service and wake lock**: to keep playing and downloading while the screen is off.
