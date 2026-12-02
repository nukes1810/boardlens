/* Command-line harness for the ported OpenBoardView core.
 *
 * Lets us parse a board file and dump the Kotlin wire format on the host, so
 * parser/serialiser regressions are caught without an emulator.
 *
 *   obvhost <board-file> [out.bin]
 */
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <string>
#include <vector>

#include "openboardview/BRDBoard.h"
#include "openboardview/BoardExporter.h"
#include "openboardview/FileFormats/BRDFile.h"
#include "openboardview/FileFormats/GenCADFile.h"
#include "openboardview/obv_core.h"

namespace {

std::vector<char> read_file(const std::string &path) {
	std::ifstream f(path, std::ios::binary);
	if (!f) return {};
	f.seekg(0, std::ios::end);
	const std::streamoff size = f.tellg();
	f.seekg(0, std::ios::beg);
	std::vector<char> buf((size_t)size);
	f.read(buf.data(), size);
	buf.resize((size_t)f.gcount());
	return buf;
}

void print_board(Board &board) {
	std::cout << "components : " << board.Components().size() << '\n';
	std::cout << "pins       : " << board.Pins().size() << '\n';
	std::cout << "nets       : " << board.Nets().size() << '\n';
	std::cout << "outline    : " << board.OutlinePoints().size() << " points, " << board.OutlineSegments().size() << " segments\n";

	int32_t minx = INT32_MAX, miny = INT32_MAX, maxx = INT32_MIN, maxy = INT32_MIN;
	int with_pins = 0;
	for (const auto &c : board.Components()) {
		if (c->pins.empty()) continue;
		++with_pins;
		for (const auto &p : c->pins) {
			minx = std::min(minx, (int32_t)p->position.x);
			miny = std::min(miny, (int32_t)p->position.y);
			maxx = std::max(maxx, (int32_t)p->position.x);
			maxy = std::max(maxy, (int32_t)p->position.y);
		}
	}
	if (with_pins > 0)
		std::cout << "pin bbox   : " << minx << ',' << miny << " .. " << maxx << ',' << maxy << " (" << (maxx - minx) << " x "
		          << (maxy - miny) << " mil)\n";

	// Component geometry (4-corner outline + convex hull) must stay inside the
	// board bbox; anything outside is a parser/outline bug and shows up as
	// stray shapes on screen.
	{
		int32_t ox1 = INT32_MAX, oy1 = INT32_MAX, ox2 = INT32_MIN, oy2 = INT32_MIN;
		for (const auto &s : board.OutlineSegments()) {
			ox1 = std::min(ox1, (int32_t)s.first.x);
			oy1 = std::min(oy1, (int32_t)s.first.y);
			ox2 = std::max(ox2, (int32_t)s.second.x);
			oy2 = std::max(oy2, (int32_t)s.second.y);
		}
		for (const auto &p : board.OutlinePoints()) {
			ox1 = std::min(ox1, (int32_t)p->x);
			oy1 = std::min(oy1, (int32_t)p->y);
			ox2 = std::max(ox2, (int32_t)p->x);
			oy2 = std::max(oy2, (int32_t)p->y);
		}
		if (ox1 <= ox2)
			std::cout << "outline bbox: " << ox1 << ',' << oy1 << " .. " << ox2 << ',' << oy2 << " (" << (ox2 - ox1) << " x "
			          << (oy2 - oy1) << " mil)\n";

		int32_t px1 = INT32_MAX, py1 = INT32_MAX, px2 = INT32_MIN, py2 = INT32_MIN;
		int outside = 0;
		for (const auto &c : board.Components()) {
			for (const auto &p : c->outline) {
				px1 = std::min(px1, (int32_t)p.x);
				py1 = std::min(py1, (int32_t)p.y);
				px2 = std::max(px2, (int32_t)p.x);
				py2 = std::max(py2, (int32_t)p.y);
			}
			for (const auto &p : c->hull) {
				px1 = std::min(px1, (int32_t)p.x);
				py1 = std::min(py1, (int32_t)p.y);
				px2 = std::max(px2, (int32_t)p.x);
				py2 = std::max(py2, (int32_t)p.y);
			}
			bool out = false;
			for (const auto &p : c->outline)
				out |= p.x < ox1 - 50 || p.x > ox2 + 50 || p.y < oy1 - 50 || p.y > oy2 + 50;
			for (const auto &p : c->hull)
				out |= p.x < ox1 - 50 || p.x > ox2 + 50 || p.y < oy1 - 50 || p.y > oy2 + 50;
			if (out && ++outside <= 5)
				std::cout << "  part outside outline bbox: " << c->name << " hull=" << c->hull.size() << '\n';
		}
		if (px1 <= px2)
			std::cout << "part geom bbox: " << px1 << ',' << py1 << " .. " << px2 << ',' << py2 << ", outside=" << outside
			          << '\n';
	}
	std::cout << "components with pins: " << with_pins << '\n';

	std::cout << "first components:\n";
	int shown = 0;
	for (const auto &c : board.Components()) {
		if (shown++ >= 8) break;
		std::cout << "  " << c->name << " pins=" << c->pins.size() << " side=" << (int)c->board_side
		          << " mount=" << (int)c->mount_type << " outline=(" << c->outline[0].x << ',' << c->outline[0].y << " "
		          << c->outline[2].x << ',' << c->outline[2].y << ") hull=" << c->hull.size() << '\n';
		for (const auto &p : c->pins) {
			std::cout << "      pin " << p->number << " @ " << p->position.x << ',' << p->position.y << " d=" << p->diameter
			          << " side=" << (int)p->board_side << " net=" << (p->net ? p->net->name : "-") << '\n';
		}
	}

	std::cout << "first nets:";
	shown = 0;
	for (const auto &n : board.Nets()) {
		if (shown++ >= 6) break;
		std::cout << " " << n->name << "(" << n->pins.size() << ")";
	}
	std::cout << '\n';
}

} // namespace

int main(int argc, char **argv) {
	if (argc < 2) {
		std::cerr << "usage: " << argv[0] << " <board-file> [out.bin]\n";
		return 2;
	}

	std::vector<char> buf = read_file(argv[1]);
	if (buf.empty()) {
		std::cerr << "cannot read " << argv[1] << '\n';
		return 2;
	}
	std::cout << "file       : " << argv[1] << " (" << buf.size() << " bytes)\n";

	const auto t0 = std::chrono::steady_clock::now();

	BRDFileBase *file = nullptr;
	if (BRDFile::verifyFormat(buf)) {
		std::cout << "format     : BRD\n";
		file = new BRDFile(buf);
	} else if (GenCADFile::verifyFormat(buf)) {
		std::cout << "format     : GenCAD\n";
		file = new GenCADFile(buf);
	} else {
		std::cerr << "format     : unrecognised\n";
		return 1;
	}

	if (!file->valid) {
		std::cerr << "parse failed: " << file->error_msg << '\n';
		delete file;
		return 1;
	}

	BRDBoard board(file);
	const auto t1 = std::chrono::steady_clock::now();
	std::cout << "parse time : " << std::chrono::duration<double, std::milli>(t1 - t0).count() << " ms\n";

	obv::ComputeComponentOutlines(board, 20.0f);
	print_board(board);

	for (int a = 2; a < argc; ++a) {
		if (std::strcmp(argv[a], "-c") == 0 && a + 1 < argc) {
			const std::string want = argv[++a];
			for (const auto &c : board.Components()) {
				if (c->name != want) continue;
				std::cout << "--- " << c->name << " mfg=" << c->mfgcode << " pins=" << c->pins.size() << '\n';
				for (const auto &p : c->pins) {
					std::cout << "      pin " << p->number << " @ " << p->position.x << ',' << p->position.y << " d=" << p->diameter
					          << " side=" << (int)p->board_side << " net=" << (p->net ? p->net->name : "-") << '\n';
				}
			}
		}
	}

	obv::ExportResult res = obv::ExportBoard(board, 0.0254f);
	if (!res.valid) {
		std::cerr << "export failed: " << res.error_msg << '\n';
		delete file;
		return 1;
	}
	std::cout << "export     : " << res.buf.size() << " bytes\n";

	if (argc > 2) {
		std::ofstream out(argv[2], std::ios::binary);
		out.write(reinterpret_cast<const char *>(res.buf.data()), (std::streamsize)res.buf.size());
		std::cout << "wrote      : " << argv[2] << '\n';
	}

	delete file;
	return 0;
}
