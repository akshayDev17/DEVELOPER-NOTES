// Command inverted-index builds an in-memory inverted index over six fixed
// documents and runs a two-term AND query plus a BM25-ranked query.
//
// An inverted index maps every term to a posting list: the list of documents
// that contain the term, with the positions of each occurrence. Lookup cost
// is O(1) in the number of *documents*: hash the term, jump straight to its
// posting list, and touch only the documents that actually contain it. This
// is what makes full-text search sub-linear.
//
// Contrast with a naive full scan (SQL LIKE '%quick%'): the database visits
// every row and runs a substring test against every value, so each query is
// O(total documents) whether or not anything matches. The inverted index pays
// an indexing cost once at write time and then answers every query by
// consulting only the matching postings.
//
// The demo also implements:
//   - And(a, b): intersection of two posting lists (boolean AND query).
//   - Rank(terms): BM25-flavored scoring (term frequency, inverse document
//     frequency, document-length normalization) — the same family of ranking
//     that Elasticsearch/OpenSearch use.
package main

import (
	"fmt"
	"math"
	"sort"
	"strings"
	"unicode"
)

// posting is one document's entry in a term's inverted list.
type posting struct {
	docID     int
	positions []int // token positions (0-based) where the term occurs
}

// invertedIndex maps term -> posting list, plus the raw documents and their
// token counts (needed for BM25 document-length normalization).
type invertedIndex struct {
	docs   []string
	index  map[string][]posting
	docLen []int
}

// tokenize lowercases the text and splits it into word tokens, stripping all
// punctuation and other non-alphanumeric characters.
func tokenize(s string) []string {
	var words []string
	var cur strings.Builder
	flush := func() {
		if cur.Len() > 0 {
			words = append(words, cur.String())
			cur.Reset()
		}
	}
	for _, r := range strings.ToLower(s) {
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			cur.WriteRune(r)
		} else {
			flush()
		}
	}
	flush()
	return words
}

// build constructs the inverted index from the given documents.
func build(docs []string) *invertedIndex {
	idx := &invertedIndex{
		docs:   docs,
		index:  make(map[string][]posting),
		docLen: make([]int, len(docs)),
	}
	for d, text := range docs {
		words := tokenize(text)
		idx.docLen[d] = len(words)
		positions := make(map[string][]int) // term -> positions in this doc
		for i, w := range words {
			positions[w] = append(positions[w], i)
		}
		// Add this doc's postings in sorted term order so the printed index
		// and all downstream results are deterministic.
		terms := make([]string, 0, len(positions))
		for t := range positions {
			terms = append(terms, t)
		}
		sort.Strings(terms)
		for _, t := range terms {
			idx.index[t] = append(idx.index[t], posting{docID: d, positions: positions[t]})
		}
	}
	return idx
}

// And intersects the posting lists of two terms and returns the document IDs
// that contain both. Both lists are docID-sorted because documents are added
// in order, so this is a linear merge: O(len(a) + len(b)).
func (idx *invertedIndex) And(termA, termB string) []int {
	pa, pb := idx.index[termA], idx.index[termB]
	var result []int
	i, j := 0, 0
	for i < len(pa) && j < len(pb) {
		switch {
		case pa[i].docID == pb[j].docID:
			result = append(result, pa[i].docID)
			i++
			j++
		case pa[i].docID < pb[j].docID:
			i++
		default:
			j++
		}
	}
	return result
}

// rankedDoc is a (docID, score) pair for the ranked query output.
type rankedDoc struct {
	docID int
	score float64
}

// Rank scores every document that contains at least one query term using a
// simplified BM25: score(d, q) = sum over query terms of
//
//	IDF(t) * tf(t,d)*(k1+1) / ( tf(t,d) + k1*(1 - b + b*|d|/avgdl) )
//
// with IDF(t) = ln(1 + (N - df(t) + 0.5) / (df(t) + 0.5)).
// Returns docs sorted by score descending, docID ascending (deterministic).
func (idx *invertedIndex) Rank(terms []string) []rankedDoc {
	n := len(idx.docs)
	avgdl := 0.0
	for _, l := range idx.docLen {
		avgdl += float64(l)
	}
	avgdl /= float64(n)

	const k1 = 1.2
	const b = 0.75

	scores := make(map[int]float64)
	seen := make(map[string]bool)
	for _, t := range terms {
		if seen[t] { // a repeated query term should not double its weight
			continue
		}
		seen[t] = true
		pl := idx.index[t]
		df := float64(len(pl))
		idf := math.Log(1 + (float64(n)-df+0.5)/(df+0.5))
		for _, p := range pl {
			tf := float64(len(p.positions))
			dl := float64(idx.docLen[p.docID])
			denom := tf + k1*(1-b+b*dl/avgdl)
			scores[p.docID] += idf * (tf * (k1 + 1)) / denom
		}
	}
	result := make([]rankedDoc, 0, len(scores))
	for d, s := range scores {
		result = append(result, rankedDoc{docID: d, score: s})
	}
	sort.Slice(result, func(i, j int) bool {
		if result[i].score != result[j].score {
			return result[i].score > result[j].score
		}
		return result[i].docID < result[j].docID
	})
	return result
}

// terms returns all indexed terms in sorted order for deterministic printing.
func (idx *invertedIndex) terms() []string {
	ts := make([]string, 0, len(idx.index))
	for t := range idx.index {
		ts = append(ts, t)
	}
	sort.Strings(ts)
	return ts
}

func main() {
	docs := []string{
		"The quick brown fox jumps over the lazy dog",                // d0
		"A quick brown dog and a lazy cat sit on the mat",            // d1
		"The cat sleeps while the dog runs in the park",              // d2
		"Quick brown foxes are quick thinkers",                       // d3
		"The lazy dog barks at the quick fox",                        // d4
		"Search engines use inverted indexes to find documents fast", // d5
	}
	idx := build(docs)

	fmt.Println("== Inverted index: full-text search without a full scan ==")
	fmt.Println()
	for d, doc := range docs {
		fmt.Printf("  d%d: %s\n", d, doc)
	}

	// 1. Print the full inverted index: term -> posting lists (docID@positions).
	fmt.Println("\nInverted index (term -> docID@token-positions):")
	for _, t := range idx.terms() {
		var parts []string
		for _, p := range idx.index[t] {
			parts = append(parts, fmt.Sprintf("d%d@%v", p.docID, p.positions))
		}
		fmt.Printf("  %-8s -> %s\n", t, strings.Join(parts, "  "))
	}

	// 2. Two-term AND query.
	fmt.Println("\nAND query: \"quick\" AND \"fox\"")
	fmt.Printf("  matching documents: %v\n", idx.And("quick", "fox"))

	// 3. Ranked (BM25-flavored) query.
	query := []string{"quick", "brown", "dog"}
	fmt.Printf("\nRanked query: %q (BM25-flavored score)\n", query)
	for _, r := range idx.Rank(query) {
		fmt.Printf("  d%d  score=%.3f  %s\n", r.docID, r.score, docs[r.docID])
	}

	// 4. Commentary: sub-linear vs full scan.
	fmt.Println("\nWhy this is sub-linear vs a full scan:")
	fmt.Printf("  - LIKE '%%quick%%' (SQL) touches ALL documents and substring-tests every word: O(N) per query.\n")
	fmt.Println("  - The inverted index hashes \"quick\" and jumps straight to its posting list,")
	fmt.Println("    touching only the documents that contain it: O(postings), not O(N).")
	fmt.Println("  - For the ranked query above, the scan reads all 6 docs; the index reads only postings of 4 terms.")
	fmt.Println()
	fmt.Println("Moral: pay indexing cost once at write time; every later query is sub-linear.")
}
