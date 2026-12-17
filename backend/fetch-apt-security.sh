#!/bin/sh
# Fetch the exact reviewed Ubuntu Jammy security artifacts. A mirror is only a
# transport fallback. Every downloaded file must match its architecture hash.
set -eu

case "${1:-}" in
    amd64)
        apt_sha=2d4db9a3017c5364e50af5bc2f0c76828b52933b682eff4728f1211e081c6736
        lib_sha=3a6fbab029e15ca7b8da642c17ec110995a6e3a0bc40eaa08e239cfc94d6c426
        mirror=https://archive.ubuntu.com/ubuntu
        ;;
    arm64)
        apt_sha=9a055d9f6488184c7b57765c44bb6929f8f34b955172f8c03bd44bcce0712593
        lib_sha=92778c09fcd7f6f21a50ae80bb939364cb6eabb2a9753ed09f9f18af4fdd18cc
        mirror=https://ports.ubuntu.com/ubuntu-ports
        ;;
    *)
        printf '%s\n' 'Unsupported Ubuntu artifact architecture' >&2
        exit 1
        ;;
esac
arch="$1"
output="$2"
mkdir -p "$output"
snapshot=https://snapshot.ubuntu.com/ubuntu/20261205T230000Z
fetch() {
    artifact="$1"
    checksum="$2"
    target="$3"
    for origin in "$snapshot" "$mirror"; do
        if curl --fail --silent --show-error --location --proto '=https' --proto-redir '=https' \
            --connect-timeout 8 --max-time 30 --retry 2 --retry-max-time 65 \
            --output "$target.partial" "$origin/pool/main/a/apt/$artifact" &&
            observed="$(sha256sum "$target.partial")" &&
            [ "${observed%% *}" = "$checksum" ]; then
            mv -- "$target.partial" "$target"
            return
        fi
    done
    printf '%s\n' "No mirror returned the locked Ubuntu artifact: $artifact" >&2
    exit 1
}

fetch "apt_2.4.15ubuntu0.1_${arch}.deb" "$apt_sha" "$output/apt.deb"
fetch "libapt-pkg6.0_2.4.15ubuntu0.1_${arch}.deb" "$lib_sha" "$output/libapt-pkg6.0.deb"
