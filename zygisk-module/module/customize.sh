#!/system/bin/sh
# FlagSecure Whitelist installer. Requires Zygisk Next/ReZygisk on KernelSU.
SKIPUNZIP=0
MODULE_ID=flagsecure_whitelist
LIVE_CONFIG="/data/adb/modules/$MODULE_ID/whitelist.txt"

ui_print "- FlagSecure Whitelist"
sdk="$(getprop ro.build.version.sdk)"
[ -z "$sdk" ] && sdk=0
[ "$sdk" -lt 31 ] && abort "! Android 12 (API 31) or newer is required"

abi="$(getprop ro.product.cpu.abi)"
[ "$abi" = "arm64-v8a" ] || abort "! This build supports arm64-v8a only (device: $abi)"
[ -f "$MODPATH/zygisk/arm64-v8a.so" ] || abort "! Missing zygisk/arm64-v8a.so"

# Check for any known Zygisk provider.
if [ ! -d /data/adb/modules/zygisksu ] \
   && [ ! -d /data/adb/modules/rezygisk ] \
   && [ ! -d /data/adb/modules/zygisknext ] \
   && [ ! -d /data/adb/modules/zygisk_next ] \
   && [ ! -d /data/adb/modules/neozygisk ]; then
  ui_print "! Warning: no Zygisk provider found; enable Zygisk Next/ReZygisk first"
fi

if [ -f "$LIVE_CONFIG" ]; then
  ui_print "- Keeping existing whitelist"
  cp -f "$LIVE_CONFIG" "$MODPATH/whitelist.txt"
elif [ ! -f "$MODPATH/whitelist.txt" ]; then
  cat > "$MODPATH/whitelist.txt" <<'EOF'
# FlagSecure Whitelist
# One Android package name per line. Lines starting with # are ignored.
# Changes apply to newly started/restarted apps; no reboot is required.
com.chaoxing.mobile
EOF
fi

chmod 644 "$MODPATH/whitelist.txt"
ui_print "- Whitelist: /data/adb/modules/$MODULE_ID/whitelist.txt"
ui_print "- Installed. Reboot once, then open a whitelisted app."
