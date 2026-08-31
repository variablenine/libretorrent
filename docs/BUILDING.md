# Building and releasing

All building happens in GitHub Actions. The workflow is `.github/workflows/build.yml`.

## What the workflow does

On every push and on manual dispatch it:

1. builds with JDK 21, Android SDK platform 36 and build-tools 36.0.0
2. runs the unit tests
3. assembles the signed release APK
4. verifies the signature with `apksigner`
5. uploads the APK as a workflow artifact
6. publishes it as a GitHub Release, but only for manual runs and for pushes to the default branch

Step 6 is limited on purpose. Obtainium installs whatever the latest release is, so a push to a
half finished branch should not become the thing your phone offers to install. Pushing to a side
branch still builds and still leaves you a downloadable artifact; when you actually want to
install a branch, dispatch the workflow on it explicitly.

## Versioning

`app/build.gradle` derives both version fields from the CI run number, passed as `-PforkBuild=N`:

- `versionName` becomes `4.1.1-fork.<run number>`
- `versionCode` becomes `9000350 + <run number> * 10`

The run number only ever increases, so both are monotonic. The step of 10 keeps the trailing digit
free for the per ABI offset that upstream's split ABI config adds, exactly as upstream's comment
describes.

Releases are tagged `v4.1.1-fork.<run number>`, and Obtainium reads the tag as the version, so it
sees a new version whenever the tag changes. A local build with no `-PforkBuild` keeps the plain
upstream version, so nothing about a local or F-Droid build changes.

## One time setup: the signing key

This is the one part you have to do yourself, because it needs your GitHub credentials and a
private key that should not pass through anyone else's hands.

Updates install over the top of an existing install only if they are signed with the same key.
GitHub's runners regenerate their debug keystore on every run, so a debug signed build would break
every update after the first. Hence a keystore of your own, stored as a repository secret.

Everything below runs in Termux on the phone. Install the prerequisites first:

```sh
pkg install openjdk-17 gh
```

Generate the keystore. The password is generated rather than chosen, because it ends up in a Java
properties file in CI, where a backslash or a `$` would need escaping; a hex string avoids the
whole question:

```sh
cd ~
PASS=$(openssl rand -hex 24)
keytool -genkeypair -v \
  -keystore libretorrent-fork.jks \
  -alias libretorrent-fork \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$PASS" -keypass "$PASS" \
  -dname "CN=LibreTorrent Fork, O=Self, C=US"
echo "$PASS"
```

Write that printed password down somewhere safe. If you lose the keystore or the password you
cannot ship an update that installs over the existing app; you would have to uninstall and lose
your torrent list.

Now add the four secrets. Run these in the same Termux session as the `keytool` command above, so
`$PASS` is still set. `gh` will walk you through logging in the first time:

```sh
gh auth login
cd ~/libretorrent    # wherever you cloned the fork

base64 -w0 ~/libretorrent-fork.jks | gh secret set KEYSTORE_BASE64
gh secret set KEYSTORE_PASSWORD --body "$PASS"
gh secret set KEY_ALIAS --body libretorrent-fork
gh secret set KEY_PASSWORD --body "$PASS"
```

Check they landed:

```sh
gh secret list
```

Back up the keystore off the phone as well:

```sh
base64 -w0 ~/libretorrent-fork.jks > ~/libretorrent-fork.jks.b64
```

and copy that file somewhere you will still have it if the phone dies.

Until `KEYSTORE_BASE64` exists, the workflow still builds and still uploads an artifact, but it
does not publish a release, and it says so in the run summary. That artifact is named
`...-unsigned.apk`, because an unsigned APK will not install; it is there to show the build works,
not to be installed. The workflow never falls back to a debug key, because an APK signed with a
throwaway key would poison your install.

## Triggering a build from the phone

Push a commit, or dispatch the workflow by hand:

```sh
gh workflow run build.yml --ref master
```

Use `--ref <branch>` to build and release from a branch other than the default one. Then watch it:

```sh
gh run watch
```

and read the logs of the last run if something failed:

```sh
gh run view --log-failed
```

The release it publishes:

```sh
gh release view
```

## Pointing Obtainium at the fork

1. Open Obtainium and tap **Add App**.
2. Enter the repository URL: `https://github.com/variablenine/libretorrent`
3. Leave the source as GitHub. Obtainium tracks releases and downloads the `.apk` asset attached
   to the latest one.
4. Install.

Each run attaches exactly one APK asset, so Obtainium never has to ask which file you meant. That
asset is the arm64-v8a build: about 23 MB, against about 71 MB for the universal APK that carries
native libraries for all four ABIs. The S23 Ultra is arm64, as is every Android phone made in the
last several years. If you ever need the universal one, change `abi=arm64-v8a` to `abi=universal`
in the "Prepare APK" step of the workflow.

The fork's application ID is `org.proninyaroslav.libretorrent.fork` and it is named
"LibreTorrent Fork" in the launcher, so it installs next to an existing F-Droid LibreTorrent rather
than replacing it. The two keep entirely separate settings and torrent lists.

## Building locally

Not needed, but if you ever have a real machine:

```sh
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:assembleBaseRelease
```

Without a `key.properties` in the project root the release APK comes out unsigned, which is how
F-Droid builds it. To sign locally, copy `key.properties.example` to `key.properties` and fill it in.
