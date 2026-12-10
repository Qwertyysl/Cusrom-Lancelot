#!/usr/bin/env bash
# lancelot-tool - Copyright (c) 2026 Muhammad Nazmi a.k.a Sikucing. All rights reserved.
# One-time USB access setup for Linux: lets adb, fastboot and mtkclient (BROM)
# talk to the phone without sudo. Writes one udev rule and adds you to plugdev/dialout.
set -e
RULE=/etc/udev/rules.d/51-lancelot.rules
echo "This will write $RULE and add $USER to the plugdev and dialout (or uucp) groups (needs sudo)."
read -r -p "Continue? [y/N] " a
case "$a" in y|Y|yes|YES) ;; *) echo "Cancelled."; exit 0 ;; esac
sudo tee "$RULE" >/dev/null <<'RULES'
# Google (adb/fastboot), Xiaomi, MediaTek (preloader/BROM)
SUBSYSTEM=="usb", ATTR{idVendor}=="18d1", MODE="0660", GROUP="plugdev", TAG+="uaccess"
SUBSYSTEM=="usb", ATTR{idVendor}=="2717", MODE="0660", GROUP="plugdev", TAG+="uaccess"
SUBSYSTEM=="usb", ATTR{idVendor}=="0e8d", MODE="0660", GROUP="plugdev", TAG+="uaccess"
RULES
getent group plugdev >/dev/null || sudo groupadd plugdev
for g in plugdev dialout uucp; do getent group "$g" >/dev/null && sudo usermod -aG "$g" "$USER"; done
sudo udevadm control --reload-rules && sudo udevadm trigger
echo "Done. Log out and back in once, then unplug and replug the phone."
