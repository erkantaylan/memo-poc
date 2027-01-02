# Kitaplık

Personal library reader for Android. Kotlin + Jetpack Compose, no cross-platform
runtime. Lists the shared library on [etaylan.com](https://etaylan.com), downloads
what you want to read, adds books of your own, and reads EPUB and markdown in the
app; PDFs go out to whatever reader you already use.

This repository holds two things. **Kitaplık**, at the root, is the reader: a
Kotlin/Compose Android app that reads the library on the site. **legacy/** is the
memoriser that came before it — a web app for learning passages by heart,
still live at <https://erkantaylan.github.io/memo-poc/>, kept because ideas are
still being taken from it (bionic reading arrived that way; RSVP has not yet).
It will be deleted when there is nothing left worth porting.

Architecture and the reasoning behind it: **[docs/architecture.md](docs/architecture.md)**.
Making a release, and signing in with a debug build: **[docs/release.md](docs/release.md)**.

## What it does

- **Home** — what you are in the middle of, what you opened recently, and every
  bookmark, newest first. Tapping any of them resumes where you left off.
- **Cloud** — the whole library, after signing in on the site. Search by title,
  author or shelf; filter by format. Tap to download, tap again to read.
- **Add** — put an EPUB, a PDF or a markdown file into the library, picked here or
  shared from another app. Everyone who uses the library sees it.
- **On device** — the same list narrowed to what has been downloaded.
- **Reader** — EPUB and markdown, with A−/A+, live words-per-minute and time
  remaining, and long-press to bookmark the word under your finger.
- **Settings** — who is signed in, signing out, counts, and the dev server.

What has been downloaded can be read without a connection and without being signed
in.

## Dev loop

```bash
./dev.sh              # serve the local library, open the tunnel, build, install, launch
./dev.sh --logs       # ...and tail logcat
```

`dev.sh` reconnects the phone if it has dropped off Wi-Fi. Builds are a few
seconds; the first one after a clean is a couple of minutes.

The app talks to the site in normal use. The dev server is for working on the
reader without an account: **Settings → Use the dev server** points at `../library`
over an `adb reverse` tunnel on port 8090, so the device talks to `localhost` and
nothing depends on the machine's LAN address. It serves files and nothing else, so
there is no signing in and no adding there. For those, run the site itself on the
workstation ([docs/release.md](docs/release.md#a-site-on-the-workstation)).

```bash
./gradlew testDebugUnitTest lintDebug
```

## Driving the app from a shell

`./kctl` addresses elements by test tag or visible text, reading the
accessibility tree rather than guessing coordinates. Compose test tags are
exposed to UiAutomator as resource ids, so targets survive layout changes.

```bash
./kctl status                 # device, focused app, tunnel
./kctl ui                     # what is on screen, with tap points
./kctl tap base-pdf           # by tag substring or visible text
./kctl long base-md           # long press
./kctl tap search             # then: ./kctl type "murakami"
./kctl scroll down 5
./kctl shot out.png
./kctl files                  # what has been downloaded
./kctl logs -n 100
```

Screenshots and taps **refuse to run unless Kitaplık is the focused app**, so
tooling can never capture or disturb anything else on the phone.

The same commands are exposed over MCP by `tools/mcp_server.py`, registered in
`../.mcp.json` (stdlib only; screenshots come back as images). MCP servers load
at session start, so it appears after a restart.

## The library

The books are on the site; the app knows its API and nothing about where the files
are. It never sees a password: signing in happens in
the browser, and what the app gets back opens the library and nothing else. It can
be taken away again on the site, under **Connected apps**.

To make a library for the dev server out of a folder of books, build a
`catalog.json` next to them with the `books` repository's own script:

```bash
node scripts/build-catalog.mjs --root . --out catalog.json --exclude documents,misc
```

## Layout

```
app/src/main/java/com/erkantaylan/kitaplik/
├── catalog/     models, the site's API, the last list
├── auth/        signing in through the browser, encrypted storage, token refresh
├── download/    resumable downloader with size + MD5 verification
├── upload/      adding a book, in the background
├── storage/     where downloaded files live, carrying them over to a new list
├── text/        EPUB and markdown to prose, paragraphs with offsets
├── reader/      reading position, bookmarks, speed
├── open/        hand-off to external apps
└── ui/          screens, tab bar, theme
```
