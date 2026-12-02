cmake_minimum_required(VERSION 3.31.6)
project(openboardview C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Ported OpenBoardView core: board model + format parsers, copied from
# upstream src/openboardview/ (see openboardview_upstream_LICENSE).
set(OBV_CORE_SOURCES
    openboardview/Board.cpp
    openboardview/BRDBoard.cpp
    openboardview/BoardExporter.cpp
    openboardview/vectorhulls.cpp
    openboardview/FileFormats/BRDFileBase.cpp
    openboardview/FileFormats/BRDFile.cpp
)

# GenCAD (.cad) is deliberately not compiled in. The upstream reader needs the mpc
# parser-combinator library and, on a 10 MB board, took 18 s and 578 MB peak on
# this device; GenCadParser.kt does it in under a second and keeps the routed
# copper the upstream reader threw away.

add_library(openboardview SHARED
    brd_jni.cpp
    ${OBV_CORE_SOURCES}
)

target_include_directories(openboardview PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/openboardview
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party
)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(openboardview ${log-lib} ${android-lib})
