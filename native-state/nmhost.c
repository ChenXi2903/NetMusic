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
    int last = core_prev(s, 1);
    CHECK(last == path_seen[count - 2], "prev returns %d, expected %d", last, path_seen[count - 2]);
    last = core_prev(s, 1);
    CHECK(last == path_seen[count - 3], "second prev returns %d, expected %d", last,
          path_seen[count - 3]);
    /* Going forward follows the same history: it must return to the tracks we just left. */
    int fwd = core_forward(s, 1);
    CHECK(fwd == path_seen[count - 2], "forward returns %d, expected %d", fwd,
          path_seen[count - 2]);
    fwd = core_forward(s, 1);
    CHECK(fwd == path_seen[count - 1], "second forward returns %d, expected %d", fwd,
          path_seen[count - 1]);
    CHECK(core_forward(s, 1) == -1, "forward exhausted reports -1");
    CHECK(s->index == path_seen[count - 1], "index follows forward, got %d", s->index);
    core_close(s);
}

static void test_forward_branch_and_persist(const char *dir) {
    char path[1024];
    snprintf(path, sizeof path, "%s/fwd.bin", dir);
    unlink(path);
    nmstate *s = core_create(path);
    core_bind(s, "list-fwd", keys_of(5, 700), 5, -1);
    /* Simulate two fresh starts: A then B. */
    core_mark(s, 0, 1);
    core_mark(s, 1, 1);
    int back = core_prev(s, 1);
    CHECK(back == 0, "prev before forward: %d", back);
    CHECK(s->index == 0, "index moved back: %d", s->index);
    save(s);
    core_close(s);

    /* The forward stack survives a reload, so next() returns to B after a restart. */
    nmstate *re = core_create(path);
    CHECK(re->index == 0, "reloaded index=%d", re->index);
    int fwd = core_forward(re, 1);
    CHECK(fwd == 1, "reloaded forward returns %d, expected 1", fwd);
    CHECK(core_forward(re, 1) == -1, "forward stack consumed");

    /* Going back again then starting a fresh track drops the old forward branch. */
    CHECK(core_prev(re, 1) == 0, "prev after forward");
    core_mark(re, 3, 1);
    CHECK(core_forward(re, 1) == -1, "fresh start must clear the forward branch");
    CHECK(core_prev(re, 1) == 0, "prev after fresh start returns the track left behind");
    core_close(re);

    /* With no usable history prev falls back to the previous slot and still fills forward. */
    char path2[1024];
    snprintf(path2, sizeof path2, "%s/fwd-fallback.bin", dir);
    unlink(path2);
    nmstate *fb = core_create(path2);
    core_bind(fb, "list-fb", keys_of(4, 800), 4, -1);
    core_mark(fb, 0, 1);
    CHECK(core_prev(fb, 1) == 3, "fallback prev wraps to last slot");
    CHECK(core_forward(fb, 1) == 0, "forward returns after fallback prev");
    core_close(fb);
}


static void test_prime_is_recorded(const char *dir) {
    char path[1024];
    snprintf(path, sizeof path, "%s/prime.bin", dir);
    unlink(path);
    nmstate *s = core_create(path);
    core_bind(s, "prime", keys_of(10, 900), 10, -1);
    /* The home page parked a random track paused: it must join history and the shuffle cycle. */
    core_set_index(s, 7, 1);
    CHECK(s->hist_len == 1 && s->history[0] == s->keys[7], "primed track recorded in history");
    CHECK(core_played_count(s) == 1 && set_has(s, s->keys[7]),
          "primed track counts as played in a shuffle cycle, count=%d", core_played_count(s));
    save(s);
    core_close(s);

    s = core_create(path);
    CHECK(s->index == 7, "reloaded primed index=%d", s->index);
    CHECK(s->hist_len == 1 && s->history[0] == s->keys[7], "primed history survives reload");
    CHECK(core_played_count(s) == 1, "primed played marker survives reload");

    int nxt = core_next(s, 7);
    CHECK(nxt >= 0 && nxt != 7, "next after prime differs: %d", nxt);
    core_mark(s, nxt, 1);
    int back = core_prev(s, 1);
    CHECK(back == 7, "prev after next returns primed track, got %d", back);
    /* Refresh-style setIndex must not wipe the forward branch after prev(). */
    core_set_index(s, 7, 1);
    int fwd = core_forward(s, 1);
    CHECK(fwd == nxt, "forward after refresh returns %d expected %d", fwd, nxt);

    /* A non-shuffle prime records history without polluting the shuffle cycle. */
    char path2[1024];
    snprintf(path2, sizeof path2, "%s/prime-list.bin", dir);
    unlink(path2);
    nmstate *l = core_create(path2);
    core_bind(l, "prime-list", keys_of(5, 950), 5, -1);
    core_set_index(l, 3, 0);
    CHECK(l->hist_len == 1 && l->history[0] == l->keys[3], "list primed history recorded");
    CHECK(core_played_count(l) == 0, "list primed must not mark played, got %d",
          core_played_count(l));
    /* A list-mode next then prev also walks the recorded history. */
    core_mark(l, 4, 0);
    CHECK(core_prev(l, 0) == 3, "list prev after next returns primed track");
    CHECK(core_forward(l, 0) == 4, "list forward returns track left");
    core_close(l);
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
    int survive = 0;
    for (int i = 0; i < 3; i++) if (500 + seen[i] != 505) survive++;

    /* Rescan: song 505 removed, remaining songs reordered. Played songs survive. */
    uint64_t *fresh = (uint64_t *) malloc(5 * 8);
    uint64_t reordered[5] = {504, 500, 503, 501, 502};
    for (int i = 0; i < 5; i++) fresh[i] = reordered[i];
    core_reindex(s, fresh, 5, -1);
    CHECK(s->n == 5, "rescan n=%u", s->n);
    CHECK(s->keys[0] == 504 && s->keys[4] == 502, "rescan order applied");
    CHECK(core_played_count(s) == survive, "played survives rescan, got %d expected %d",
          core_played_count(s), survive);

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
    test_forward_branch_and_persist(dir);
    test_prime_is_recorded(dir);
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
