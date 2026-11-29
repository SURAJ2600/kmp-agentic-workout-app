# Sourced (not run) by run-android.sh, run-ios.sh and e2e.sh: the dev app's id, built from the app identity in
# gradle.properties (app.id) plus the dev suffix, so it is written down in one place.
# shellcheck shell=bash
dev_app_id="$(sed -n 's/^app\.id=//p' "$(dirname "${BASH_SOURCE[0]}")/../gradle.properties").dev"
