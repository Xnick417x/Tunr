# Privacy

Tunr has no accounts of its own, no ads and no analytics, and sends no crash reports. It has no server. It only talks to the services below, for the features that need them. Each of them sees your IP address, as any website does.

- **YouTube Music and Google** (`music.youtube.com`, `youtube.com`, `youtubei.googleapis.com`, `googlevideo.com`, `googleusercontent.com`, `accounts.google.com`): browsing, playback, covers, likes, playlists and sign-in. When you're signed in, the songs you play count toward your YouTube Music history. **Settings › Keep YouTube Music history** turns that off.
- **Lyrics cache** (`lyrics.aerimusic.app`, run by Aeri's developer): receives the song's YouTube ID, title, artist, album and length, and passes the request on to Better Lyrics when it doesn't have the lyrics. Aeri says it keeps lyrics per song, not per person, and logs no IP addresses and no song names.
- **Better Lyrics and Unison** (`lyrics.api.dacubeking.com`, `unison.betterlyrics.org`): receive the same details to find synced lyrics, and lines of the lyrics for translation or romanization.
- **LRCLIB** (`lrclib.net`): receives the song's title, artist, album and length.
- **Google Translate** (`translate.googleapis.com`, `clients5.google.com`): receives lyric lines that Better Lyrics couldn't translate or romanize.
- **SponsorBlock** (`sponsor.ajay.app`), while **Skip non-music parts** is on: receives the first four characters of a hash of the video's ID. It never sees which video is playing.

## What stays on your phone

Your sign-in, queue, listening and search history, settings, downloads and the cache are kept in the app's private storage, which other apps can't read. The sign-in isn't separately encrypted yet. Android's backup is off for Tunr, so none of it is copied to the cloud. You can clear the history and the cache in the app. Uninstalling Tunr removes everything.

## Permissions

- **Internet and network state**: to stream, and to follow your choice about downloads over mobile data.
- **Notifications**: to show the player's controls and download progress. Tunr works without it.
- **Foreground service and wake lock**: to keep playing and downloading while the screen is off.
