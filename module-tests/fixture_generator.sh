#!/bin/sh
[ -s "$1/thermal-normal.conf" ] && [ -d "$2" ] && [ ! -f ./engine-fail ] || exit 1
for mode in cool pro extreme danger; do
    mkdir "$2/$mode" || exit 1
    echo "$mode" > "$2/$mode/files.ini"
    if [ -f ./bad-marker ]; then echo unexpected > "$2/$mode/files.ini"; fi
    printf '%s\n' "$mode normal data" > "$2/$mode/thermal-normal.conf"
    printf '%s\n' "$mode gaming data" > "$2/$mode/thermal-game.conf"
    if [ -f ./bad-name ]; then echo alien > "$2/$mode/not-thermal.conf"; fi
    if [ -f ./truncated ]; then : > "$2/$mode/thermal-normal.conf"; fi
done
