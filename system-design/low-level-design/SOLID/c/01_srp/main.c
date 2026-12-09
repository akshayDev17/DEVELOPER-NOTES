/*
 * SRP: a module should have ONE reason to change (one stakeholder whose requests change it).
 *
 * BEFORE: the invoice module holds the total rules AND the print layout. Accounting changes
 *         the rules; the designer changes the layout. Two reasons, one module.
 * AFTER:  invoice (data + total) and printer (layout). A new layout is a new function.
 *
 * C DETAIL: C has no classes, so the unit SRP applies to is the module (a .h/.c pair) or a
 * struct plus the functions that take it. Splitting is cheap: functions are already free,
 * so "move print out" is a cut and paste. What C cannot do is enforce the split. This is one
 * translation unit, so the banners below stand in for invoice.c and invoice_printer.c, and
 * the printer can read Invoice's fields directly (no `private`). Real code would expose an
 * opaque `struct Invoice` in the header. No heap here: output goes to a caller-owned buffer.
 *
 * Build: clang -std=c11 -Wall -Wextra -Wpedantic -Werror -o sol main.c && ./sol
 */
#include <stdarg.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define RULE "--------------------------------" /* 32 dashes */

typedef struct { const char *description; int quantity; double unit_price; } Line;
typedef struct { const Line *lines; size_t count; } Invoice;

static double line_amount(const Line *l) { return l->quantity * l->unit_price; }

/* printf-style appends into a caller-owned buffer (C's StringBuilder). Truncation is sticky. */
typedef struct { char *data; size_t cap, len; } Text;

static Text text_over(char *buffer, size_t cap) {
    buffer[0] = '\0';
    return (Text){buffer, cap, 0};
}

static void text_add(Text *t, const char *fmt, ...) {
    if (t->len >= t->cap) return;
    va_list args;
    va_start(args, fmt);
    int n = vsnprintf(t->data + t->len, t->cap - t->len, fmt, args);
    va_end(args);
    if (n > 0) t->len += (size_t)n;
}

static bool text_equals(const Text *t, const char *expected) {
    return t->len < t->cap && strcmp(t->data, expected) == 0; /* false if truncated */
}

/* ---- BEFORE: one module, two reasons to change ---- */

static double before_invoice_total(const Invoice *inv) {         /* reason #1: accounting rules */
    double sum = 0;
    for (size_t i = 0; i < inv->count; i++) sum += line_amount(&inv->lines[i]);
    return sum;
}

static void before_invoice_print(const Invoice *inv, Text *out) { /* reason #2: print layout */
    text_add(out, RULE "\n");
    for (size_t i = 0; i < inv->count; i++) {
        const Line *l = &inv->lines[i];
        text_add(out, "| %-8s | %2d | %6.2f |\n", l->description, l->quantity, line_amount(l));
    }
    text_add(out, RULE "\ntotal %.2f", before_invoice_total(inv));
}

/* ---- AFTER, invoice.c: changes only when the accounting rules change ---- */

static double invoice_total(const Invoice *inv) {
    double sum = 0;
    for (size_t i = 0; i < inv->count; i++) sum += line_amount(&inv->lines[i]);
    return sum;
}

/* ---- AFTER, invoice_printer.c: changes only when the print layout changes ---- */

static void printer_render(const Invoice *inv, Text *out) {
    text_add(out, RULE "\n");
    for (size_t i = 0; i < inv->count; i++) {
        const Line *l = &inv->lines[i];
        text_add(out, "| %-8s | %2d | %6.2f |\n", l->description, l->quantity, line_amount(l));
    }
    text_add(out, RULE "\ntotal %.2f", invoice_total(inv));
}

/* Feature request: a one-line layout. New function; invoice_total and printer_render are not edited. */
static void compact_render(const Invoice *inv, Text *out) {
    text_add(out, "%zu lines, total %.2f", inv->count, invoice_total(inv));
}

static void check(bool condition, const char *message) {
    if (!condition) {
        fprintf(stderr, "check failed: %s\n", message);
        exit(EXIT_FAILURE);
    }
}

int main(void) {
    const Line lines[] = {{"Widget", 2, 5.00}, {"Gadget", 1, 12.50}};
    const Invoice invoice = {lines, sizeof lines / sizeof lines[0]};

    char before_buf[256], printed_buf[256], compact_buf[64];
    Text before = text_over(before_buf, sizeof before_buf);
    Text printed = text_over(printed_buf, sizeof printed_buf);
    Text compact = text_over(compact_buf, sizeof compact_buf);

    before_invoice_print(&invoice, &before);
    printer_render(&invoice, &printed);

    puts(printed.data);
    check(invoice_total(&invoice) == 22.5, "total");
    check(text_equals(&before, printed.data), "same output before and after the split");

    compact_render(&invoice, &compact);
    puts(compact.data);
    check(text_equals(&compact, "2 lines, total 22.50"), "compact layout added without editing invoice");

    puts("01_srp: all checks passed");
    return 0;
}
