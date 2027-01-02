# Making a release

A phone updates an app in place only when the new version is signed with the same
key, and the site gives the sign-in address only to an app signed with the key it
knows. So there is one release key, for good. Losing it means every phone has to
uninstall the app, books and bookmarks included, before it can have the next one.

## The key

It is made, and its certificate's SHA-256 is

```
48:89:78:BF:CF:74:3A:A5:1A:4D:6B:EB:0C:E6:1D:D2:5E:2A:AF:1D:D3:48:05:DC:D3:C1:7E:BA:11:9E:75:A5
```

The fingerprint is not a secret; the key and its password are. They are in two places:

- `~/.config/kitaplik/` on the owner's computer: `release.jks`, and `keystore.properties`
  with the password. **Keep a copy of both somewhere else**, such as the password
  manager. GitHub never gives a secret back, so it is no backup.
- The `kitaplik-release` environment of this repository on GitHub, as
  `KITAPLIK_KEYSTORE_BASE64` and `KITAPLIK_KEYSTORE_PASSWORD`. Only a tag
  `kitaplik-v*` can use them, and a pull request never can.

To build a signed release on your own computer, link the properties file into the
root of this repository, where Git ignores it:

```bash
ln -s ~/.config/kitaplik/keystore.properties keystore.properties
./gradlew assembleRelease
```

The environment variables `KITAPLIK_KEYSTORE`, `KITAPLIK_KEYSTORE_PASSWORD`,
`KITAPLIK_KEY_ALIAS` and `KITAPLIK_KEY_PASSWORD` do the same job and win over the
file. Without a key the build still works and makes `app-release-unsigned.apk`,
which no phone installs.

The site has the fingerprint in `BOOKS_APP_CERTIFICATES`.
<https://etaylan.com/.well-known/assetlinks.json> should name `com.erkantaylan.kitaplik`
with it.

## Every release

1. Raise `versionCode` by one and set `versionName` in `app/build.gradle.kts`, and
   merge that. A phone refuses a lower `versionCode`.
2. Tag it with the same version:

   ```bash
   git tag kitaplik-v1.1.0 origin/master && git push origin kitaplik-v1.1.0
   ```

GitHub Actions (`.github/workflows/kitaplik.yml`) runs the tests and lint, builds and
signs the APK, checks that it was this key, and puts it on a release. It stops when
the tag is not the app's version. Download the APK on the phone and open it, or
`adb install -r` it.

A phone asks the site about the sign-in address when the app is installed. If the
fingerprint was put on the site only after that, signing in ends on a page of the
site instead of in the app. Install the app again, or:

```bash
adb shell pm verify-app-links --re-verify com.erkantaylan.kitaplik
adb shell pm get-app-links com.erkantaylan.kitaplik     # etaylan.com: verified
```

## Signing in with a debug build

A debug build is another app to the phone, `com.erkantaylan.kitaplik.debug`, signed
with the debug key of the machine that built it. The site vouches for it separately,
with the fingerprints in `BOOKS_DEBUG_APP_CERTIFICATES`, so signing in comes back to
it with nothing to set on the phone. Print this machine's fingerprint with:

```bash
keytool -list -v -keystore ~/.android/debug.keystore -storepass android \
  -alias androiddebugkey | grep SHA256
```

<https://etaylan.com/.well-known/assetlinks.json> should name the `.debug` package
with it. The phone asks when the app is installed, so after a change on the site
install the APK again over the old one. A build from a machine the site does not
know ends on a page of the site; until it is known, allow the address by hand:

```bash
adb shell pm set-app-links-user-selection --user 0 \
  --package com.erkantaylan.kitaplik.debug true etaylan.com
```

The same switch is under the app's **Open by default** in the phone's settings.
With both apps on one phone, both may be allowed the address, so try debug builds
on a phone without the release build.

## A site on the workstation

```bash
./gradlew installDebug -Pkitaplik.site=http://localhost:5080
adb reverse tcp:5080 tcp:5080
```

The phone then reaches the workstation's site as its own `localhost`. Android never
verifies such an address, so it asks which app should open it; pick Kitaplık. Lint
refuses `localhost` as an app link too (`AppLinkUrlError`), so run lint without
`-Pkitaplik.site`.
