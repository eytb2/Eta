#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
eta_sdk_dir="${ETA_ANDROID_SDK:-/media/lemon/tech_ext4/sdk}"
mkdir -p "$project_dir/.tmp"
printf 'toolchainVersion=25\n' > "$project_dir/.tmp/docker-daemon-jvm.properties"
printf 'sdk.dir=/sdk\n' > "$project_dir/.tmp/docker-local.properties"
if [ "$#" -eq 0 ]; then
    set -- :app:testDebugUnitTest :app:assembleRelease --offline
fi
docker run --rm --net=host \
    -v "$project_dir:/workspace" \
    -v "$eta_sdk_dir:/sdk" \
    -v "$project_dir/.m2-cache:/root/.m2" \
    -v "$project_dir/.tmp/docker-daemon-jvm.properties:/workspace/gradle/gradle-daemon-jvm.properties:ro" \
    -v "$project_dir/.tmp/docker-local.properties:/workspace/local.properties:ro" \
    -w /workspace \
    -e ANDROID_HOME=/sdk -e ANDROID_SDK_ROOT=/sdk \
    -e JAVA_HOME=/sdk/jdks/jdk-25 -e GRADLE_USER_HOME=/workspace/.gradle-cache \
    -e LANG=C.UTF-8 -e LC_ALL=C.UTF-8 \
    agent-platform-android-builder:latest \
    bash -c 'gradle_bin=$(find /sdk/.gradle/wrapper/dists/gradle-9.7.1-bin -type f -name gradle -print -quit)
        test -n "$gradle_bin"
        exec "$gradle_bin" "$@" --no-daemon --no-configuration-cache \
            -Dorg.gradle.java.installations.paths=/sdk/jdks/jdk-25 \
            -Dorg.gradle.java.installations.auto-download=false' bash "$@"
