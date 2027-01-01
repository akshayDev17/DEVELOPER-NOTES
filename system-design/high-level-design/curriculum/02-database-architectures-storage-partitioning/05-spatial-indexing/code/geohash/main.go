// Geohash: encode points, show the cell-edge problem, and run a 3x3 radius search.
package main

import (
	"fmt"
	"math"
	"math/rand"
	"sort"
	"strings"
)

const alphabet = "0123456789bcdefghjkmnpqrstuvwxyz"

type point struct{ lat, lng float64 }

// encode halves the longitude and latitude ranges in turn; 5 bits make one character.
func encode(p point, length int) string {
	lat, lng := [2]float64{-90, 90}, [2]float64{-180, 180}
	var out strings.Builder
	even, bit, ch := true, 0, 0
	for out.Len() < length {
		r, v := &lat, p.lat
		if even {
			r, v = &lng, p.lng
		}
		mid := (r[0] + r[1]) / 2
		ch <<= 1
		if v >= mid {
			ch |= 1
			r[0] = mid
		} else {
			r[1] = mid
		}
		even = !even
		if bit++; bit == 5 {
			out.WriteByte(alphabet[ch])
			bit, ch = 0, 0
		}
	}
	return out.String()
}

// cellSize returns the height and width of a cell in degrees.
func cellSize(length int) (dLat, dLng float64) {
	bits := 5 * length
	return 180 / math.Pow(2, float64(bits/2)), 360 / math.Pow(2, float64(bits-bits/2))
}

// neighbourhood returns the point's cell and the 8 cells around it (not for the poles).
func neighbourhood(p point, length int) []string {
	dLat, dLng := cellSize(length)
	var cells []string
	for _, i := range []float64{-1, 0, 1} {
		for _, j := range []float64{-1, 0, 1} {
			lng := math.Mod(p.lng+j*dLng+540, 360) - 180
			cells = append(cells, encode(point{p.lat + i*dLat, lng}, length))
		}
	}
	return cells
}

// lengthFor picks the longest geohash whose cells are at least radius wide and high.
func lengthFor(radiusKm, lat float64) int {
	for length := 9; length > 1; length-- {
		dLat, dLng := cellSize(length)
		if dLat*111.32 >= radiusKm && dLng*111.32*math.Cos(lat*math.Pi/180) >= radiusKm {
			return length
		}
	}
	return 1
}

// km is the great-circle (haversine) distance.
func km(a, b point) float64 {
	rad := math.Pi / 180
	dLat, dLng := (b.lat-a.lat)*rad, (b.lng-a.lng)*rad
	h := math.Pow(math.Sin(dLat/2), 2) + math.Cos(a.lat*rad)*math.Cos(b.lat*rad)*math.Pow(math.Sin(dLng/2), 2)
	return 2 * 6371 * math.Asin(math.Sqrt(h))
}

type entry struct {
	hash string
	p    point
}

func main() {
	mg := point{12.9756, 77.6050}
	fmt.Println("Bengaluru point, by length:")
	for _, n := range []int{4, 5, 6, 7} {
		fmt.Printf("  %d chars: %s\n", n, encode(mg, n))
	}

	west, east := point{51.5, -0.0001}, point{51.5, 0.0001}
	fmt.Printf("\nCell edge: %.0f m apart, hashes %s and %s\n", km(west, east)*1000, encode(west, 6), encode(east, 6))

	// 100,000 couriers spread over a box around the city.
	r := rand.New(rand.NewSource(1))
	index := make([]entry, 100000)
	for i := range index {
		p := point{12.8 + r.Float64()*0.4, 77.4 + r.Float64()*0.4}
		index[i] = entry{encode(p, 9), p}
	}
	sort.Slice(index, func(i, j int) bool { return index[i].hash < index[j].hash }) // stands in for a B+tree

	radius := 1.0
	length := lengthFor(radius, mg.lat)
	read, found := 0, 0
	for _, cell := range neighbourhood(mg, length) {
		// one range scan per cell: every key that starts with the cell's prefix
		i := sort.Search(len(index), func(i int) bool { return index[i].hash >= cell })
		for ; i < len(index) && strings.HasPrefix(index[i].hash, cell); i++ {
			read++
			if km(mg, index[i].p) <= radius {
				found++
			}
		}
	}
	full := 0
	for _, e := range index {
		if km(mg, e.p) <= radius {
			full++
		}
	}
	fmt.Printf("\nWithin %.0f km: length %d, 9 range scans\n", radius, length)
	fmt.Printf("  entries read: %d of %d\n  within radius: %d (full scan finds %d)\n", read, len(index), found, full)
}
