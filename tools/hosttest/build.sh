#!/bin/sh
# Builds the host command-line harness (tools/hosttest/obvhost).
#
# Compiles the same core sources the Android .so uses, plus a small main(),
# so parser and wire-format changes can be checked on the host.
set -e
cd "$(dirname "$0")/../.."

CPP=app/src/main/cpp
OUT=${1:-tools/hosttest/obvhost}
OBJ=tools/hosttest/.build

mkdir -p "$OBJ"

INCLUDES="-I $CPP -I $CPP/openboardview -I $CPP/third_party"
WARN="-Wno-unused-function -Wno-multichar"

# mpc is C, everything else is C++17.
clang -c -O2 $INCLUDES -Wno-unused-function "$CPP/third_party/mpc/mpc.c" -o "$OBJ/mpc.o"

clang++ -std=c++17 -g -O2 $INCLUDES $WARN \
	tools/hosttest/main.cpp \
	"$CPP/openboardview/Board.cpp" \
	"$CPP/openboardview/BRDBoard.cpp" \
	"$CPP/openboardview/BoardExporter.cpp" \
	"$CPP/openboardview/vectorhulls.cpp" \
	"$CPP/openboardview/FileFormats/BRDFileBase.cpp" \
	"$CPP/openboardview/FileFormats/BRDFile.cpp" \
	"$CPP/openboardview/FileFormats/GenCADFile.cpp" \
	"$OBJ/mpc.o" \
	-o "$OUT"

echo "built $OUT"
