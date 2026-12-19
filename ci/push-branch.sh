#!/bin/bash
# bash ci/push-branch.sh <cabang> <folder>  Mendorong isi folder sebagai cabang yatim.
set -e
BR=$1; DIR=$2
cd "$DIR"
rm -rf .git
git init -q
git config user.name "ci"; git config user.email "ci@users.noreply.github.com"
git checkout -q -b "$BR"
git add -A
git commit -qm "$BR $GITHUB_SHA"
git push -f -q "https://x-access-token:${GITHUB_TOKEN}@github.com/${GITHUB_REPOSITORY}.git" "$BR"
