/*
 * Host-side logic tests for nmstate.c (not part of the app build).
 *
 * Build on Linux:  gcc -O2 -Wall -Wextra -o nmhost nmhost.c -D_GNU_SOURCE
 * Run:             ./nmhost <writable-directory>
 *
 * The container is compiled in with NMSTATE_HOST_TEST so the JNI layer and the
 * Android log macro are replaced by plain stdio; only the core_* API is used.
 */
#define NMSTATE_HOST_TEST 1
#include "nmstate.c"

#include <assert.h>

static int failures;

#define CHECK(cond, ...)                     \
    do {                                     \
        if (!(cond)) {                       \
            fprintf(stderr, "FAIL %d: ", __LINE__); \
            fprintf(stderr, __VA_ARGS__);    \
            fputc('\n', stderr);             \
            failures++;                      \
        }                                    \
    } while (0)

static uint64_t *keys_of(uint32_t n, uint32_t offset) {
    uint64_t *k = (uint64_t *) malloc(sizeof(uint64_t) * n);
    for (uint32_t i = 0; i < n; i++) k[i] = (uint64_t) (offset + i);
    return k;
}

static int contains_all(const int *seen, int n, int from, int to) {
    for (int want = from; want <= to; want++) {
        int hit = 0;
        for (int i = 0; i < n; i++) if (seen[i] == want) hit = 1;
        if (!hit) return 0;
    }
    return 1;
}

/** Pulls indices from next() until the cycle ends; records them in order. */
static int drain_cycle(nmstate *s, int current, int *out, int cap) {
    int count = 0;
    for (;;) {
        int idx = core_next(s, current);
        if (idx == -2) return count;
        if (idx < 0) return -3;
        if (count >= cap) return -4;
        out[count++] = idx;
        core_mark(s, idx, 1);
        current = idx;
    }
}

static void test_fresh_cycle(const char *dir) {
    char path[1024];
    snprintf(path, sizeof path, "%s/fresh.bin", dir);
    unlink(path);
    nmstate *s = core_create(path);
    CHECK(s != NULL, "create");
    core_bind(s, "list-a", keys_of(10, 100), 10, -1);
    CHECK(s->n == 10 && s->played_count == 0, "fresh state n=%u played=%u", s->n, s->played_count);

    int seen[32];
    int count = drain_cycle(s, -1, seen, 32);
    CHECK(count == 10, "cycle should consume 10 songs, got %d", count);
    CHECK(contains_all(seen, count, 0, count - 1), "every position played exactly once");
    int unique = 1;
    for (int i = 0; i < count; i++)
        for (int j = i + 1; j < count; j++)
            if (seen[i] == seen[j]) unique = 0;
    CHECK(unique, "no duplicate within one cycle");
    CHECK(core_next(s, seen[count - 1]) == -2, "cycle exhausted reports -2");

    int start = core_start_round(s, seen[count - 1]);
    CHECK(start >= 0 && start != seen[count - 1], "new round must not repeat last song");
    CHECK(core_played_count(s) == 1, "new round starts with one played song, got %d",
          core_played_count(s));
    CHECK(s->round == 2, "round number advances, got %u", s->round);
    core_close(s);
}

static void test_prev_is_fifo(const char *dir) {
    char path[1024];
    snprintf(path, sizeof path, "%s/prev.bin", dir);
    unlink(path);
    nmstate *s = core_create(path);
    core_bind(s, "list-prev", keys_of(6, 200), 6, -1);
    int path_seen[16];
    int count = drain_cycle(s, -1, path_seen, 16);
    CHECK(count == 6, "prev setup consumed %d", count);

    /* Walk back: prev() must return the previously played song, not index-1. */
    int last = core_prev(s);
    CHECK(last == path_seen[count - 2], "prev returns %d, expected %d", last, path_seen[count - 2]);
    core_mark(s, last, 0);
    last = core_prev(s);
    CHECK(last == path_seen[count - 3], "second prev returns %d, expected %d", last,
          path_seen[count - 3]);
    core_close(s);
}

static void test_persistence(const char *dir) {
    char path[1024];
    snprintf(path, sizeof path, "%s/persist.bin", dir);
    unlink(path);
    nmstate *s = core_create(path);
    core_bind(s, "list-x", keys_of(8, 300), 8, -1);
    int picked[4];
    for (int i = 0; i < 4; i++) {
        int idx = core_next(s, i == 0 ? -1 : picked[i - 1]);
        CHECK(idx >= 0, "pick %d failed: %d", i, idx);
        picked[i] = idx;
        core_mark(s, idx, 1);
    }
    save(s); /* same call the Java side makes after a track is recorded */
    core_close(s);

    nmstate *re = core_create(path);
    CHECK(re->n == 8, "reloaded n=%u", re->n);
    CHECK(re->scope && strcmp(re->scope, "list-x") == 0, "reloaded scope=%s",
          re->scope ? re->scope : "(null)");
    CHECK(re->played_count == 4, "reloaded played=%u", re->played_count);
    CHECK(re->round == 1, "reloaded round=%u", re->round);
    CHECK(re->index == picked[3], "reloaded index=%d expected %d", re->index, picked[3]);
    if (re->n == 8) {
        for (int i = 0; i < 4; i++) {
            CHECK((uint64_t) (300 + picked[i]) == re->keys[picked[i]],
                  "reloaded key order kept");
        }
    }
    core_close(re);
}

static void test_corrupt_file_rejected(const char *dir) {
    char path[1024];
    snprintf(path, sizeof path, "%s/corrupt.bin", dir);
    FILE *f = fopen(path, "wb");
    CHECK(f != NULL, "corrupt setup");
    if (f) {
        fwrite("NMS2 garbage garbage garbage", 1, 28, f);
        fclose(f);
    }
    nmstate *s = core_create(path);
    CHECK(s != NULL && s->n == 0 && s->played_count == 0, "corrupt state ignored");
    core_bind(s, "after-corrupt", keys_of(3, 400), 3, -1);
    CHECK(core_next(s, -1) >= 0, "usable after a rejected file");
    core_close(s);
}

static void test_reindex_keeps_played(const char *dir) {
    char path[1024];
    snprintf(path, sizeof path, "%s/reindex.bin", dir);
    unlink(path);
    nmstate *s = core_create(path);
    core_bind(s, "list-r", keys_of(6, 500), 6, -1);
    int seen[3];
    for (int i = 0; i < 3; i++) {
        int idx = core_next(s, i ? seen[i - 1] : -1);
        CHECK(idx >= 0, "reindex pick %d", i);
        seen[i] = idx;
        core_mark(s, idx, 1);
    }
    CHECK(core_played_count(s) == 3, "three played before rescan, got %d", core_played_count(s));

    /* Rescan: song 505 removed, remaining songs reordered. Played songs survive. */
    uint64_t *fresh = (uint64_t *) malloc(5 * 8);
    uint64_t reordered[5] = {504, 500, 503, 501, 502};
    for (int i = 0; i < 5; i++) fresh[i] = reordered[i];
    core_reindex(s, fresh, 5, -1);
    CHECK(s->n == 5, "rescan n=%u", s->n);
    CHECK(s->keys[0] == 504 && s->keys[4] == 502, "rescan order applied");
    CHECK(core_played_count(s) == 3, "played survives rescan, got %d", core_played_count(s));

    int next = core_next(s, -1);
    CHECK(next >= 0, "next after rescan: %d", next);
    /* None of the already played songs (keys 500..505 at their old positions) may repeat. */
    for (int i = 0; i < 3; i++) {
        CHECK((uint64_t) (500 + seen[i]) != s->keys[next],
              "rescan must not replay song %d, got %llu", 500 + seen[i],
              (unsigned long long) s->keys[next]);
    }

    /* Drop one played song: the set prunes it and the count follows. */
    uint64_t *shrunk = (uint64_t *) malloc(4 * 8);
    shrunk[0] = 500;
    shrunk[1] = 501;
    shrunk[2] = 502;
    shrunk[3] = 503;
    core_reindex(s, shrunk, 4, -1);
    CHECK(core_played_count(s) <= 3, "played count never above song count, got %d",
          core_played_count(s));
    core_close(s);
}
static void test_two_song_list(const char *dir) {
    char path[1024];
    snprintf(path, sizeof path, "%s/tiny.bin", dir);
    unlink(path);
    nmstate *s = core_create(path);
    core_bind(s, "tiny", keys_of(2, 600), 2, -1);
    int a = core_next(s, -1);
    CHECK(a >= 0, "tiny first pick");
    core_mark(s, a, 1);
    int b = core_next(s, a);
    CHECK(b >= 0 && b != a, "tiny second pick differs");
    core_mark(s, b, 1);
    CHECK(core_next(s, b) == -2, "tiny cycle exhausted");
    int start = core_start_round(s, b);
    CHECK(start >= 0 && start != b, "tiny new round differs");
    core_close(s);
}

int main(int argc, char **argv) {
    const char *dir = argc > 1 ? argv[1] : "/tmp";
    test_fresh_cycle(dir);
    test_prev_is_fifo(dir);
    test_persistence(dir);
    test_corrupt_file_rejected(dir);
    test_reindex_keeps_played(dir);
    test_two_song_list(dir);
    if (failures) {
        fprintf(stderr, "%d check(s) failed\n", failures);
        return 1;
    }
    printf("all native state checks passed\n");
    return 0;
}
