# Building FlagSecure Whitelist

This is a Zygisk module. The build has two parts:

1. Java hook classes -> `classes.dex` -> C array (`module_dex.cc`)
2. native Zygisk library (LSPlant + Dobby + embedded dex) -> `libdisableflagsecure.so`
3. package `module/` + `zygisk/arm64-v8a.so` into the flashable zip

Tested toolchain:

- JDK 17
- Android SDK platform `android-34`
- Android build-tools `34.0.0`
- Android NDK `26.3.11579264`
- CMake `3.28.2` and Ninja
- Python 3 (only to turn the dex into a C++ byte array)

Paths below use PowerShell variables; adapt them to your SDK location. Linux/macOS commands are equivalent.

## 1. Java -> dex

```powershell
$ANDROID_HOME = "C:\Android\Sdk"
$JavaRoot = "app\src\main\java"
$Sources = Get-ChildItem $JavaRoot -Recurse -Filter *.java | ForEach-Object FullName

New-Item -ItemType Directory -Force build\classes, build\dex | Out-Null
javac -encoding UTF-8 -source 8 -target 8 `
  -classpath "$ANDROID_HOME\platforms\android-34\android.jar" `
  -d build\classes @Sources

jar cf build\classes.jar -C build\classes .
& "$ANDROID_HOME\build-tools\34.0.0\d8.bat" `
  --min-api 31 `
  --lib "$ANDROID_HOME\platforms\android-34\android.jar" `
  --output build\dex build\classes.jar
```

## 2. Generate `module_dex.cc`

```powershell
python tools\gen_dex_header.py
```

## 3. Native library

```powershell
# Put CMake'bin and Ninja's directory on PATH, or pass -DCMAKE_MAKE_PROGRAM=<ninja.exe>.
cmake -S native -B build\native -G Ninja `
  "-DCMAKE_TOOLCHAIN_FILE=$ANDROID_HOME\ndk\26.3.11579264\build\cmake\android.toolchain.cmake" `
  -DANDROID_ABI=arm64-v8a `
  -DANDROID_PLATFORM=android-31 `
  -DANDROID_STL=c++_static `
  -DCMAKE_BUILD_TYPE=Release `
  "-DCLS_DEX=$($PWD.Path.Replace('\','/'))/build/module_dex.cc"

cmake --build build\native -- -j4
```

Notes:

- `CLS_DEX` must use forward slashes on Windows; CMake treats `\U` as an escape.
- The project uses C++23. With Clang 17, `native/external/lsplant/include/utils/hook_helper.hpp` has been patched to avoid a deleted-default-constructor error on `Function::inner_`; newer compilers should accept the same code.
- Output: `build/native/libdisableflagsecure.so`

Strip the library if desired:

```powershell
& "$ANDROID_HOME\ndk\26.3.11579264\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-strip.exe" `
  --strip-all build\native\libdisableflagsecure.so
```

## 4. Package

Copy the library to `module/zygisk/arm64-v8a.so` and zip the contents of `module/` together with `zygisk/arm64-v8a.so` at the zip root. The final zip must contain:

```text
module.prop
customize.sh
post-fs-data.sh
action.sh
whitelist.txt
sepolicy.rule
META-INF/com/google/android/update-binary
META-INF/com/google/android/updater-script
zygisk/arm64-v8a.so
```

Then flash the zip in KernelSU/Magisk/APatch and reboot.
