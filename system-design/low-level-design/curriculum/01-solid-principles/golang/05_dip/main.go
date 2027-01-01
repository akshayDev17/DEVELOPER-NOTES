// DIP: high-level policy must not depend on low-level detail; BOTH depend on an
// abstraction, and the abstraction is shaped by what the high-level side needs.
//
// WRONG FIRST DESIGN
//
//	HardWiredReportGenerator builds its own Database. It cannot be tested without
//	a database, and switching the source means editing it.
//
// THE FIX
//
//	ReportGenerator takes a DataSource through its constructor. DatabaseSource,
//	FileSource and a test fake all plug in; ReportGenerator is never edited.
//
// GO DETAIL
//
//	"Accept interfaces, return structs": NewReportGenerator takes a DataSource and
//	returns a *ReportGenerator. DataSource is declared by the report side and the
//	sources never name it; satisfaction is implicit, so in real code they would
//	not even import the report package, and the dependency arrow points the
//	right way. Failing I/O is an error value, not an exception. main is the only
//	place that knows the concrete types.
//
// Run: go run main.go
package main

import (
	"errors"
	"fmt"
	"strings"
)

// ---- BEFORE ----

type Database struct{}

func (Database) Rows() ([]string, error) {
	return nil, errors.New("no database available in this environment")
}

type HardWiredReportGenerator struct{ db Database }

func NewHardWiredReportGenerator() *HardWiredReportGenerator {
	return &HardWiredReportGenerator{db: Database{}} // hard-wired to the concrete type
}

func (g *HardWiredReportGenerator) Generate() (string, error) {
	rows, err := g.db.Rows()
	if err != nil {
		return "", err
	}
	return "report: " + strings.Join(rows, ", "), nil
}

// ---- AFTER ----

// DataSource is owned by the report side: it says what ReportGenerator needs,
// nothing about databases.
type DataSource interface{ Rows() ([]string, error) }

type ReportGenerator struct{ source DataSource }

// NewReportGenerator is the injection point: the dependency comes in from outside.
func NewReportGenerator(source DataSource) *ReportGenerator {
	return &ReportGenerator{source}
}

func (g *ReportGenerator) Generate() (string, error) {
	rows, err := g.source.Rows()
	if err != nil {
		return "", err
	}
	return "report: " + strings.Join(rows, ", "), nil
}

// Low-level details that satisfy the high-level side's interface.

type DatabaseSource struct{}

func (DatabaseSource) Rows() ([]string, error) { return []string{"db-1", "db-2"}, nil } // stands in for a real query

type FileSource struct{}

func (FileSource) Rows() ([]string, error) { return []string{"file-1"}, nil }

type FakeSource struct{}

func (FakeSource) Rows() ([]string, error) { return []string{"fake-1", "fake-2", "fake-3"}, nil }

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

// generate fails the check if the report could not be produced.
func generate(source DataSource) string {
	report, err := NewReportGenerator(source).Generate()
	check(err == nil, fmt.Sprint("generate failed: ", err))
	return report
}

func main() {
	_, err := NewHardWiredReportGenerator().Generate()
	check(err != nil, "expected the hard-wired database to fail")
	fmt.Println("before: cannot even test it:", err)

	check(generate(FakeSource{}) == "report: fake-1, fake-2, fake-3", "after: test with a fake")
	check(generate(DatabaseSource{}) == "report: db-1, db-2", "after: database")
	check(generate(FileSource{}) == "report: file-1", "after: file, no edit to the generator")

	fmt.Println("05_dip: all checks passed")
}
