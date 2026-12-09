/*
 * OCP: add behaviour by ADDING code, not by editing code that already works.
 *
 * BEFORE: process_payment(type string, ...) is an if/else chain. A new type edits it, and a
 *         typo ("Upi") falls through silently.
 * AFTER:  PaymentMethod (a function pointer + context) and one function per method. Bitcoin
 *         is a new function; the processor is not touched.
 *
 * C DETAIL: there is no `interface` keyword. PaymentMethod is a struct holding a function
 * pointer and a `void *ctx`; "implementing" it means filling the struct. The compiler checks
 * only the function's signature, not what it means. "Closed" in C means the processor's source
 * (and object file) is not edited or recompiled; a new method is a new function in a new
 * file. C has no `final`/sealed, so nothing stops someone editing it anyway.
 * The usual C "before" is `switch (enum)`. -Wswitch then flags every switch that misses a new
 * enumerator (checked): helpful, but still an edit at every site, and `default:` hides it.
 * The registry is a static table, the one place that gains a line per method. Looking up a
 * typo returns NULL, which is loud, but C does not make the caller check it. No heap here.
 *
 * Build: clang -std=c11 -Wall -Wextra -Wpedantic -Werror -o sol main.c && ./sol
 */
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* ---- BEFORE: a new type edits this function and means re-testing card and UPI ---- */

static void before_process_payment(const char *type, double amount, char *out, size_t cap) {
    if (strcmp(type, "CREDIT_CARD") == 0) snprintf(out, cap, "card:%.1f", amount);
    else if (strcmp(type, "UPI") == 0) snprintf(out, cap, "upi:%.1f", amount);
    else snprintf(out, cap, "unsupported payment type: %s", type); /* silent failure */
}

/* ---- AFTER ---- */

typedef struct {
    void (*pay)(void *ctx, double amount, char *out, size_t cap);
    void *ctx; /* implementation state; these three need none */
} PaymentMethod;

static void card_pay(void *ctx, double amount, char *out, size_t cap) {
    (void)ctx;
    snprintf(out, cap, "card:%.1f", amount);
}

static void upi_pay(void *ctx, double amount, char *out, size_t cap) {
    (void)ctx;
    snprintf(out, cap, "upi:%.1f", amount);
}

/* Never edited when a payment method is added. */
static void process_payment(PaymentMethod method, double amount, char *out, size_t cap) {
    method.pay(method.ctx, amount, out, cap);
}

/* ---- v2: the new requirement. Nothing above this line changes. ---- */

static void bitcoin_pay(void *ctx, double amount, char *out, size_t cap) {
    (void)ctx;
    snprintf(out, cap, "btc:%.1f", amount);
}

/* Something must still choose the implementation: the one place that grows. */
typedef struct { const char *name; PaymentMethod method; } RegistryEntry;

static const PaymentMethod *registry_find(const RegistryEntry *entries, size_t count, const char *name) {
    for (size_t i = 0; i < count; i++) {
        if (strcmp(entries[i].name, name) == 0) return &entries[i].method;
    }
    return NULL; /* unknown name: the caller can see it, unlike the before-chain */
}

static void check(bool condition, const char *message) {
    if (!condition) {
        fprintf(stderr, "check failed: %s\n", message);
        exit(EXIT_FAILURE);
    }
}

static bool starts_with(const char *s, const char *prefix) { return strncmp(s, prefix, strlen(prefix)) == 0; }

int main(void) {
    char out[64];

    before_process_payment("UPI", 100, out, sizeof out);
    check(strcmp(out, "upi:100.0") == 0, "before: works");
    before_process_payment("BITCOIN", 100, out, sizeof out);
    check(starts_with(out, "unsupported"), "before: new type needs an edit");
    before_process_payment("Upi", 100, out, sizeof out);
    check(starts_with(out, "unsupported"), "before: a typo fails silently");

    const PaymentMethod upi = {upi_pay, NULL};
    const PaymentMethod bitcoin = {bitcoin_pay, NULL};
    process_payment(upi, 100, out, sizeof out);
    check(strcmp(out, "upi:100.0") == 0, "after: UPI");
    process_payment(bitcoin, 100, out, sizeof out);
    check(strcmp(out, "btc:100.0") == 0, "after: bitcoin, processor untouched");

    const RegistryEntry registry[] = {
        {"CREDIT_CARD", {card_pay, NULL}},
        {"UPI", {upi_pay, NULL}},
        {"BITCOIN", {bitcoin_pay, NULL}}, /* <- the only line added for bitcoin */
    };
    const size_t n = sizeof registry / sizeof registry[0];
    const PaymentMethod *found = registry_find(registry, n, "BITCOIN");
    check(found != NULL, "registry lookup finds bitcoin");
    process_payment(*found, 1, out, sizeof out);
    check(strcmp(out, "btc:1.0") == 0, "registry lookup");
    check(registry_find(registry, n, "Upi") == NULL, "after: the typo is now visible as NULL");

    puts("02_ocp: all checks passed");
    return 0;
}
