# Kitaplık — architecture

Kotlin + Jetpack Compose, Android only. No cross-platform runtime. The books are
in the shared library on the site (etaylan.com); the app is one more way in, next
to the site's own pages.

## Shape

```
MainActivity            window insets, tab state, which screen is showing
  │
  └── AppShell          content above, tab bar below
        ├── HomeScreen        currently reading · recently opened · bookmarks
        ├── CatalogScreen     Cloud (everything) / On device (downloaded only)
        ├── AddBookScreen     a picked or shared file on its way to the library
        ├── SettingsScreen    account, counts, dev server
        └── ReaderScreen      full screen, outside the tab bar
```

Source layout under `app/src/main/java/com/erkantaylan/kitaplik/`:

| package | what lives there |
|---|---|
| `catalog/` | `Models` (the list as data), `CatalogSource` (interface + dev server), `LibraryApi` and `SiteCatalogSource` (the site), `CatalogCache` (the last list) |
| `auth/` | `OAuthClient`, `Pkce`, `Session` (one refresh at a time), `SessionStore` (encrypted), `SignInBrowser` |
| `download/` | `Downloader` — resumable, size- and MD5-verified |
| `upload/` | `Outbox` (the copy being sent), `BookUploader`, `UploadWorker` (background), `FileDetails` (title and author out of a file) |
| `storage/` | `LibraryStore` — where downloaded files live, `CarryOver` — keeping them when the list changes |
| `text/` | `TextExtractor` (EPUB/markdown → prose), `BookText` (paragraphs + offsets) |
| `reader/` | `ReaderViewModel`, `ReadingProgress`, `Bookmark`, `ReadingSpeed` |
| `open/` | `ExternalOpener` — hands a PDF to another app |
| `ui/` | screens, tab bar, hand-drawn nav glyphs, theme |

## The decisions that shape everything

### The site is the library, the phone keeps a copy

The app asks `GET /api/books` for the whole list and shows it grouped by shelf.
The answer is kept on the phone, so the list is there at once at the next start and
stays when there is no connection; an old list beats none, and the screen says that
it is old. Searching happens on the phone, over that list.

`CatalogSource` still has two methods, and everything above it is unaware of where
books come from. That is what made replacing Google Drive with the site a matter of
one class. The dev server is the other implementation: static files and a
`catalog.json`, no account.

### Signing in happens in the browser

The app opens the site's own sign-in page in a Custom Tab (OAuth 2.1, authorization
code with PKCE) and never sees a password. It is a *public client*: there is no
secret in the APK, because anyone can take an APK apart.

The browser comes back over `https://etaylan.com/app/kitaplik/signed-in`, not over
a scheme like `kitaplik://`, which any app can claim. Android gives that address
only to an app whose signing certificate the site names in `assetlinks.json`. That
ties signing in to the signing key: the release key, or for a debug build the debug
key of the machine that built it. [release.md](release.md) is about both.

What comes back is a short-lived access token and a refresh token that is replaced
every time it is used, for the books API alone. Both are encrypted with a key in
the Keystore and stay out of backups. A refresh token that is used twice ends the
session, so `Session` lets one refresh run at a time and everyone else waits for
it. When the site no longer accepts the session, the app says so and offers to sign
in again; it does not throw anything away.

The PKCE verifier is written down before the browser opens, because Android may
end the app while the browser is in front.

### Downloaded means yours to read

Reading needs a file, not an account. Signed out, offline, or after access was
taken away, everything already on the phone opens as before. Signing out revokes
the session on the site and removes the rest of the list.

### A file is recognised by its contents

Files, positions and bookmarks are kept under the id the list gave them. Ids change:
the first version of the app had its own, and the site numbers its books. So a file
whose id the list does not know is matched by MD5, and takes its position and
bookmarks along to the new id. A file that matches nothing stays on the phone under
"Only on this phone".

### Adding a book survives the app being closed

A picked or shared file is copied first, because the permission to read it ends
with the screen. Its size is checked with the site before anything is sent, then it
goes up as the raw body of one request under WorkManager, in the foreground, so a
big book on a slow line outlives the screen. A connection that drops is tried
again; a refusal is final and shown in the site's own words. If the library already
has the same file, the app opens that one.

Everyone who uses the library sees an added book and the app cannot take it back,
so the screen says that before sending.

### One entry per file, not per book

A PDF, an EPUB and a markdown rendering of the same work are **separate
entries**. They are different artifacts with different handling — the PDF goes
out to another app, the EPUB is parsed, the markdown is read directly — and you
can legitimately be in different places in each. Nothing has to decide which
rendition you meant.

### Sources hand back requests, not URLs

`CatalogSource.fileRequest(item)` returns a fully-formed OkHttp `Request`.
Authentication belongs to the source; the downloader must not know whether a
backend needs a bearer token. This is why resumable downloads, `Range` resume
and MD5 verification work identically for the site and the dev server with no
branching. A token that ran out during a download is refreshed once and the
download goes on from where it was.

### Reading position is a character offset

Not a page, not a pixel, not a word index. A character offset points into the
*text*, so it survives a font-size change, and it is the one value every
reading mode can agree on — a future bionic or speed-reading mode renders the
same position differently rather than converting between index schemes. The
legacy app needed a bespoke word counter purely to hand off between two modes,
because it had three incompatible definitions of "word".

The fraction scrolled through the top visible paragraph is recorded too, and
converted back to pixels once that paragraph has been laid out at the current
font size. A paragraph can be several screens tall at 2× type.

### Progress and bookmarks answer different questions

**Progress** answers *where was I* — written continuously, without being asked,
one per file. **Bookmarks** answer *that passage again* — made deliberately on
the word under your finger, with the surrounding text kept as context and a
timestamp. Several can live in one paragraph.

### Reading speed is measured on segments, and not persisted

Rating each gap between position updates does not survive contact with how
people read on a phone: you scroll a chunk in half a second and then read it
for twenty seconds without touching the screen. Per gap, the scroll looks like
2000 wpm and gets discarded as scrubbing, and the reading looks like no
progress and gets discarded too — nothing is ever counted.

So a *segment* is measured instead: from when you start reading to when you
stop, against how far you got. Bursts and still stretches average out inside
it. A segment ends on 90 seconds of stillness, on backgrounding, or on closing
the reader — that last one explicitly, since the view model is keyed on the book
and outlives the screen.

The figure also ticks every five seconds rather than only when the position
moves. Otherwise it is computed the instant you arrive at a new screen,
crediting words you have not read yet, and reads roughly double.

An early figure appears around forty seconds in, prefixed with `~` to say it
is still an estimate, and the tilde drops once the session is long enough for
the one-screen scroll-ahead to have amortised. Hiding it entirely for the first
ninety seconds read as "the measurement is broken".

Nothing is stored: the number describes the sitting you are in. Long-press the
title to reset it.

### One theme

Warm ground (`#1C1A16`), warm ink (`#D8CFB8`), amber accent. Near-white on
near-black is about 21:1 and the text blooms; this lands near 11:1 — easy for a
long sitting, still well above the 4.5:1 floor. Body text sits a shade below UI
text. The hue is inherited from the app this replaces, whose default was sepia.

### Window insets are handled once

At the app root, so every screen — including the reader, which sits outside the
tab bar — draws inside the safe area. The phone keeps its system navigation
buttons on, and the tab bar has to sit above them.

## Storage on the device

| what | where | why |
|---|---|---|
| downloaded books | files in `filesDir/library` | bodies never go in a database |
| extracted prose | `cacheDir/text/<id>.txt` | unzipping a 5 MB EPUB is slow enough to notice |
| reading position | `SharedPreferences` JSON | a few hundred tiny records |
| bookmarks | `SharedPreferences` JSON | same |
| the last list | a JSON file in `filesDir` | read whole, written whole |
| a book being sent | a file in `filesDir/outbox` | gone once it is in the library |
| the session | `EncryptedSharedPreferences` | Keystore-backed, left out of backups |

**No SQLite, deliberately.** Everything on the device is a few hundred small
records sorted and filtered in memory. Room would buy indexed queries and
partial writes, neither of which is needed, and cost a schema and migrations.
Reach for it when one of these arrives: a per-session reading history
(append-only, grows forever), spaced repetition (needs a real "due today"
query), or full-text search inside books.

## Known gaps

- **PDFs are external only.** No in-app rendering, and none of the reading
  modes could use one — they are all text-based.
- **5 books have a failed markdown conversion.** The catalog excludes markdown
  with no prose after its front matter, so those are PDF-only.
- **Two markdown renditions are badly degraded** — *Head First Design Patterns*
  has systematic letter-spacing corruption, *Kankanın Av Rehberi* has every
  phrase doubled. Their PDFs are fine. Not worth fixing until it gets in the way.
- **Home's "recently opened" is read once per visit**, not observed, so it
  refreshes on tab change rather than live.
