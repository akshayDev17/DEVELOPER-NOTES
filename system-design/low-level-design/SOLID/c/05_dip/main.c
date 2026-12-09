/*
 * DIP: high-level policy must not depend on low-level detail; BOTH depend on an abstraction,
 * and the abstraction is shaped by what the high-level side needs.
 *
 * BEFORE: the report code calls the concrete database function itself. It cannot be tested
 *         without a database, and switching the source means editing it.
 * AFTER:  the report code holds a DataSource (function pointer + context) passed in from
 *         outside. Database, file and a test fake all plug in; the report code is not edited.
 *
 * C DETAIL: this one translates well; a struct of function pointers passed in is how C does
 * DIP (qsort's comparator is the standard-library example). Differences from Java:
 *   - There is no `new` and no constructor. The "dependency struct" is filled by a struct
 *     literal, and main() is the composition root. There is no container.
 *   - The arrow of dependency is `#include`. DataSource lives in the report's header; the
 *     implementations include it, never the reverse. In this single file the banners below mark
 *     that, and declare-before-use enforces it: report code naming a source function declared
 *     below it is a compile error (checked).
 *   - The generator stores a non-owning pointer. Who keeps the source alive is on the caller,
 *     and the compiler will not say if it dangles.
 *   - C has another test seam (not shown): link a fake database.o instead of the real one.
 *     It swaps per binary, not per object, so one test binary gets one fake.
 *   - Passing the generator a concrete database handle would be injection, not inversion.
 * Ownership: the report string is malloc'd by report_generate and freed by the caller.
 *
 * Build: clang -std=c11 -Wall -Wextra -Wpedantic -Werror -o sol main.c && ./sol
 */
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef const char *Err; /* NULL = ok, otherwise the reason (C's stand-in for an exception) */
typedef const char *Row;

#define COUNT_OF(a) (sizeof(a) / sizeof((a)[0]))

/* "report: a, b, c" in a fresh malloc'd string (the caller frees it), or NULL if out of memory. */
static char *join_rows(const Row *rows, size_t count) {
    const char prefix[] = "report: ";
    size_t size = sizeof prefix;
    for (size_t i = 0; i < count; i++) size += strlen(rows[i]) + 2;
    char *out = malloc(size);
    if (!out) return NULL;
    size_t used = (size_t)snprintf(out, size, "%s", prefix);
    for (size_t i = 0; i < count; i++) {
        used += (size_t)snprintf(out + used, size - used, "%s%s", i ? ", " : "", rows[i]);
    }
    return out;
}

/* ---- BEFORE: database.c is hard-wired into the report ---- */

static Err database_rows(const Row **rows, size_t *count) { /* the concrete detail */
    (void)rows;
    (void)count;
    return "no database available in this environment";
}

static Err before_generate_report(char **report) {
    const Row *rows;
    size_t count;
    Err e = database_rows(&rows, &count); /* direct call to the concrete function */
    if (e) return e;
    *report = join_rows(rows, count);
    return *report ? NULL : "out of memory";
}

/* ---- AFTER, report.h / report.c: high-level policy. Owns DataSource, includes nothing below. ---- */

/* Says what the report needs, nothing about databases. */
typedef struct { const Row *(*rows)(const void *self, size_t *count); const void *self; } DataSource;

typedef struct { DataSource source; } ReportGenerator; /* dependency injected through the struct */

static char *report_generate(const ReportGenerator *g) {
    size_t count;
    const Row *rows = g->source.rows(g->source.self, &count);
    return join_rows(rows, count);
}

/* ---- AFTER, sources.c: low-level details that implement the report's interface ---- */

static const Row DB_ROWS[] = {"db-1", "db-2"};
static const Row *database_source_rows(const void *self, size_t *count) { /* stands in for a real query */
    (void)self;
    *count = COUNT_OF(DB_ROWS);
    return DB_ROWS;
}

static const Row FILE_ROWS[] = {"file-1"};
static const Row *file_source_rows(const void *self, size_t *count) {
    (void)self;
    *count = COUNT_OF(FILE_ROWS);
    return FILE_ROWS;
}

/* A test fake carries its canned rows in its context. */
typedef struct { const Row *rows; size_t count; } FakeSource;

static const Row *fake_source_rows(const void *self, size_t *count) {
    const FakeSource *f = self;
    *count = f->count;
    return f->rows;
}

static void check(bool condition, const char *message) {
    if (!condition) {
        fprintf(stderr, "check failed: %s\n", message);
        exit(EXIT_FAILURE);
    }
}

static void check_report(DataSource source, const char *expected, const char *message) {
    const ReportGenerator generator = {source};
    char *report = report_generate(&generator);
    check(report != NULL && strcmp(report, expected) == 0, message);
    free(report);
}

int main(void) {
    char *report = NULL;
    Err e = before_generate_report(&report);
    check(e != NULL && report == NULL, "expected the hard-wired database to fail");
    printf("before: cannot even test it: %s\n", e);

    const Row fake_rows[] = {"fake-1", "fake-2", "fake-3"};
    const FakeSource fake = {fake_rows, COUNT_OF(fake_rows)};
    check_report((DataSource){fake_source_rows, &fake}, "report: fake-1, fake-2, fake-3",
                 "after: test with a fake");
    check_report((DataSource){database_source_rows, NULL}, "report: db-1, db-2", "after: database");
    check_report((DataSource){file_source_rows, NULL}, "report: file-1", "after: file, no edit to the generator");

    puts("05_dip: all checks passed");
    return 0;
}
