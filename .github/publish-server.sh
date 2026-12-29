#!/usr/bin/env bash
set -euo pipefail

image="ghcr.io/${GITHUB_REPOSITORY,,}"
version="run-$GITHUB_RUN_NUMBER"
anonymous=$(mktemp -d)

inspect_version() {
  local manifest
  if manifest=$(docker buildx imagetools inspect --raw "$image:$1" 2>&1); then
    jq -er '
      select([.manifests[].platform | select(.os=="linux") | .architecture] | sort == ["amd64","arm64"])
      | .annotations["org.opencontainers.image.version"] | capture("^run-(?<number>[1-9][0-9]*)$").number
    ' <<< "$manifest"
  elif [[ "$manifest" == *"$image:$1: not found" || "$manifest" == *"MANIFEST_UNKNOWN"* ]]; then
    echo 0
  else
    echo "$manifest" >&2
    return 1
  fi
}

published=0
if (( GITHUB_RUN_ATTEMPT > 1 )); then
  published=$(inspect_version "$version")
fi
if (( published == 0 )); then
  docker buildx build --platform linux/amd64,linux/arm64 --push --tag "$image:$version" \
    --annotation "index:org.opencontainers.image.version=$version" \
    --label "org.opencontainers.image.source=$GITHUB_SERVER_URL/$GITHUB_REPOSITORY" \
    --label "org.opencontainers.image.revision=$GITHUB_SHA" server
  published=$(inspect_version "$version")
fi
[[ "$published" == "$GITHUB_RUN_NUMBER" ]]
docker --config "$anonymous" pull "$image:$version"

latest=$(inspect_version latest)
if (( latest < GITHUB_RUN_NUMBER )); then
  docker buildx imagetools create --tag "$image:latest" "$image:$version"
fi
docker --config "$anonymous" pull "$image:latest"
