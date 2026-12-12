# Releasing Khata

A release is a signed APK attached to a GitHub Release. GitHub never holds the signing key:
CI checks the tag and prepares a draft, and the maintainer signs and publishes from their own
machine.

## The signing key

The release key is a PKCS12 keystore kept outside the repository, by default at
`~/keys/khata-release.p12` (alias `khata`) with its password in `~/keys/khata-release.password`.
Its certificate's SHA-256 digest is

```
1F:57:A2:EC:A7:9C:00:E6:8D:3C:FA:1C:29:53:E4:67:55:7B:C3:4A:33:30:52:02:76:82:15:73:6A:C2:E8:8D
```

Android installs an update only if it is signed with the same key as the installed app. If the
keystore or its password is lost, nobody can ship an update to existing installs: keep a backup
of both somewhere safe and separate from this machine.

The build reads the key only from the environment (`KHATA_KEYSTORE`, `KHATA_KEYSTORE_PASSWORD`,
optionally `KHATA_KEY_ALIAS` and `KHATA_KEY_PASSWORD`). Without `KHATA_KEYSTORE`,
`assembleRelease` produces an unsigned APK.

## Cutting a release

1. In `gradle.properties`, set `khata.versionName` (MAJOR.MINOR.PATCH) and raise
   `khata.versionCode` by one. Commit and push to `main`; wait for CI to pass.
2. Tag that commit and push the tag:

   ```sh
   git tag -a v0.2.0 -m "Khata 0.2.0"
   git push origin v0.2.0
   ```

   The Release workflow checks that the tag matches `khata.versionName`, runs the tests, builds
   the release variant unsigned and creates a draft release with generated notes.
3. Sign and publish from the machine that has the key:

   ```sh
   scripts/release.sh --dry-run    # optional: build, sign and verify only
   scripts/release.sh
   ```

   The script refuses to run unless the working tree is clean and `HEAD` is the tagged commit.
   It runs the tests, builds the signed APK, checks that the signer is the certificate above,
   uploads `khata-VERSION.apk` and its `.sha256` to the draft and publishes it.

## Verifying a download

```sh
sha256sum -c khata-0.1.0.apk.sha256
apksigner verify --print-certs khata-0.1.0.apk     # the digest must be the one above
```
