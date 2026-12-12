#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Builds what this machine can build, in the order the APK wants it: ikernel, fwprep, and the
# APK. With Xcode, the three iOS-side daemons and the camera's driver go in as well; without it
# they are left to build/, and scripts/build-apk.sh says what the APK will lack (docs/building.md,
# "A build without macOS").
#
#   scripts/build-all.sh
#
# Environment: ANDROID_HOME (or ANDROID_SDK_ROOT), ANDROID_NDK; VERSION_NAME and VERSION_CODE
# outside a git checkout.
set -e
cd "$(dirname "$0")/.."

scripts/build.sh
scripts/build-fwprep.sh

if command -v xcrun >/dev/null 2>&1; then
  scripts/build-camera.sh
  scripts/build-audio.sh
  scripts/build-dns.sh
  scripts/build-installer.sh
else
  echo "build-all.sh: no xcrun (no macOS): the iOS-side pieces stay as build/ has them"
fi

scripts/build-apk.sh
