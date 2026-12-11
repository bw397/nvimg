#!/usr/bin/env bash
# Releases a new version: sets it, tests, commits, pushes, tags and publishes to GitHub.
# Usage: ./release.sh 0.2.0
# With no arguments, prints the current version.
set -euo pipefail
cd "$(dirname "$0")"

fail() { echo "$1" >&2; exit 1; }

current=$(sed -n 's/^version=//p' gradle.properties)
if [[ $# == 0 ]]; then
    echo "$current"
    exit
fi

version=$1
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "Usage: ./release.sh VERSION, such as 0.2.0"
newest=$(printf '%s\n' "$current" "$version" | sort --version-sort | tail -n 1)
[[ $version != "$current" && $version == "$newest" ]] \
    || fail "$version isn't greater than the current version, $current."
[[ $(git branch --show-current) == main ]] || fail "Not on main."
[[ -z $(git status --porcelain) ]] || fail "Commit your changes first."
[[ -n ${JRELEASER_GITHUB_TOKEN:-} ]] \
    || grep -qs '^JRELEASER_GITHUB_TOKEN=.' ~/.jreleaser/config.properties \
    || fail "No GitHub token: set JRELEASER_GITHUB_TOKEN, or put it in ~/.jreleaser/config.properties."
# --force, as JReleaser's local tag for the last release isn't the same as the one it makes on GitHub.
# Without it this fails, and --quiet hides why.
git fetch --quiet --force --tags origin main || fail "Could not fetch from GitHub."
git merge-base --is-ancestor origin/main HEAD || fail "Behind origin/main: pull first."
[[ -z $(git tag --list "v$version") ]] || fail "v$version already exists."

sed "s/^version=.*/version=$version/" gradle.properties > gradle.properties.new
mv gradle.properties.new gradle.properties
if ! ./gradlew build releaseArchives; then
    git restore gradle.properties
    fail "The build failed. Nothing has been committed."
fi

git commit --message "Release $version" gradle.properties
git push origin main
./gradlew jreleaserRelease \
    || fail "The release failed, after pushing. Fix it, then run: ./gradlew jreleaserRelease"
git fetch --quiet --force --tags origin || echo "Could not fetch the new tag." >&2
echo "Released $version: https://github.com/bw397/nvimg/releases/tag/v$version"
