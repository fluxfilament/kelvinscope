# Releasing Kelvinscope

## The signing key

Every release must be signed with the same key. Android refuses to
install an update signed with a different one, so a lost key means every
user has to uninstall - losing their settings and calibration - to move
to a build signed with a new key. Keep at least one backup of the key
file and its password somewhere other than the machine that builds.

The key is created once:

```
keytool -genkeypair -v -keystore /path/outside/the/repo/ff-thermal-release.jks \
    -alias ff-thermal -keyalg RSA -keysize 4096 -validity 10000
```

The build finds it through `keystore.properties` in the project root,
which git ignores. The file names the key; it does not hold the password:

```
storeFile=/path/outside/the/repo/ff-thermal-release.jks
keyAlias=ff-thermal
```

The password comes from the environment at release time, typed in from the
password manager without echo and without landing in the shell history:

```
read -rs FFT_KEYSTORE_PASSWORD; export FFT_KEYSTORE_PASSWORD FFT_KEY_PASSWORD=$FFT_KEYSTORE_PASSWORD
```

The key is a PKCS12 store, so the store and the key share one password.
Any of the four values can come from either place: `storeFile`,
`storePassword`, `keyAlias` and `keyPassword` in the file, or
`FFT_KEYSTORE`, `FFT_KEYSTORE_PASSWORD`, `FFT_KEY_ALIAS` and
`FFT_KEY_PASSWORD` in the environment. With no key named at all,
`assembleRelease` builds an unsigned APK. With a key named but no
password, it stops with "missing required property storePassword" rather
than ship something unsigned.

The release key was created on 2026-10-07: RSA 4096, alias `ff-thermal`,
certificate `CN=F&F Thermal, O=fluxfilament`, valid until 2054. The
certificate keeps the app's name from before 0.1.1: a new one would mean a
new key, and every user reinstalling. A copy of the key file and its
password is kept in the maintainer's password manager. Every published
APK must carry this certificate:

```
SHA-256: bc:aa:c2:08:f5:cf:ae:b6:2a:ae:e9:a5:dc:65:f0:2d:2c:dc:2e:e7:45:c6:98:4e:fd:64:a1:74:d3:5a:93:db
```

A phone with a debug build installed will not take the release build over
it, because the two are signed with different keys. The debug build has
to be uninstalled first, and its settings go with it.

## A release, step by step

1. **Version.** In `app/build.gradle.kts`, raise `versionCode` by one and
   set `versionName`.
2. **Changelog.** Give the version's section in `CHANGELOG.md` today's
   date in place of "unreleased", and open a new "unreleased" section
   above it for what comes next.
3. **Check.** `./gradlew testDebugUnitTest lintDebug`; CI runs the same
   on every push. Install the release build on a phone with the camera
   plugged in and take one snapshot.
4. **Build.** Commit everything first: `git status` must show a clean
   tree, and the commit you build is the one you tag in step 5 (see
   F-Droid below). Enter the password as above, run
   `./gradlew assembleRelease`, then confirm the certificate
   is the one above:

   ```
   apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
   ```

5. **Tag.**

   ```
   git tag -a v0.1.0 -m "Kelvinscope 0.1.0"
   git push origin v0.1.0
   ```

6. **GitHub Release.** Attach the APK under a name that says what it is,
   with the changelog section as the notes:

   ```
   cp app/build/outputs/apk/release/app-release.apk kelvinscope-0.1.0.apk
   gh release create v0.1.0 kelvinscope-0.1.0.apk --title "Kelvinscope 0.1.0" --notes-file notes.md
   ```

## F-Droid

Every build carries the one key above, F-Droid's included, so a phone can
move between GitHub, Obtainium and F-Droid without reinstalling. F-Droid
gets there through a reproducible build: it builds the tag from source,
without a key, then takes the signature off the APK in our GitHub Release
and checks that it fits its own build. If it fits, F-Droid publishes our
APK; if not, it publishes nothing for that version. It cannot fall back to
its own key, because that would split the users again.

So each release must rebuild to the same bytes anywhere:

- **Build the tagged commit, from a clean tree.** AGP writes the commit
  into the APK, so even a build of the same files from another commit
  differs. 0.3.0 is the example: its APK was built, then the branch was
  amended and rebased before tagging. Not a byte of code changed, but the
  commit did, and 0.3.0 does not rebuild. Anything that rewrites the
  commit after the build means building again.
- **Keep the names.** F-Droid fetches
  `releases/download/v<version>/kelvinscope-<version>.apk`: the tag is
  `v` plus `versionName`, and the asset is named as in step 6.
- **Recheck after build changes.** A new AGP or Gradle, R8 turned on, a
  dependency added: none of these is a problem in itself, but check before
  releasing. The build already leaves out AGP's encrypted dependency
  block, which F-Droid's scanner rejects.

The workflow `Reproducible build` (`.github/workflows/reproducible.yml`)
does this check by itself whenever a release is published, on JDK 17 on
GitHub's machine, and fails, with an e-mail, if the APK does not rebuild.
Run it by hand on any tag from the Actions tab or with
`gh workflow run reproducible.yml -f tag=v0.4.0`. A pass there is strong
evidence, not proof: F-Droid's build server is another machine again.

To check by hand the way F-Droid does, build the release again from a fresh
clone of the tag, with no key named, and let
[apksigcopier](https://github.com/obfusk/apksigcopier) move the signature
over (it needs `apksigner` on the PATH):

```
git clone --branch v0.4.0 https://github.com/fluxfilament/kelvinscope.git /tmp/ks
cd /tmp/ks && ./gradlew assembleRelease
gh release download v0.4.0 -p kelvinscope-0.4.0.apk
apksigcopier compare kelvinscope-0.4.0.apk --unsigned app/build/outputs/apk/release/app-release-unsigned.apk
```

No output means the two match. 0.4.0 matched this way on 2026-12-13, built
again on JDK 21 and on JDK 17.
