#!/system/bin/sh
MODDIR="${0%/*}"
CONFIG="$MODDIR/whitelist.txt"
echo "FlagSecure Whitelist"
echo "-------------------"
echo "Whitelist file: $CONFIG"
echo
if [ -f "$CONFIG" ]; then
  cat "$CONFIG"
else
  echo "(missing; fallback: com.chaoxing.mobile)"
fi
echo
echo "Recent hook log:"
logcat -d -s FlagSecureWhitelist:V 2>/dev/null | tail -n 15
