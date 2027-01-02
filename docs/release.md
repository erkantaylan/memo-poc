# Making a release

A phone updates an app in place only when the new version is signed with the same
key, and the site gives the sign-in address only to an app signed with the key it
knows. So there is one release key, for good. Losing it means every phone has to
uninstall the app, books and bookmarks included, before it can have the next one.

## Once: the key

Make it outside the repository, on a machine that is backed up. `keytool` asks for
a password; use one from the password manager and nothing else.

```bash
mkdir -p ~/.config/kitaplik && chmod 700 ~/.config/kitaplik
keytool -genkeypair -storetype PKCS12 -keyalg RSA -keysize 4096 -validity 10000 \
  -keystore ~/.config/kitaplik/release.jks -alias kitaplik -dname "CN=Kitaplik"
```

Then:

1. **Keep a copy of `release.jks` somewhere else** (the password manager can hold
   it as an attachment, next to its password), and open that copy once to see that
   it works: `keytool -list -keystore <copy>`.
2. Tell the build where it is, in `keystore.properties` at the root of this
   repository. Git ignores the file; check with `git check-ignore keystore.properties`.

   ```properties
   storeFile=/home/you/.config/kitaplik/release.jks
   storePassword=...
   keyAlias=kitaplik
   keyPassword=...
   ```

   In a PKCS12 keystore the two passwords are the same. The environment variables
   `KITAPLIK_KEYSTORE`, `KITAPLIK_KEYSTORE_PASSWORD`, `KITAPLIK_KEY_ALIAS` and
   `KITAPLIK_KEY_PASSWORD` do the same job and win over the file.
3. Tell the site which key is the app's. Print its fingerprint:

   ```bash
   keytool -list -v -keystore ~/.config/kitaplik/release.jks -alias kitaplik | grep SHA256
   ```

   Set `BOOKS_APP_CERTIFICATES` on the site to what follows `SHA256:` and deploy
   it. The fingerprint is not a secret. <https://etaylan.com/.well-known/assetlinks.json>
   should then name `com.erkantaylan.kitaplik` with it.

## Every release

1. Raise `versionCode` by one and set `versionName` in `app/build.gradle.kts`. A
   phone refuses a lower `versionCode`.
2. Build, and see which key signed it:

   ```bash
   ./gradlew testDebugUnitTest lintDebug assembleRelease
   $ANDROID_HOME/build-tools/<version>/apksigner verify --print-certs \
     app/build/outputs/apk/release/app-release.apk
   ```

   The SHA-256 digest has to be the fingerprint above. Without a key the build
   still works and makes `app-release-unsigned.apk`, which no phone installs.
3. Install it: `adb install -r app/build/outputs/apk/release/app-release.apk`.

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
