#!/usr/bin/env bash
# Releases main as <version>: sets versionName and versionCode, writes the changelog, commits, tags
# v<version> and pushes.
# - A pre-release (a version with a suffix, 0.1.0-dev.1) is built here, with the release key from
#   ~/.android/thingino-remote-release.properties, and published as a GitHub pre-release.
# - A mainline release (0.1.0) is built and published by CI (.github/workflows/build.yml).
#
# Usage: scripts/release.sh <version> <notes-file>
# Needs gh, logged in (gh auth login), JDK 21 and the Android SDK for a pre-release.
set -euo pipefail

die() { echo "release: $*" >&2; exit 1; }

[[ $# -eq 2 ]] || die "usage: $0 <version> <notes-file>"
version=$1
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?$ ]] || die "'$version' is not a version like 0.1.0 or 0.1.0-dev.1"
[[ -s $2 ]] || die "notes file '$2' is missing or empty"
notes=$(realpath "$2")
[[ $(wc -m < "$notes") -le 500 ]] || die "the notes are longer than the 500 characters F-Droid shows"
tag=v$version
local=
[[ $version == *-* ]] && local=1

cd "$(dirname "$0")/.."
gradle=app/build.gradle.kts

if [[ -n $local ]]; then
    gh auth status >/dev/null 2>&1 || die "gh is not installed or not logged in (gh auth login)"
    [[ -f ~/.android/thingino-remote-release.properties ]] ||
        die "no release key: ~/.android/thingino-remote-release.properties is missing"
    export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk}
fi

[[ $(git branch --show-current) == main ]] || die "not on main"
[[ -z $(git status --porcelain) ]] || die "uncommitted changes"
git fetch -q --tags origin main
git merge-base --is-ancestor origin/main HEAD || die "origin/main has commits that main lacks: pull first"
git rev-parse -q --verify "refs/tags/$tag" >/dev/null && die "tag $tag exists already"

# Newer than every released version, in SemVer order (sort -V puts 1.0.0 before 1.0.0-dev
# unless the suffix starts with ~).
newest=$({ git tag -l 'v*' | sed 's/^v//'; echo "$version"; } | sed 's/-/~/' | sort -V | tail -n 1 | sed 's/~/-/')
[[ $newest == "$version" ]] || die "$version is not newer than $newest"

code=$(($(grep -oP '^\s*versionCode = \K[0-9]+' "$gradle") + 1))
changelog=fastlane/metadata/android/en-US/changelogs/$code.txt

# Whatever stops the script before the push leaves no commit or tag behind.
head=$(git rev-parse HEAD)
pushed=
trap '[[ -n $pushed ]] || { git tag -d "$tag" >/dev/null 2>&1 || true; git reset -q --hard "$head"; }' EXIT

sed -i -E "s/^(\s*versionName = )\"[^\"]*\"/\1\"$version\"/; s/^(\s*versionCode = )[0-9]+\$/\1$code/" "$gradle"
grep -q "^ *versionName = \"$version\"\$" "$gradle" && grep -q "^ *versionCode = $code\$" "$gradle" ||
    die "could not set the version in $gradle"
mkdir -p "$(dirname "$changelog")"
cp "$notes" "$changelog"
git add "$gradle" "$changelog"
git commit -q -m "Release $version"
git tag -a "$tag" -m "$tag"

# A pre-release is tested, built and checked before anything leaves the computer.
if [[ -n $local ]]; then
    out=app/build/outputs/apk/release
    rm -rf "$out" # no APK from an earlier build can pass for this one
    ./gradlew --quiet --no-configuration-cache testDebugUnitTest lintDebug assembleRelease
    scripts/check-signature.sh "$out/app-release.apk"
    apk=$out/thingino-remote-$version.apk
    cp "$out/app-release.apk" "$apk"
fi

git push -q --atomic origin main "refs/tags/$tag"
pushed=1

if [[ -z $local ]]; then
    echo "Pushed $tag (versionCode $code). CI builds and publishes it: gh run watch"
    exit 0
fi
gh release create "$tag" "$apk" --verify-tag --prerelease --title "$tag" --notes-file "$changelog" ||
    die "pushed $tag, but publishing failed; publish it with: gh release create $tag $apk --verify-tag --prerelease --title $tag --notes-file $changelog"
