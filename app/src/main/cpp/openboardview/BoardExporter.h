/* Serialises a parsed Board into one flat little-endian buffer for Kotlin.
 *
 * Part outlines (the convex-hull / 2-pin-arm logic from upstream
 * BoardView::DrawParts) is computed here once, so the Kotlin renderer only has
 * to draw geometry it is handed.
 */
#pragma once

#include "Board.h"

#include <cstdint>
#include <vector>

namespace obv {

/* Wire format, all integers little-endian, all coordinates in board units
 * (mil for .brd). Strings are UTF-8 offsets into one pool at the end.
 *
 *   Header            16 x int32
 *   Components        15 x int32 + 4 x float  (x num_components)
 *   Pins               8 x int32 + 3 x float  (x num_pins)
 *   Nets               5 x int32              (x num_nets)
 *   Outline points     2 x int32              (x num_outline_points)
 *   Outline segments   4 x int32              (x num_outline_segments)
 *   String pool        raw NUL-terminated UTF-8 bytes
 *
 * Flag words carry the board side as well, and the two layouts differ:
 *   component/net flags  bits 0-4 see kCompFlag*, bits 6-7 EBoardSide
 *   pin flags            bits 0-2 Pin::type, bit 3 kPinFlagDummyComp,
 *                        bits 4-5 EBoardSide
 */
constexpr int32_t kMagic  = 0x4B42564F; // 'OVBK'
constexpr int32_t kVersion = 1;

// Component flags
constexpr int32_t kCompFlagSmd        = 1 << 0;
constexpr int32_t kCompFlagDummy      = 1 << 1;
constexpr int32_t kCompFlagHasOutline = 1 << 2;
constexpr int32_t kCompFlagHasHull    = 1 << 3;
constexpr int32_t kCompFlagHasBox     = 1 << 4;
// Component/net side occupies bits 6-7 (EBoardSide). It must stay clear of the
// flag bits above: at the old shift of 4, kCompFlagHasBox set side bit 0 and
// made every box-only part look bottom-side, so it was culled from the view.
constexpr int32_t kCompSideShift = 6;
constexpr int32_t kCompSideMask  = 0x3 << kCompSideShift;

// Pin flags. Bits 0-2 hold Pin::type (values 0..4), so the extra flags must sit
// above them; bit 0 previously collided with the type and mislabelled pins.
constexpr int32_t kPinTypeMask      = 0x7;
constexpr int32_t kPinFlagDummyComp = 1 << 3;
constexpr int32_t kPinSideShift     = 4;
constexpr int32_t kPinSideMask      = 0x3 << kPinSideShift;

struct ExportResult {
	std::vector<uint8_t> buf;
	bool valid = false;
	std::string error_msg;
};

/*
 * Computes Component::outline / hull / centerpoint / expanse and the derived
 * pin diameters. Mirrors upstream BoardView::DrawParts; keep in sync when
 * pulling upstream changes.
 */
void ComputeComponentOutlines(Board &board, float default_pin_diameter);

ExportResult ExportBoard(Board &board, float units_per_mm);

} // namespace obv
