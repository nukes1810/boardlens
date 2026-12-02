#include "BoardExporter.h"

#include "vectorhulls.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <unordered_map>

namespace obv {
namespace {

// Upstream BoardView::LoadBoard seeds every pin with this before DrawParts
// resizes them, and BoardView::DrawPins then draws the circle with
// `diameter * scale` as its radius, so the value behaves as a radius.
constexpr float kPinSeedDiameter = 7.0f;

/*
 * Mirrors upstream BoardView::DrawParts (pin loop, empirical pin sizing and the
 * convex-hull / 2-pin-arm outline rules). Upstream declares `pincount` inside
 * the per-part loop, so it counts the pins of the part being outlined; keep
 * that scoping or the min/max seed and every distance test go wrong.
 */
void OutlineOneComponent(Component *part, float default_pin_diameter)
{
	if (part->pins.empty()) return;

	int pincount = 0;
	double min_x = 0, min_y = 0, max_x = 0, max_y = 0, aspect = 0;
	std::vector<ImVec2> pva;

	for (auto &pin : part->pins) {
		pincount++;
		if (pincount == 1) {
			min_x = pin->position.x;
			min_y = pin->position.y;
			max_x = min_x;
			max_y = min_y;
		}
		pva.push_back({pin->position.x, pin->position.y});
		if (pin->position.x > max_x)
			max_x = pin->position.x;
		else if (pin->position.x < min_x)
			min_x = pin->position.x;
		if (pin->position.y > max_y)
			max_y = pin->position.y;
		else if (pin->position.y < min_y)
			min_y = pin->position.y;
	}

	part->omin        = ImVec2(min_x, min_y);
	part->omax        = ImVec2(max_x, max_y);
	part->centerpoint = ImVec2((max_x - min_x) / 2 + min_x, (max_y - min_y) / 2 + min_y);

	double distance = std::sqrt((max_x - min_x) * (max_x - min_x) + (max_y - min_y) * (max_y - min_y));

	float pin_radius = default_pin_diameter / 2.0f;

	/*
	 * Empirical pin sizing from upstream: guess the footprint (0201/0402/0603/
	 * 0805/1206/SMA/SMB/SMC) from the distance between the extreme pins.
	 */
	const char *nm = part->name.c_str();
	if ((pincount < 4) && (nm[0] != 'U') && (nm[0] != 'Q')) {
		auto setSize = [&](float r) {
			pin_radius = r;
			for (auto &pin : part->pins) pin->diameter = pin_radius;
		};
		if (distance > 52 && distance < 57)
			setSize(15); // 0603
		else if (distance > 247 && distance < 253)
			setSize(50); // SMC diode?
		else if (distance > 195 && distance < 199)
			setSize(50); // Inductor?
		else if (distance > 165 && distance < 169)
			setSize(35); // SMB diode?
		else if (distance > 101 && distance < 109)
			setSize(30); // SMA diode / tant cap
		else if (distance > 108 && distance < 112)
			setSize(30); // 1206
		else if (distance > 64 && distance < 68)
			setSize(25); // 0805
		else if (distance > 18 && distance < 22)
			setSize(5); // 0201
		else if (distance > 28 && distance < 32)
			setSize(10); // 0402
	}

	min_x -= pin_radius;
	max_x += pin_radius;
	min_y -= pin_radius;
	max_y += pin_radius;

	if ((max_y - min_y) < 0.01)
		aspect = 0;
	else
		aspect = (max_x - min_x) / (max_y - min_y);

	std::array<ImVec2, 4> dbox;
	dbox[0].x = dbox[3].x = min_x;
	dbox[1].x = dbox[2].x = max_x;
	dbox[0].y = dbox[1].y = min_y;
	dbox[3].y = dbox[2].y = max_y;

	char p0 = nm[0];
	char p1 = nm[0] ? nm[1] : '\0';

	if ((part->pins.size() == 3) && (std::abs(aspect) > 0.5) &&
	    ((std::strchr("DQZ", p0) != nullptr) || (std::strchr("DQZ", p1) != nullptr) || part->name == "LED")) {
		part->outline      = dbox;
		part->outline_done = true;
		part->hull.clear();
		for (auto &pin : part->pins) part->hull.push_back({pin->position.x, pin->position.y});
	} else if ((part->pins.size() > 1) && (part->pins.size() < 4) &&
	           ((std::strchr("CRLD", p0) != nullptr) || (std::strchr("CRLD", p1) != nullptr))) {
		double dx, dy, angle, armx, army;
		dx    = part->pins[1]->position.x - part->pins[0]->position.x;
		dy    = part->pins[1]->position.y - part->pins[0]->position.y;
		angle = std::atan2(dy, dx);

		if (((p0 == 'L') || (p1 == 'L')) && (distance > 50)) {
			pin_radius = 15;
			for (auto &pin : part->pins) pin->diameter = pin_radius;
			army = distance / 2;
			armx = pin_radius;
		} else if (((p0 == 'C') || (p1 == 'C')) && (distance > 90)) {
			pin_radius = 15;
			for (auto &pin : part->pins) pin->diameter = pin_radius;
			army = distance / 2 - distance / 4;
			armx = pin_radius;

			double mpx = dx / 2 + part->pins[0]->position.x;
			double mpy = dy / 2 + part->pins[0]->position.y;
			VHRotateV(&mpx, &mpy, mpx, mpy, angle);

			part->expanse        = distance;
			part->centerpoint.x  = (float)mpx;
			part->centerpoint.y  = (float)mpy;
			part->component_type = Component::kComponentTypeCapacitor;
		} else {
			armx = army = pin_radius;
		}

		auto rotateAround = [&](size_t pinIdx, double ox, double oy) {
			double tx = part->pins[pinIdx]->position.x + ox;
			double ty = part->pins[pinIdx]->position.y + oy;
			VHRotateV(&tx, &ty, part->pins[pinIdx]->position.x, part->pins[pinIdx]->position.y, angle);
			return ImVec2((float)tx, (float)ty);
		};

		part->outline[0] = rotateAround(0, -armx, -army);
		part->outline[1] = rotateAround(0, -armx, +army);
		part->outline[2] = rotateAround(1, +armx, +army);
		part->outline[3] = rotateAround(1, +armx, -army);

		part->outline_done = true;
	} else {
		if ((part->pins.size() >= 4) &&
		    ((std::strchr("UJL", p0) != nullptr) || (std::strchr("UJL", p1) != nullptr) ||
		     part->name.rfind("CN", 0) == 0)) {
			std::vector<ImVec2> hull = VHConvexHull(pva);
			if (!hull.empty()) {
				part->hull         = hull;
				part->outline      = VHMBBCalculate(hull, pin_radius);
				part->outline_done = true;
			}
		} else {
			part->outline      = dbox;
			part->outline_done = true;
		}
	}
}

/* --- little-endian buffer writer ---------------------------------------- */
struct Writer {
	std::vector<uint8_t> out;

	void raw(const void *p, size_t n) {
		const uint8_t *b = (const uint8_t *)p;
		out.insert(out.end(), b, b + n);
	}
	void i32(int32_t v) { raw(&v, 4); }
	void u32(uint32_t v) { raw(&v, 4); }
	void f32(float v) { raw(&v, 4); }
};

struct StringPool {
	std::vector<char> pool{0}; // offset 0 is always the empty string
	std::unordered_map<std::string, int32_t> offsets;

	int32_t add(const std::string &s) {
		if (s.empty()) return 0;
		auto it = offsets.find(s);
		if (it != offsets.end()) return it->second;
		int32_t off = (int32_t)pool.size();
		pool.insert(pool.end(), s.begin(), s.end());
		pool.push_back(0);
		offsets[s] = off;
		return off;
	}
};

} // namespace

void ComputeComponentOutlines(Board &board, float default_pin_diameter)
{
	/*
	 * Upstream BoardView::LoadBoard clamps every pin to a small known size
	 * before DrawParts resizes them per part.  Formats that carry no pad
	 * geometry (GenCAD files without $PAD_STACKS, which is common) would
	 * otherwise keep the 0.5 default and render as invisible dots.
	 */
	for (auto &pin : board.Pins())
		pin->diameter = kPinSeedDiameter;

	for (auto &comp : board.Components()) {
		if (comp->is_dummy()) continue;
		if (comp->outline_done) continue;
		OutlineOneComponent(comp.get(), default_pin_diameter);
	}
}

ExportResult ExportBoard(Board &board, float units_per_mm)
{
	ExportResult res;

	auto &components = board.Components();
	auto &pins       = board.Pins();
	auto &nets       = board.Nets();

	// Index maps: upstream links elements by pointer, the wire format uses ids.
	std::unordered_map<const Component *, int32_t> comp_idx;
	std::unordered_map<const Pin *, int32_t> pin_idx;
	std::unordered_map<const Net *, int32_t> net_idx;
	for (size_t i = 0; i < components.size(); i++) comp_idx[components[i].get()] = (int32_t)i;
	for (size_t i = 0; i < pins.size(); i++) pin_idx[pins[i].get()] = (int32_t)i;
	for (size_t i = 0; i < nets.size(); i++) net_idx[nets[i].get()] = (int32_t)i;

	StringPool strings;
	std::vector<int32_t> net_pin_count(nets.size(), 0);

	float min_x = 0, min_y = 0, max_x = 0, max_y = 0;
	bool have_bbox = false;
	auto extend = [&](float x, float y) {
		if (!have_bbox) {
			min_x = max_x = x;
			min_y = max_y = y;
			have_bbox     = true;
			return;
		}
		if (x < min_x) min_x = x;
		if (x > max_x) max_x = x;
		if (y < min_y) min_y = y;
		if (y > max_y) max_y = y;
	};

	for (auto &pin : pins) extend(pin->position.x, pin->position.y);
	for (auto &p : board.OutlinePoints()) extend(p->x, p->y);
	for (auto &s : board.OutlineSegments()) {
		extend(s.first.x, s.first.y);
		extend(s.second.x, s.second.y);
	}
	for (auto &comp : components) {
		if (!comp->outline_done) continue;
		for (auto &p : comp->outline) extend(p.x, p.y);
	}

	// String offsets must be known before the tables are written.
	std::vector<int32_t> comp_name(components.size()), comp_mfg(components.size()), comp_part(components.size());
	std::vector<int32_t> pin_num(pins.size()), pin_name(pins.size());
	std::vector<int32_t> net_name(nets.size());
	for (size_t i = 0; i < components.size(); i++) {
		comp_name[i] = strings.add(components[i]->name);
		comp_mfg[i]  = strings.add(components[i]->mfgcode);
		comp_part[i] = (int32_t)components[i]->pins.size();
	}
	for (size_t i = 0; i < pins.size(); i++) {
		pin_num[i]  = strings.add(pins[i]->number);
		pin_name[i] = strings.add(pins[i]->name);
	}
	for (size_t i = 0; i < nets.size(); i++) net_name[i] = strings.add(nets[i]->name);

	Writer w;
	// Header
	w.i32(kMagic);
	w.i32(kVersion);
	w.i32((int32_t)components.size());
	w.i32((int32_t)pins.size());
	w.i32((int32_t)nets.size());
	w.i32((int32_t)board.OutlinePoints().size());
	w.i32((int32_t)board.OutlineSegments().size());
	// Offset of the field that gets patched with the string pool size below;
	// must be taken here, not before the header is written.
	const size_t string_pool_size_field = w.out.size();
	w.i32(0); // string pool size, patched after the tables are written
	w.i32((int32_t)min_x);
	w.i32((int32_t)min_y);
	w.i32((int32_t)max_x);
	w.i32((int32_t)max_y);
	w.i32(0); // board width  (not stored by the .brd format)
	w.i32(0); // board height (not stored by the .brd format)
	w.f32(units_per_mm); // size of one board unit in mm, 0 = unknown
	w.i32(0);            // flags

	// Components: 15 x int32 + 4 x float, then the optional outline + hull.
	for (size_t i = 0; i < components.size(); i++) {
		Component *comp = components[i].get();
		int32_t flags = 0;
		if (comp->mount_type == Component::kMountTypeSMD) flags |= kCompFlagSmd;
		if (comp->is_dummy()) flags |= kCompFlagDummy;
		if (comp->outline_done) {
			flags |= kCompFlagHasOutline;
			if (!comp->hull.empty())
				flags |= kCompFlagHasHull;
			else
				flags |= kCompFlagHasBox;
		}
		flags |= ((int32_t)comp->board_side & 0x3) << kCompSideShift;

		w.i32((int32_t)i);
		w.i32(comp_name[i]);
		w.i32(comp_mfg[i]);
		w.i32(comp_part[i]);
		w.i32((int32_t)comp->component_type);
		w.i32(flags);
		w.i32((int32_t)comp->p1.x);
		w.i32((int32_t)comp->p1.y);
		w.i32((int32_t)comp->p2.x);
		w.i32((int32_t)comp->p2.y);
		w.i32((int32_t)comp->hull.size());
		w.i32((int32_t)comp->centerpoint.x);
		w.i32((int32_t)comp->centerpoint.y);
		w.i32((int32_t)comp->omin.x);
		w.i32((int32_t)comp->omin.y);
		w.f32(comp->centerpoint.x);
		w.f32(comp->centerpoint.y);
		w.f32((float)comp->expanse);
		w.f32(0.0f); // reserved

		if (flags & kCompFlagHasOutline) {
			for (auto &p : comp->outline) {
				w.f32(p.x);
				w.f32(p.y);
			}
		}
		for (auto &p : comp->hull) {
			w.f32(p.x);
			w.f32(p.y);
		}
	}

	// Pins: 8 x int32 + 3 x float
	for (size_t i = 0; i < pins.size(); i++) {
		Pin *pin = pins[i].get();
		int32_t cidx = -1;
		auto cit = comp_idx.find(pin->component.get());
		if (cit != comp_idx.end()) cidx = cit->second;
		int32_t nidx = -1;
		if (pin->net) {
			auto nit = net_idx.find(pin->net);
			if (nit != net_idx.end()) nidx = nit->second;
		}
		if (nidx >= 0) net_pin_count[nidx]++;

		int32_t flags = (int32_t)pin->type;
		flags |= ((int32_t)pin->board_side & 0x3) << kPinSideShift;
		if (pin->component && pin->component->is_dummy()) flags |= kPinFlagDummyComp;

		w.i32((int32_t)i);
		w.i32(cidx);
		w.i32(nidx);
		w.i32(pin_num[i]);
		w.i32(pin_name[i]);
		w.i32(flags);
		w.i32(0); // reserved
		w.i32(0); // reserved
		w.f32(pin->position.x);
		w.f32(pin->position.y);
		w.f32(pin->diameter);
	}

	// Nets: 5 x int32
	for (size_t i = 0; i < nets.size(); i++) {
		Net *net = nets[i].get();
		int32_t flags = 0;
		if (net->is_ground) flags |= 1;
		flags |= ((int32_t)net->board_side & 0x3) << kCompSideShift;
		w.i32((int32_t)i);
		w.i32(net_name[i]);
		w.i32(net->number);
		w.i32(net_pin_count[i]);
		w.i32(flags);
	}

	// Board outline
	for (auto &p : board.OutlinePoints()) {
		w.i32((int32_t)p->x);
		w.i32((int32_t)p->y);
	}
	for (auto &s : board.OutlineSegments()) {
		w.i32((int32_t)s.first.x);
		w.i32((int32_t)s.first.y);
		w.i32((int32_t)s.second.x);
		w.i32((int32_t)s.second.y);
	}

	// String pool, then patch its size into the header.
	w.raw(strings.pool.data(), strings.pool.size());
	const int32_t pool_size = (int32_t)strings.pool.size();
	std::memcpy(&w.out[string_pool_size_field], &pool_size, 4);

	res.buf   = std::move(w.out);
	res.valid = true;
	return res;
}

} // namespace obv
