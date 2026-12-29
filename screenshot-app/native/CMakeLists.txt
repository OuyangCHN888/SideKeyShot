cmake_minimum_required(VERSION 3.22)
project(SideKeyShotOverlay LANGUAGES C CXX ASM)

set(PANEL_FONT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/SideKeyHan-Regular.otf")
set(FALLBACK_FONT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/SideKeyMathFallback-Regular.ttf")
set(FONT_LICENSE "${CMAKE_CURRENT_SOURCE_DIR}/third_party/OFL.txt")
set(JSON_LICENSE "${CMAKE_CURRENT_SOURCE_DIR}/third_party/cJSON-LICENSE")
set(STB_LICENSE "${CMAKE_CURRENT_SOURCE_DIR}/third_party/stb-LICENSE")
configure_file(font.S.in font-data.S @ONLY)
set_source_files_properties("${CMAKE_CURRENT_BINARY_DIR}/font-data.S" PROPERTIES
    OBJECT_DEPENDS "${PANEL_FONT};${FALLBACK_FONT};${FONT_LICENSE};${JSON_LICENSE};${STB_LICENSE}")
add_executable(ovl main.cpp composer.cpp render.cpp font.cpp input.cpp ipc.cpp keepalive.cpp
               file_events.cpp third_party/cJSON.c "${CMAKE_CURRENT_BINARY_DIR}/font-data.S")
target_compile_features(ovl PRIVATE cxx_std_17)
target_compile_options(ovl PRIVATE -Wall -Wextra -Werror)
target_link_libraries(ovl PRIVATE android dl)
