#!/usr/bin/env bash
# Builds every agent against the dedicated local repository (m2/).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
mvn -B -q -Dmaven.repo.local="$here/m2" -f "$here/pom.xml" clean package "$@"
