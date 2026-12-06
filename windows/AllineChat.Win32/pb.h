// Alline Chat — Windows: minimal protobuf (proto2/proto3 wire format) codec.
//
// Hand-rolled encoder/decoder covering exactly the wire types the LiveKit FFI
// uses: varint (0), 64-bit (1), length-delimited (2), 32-bit (5). No generated
// code, no protobuf runtime dependency — we build request messages field by
// field and walk response/event messages field by field, skipping anything we
// don't care about (protobuf's forward-compat guarantee makes this safe across
// minor FFI versions).
//
// Wire format reference:
//   tag       = (field_number << 3) | wire_type   (itself a varint)
//   varint    = little-endian base-128, MSB = continuation bit
//   len-delim = varint length, then that many raw bytes (string/bytes/sub-msg)
#pragma once

#include <string>
#include <cstdint>
#include <cstddef>

namespace pb {

// ---- Writer: accumulate an encoded message in `b`. ----
struct Writer {
  std::string b;

  void putVarint(uint64_t v) {
    while (v >= 0x80) { b.push_back((char)(uint8_t)(v | 0x80)); v >>= 7; }
    b.push_back((char)(uint8_t)v);
  }
  void putTag(uint32_t field, uint32_t wire) { putVarint(((uint64_t)field << 3) | wire); }
  void raw(const void* p, size_t n) { b.append((const char*)p, n); }

  // Typed field writers (chainable).
  Writer& varint(uint32_t field, uint64_t v) { putTag(field, 0); putVarint(v); return *this; }
  Writer& boolean(uint32_t field, bool v)    { putTag(field, 0); putVarint(v ? 1 : 0); return *this; }
  Writer& enumv(uint32_t field, int v)       { putTag(field, 0); putVarint((uint64_t)(int64_t)v); return *this; }
  Writer& i64(uint32_t field, int64_t v)     { putTag(field, 0); putVarint((uint64_t)v); return *this; }
  Writer& string(uint32_t field, const std::string& s) {
    putTag(field, 2); putVarint(s.size()); raw(s.data(), s.size()); return *this;
  }
  Writer& bytes(uint32_t field, const void* p, size_t n) {
    putTag(field, 2); putVarint(n); raw(p, n); return *this;
  }
  Writer& message(uint32_t field, const Writer& m) {
    putTag(field, 2); putVarint(m.b.size()); raw(m.b.data(), m.b.size()); return *this;
  }
};

// ---- Reader: walk an encoded message left to right. ----
struct Reader {
  const uint8_t* p;
  const uint8_t* end;

  Reader(const uint8_t* d, size_t n) : p(d), end(d + n) {}
  explicit Reader(const std::string& s)
      : p((const uint8_t*)s.data()), end((const uint8_t*)s.data() + s.size()) {}

  bool eof() const { return p >= end; }

  uint64_t getVarint() {
    uint64_t v = 0; int shift = 0;
    while (p < end && shift < 64) {
      uint8_t c = *p++;
      v |= (uint64_t)(c & 0x7f) << shift;
      if (!(c & 0x80)) break;
      shift += 7;
    }
    return v;
  }

  // Read the next tag. Returns false at end-of-buffer.
  bool next(uint32_t& field, uint32_t& wire) {
    if (p >= end) return false;
    uint64_t tag = getVarint();
    field = (uint32_t)(tag >> 3);
    wire = (uint32_t)(tag & 7);
    return true;
  }

  // Consume a length-delimited (wire type 2) value into [sp, sp+sn).
  bool getBytes(const uint8_t*& sp, size_t& sn) {
    uint64_t n = getVarint();
    if (p + n > end) { sp = p; sn = (size_t)(end - p); p = end; return false; }
    sp = p; sn = (size_t)n; p += n; return true;
  }
  std::string getString() {
    const uint8_t* sp; size_t sn;
    getBytes(sp, sn);
    return std::string((const char*)sp, sn);
  }

  // Skip a field of the given wire type.
  void skip(uint32_t wire) {
    if (wire == 0) getVarint();
    else if (wire == 2) { const uint8_t* sp; size_t sn; getBytes(sp, sn); }
    else if (wire == 1) { p = (p + 8 <= end) ? p + 8 : end; }
    else if (wire == 5) { p = (p + 4 <= end) ? p + 4 : end; }
    else { p = end; }
  }
};

// ---- Small helpers for the common "find one field" patterns. ----

// Find the first length-delimited field `want` in [d, d+n). Returns its bytes.
inline bool findField(const uint8_t* d, size_t n, uint32_t want,
                      const uint8_t*& sp, size_t& sn) {
  Reader r(d, n); uint32_t f, w;
  while (r.next(f, w)) {
    if (f == want && w == 2) return r.getBytes(sp, sn);
    r.skip(w);
  }
  return false;
}

// Read the first string field `want` in [d, d+n) ("" if absent).
inline std::string findString(const uint8_t* d, size_t n, uint32_t want) {
  const uint8_t* sp; size_t sn;
  if (findField(d, n, want, sp, sn)) return std::string((const char*)sp, sn);
  return {};
}

// Read the first varint field `want` in [d, d+n) (`def` if absent).
inline uint64_t findVarint(const uint8_t* d, size_t n, uint32_t want, uint64_t def = 0) {
  Reader r(d, n); uint32_t f, w;
  while (r.next(f, w)) {
    if (f == want && w == 0) return r.getVarint();
    r.skip(w);
  }
  return def;
}

}  // namespace pb
