/*
 * LSP: code written against a type must keep working when given ANY subtype.
 * The compiler checks signatures; LSP is about BEHAVIOUR, which it cannot check.
 *
 * Example 1 (Bird/Penguin): a subtype that cannot do what the base type promises.
 * Example 2 (Rectangle/Square): a subtype that breaks an assumption clients rely on.
 *
 * C DETAIL: C has no inheritance, so there are no subtypes to substitute. What is left is the
 * vtable (a struct of function pointers + `void *self`): anything that fills the same table is
 * a "subtype" and must honour the contract written for that table. That is LSP in C, and it is
 * checked by nothing but the comments and the tests. The compiler checks only the function-pointer
 * types, and `void *self` erases even that: wiring Square's setter to Rectangle's data
 * compiles without a diagnostic (checked).
 * Differences from Java:
 *   - No exceptions. A Java override that throws becomes a returned error string (NULL = ok)
 *     that the base contract never listed. Worse in C: a client that skips the check does not
 *     crash, it just reports success.
 *   - "Compile error instead of crash" still works, via distinct struct types (see main).
 *   - Java's immutable `record` becomes a `const` struct, which the compiler does enforce.
 *   - Java's Bird.eat() is omitted: nothing checks it and C has no base class to put it in.
 * No heap here.
 *
 * Build: clang -std=c11 -Wall -Wextra -Wpedantic -Werror -o sol main.c && ./sol
 */
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef const char *Err; /* NULL = ok, otherwise the reason (C's stand-in for an exception) */

/* ================= Example 1: Bird / Penguin ================= */

/* ---- BEFORE: contract of Bird.fly is "it works"; every Bird can be asked to fly ---- */

typedef struct { Err (*fly)(void *self); void *self; } Bird;

static Err before_sparrow_fly(void *self) { (void)self; return NULL; }
static Err before_penguin_fly(void *self) { (void)self; return "penguins cannot fly"; } /* Java: throw */

/* Written against Bird's promise. C forces it to handle a failure the contract never mentioned. */
static int before_migrate(const Bird *flock, size_t count, Err *failure) {
    int flew = 0;
    for (size_t i = 0; i < count; i++) {
        Err e = flock[i].fly(flock[i].self);
        if (e) { *failure = e; return flew; }
        flew++;
    }
    *failure = NULL;
    return flew;
}

/* ---- AFTER: the table promises only what every member can do ---- */

/* Flying is its own role. No error path: only things that can fly are ever put in it. */
typedef struct { void (*fly)(void *self); void *self; } Flyer;

typedef struct { int flights; } Sparrow;
typedef struct { const char *name; } Penguin; /* has no fly() and no Flyer view */

static void sparrow_fly(void *self) { ((Sparrow *)self)->flights++; }
static Flyer sparrow_as_flyer(Sparrow *s) { return (Flyer){sparrow_fly, s}; }
static const char *penguin_swim(const Penguin *p) { (void)p; return "swims"; }

/* Needs flying, so it asks for Flyers. */
static int after_migrate(const Flyer *flock, size_t count) {
    int flew = 0;
    for (size_t i = 0; i < count; i++) { flock[i].fly(flock[i].self); flew++; }
    return flew;
}

/* ================= Example 2: Rectangle / Square ================= */

typedef struct { int width, height; } Rect;
typedef struct { int side; } Square;

static int rect_area(const void *self) { const Rect *r = self; return r->width * r->height; }
static int square_area(const void *self) { const Square *s = self; return s->side * s->side; }

/* ---- BEFORE: contract: width and height are independent, so after set_width(w) and
 *      set_height(h), area() == w * h. Mutable, so Square can break it. ---- */

typedef struct {
    void (*set_width)(void *self, int w);
    void (*set_height)(void *self, int h);
    int (*area)(const void *self);
    void *self;
} Rectangle;

static void rect_set_width(void *self, int w) { ((Rect *)self)->width = w; }
static void rect_set_height(void *self, int h) { ((Rect *)self)->height = h; }
/* Mathematically a rectangle; as a MUTABLE type both setters change both sides. */
static void square_set_width(void *self, int w) { ((Square *)self)->side = w; }
static void square_set_height(void *self, int h) { ((Square *)self)->side = h; }

static Rectangle rect_as_rectangle(Rect *r) {
    return (Rectangle){rect_set_width, rect_set_height, rect_area, r};
}
static Rectangle square_as_rectangle(Square *s) {
    return (Rectangle){square_set_width, square_set_height, square_area, s};
}

/* Client assumption: after setting 5 x 4 the area is 20. */
static int before_stretch(Rectangle r) {
    r.set_width(r.self, 5);
    r.set_height(r.self, 4);
    return r.area(r.self);
}

/* ---- AFTER: no setters in the table, so no shared mutable state to break ---- */

typedef struct { int (*area)(const void *self); const void *self; } Shape;

static Shape rect_as_shape(const Rect *r) { return (Shape){rect_area, r}; }
static Shape square_as_shape(const Square *s) { return (Shape){square_area, s}; }
static int shape_area(Shape s) { return s.area(s.self); }

static void check(bool condition, const char *message) {
    if (!condition) {
        fprintf(stderr, "check failed: %s\n", message);
        exit(EXIT_FAILURE);
    }
}

int main(void) {
    /* Example 1: before */
    const Bird before_flock[] = {{before_sparrow_fly, NULL}, {before_penguin_fly, NULL}};
    Err failure;
    before_migrate(before_flock, 2, &failure);
    check(failure != NULL, "expected the penguin to break the client");
    printf("before: migrate() failed: %s\n", failure);

    /* Example 1: after */
    Sparrow s1 = {0}, s2 = {0};
    const Flyer flock[] = {sparrow_as_flyer(&s1), sparrow_as_flyer(&s2)};
    check(after_migrate(flock, 2) == 2, "after: only flyers are accepted");
    check(s1.flights == 1 && s2.flights == 1, "each sparrow flew once");
    const Penguin pingu = {"Pingu"};
    check(strcmp(penguin_swim(&pingu), "swims") == 0, "penguin keeps its own abilities");

    /* DOES NOT COMPILE (checked): a Penguin is not a Flyer, so "migrate a penguin" is
     * rejected before it can run. Java: List<FlyingBird> refuses a Penguin.
     *     after_migrate(&pingu, 1);
     * clang: error: incompatible pointer types passing 'const Penguin *' to parameter of
     * type 'const Flyer *' [-Werror,-Wincompatible-pointer-types]
     * (only a warning without -Werror, and a binary is still produced: keep -Werror on.)
     */

    /* Example 2: before */
    Rect rect = {0, 0};
    Square square = {0};
    int rectangle_area = before_stretch(rect_as_rectangle(&rect));
    int square_area_after_stretch = before_stretch(square_as_rectangle(&square));
    printf("before: stretch(Rectangle) = %d, stretch(Square) = %d\n", rectangle_area, square_area_after_stretch);
    check(rectangle_area == 20 && square_area_after_stretch == 16, "Square breaks the client's assumption");

    /* Example 2: after */
    const Rect r = {5, 4};
    const Square sq = {4};
    check(shape_area(rect_as_shape(&r)) == 20, "after: rectangle");
    check(shape_area(square_as_shape(&sq)) == 16, "after: square");

    /* DOES NOT COMPILE (checked): the "record" is a const struct, so it cannot be mutated.
     *     r.width = 1;
     * clang: error: cannot assign to variable 'r' with const-qualified type 'const Rect'
     */

    puts("03_lsp: all checks passed");
    return 0;
}
