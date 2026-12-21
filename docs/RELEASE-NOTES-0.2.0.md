# PAudioBooks 0.2.0

## What's new

- **More book details.** See subtitle, language, abridgement, ISBN, ASIN,
  copyright and original publication date when those tags are available.
  Language and Abridgement filters appear when relevant. Title and author
  sorting use embedded sort names where available.
- **Better credits and chapters.** Choose the narrator when credits are
  ambiguous. FLAC and Ogg can use numbered chapter tags, and distinct track
  titles help label chapters in multi-file books.
- **Refresh books you already added.** Open **Book information → Audio files →
  Refresh book details** to pick up newly supported tags without reimporting.
  The refresh keeps your edits, bookmarks and listening progress.
- **More reliable playback and recovery.** Improved position saving, chapter
  and bookmark jumps, and recovery when linked files become unavailable.
  Player controls adapt to narrow screens, landscape and larger text.
  Progress import shows more detail before you replace anything.
  Swiping the app away from Recents saves your place and stops playback;
  going Home or locking the screen does not stop it.

## Updating

Android 8.0 and newer remain supported. Install the signed update over the
existing production app to keep your library. The update uses a hybrid
signature on Android 17 and keeps the original signing certificate on
Android 8 through 16. The application ID is unchanged; the Android version
code is `3`. Development builds signed with a different key cannot update
in place.

Book details depend on what the audio files contain. Some M4B tags are not
available to the current reader, so refreshing does not guarantee that every
field will be filled. See the [usage guide](USAGE.md) for refresh and recovery.
