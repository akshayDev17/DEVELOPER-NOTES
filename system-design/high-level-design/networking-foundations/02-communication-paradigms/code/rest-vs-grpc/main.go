// Command rest-vs-grpc demonstrates the SAME logical message encoded two ways:
//
//  1. REST-style: JSON text via encoding/json — human-readable and
//     self-describing, but verbose: field names and numbers are ASCII text.
//  2. gRPC-style: a compact binary "tag-length-value" (TLV) encoding,
//     hand-rolled here to mirror Protocol Buffers: a varint key (field number
//     << 3 | wire type), then a varint, a fixed 64-bit IEEE-754 double, or a
//     length-prefixed string. No external protobuf library is used.
//
// It prints both encodings (hex + byte counts + size ratio), simulates
// transferring 1000 copies over a fixed 1 MB/s link (transfer_time = bytes /
// bandwidth), decodes the binary form back to the struct as a round-trip
// proof, and ends with a summary of when to pick which style.
//
// Real gRPC also rides HTTP/2 (multiplexed streams, header compression) with a
// shared .proto schema on both ends; REST commonly rides HTTP/1.1 or HTTP/2
// and self-describes every payload. Only payload size is simulated here, but that alone is the
// headline: same data, ~46% fewer bytes on the wire. Deterministic.
package main

import (
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"math"
	"reflect"
)

// Product is the logical message both encodings carry. The equivalent protobuf
// schema would be: int64 id=1; string name=2; double price=3; repeated string
// tags=4 (each tag is one field-4 entry).
type Product struct {
	ID    int64    `json:"id"`
	Name  string   `json:"name"`
	Price float64  `json:"price"`
	Tags  []string `json:"tags"`
}

// Protobuf wire types (the three of six this demo needs).
const (
	wireVarint  = 0 // int32/int64/bool/enum — variable-length integer
	wireFixed64 = 1 // double/fixed64 — exactly 8 bytes, little-endian
	wireBytes   = 2 // string/bytes/embedded message — length-prefixed
)

// Field numbers from the schema above.
const (
	fieldID    = 1
	fieldName  = 2
	fieldPrice = 3
	fieldTags  = 4
)

// bandwidthBytesPerSec is the fixed link speed for the transfer simulation;
// "1 MB/s" here means 10^6 bytes per second.
const bandwidthBytesPerSec = 1_000_000

// --- varint: the foundation of the binary encoding -------------------------
// A varint stores an unsigned integer in 7-bit groups, least significant group
// first; the high bit (0x80) of every byte except the last means "more bytes
// follow", so numbers below 128 cost one byte.
func appendVarint(dst []byte, v uint64) []byte {
	for v >= 0x80 {
		dst = append(dst, byte(v)|0x80)
		v >>= 7
	}
	return append(dst, byte(v))
}

// appendKey writes the tag that prefixes every field: (fieldNumber << 3) |
// wireType, itself a varint. E.g. field 1 with wire type 0 gives key 0x08.
func appendKey(dst []byte, field, wire int) []byte {
	return appendVarint(dst, uint64(field)<<3|uint64(wire))
}

// --- hand-rolled protobuf-style encoder ------------------------------------
// encodeProduct serializes p into the binary TLV format: key varint, then the
// value in its wire type's shape (varint / fixed 8 bytes / length-prefixed).
func encodeProduct(p Product) []byte {
	var b []byte

	// Field 1: id (int64) -> varint, wire type 0; 42 fits in one byte.
	b = appendKey(b, fieldID, wireVarint)
	b = appendVarint(b, uint64(p.ID))

	// Field 2: name (string) -> length-prefixed bytes, wire type 2.
	b = appendKey(b, fieldName, wireBytes)
	b = appendVarint(b, uint64(len(p.Name)))
	b = append(b, p.Name...)

	// Field 3: price (double) -> fixed 64-bit IEEE-754, wire type 1.
	// math.Float64bits yields the raw bit pattern, written little-endian, so
	// 899.99 always occupies exactly 8 bytes.
	b = appendKey(b, fieldPrice, wireFixed64)
	var bits [8]byte
	binary.LittleEndian.PutUint64(bits[:], math.Float64bits(p.Price))
	b = append(b, bits[:]...)

	// Field 4: tags (repeated string) -> one field-4 entry per tag; no count
	// or delimiter needed, the receiver just reads until the message ends.
	for _, tag := range p.Tags {
		b = appendKey(b, fieldTags, wireBytes)
		b = appendVarint(b, uint64(len(tag)))
		b = append(b, tag...)
	}

	return b
}

// --- hand-rolled protobuf-style decoder ------------------------------------
// readVarint consumes one varint from src at *pos and advances the cursor.
func readVarint(src []byte, pos *int) (uint64, error) {
	var v uint64
	var shift uint
	for {
		if *pos >= len(src) {
			return 0, fmt.Errorf("varint truncated")
		}
		cur := src[*pos]
		*pos++
		v |= uint64(cur&0x7f) << shift
		if cur&0x80 == 0 {
			return v, nil
		}
		shift += 7
		if shift >= 64 {
			return 0, fmt.Errorf("varint too long")
		}
	}
}

// decodeProduct parses a binary TLV blob back into a Product (round-trip).
func decodeProduct(src []byte) (Product, error) {
	var p Product
	pos := 0
	for pos < len(src) {
		key, err := readVarint(src, &pos)
		if err != nil {
			return p, err
		}
		field := int(key >> 3)
		wire := int(key & 0x7)

		switch wire {
		case wireVarint:
			v, err := readVarint(src, &pos)
			if err != nil {
				return p, err
			}
			if field == fieldID {
				p.ID = int64(v)
			}
		case wireFixed64:
			if pos+8 > len(src) {
				return p, fmt.Errorf("fixed64 truncated")
			}
			bits := binary.LittleEndian.Uint64(src[pos:])
			pos += 8
			if field == fieldPrice {
				p.Price = math.Float64frombits(bits)
			}
		case wireBytes:
			n, err := readVarint(src, &pos)
			if err != nil {
				return p, err
			}
			if pos+int(n) > len(src) {
				return p, fmt.Errorf("length-delimited field truncated")
			}
			s := string(src[pos : pos+int(n)])
			pos += int(n)
			switch field {
			case fieldName:
				p.Name = s
			case fieldTags:
				p.Tags = append(p.Tags, s)
			}
		default:
			return p, fmt.Errorf("unsupported wire type %d", wire)
		}
	}
	return p, nil
}

func main() {
	// The one logical message both encodings carry.
	msg := Product{
		ID:    42,
		Name:  "Laptop",
		Price: 899.99,
		Tags:  []string{"electronics", "sale"},
	}

	// --- REST: JSON text ---------------------------------------------------
	rest, err := json.Marshal(msg)
	if err != nil {
		panic(err) // cannot happen for this struct, but be explicit
	}

	// --- gRPC-style: hand-rolled binary TLV --------------------------------
	bin := encodeProduct(msg)

	// --- print both encodings ----------------------------------------------
	fmt.Println("== REST-style: JSON (text) ==")
	fmt.Printf("bytes (%d): %s\n\n", len(rest), rest)

	fmt.Println("== gRPC-style: binary TLV (protobuf-like) ==")
	fmt.Printf("bytes (%d), hex: %s\n\n", len(bin), hex.EncodeToString(bin))

	ratio := float64(len(bin)) / float64(len(rest)) * 100
	fmt.Printf("size ratio: binary is %.1f%% of the JSON size (%.1f%% smaller)\n\n",
		ratio, 100-ratio)

	// --- transfer simulation over a fixed 1 MB/s link ----------------------
	// transfer_time = bytes / bandwidth; results are in milliseconds.
	const copies = 1000
	restTotal := len(rest) * copies
	binTotal := len(bin) * copies
	restMs := float64(restTotal) / bandwidthBytesPerSec * 1000
	binMs := float64(binTotal) / bandwidthBytesPerSec * 1000

	fmt.Println("== Transfer of 1000 copies over a 1 MB/s link ==")
	fmt.Printf("REST: %7d bytes -> %8.2f ms\n", restTotal, restMs)
	fmt.Printf("gRPC: %7d bytes -> %8.2f ms\n", binTotal, binMs)
	fmt.Printf("speedup on the wire: %.2fx\n\n", restMs/binMs)

	// --- round-trip proof ---------------------------------------------------
	back, err := decodeProduct(bin)
	if err != nil {
		panic(err)
	}
	fmt.Println("== Round-trip decode of the binary form ==")
	fmt.Printf("decoded: %+v\n", back)
	fmt.Printf("matches original: %v\n\n", reflect.DeepEqual(back, msg))

	// --- summary -------------------------------------------------------------
	fmt.Println("== Summary ==")
	fmt.Println("Text (JSON) is self-describing and human-readable, but repeats")
	fmt.Println("field names on every message and writes numbers as ASCII digits.")
	fmt.Println("Binary + shared schema (protobuf/gRPC) drops the names and packs")
	fmt.Println("numbers tightly: same data, far fewer bytes, faster to parse.")
	fmt.Println("gRPC also rides HTTP/2 (multiplexed streams, header compression),")
	fmt.Println("so many concurrent calls share one connection.")
	fmt.Println("Choose REST/JSON for public APIs, browser clients, debugging and")
	fmt.Println("loosely coupled services; choose gRPC for internal microservice")
	fmt.Println("RPC where both sides compile the same .proto schema and latency")
	fmt.Println("and throughput matter.")
}
