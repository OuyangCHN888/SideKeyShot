#!/system/bin/sh
# Ensure the user-editable whitelist is readable by Zygote.
MODDIR="${0%/*}"
CONFIG="$MODDIR/whitelist.txt"
if [ ! -f "$CONFIG" ]; then
  printf '# FlagSecure Whitelist\ncom.chaoxing.mobile\n' > "$CONFIG"
fi
chmod 644 "$CONFIG" 2>/dev/null
