#!/bin/sh
# Is <registry-host>/<repository>:<tag> in the registry? Asks for an anonymous pull token, then for the
# manifest. Works for public packages only (spec A5); it sends no credential of its own.
#
#   deploy/image-exists.sh ghcr.io jasoncalalang/county-api <sha>
#
# Exit 0: the tag exists. 1: it does not, or the package is not visible to an anonymous reader (not pushed
# yet, or private: the pipeline then builds, as it must for the first push). 2: cannot tell (usage, registry error).
# POSIX sh and wget (busybox or GNU) only, so it runs in the alpine agent container. IMAGE_EXISTS_SCHEME
# is a test seam: the tests point it at a fake registry over plain HTTP.
set -u

[ $# -eq 3 ] || { echo "usage: image-exists.sh <registry-host> <repository> <tag>" >&2; exit 2; }
host=$1
repository=$2
tag=$3
scheme=${IMAGE_EXISTS_SCHEME:-https}

answer=$(wget -S -q -O - "$scheme://$host/token?service=$host&scope=repository:$repository:pull" 2>&1)
status=$(printf '%s\n' "$answer" | sed -n 's/^ *HTTP\/1\.[01] \([0-9][0-9][0-9]\).*/\1/p' | tail -n 1)
case "$status" in
  200) ;;
  # ghcr.io answers 403 for a package that does not exist yet and for a private one.
  403) echo "image-exists: no anonymous pull token for $repository (not pushed yet, or private); treating the tag as absent" >&2; exit 1 ;;
  *) echo "image-exists: the pull token request answered '${status:-nothing}'" >&2; exit 2 ;;
esac
token=$(printf '%s' "$answer" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
[ -n "$token" ] || { echo "image-exists: the registry returned no pull token" >&2; exit 2; }

accept="application/vnd.oci.image.index.v1+json, application/vnd.oci.image.manifest.v1+json"
accept="$accept, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.docker.distribution.manifest.v2+json"
headers=$(wget -S -q -O /dev/null --header "Authorization: Bearer $token" --header "Accept: $accept" \
  "$scheme://$host/v2/$repository/manifests/$tag" 2>&1)
status=$(printf '%s\n' "$headers" | sed -n 's/^ *HTTP\/1\.[01] \([0-9][0-9][0-9]\).*/\1/p' | tail -n 1)

case "$status" in
  200) exit 0 ;;
  404) exit 1 ;;
  *) echo "image-exists: the registry answered '${status:-nothing}' for $repository:$tag" >&2; exit 2 ;;
esac
