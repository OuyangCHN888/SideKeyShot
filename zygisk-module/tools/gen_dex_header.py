#!/usr/bin/env python3
"""Convert build/dex/classes.dex into build/module_dex.cc (embedded C array)."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
dex = (ROOT / "build" / "dex" / "classes.dex").read_bytes()
out = ROOT / "build" / "module_dex.cc"
out.parent.mkdir(parents=True, exist_ok=True)

with out.open("w", encoding="ascii") as f:
    f.write('extern "C" const unsigned char kModuleDex[] = {\n')
    for i, b in enumerate(dex):
        f.write(f"0x{b:02x},")
        if (i + 1) % 20 == 0:
            f.write("\n")
    if len(dex) % 20:
        f.write("\n")
    f.write("};\n")
    f.write(f'extern "C" const unsigned int kModuleDexSize = {len(dex)};\n')

print(f"wrote {out} ({len(dex)} bytes)")
