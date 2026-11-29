#!/usr/bin/env bash
set -euo pipefail
repository=$(cd "$1" && pwd -P)
cd "$(dirname "$0")/.."
./mvnw -B -ntp -N io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT:check-diff \
  "-Dharness.repository=$repository" "-Dharness.base=$2" "-Dharness.head=$3" \
  "-Dharness.diffReport=$repository/target/spring-api-harness/diff.sarif"
