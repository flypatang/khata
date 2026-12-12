#!/usr/bin/env bash
# Builds, signs and publishes a Khata release from the maintainer's machine.
# The signing key never leaves this machine; see RELEASING.md.
#
#   scripts/release.sh            release the version in gradle.properties (tag must exist)
#   scripts/release.sh --dry-run  build, sign and verify, but upload and publish nothing
set -euo pipefail

cd "$(dirname "$0")/.."

dry_run=false
[[ "${1:-}" == "--dry-run" ]] && dry_run=true

die() { echo "release: $*" >&2; exit 1; }

keystore="${KHATA_KEYSTORE:-$HOME/keys/khata-release.p12}"
password_file="${KHATA_KEYSTORE_PASSWORD_FILE:-$HOME/keys/khata-release.password}"
expected_cert_sha256="1f57a2eca79c00e68d3cfa1c2953e467557bc34a33305202768215736ac2e88d"

[[ -f "$keystore" ]] || die "keystore not found at $keystore (set KHATA_KEYSTORE)"
if [[ -z "${KHATA_KEYSTORE_PASSWORD:-}" ]]; then
    [[ -f "$password_file" ]] || die "set KHATA_KEYSTORE_PASSWORD, or put the password in $password_file"
    KHATA_KEYSTORE_PASSWORD="$(<"$password_file")"
fi
export KHATA_KEYSTORE="$keystore" KHATA_KEYSTORE_PASSWORD

version="$(sed -n 's/^khata\.versionName=//p' gradle.properties)"
[[ -n "$version" ]] || die "khata.versionName is missing from gradle.properties"
tag="v$version"

[[ -z "$(git status --porcelain)" ]] || die "the working tree has uncommitted changes"
git rev-parse -q --verify "refs/tags/$tag" >/dev/null || die "tag $tag does not exist; create and push it first"
[[ "$(git rev-parse "$tag^{commit}")" == "$(git rev-parse HEAD)" ]] || die "HEAD is not the commit tagged $tag"

if [[ -z "${JAVA_HOME:-}" ]] && command -v mise >/dev/null; then
    JAVA_HOME="$(mise where java@temurin-21 2>/dev/null || true)"
    [[ -n "$JAVA_HOME" ]] && export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
fi
sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
apksigner="$(ls -d "$sdk"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)"
[[ -x "$apksigner" ]] || die "apksigner not found under $sdk/build-tools"

echo "release: building $tag"
./gradlew --quiet :core:test :app:assembleRelease

apk="app/build/outputs/apk/release/app-release.apk"
[[ -f "$apk" ]] || die "$apk was not produced"

cert="$("$apksigner" verify --print-certs "$apk" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
[[ "$cert" == "$expected_cert_sha256" ]] || die "the APK is signed by $cert, not by the Khata release key"

out="build/release"
rm -rf "$out" && mkdir -p "$out"
cp "$apk" "$out/khata-$version.apk"
(cd "$out" && sha256sum "khata-$version.apk" > "khata-$version.apk.sha256")
echo "release: signed $out/khata-$version.apk"
cat "$out/khata-$version.apk.sha256"

if $dry_run; then
    echo "release: dry run, nothing uploaded"
    exit 0
fi

git ls-remote --exit-code --tags origin "refs/tags/$tag" >/dev/null || die "tag $tag is not on origin; push it first"
# The release workflow normally has a draft waiting. Make one if it has not run yet.
gh release view "$tag" >/dev/null 2>&1 || gh release create "$tag" --draft --verify-tag --title "Khata $version" --generate-notes
gh release upload "$tag" "$out/khata-$version.apk" "$out/khata-$version.apk.sha256" --clobber
gh release edit "$tag" --draft=false --latest
echo "release: published $(gh release view "$tag" --json url --jq .url)"
