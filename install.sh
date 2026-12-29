#!/bin/sh
# Installs Phonent and a language model on an Android phone over USB debugging.
# Usage: install.sh [model.litertlm | https://.../model.litertlm]
set -eu

APK_URL=https://github.com/yassinexng/phonent/releases/latest/download/phonent.apk
# Gemma 4 E2B for LiteRT-LM, 2.5 GB, Apache-2.0
MODEL_URL=https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm
MODEL_SHA=3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415
APP=local.phonent
DIR=/sdcard/Android/data/$APP/files

say() { printf '%s\n' "$*"; }
die() { printf 'Error: %s\n' "$*" >&2; exit 1; }
# adb reads stdin, which is this script when it is piped into sh.
phone() { adb "$@" </dev/null; }
prop() { phone shell getprop "$1" | tr -d '\r'; }
fetch() { curl -fL --retry 3 --progress-bar -o "$2" "$1" </dev/null || die "download failed: $1"; }

pick_phone() {
    [ -z "${ANDROID_SERIAL:-}" ] || {
        [ "$(phone get-state 2>/dev/null)" = device ] || die "phone $ANDROID_SERIAL is not connected or not authorised."
        return 0
    }
    list=$(phone devices | tr -d '\r' | awk 'NR > 1 && NF >= 2 { print $1, $2 }')
    ready=$(printf '%s\n' "$list" | awk '$2 == "device" { print $1 }')
    case $(printf '%s\n' "$ready" | grep -c .) in
        1) ANDROID_SERIAL=$ready; export ANDROID_SERIAL ;;
        0) case $list in
               *unauthorized*) die "the phone has not allowed this computer. Unlock it, accept the USB debugging question, and run this again." ;;
               *) die "no phone found. Turn on USB debugging in Developer options, connect the cable, and run this again." ;;
           esac ;;
        *) die "several phones are connected. Unplug the others, or set ANDROID_SERIAL to one of: $(printf '%s' "$ready" | tr '\n' ' ')" ;;
    esac
}

main() {
    command -v adb >/dev/null || die "adb is missing. Install Android platform-tools: https://developer.android.com/tools/releases/platform-tools"
    command -v curl >/dev/null || die "curl is missing. Install it with your package manager."

    model=${1:-}
    case $model in
        https://*) ;;
        *://*) die "the model link must start with https://" ;;
        ?*) [ -f "$model" ] || die "model file not found: $model" ;;
    esac

    pick_phone
    sdk=$(prop ro.build.version.sdk)
    [ "${sdk:-0}" -ge 29 ] || die "Phonent needs Android 10 or newer."
    case ,$(prop ro.product.cpu.abilist), in
        *,arm64-v8a,*) ;;
        *) die "Phonent needs a 64-bit ARM phone (arm64-v8a)." ;;
    esac

    if [ -z "$model" ]; then
        old=$(phone shell "ls $DIR/*.litertlm 2>/dev/null || true" | tr -d '\r')
        [ -n "$old" ] || model=$MODEL_URL
    fi
    name=${model%%\?*}
    name=${name##*/}
    if [ -n "$model" ]; then
        case $name in
            *[!A-Za-z0-9._-]*) die "use only letters, digits, dots, dashes and underscores in the model file name." ;;
            ?*.litertlm) ;;
            *) die "the model must be a .litertlm file." ;;
        esac
        free=$(phone shell df -k /sdcard | tr -d '\r' | awk 'END { print $4 }')
        [ "${free:-0}" -ge 4000000 ] || die "the phone needs about 4 GB of free space."
    fi

    # /var/tmp is on disk; /tmp is often in memory and too small for a model.
    tmp=$(mktemp -d "${TMPDIR:-/var/tmp}/phonent.XXXXXX")
    trap 'rm -rf "$tmp"' EXIT
    trap 'exit 1' HUP INT TERM

    say "Downloading Phonent"
    fetch "$APK_URL" "$tmp/phonent.apk"
    say "Installing"
    phone install -r "$tmp/phonent.apk" || die "the app was not installed. See the message above."
    phone shell am start -n "$APP/.MainActivity" >/dev/null || die "the app did not start. Unlock the phone and run this again."

    if [ -z "$model" ]; then
        say "Done. Kept the model already on the phone."
        return 0
    fi

    tries=0
    until phone shell "[ -d $DIR ]"; do
        tries=$((tries + 1))
        [ "$tries" -lt 20 ] || die "the app folder is missing. Open Phonent on the phone and run this again."
        sleep 1
    done

    file=$model
    case $model in
        https://*)
            file=$tmp/$name
            say "Downloading the model $name"
            fetch "$model" "$file" ;;
    esac

    say "Copying the model to the phone"
    # The .part name keeps the app from opening a half-copied file.
    part=$DIR/${tmp##*/}.part
    phone push "$file" "$part" || die "the model was not copied."
    if [ "$model" = "$MODEL_URL" ]; then
        sum=$(phone shell sha256sum "$part" | cut -d' ' -f1)
        [ "$sum" = "$MODEL_SHA" ] || { phone shell rm -f "$part"; die "the model file is damaged. Run this again."; }
    fi
    phone shell mv -f "$part" "$DIR/$name" || die "the model was not saved."
    phone shell am force-stop "$APP"
    phone shell am start -n "$APP/.MainActivity" >/dev/null
    say "Done. If the phone has several models, choose one in Settings under Model on this phone."
}

main "$@"
