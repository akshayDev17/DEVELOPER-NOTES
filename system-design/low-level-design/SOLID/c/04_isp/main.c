/*
 * ISP: no CLIENT should depend on methods it does not use. Prefer small role interfaces.
 *
 * BEFORE: one fat Machine table (print, scan, fax). A print-only client depends on all three
 *         slots, and the simple printer must fill them (here with stubs that return an error,
 *         which is also an LSP violation).
 * AFTER:  Printable / Scannable / Faxable. Each device and each client names only what it needs.
 *
 * C DETAIL: an "interface" is just a struct of function pointers, so small ones are cheap and
 * ISP is close to the natural C style. A thing that plays several roles (AllInOne) hands out
 * several small views over the SAME `self`; there is no multiple inheritance to do it for you.
 * The Java symptom "forced to implement unused methods" becomes "forced to fill every slot",
 * and C offers a worse escape than a throwing stub: leave the slot NULL (designated initialisers
 * do it silently) and the client crashes when it calls it, or must test `if (m.scan)` first.
 * Real C does this on purpose, e.g. Linux `struct file_operations`: a fat table where NULL
 * means "unsupported". It is the trade the Java version warns about. A change to one slot also
 * recompiles every client that includes the fat header, even if it only prints.
 * No exceptions: failures are a returned error string (NULL = ok). No heap here.
 *
 * Build: clang -std=c11 -Wall -Wextra -Wpedantic -Werror -o sol main.c && ./sol
 */
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef const char *Err; /* NULL = ok, otherwise the reason (C's stand-in for an exception) */

/* ---- BEFORE ---- */

typedef struct {
    Err (*print)(void *self, const char *doc, char *out, size_t cap);
    Err (*scan)(void *self, char *out, size_t cap);
    Err (*fax)(void *self, const char *doc, char *out, size_t cap);
    void *self;
} Machine;

static Err simple_printer_print(void *self, const char *doc, char *out, size_t cap) {
    (void)self;
    snprintf(out, cap, "printed %s", doc);
    return NULL;
}
static Err simple_printer_scan(void *self, char *out, size_t cap) {
    (void)self; (void)out; (void)cap;
    return "not a scanner";
}
static Err simple_printer_fax(void *self, const char *doc, char *out, size_t cap) {
    (void)self; (void)doc; (void)out; (void)cap;
    return "not a fax";
}

/* Only prints, yet depends on the whole Machine contract: change fax() and this client is affected. */
static Err before_print_report(Machine m, char *out, size_t cap) { return m.print(m.self, "report", out, cap); }

/* ---- AFTER ---- */

typedef struct { Err (*print)(void *self, const char *doc, char *out, size_t cap); void *self; } Printable;
typedef struct { Err (*scan)(void *self, char *out, size_t cap); void *self; } Scannable;
typedef struct { Err (*fax)(void *self, const char *doc, char *out, size_t cap); void *self; } Faxable;

/* The simple printer needs no state and offers one role. */
static Printable simple_printer_as_printable(void) { return (Printable){simple_printer_print, NULL}; }

/* The all-in-one counts jobs, so the three views visibly share one object. */
typedef struct { int jobs; } AllInOne;

static Err all_in_one_print(void *self, const char *doc, char *out, size_t cap) {
    ((AllInOne *)self)->jobs++;
    snprintf(out, cap, "printed %s", doc);
    return NULL;
}
static Err all_in_one_scan(void *self, char *out, size_t cap) {
    ((AllInOne *)self)->jobs++;
    snprintf(out, cap, "scanned");
    return NULL;
}
static Err all_in_one_fax(void *self, const char *doc, char *out, size_t cap) {
    ((AllInOne *)self)->jobs++;
    snprintf(out, cap, "faxed %s", doc);
    return NULL;
}

static Printable all_in_one_as_printable(AllInOne *a) { return (Printable){all_in_one_print, a}; }
static Scannable all_in_one_as_scannable(AllInOne *a) { return (Scannable){all_in_one_scan, a}; }
static Faxable all_in_one_as_faxable(AllInOne *a) { return (Faxable){all_in_one_fax, a}; }

/* Depends on exactly one capability. Both devices above can be passed in. */
static Err after_print_report(Printable p, char *out, size_t cap) { return p.print(p.self, "report", out, cap); }

static Err scan_page(Scannable s, char *out, size_t cap) { return s.scan(s.self, out, cap); }

/* True when the call succeeded and wrote `expected`. */
static bool ok_with(Err e, const char *out, const char *expected) { return e == NULL && strcmp(out, expected) == 0; }

static void check(bool condition, const char *message) {
    if (!condition) {
        fprintf(stderr, "check failed: %s\n", message);
        exit(EXIT_FAILURE);
    }
}

int main(void) {
    char out[64];

    const Machine old_printer = {simple_printer_print, simple_printer_scan, simple_printer_fax, NULL};
    check(ok_with(before_print_report(old_printer, out, sizeof out), out, "printed report"), "before: printing works");
    Err why = old_printer.scan(old_printer.self, out, sizeof out);
    check(why != NULL, "expected scan() to fail");
    printf("before: SimplePrinter.scan() -> %s\n", why);

    check(ok_with(after_print_report(simple_printer_as_printable(), out, sizeof out), out, "printed report"),
          "after: simple printer");
    AllInOne all_in_one = {0};
    check(ok_with(after_print_report(all_in_one_as_printable(&all_in_one), out, sizeof out), out, "printed report"),
          "after: all-in-one");
    check(ok_with(scan_page(all_in_one_as_scannable(&all_in_one), out, sizeof out), out, "scanned"),
          "after: scanning needs a Scannable");
    const Faxable fax = all_in_one_as_faxable(&all_in_one);
    check(ok_with(fax.fax(fax.self, "report", out, sizeof out), out, "faxed report"), "after: faxing needs a Faxable");
    check(all_in_one.jobs == 3, "the three views share one object");

    /* DOES NOT COMPILE (checked): a print-only device has no Scannable view, so it cannot be
     * handed to a client that scans. Before, this compiled and failed at run time.
     *     scan_page(simple_printer_as_printable(), out, sizeof out);
     * clang: error: passing 'Printable' to parameter of incompatible type 'Scannable'
     */

    puts("04_isp: all checks passed");
    return 0;
}
