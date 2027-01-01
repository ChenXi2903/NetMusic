/*
 * nmstate.c — native half of NetMusic+'s play-state container.
 *
 * Container layout (private binary format, rewritten atomically through a temp file + rename):
 *
 *   u32  magic      0x4E4D5332 "NMS2"
 *   u16  version    3
 *   u16  scopeLen   byte length of the playlist key (UTF-8)
 *   ...  scope
 *   u32  n          queue entries, 0 = untracked queue
 *   u64[n] keys     queue order, stable per-song keys (Java computes them)
 *   i32  index      loaded position, -1 when unknown
 *   u32  round      shuffle cycle number
 *   u32  playedLen  keys already played in this cycle
 *   u64[playedLen]
 *   u32  histLen    navigation history, oldest first; the tail is the current track
 *   u64[histLen]
 *   u32  fwdLen     forward stack (nearest next track last), filled when prev() goes back
 *   u64[fwdLen]
 *   u8   pastLen    archived cycles (0..MAX_PAST), each:
 *                    u32 roundNo, u32 count, u64[count]
 *   u32  END        0xFFFFFFFF, the separator that marks a complete, trustworthy file
 *
 * Everything is keyed by song key, never by playlist position, so a rescan or a reorder keeps
 * the cycle and the history valid. Played tracks live in an open-addressed hash set: "is this
 * song already played" and "the k-th unplayed song" are integer probes instead of Java object
 * comparisons. Round sections carry their own round number and the file ends with END_MARK, so a
 * truncated write or a leftover archive from an older round is rejected instead of being read as
 * live data.
 *
 * Navigation is browser-style: prev() moves the track we leave into the forward stack; next()
 * consumes that stack before shuffling a fresh track. A fresh start clears the forward stack, so
 * branching never replays stale tracks.
 */
#ifdef NMSTATE_HOST_TEST
#include <stdio.h>
#define LOGI(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#else
#include <jni.h>
#include <android/log.h>
#define TAG "nmstate"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#endif
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>


#define MAGIC 0x4E4D5332u
#define VERSION 3
#define END_MARK 0xFFFFFFFFu
#define MAX_N 8192u
#define MAX_HIST 100u
#define MAX_FWD 100u
#define MAX_PAST 2u
#define PAST_MAX_N 1024u   /* archive full cycles only for small queues */
#define MAX_FILE (1u << 22)

typedef struct {
    char *scope;
    uint32_t n;
    uint64_t *keys;
    int32_t index;
    uint32_t round;
    uint64_t *history;   /* oldest first, current track at the tail */
    uint32_t hist_len;
    uint64_t *fwd;       /* forward stack, nearest next track at the tail */
    uint32_t fwd_len;
    uint32_t *past_round;
    uint32_t *past_count;
    uint64_t **past_keys;
    uint32_t past_len;
    char path[1000];
    uint32_t rng;

    /* played set: open addressing, 0 marks an empty slot (song keys are never 0). */
    uint64_t *set;
    uint32_t set_cap;    /* power of two */
    uint32_t played_count;
} nmstate;

static uint32_t next_rand(nmstate *s) {
    uint32_t x = s->rng;
    x ^= x << 13;
    x ^= x >> 17;
    x ^= x << 5;
    s->rng = x ? x : 0x9E3779B9u;
    return s->rng;
}

/* ------------------------------------------------------------------ key set */

static int set_init(nmstate *s, uint32_t cap) {
    uint32_t c = 16;
    while (c < cap * 2u && c < 65536u) c <<= 1;
    free(s->set);
    s->set = (uint64_t *) calloc(c, 8);
    s->set_cap = s->set ? c : 0;
    s->played_count = 0;
    return s->set ? 0 : -1;
}

static uint32_t set_slot(const nmstate *s, uint64_t k) {
    uint32_t h = (uint32_t) (k ^ (k >> 32)) * 2654435761u;
    return h & (s->set_cap - 1u);
}

static int set_has(const nmstate *s, uint64_t k) {
    if (!s->set || !s->set_cap) return 0;
    uint32_t i = set_slot(s, k);
    for (uint32_t step = 0; step < s->set_cap; step++) {
        uint64_t v = s->set[i];
        if (v == 0) return 0;
        if (v == k) return 1;
        i = (i + 1u) & (s->set_cap - 1u);
    }
    return 0;
}

static int set_grow(nmstate *s) {
    uint32_t old_cap = s->set_cap;
    uint64_t *old = s->set;
    uint32_t cap = old_cap ? old_cap * 2u : 64u;
    s->set = (uint64_t *) calloc(cap, 8);
    if (!s->set) {
        s->set = old;
        return -1;
    }
    s->set_cap = cap;
    for (uint32_t i = 0; i < old_cap; i++) {
        uint64_t k = old[i];
        if (k == 0) continue;
        uint32_t j = set_slot(s, k);
        while (s->set[j]) j = (j + 1u) & (cap - 1u);
        s->set[j] = k;
    }
    free(old);
    return 0;
}

static int set_add(nmstate *s, uint64_t k) {
    if (k == 0) return 0;
    if (!s->set_cap && set_init(s, MAX_N) != 0) return -1;
    if ((s->played_count + 1u) * 4u > s->set_cap * 3u && set_grow(s) != 0) return -1;
    uint32_t i = set_slot(s, k);
    for (uint32_t step = 0; step < s->set_cap; step++) {
        if (s->set[i] == 0) {
            s->set[i] = k;
            s->played_count++;
            return 0;
        }
        if (s->set[i] == k) return 0;
        i = (i + 1u) & (s->set_cap - 1u);
    }
    return -1;
}

/** Removes one key by rebuilding the probe table, so no cluster can be left dangling. */
static void set_del(nmstate *s, uint64_t k) {
    if (!s->set || !s->set_cap) return;
    if (!set_has(s, k)) return;
    uint32_t cap = s->set_cap;
    uint64_t *fresh = (uint64_t *) calloc(cap, 8);
    if (!fresh) return;
    uint32_t count = 0;
    for (uint32_t i = 0; i < cap; i++) {
        uint64_t v = s->set[i];
        if (v == 0 || v == k) continue;
        uint32_t j = (uint32_t) (v ^ (v >> 32)) * 2654435761u & (cap - 1u);
        while (fresh[j]) j = (j + 1u) & (cap - 1u);
        fresh[j] = v;
        count++;
    }
    free(s->set);
    s->set = fresh;
    s->played_count = count;
}
static void set_clear(nmstate *s) {
    if (s->set) memset(s->set, 0, (size_t) s->set_cap * 8);
    s->played_count = 0;
}

/* ------------------------------------------------------------------ lifecycle */

static void free_fields(nmstate *s) {
    free(s->scope);
    free(s->keys);
    free(s->history);
    free(s->fwd);
    free(s->set);
    for (uint32_t i = 0; i < s->past_len; i++) free(s->past_keys[i]);
    free(s->past_keys);
    free(s->past_round);
    free(s->past_count);
    s->scope = NULL;
    s->keys = NULL;
    s->history = NULL;
    s->fwd = NULL;
    s->set = NULL;
    s->set_cap = 0;
    s->past_keys = NULL;
    s->past_round = NULL;
    s->past_count = NULL;
    s->past_len = 0;
    s->n = 0;
    s->index = -1;
    s->round = 1;
    s->hist_len = 0;
    s->fwd_len = 0;
    s->played_count = 0;
}

/* ------------------------------------------------------------------ io */

static void put_u16(uint8_t **p, uint16_t v) { memcpy(*p, &v, 2); *p += 2; }
static void put_u32(uint8_t **p, uint32_t v) { memcpy(*p, &v, 4); *p += 4; }
static void put_u64(uint8_t **p, uint64_t v) { memcpy(*p, &v, 8); *p += 8; }

static int get_u16(const uint8_t **p, const uint8_t *end, uint16_t *v) {
    if (*p + 2 > end) return 0;
    memcpy(v, *p, 2);
    *p += 2;
    return 1;
}

static int get_u32(const uint8_t **p, const uint8_t *end, uint32_t *v) {
    if (*p + 4 > end) return 0;
    memcpy(v, *p, 4);
    *p += 4;
    return 1;
}

static int get_u64(const uint8_t **p, const uint8_t *end, uint64_t *v) {
    if (*p + 8 > end) return 0;
    memcpy(v, *p, 8);
    *p += 8;
    return 1;
}

static int save(nmstate *s) {
    if (!s->path[0] || s->n == 0) return 0;
    size_t scope_len = s->scope ? strlen(s->scope) : 0;
    size_t total = 4 + 2 + 2 + scope_len + 4 + (size_t) s->n * 8 + 4 + 4 + 4
                   + (size_t) s->played_count * 8 + 4 + (size_t) s->hist_len * 8
                   + 4 + (size_t) s->fwd_len * 8 + 1 + 4 + 1;
    for (uint32_t i = 0; i < s->past_len; i++) total += 8 + (size_t) s->past_count[i] * 8;
    if (total > MAX_FILE) {
        LOGI("state too big to persist (%u entries)", s->n);
        return -1;
    }
    uint8_t *buf = (uint8_t *) malloc(total);
    if (!buf) return -1;
    uint8_t *p = buf;
    put_u32(&p, MAGIC);
    put_u16(&p, VERSION);
    put_u16(&p, (uint16_t) scope_len);
    if (scope_len) memcpy(p, s->scope, scope_len);
    p += scope_len;
    put_u32(&p, s->n);
    for (uint32_t i = 0; i < s->n; i++) put_u64(&p, s->keys[i]);
    put_u32(&p, (uint32_t) s->index);
    put_u32(&p, s->round);
    put_u32(&p, s->played_count);
    for (uint32_t i = 0; i < s->set_cap && s->played_count; i++) {
        if (s->set[i]) put_u64(&p, s->set[i]);
    }
    put_u32(&p, s->hist_len);
    for (uint32_t i = 0; i < s->hist_len; i++) put_u64(&p, s->history[i]);
    put_u32(&p, s->fwd_len);
    for (uint32_t i = 0; i < s->fwd_len; i++) put_u64(&p, s->fwd[i]);
    *p++ = (uint8_t) s->past_len;
    for (uint32_t i = 0; i < s->past_len; i++) {
        put_u32(&p, s->past_round[i]);
        put_u32(&p, s->past_count[i]);
        for (uint32_t j = 0; j < s->past_count[i]; j++) put_u64(&p, s->past_keys[i][j]);
    }
    put_u32(&p, END_MARK);

    char tmp[1100];
    snprintf(tmp, sizeof(tmp), "%s.tmp", s->path);
    int fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) {
        free(buf);
        return -1;
    }
    size_t off = 0;
    while (off < total) {
        ssize_t w = write(fd, buf + off, total - off);
        if (w <= 0) {
            close(fd);
            unlink(tmp);
            free(buf);
            return -1;
        }
        off += (size_t) w;
    }
    fsync(fd);
    close(fd);
    free(buf);
    if (rename(tmp, s->path) != 0) {
        unlink(tmp);
        return -1;
    }
    return 0;
}

/** Parses the file into a fresh state; any inconsistency returns -1 and leaves it empty. */
static int load(nmstate *s) {
    int fd = open(s->path, O_RDONLY);
    if (fd < 0) return -1;
    uint8_t *buf = (uint8_t *) malloc(MAX_FILE);
    if (!buf) {
        close(fd);
        return -1;
    }
    ssize_t len = read(fd, buf, MAX_FILE);
    close(fd);
    if (len <= 0) {
        free(buf);
        return -1;
    }
    const uint8_t *p = buf;
    const uint8_t *end = buf + len;
    uint32_t magic, n, index_u, round, played_len, hist_len, fwd_len, end_mark;
    uint16_t ver, scope_len;
    char *scope = NULL;
    uint64_t *keys = NULL, *history = NULL, *fwd = NULL, *played_keys = NULL;
    uint32_t *past_round = NULL, *past_count = NULL;
    uint64_t **past_keys = NULL;
    uint32_t past_len = 0;

    if (!get_u32(&p, end, &magic) || magic != MAGIC) goto bad;
    if (!get_u16(&p, end, &ver) || ver != VERSION) goto bad;
    if (!get_u16(&p, end, &scope_len) || p + scope_len > end) goto bad;
    scope = (char *) malloc(scope_len + 1);
    if (!scope) goto bad;
    memcpy(scope, p, scope_len);
    scope[scope_len] = 0;
    p += scope_len;
    if (!get_u32(&p, end, &n) || n > MAX_N) goto bad;
    if (p + (size_t) n * 8 > end) goto bad;
    keys = (uint64_t *) malloc((size_t) (n ? n : 1) * 8);
    if (!keys) goto bad;
    for (uint32_t i = 0; i < n; i++) get_u64(&p, end, &keys[i]);
    if (!get_u32(&p, end, &index_u) || !get_u32(&p, end, &round)) goto bad;
    if (!get_u32(&p, end, &played_len) || played_len > n) goto bad;
    if (p + (size_t) played_len * 8 > end) goto bad;

    played_keys = (uint64_t *) malloc((size_t) (played_len ? played_len : 1) * 8);
    if (!played_keys) goto bad;
    for (uint32_t i = 0; i < played_len; i++) get_u64(&p, end, &played_keys[i]);
    if (!get_u32(&p, end, &hist_len) || hist_len > MAX_HIST) goto bad;
    if (p + (size_t) hist_len * 8 > end) goto bad;
    history = (uint64_t *) malloc((size_t) MAX_HIST * 8);
    if (!history) goto bad;
    for (uint32_t i = 0; i < hist_len; i++) get_u64(&p, end, &history[i]);
    if (!get_u32(&p, end, &fwd_len) || fwd_len > MAX_FWD) goto bad;
    if (p + (size_t) fwd_len * 8 > end) goto bad;
    fwd = (uint64_t *) malloc((size_t) MAX_FWD * 8);
    if (!fwd) goto bad;
    for (uint32_t i = 0; i < fwd_len; i++) get_u64(&p, end, &fwd[i]);
    if (p >= end) goto bad;
    past_len = *p++;
    if (past_len > MAX_PAST) goto bad;
    if (past_len) {
        past_round = (uint32_t *) calloc(past_len, 4);
        past_count = (uint32_t *) calloc(past_len, 4);
        past_keys = (uint64_t **) calloc(past_len, sizeof(uint64_t *));
        if (!past_round || !past_count || !past_keys) goto bad;
        for (uint32_t i = 0; i < past_len; i++) {
            if (!get_u32(&p, end, &past_round[i]) || !get_u32(&p, end, &past_count[i])) goto bad;
            if (past_count[i] > MAX_N || p + (size_t) past_count[i] * 8 > end) goto bad;
            past_keys[i] = (uint64_t *) malloc((size_t) (past_count[i] ? past_count[i] : 1) * 8);
            if (!past_keys[i]) goto bad;
            for (uint32_t j = 0; j < past_count[i]; j++) get_u64(&p, end, &past_keys[i][j]);
        }
    }
    if (!get_u32(&p, end, &end_mark) || end_mark != END_MARK) goto bad;

    free_fields(s);
    if (set_init(s, n ? n : 16) != 0) goto bad;
    for (uint32_t i = 0; i < played_len; i++) set_add(s, played_keys[i]);
    free(played_keys);
    played_keys = NULL;
    s->scope = scope;
    s->n = n;
    s->keys = keys;
    s->index = (int32_t) index_u;
    s->round = round ? round : 1;
    s->history = history;
    s->hist_len = hist_len;
    s->fwd = fwd;
    s->fwd_len = fwd_len;
    s->past_round = past_round;
    s->past_count = past_count;
    s->past_keys = past_keys;
    s->past_len = past_len;
    free(buf);
    return 0;

bad:
    LOGI("state file rejected, starting a clean cycle");
    free(played_keys);
    free(scope);
    free(keys);
    free(history);
    free(fwd);
    if (past_keys) {
        for (uint32_t i = 0; i < past_len; i++) free(past_keys[i]);
        free(past_keys);
    }
    free(past_round);
    free(past_count);
    free(buf);
    return -1;
}

/* ------------------------------------------------------------------ cycle logic */

static int find_key(const nmstate *s, uint64_t k) {
    for (uint32_t i = 0; i < s->n; i++) if (s->keys[i] == k) return (int) i;
    return -1;
}

static int kth_unplayed(const nmstate *s, uint32_t k) {
    for (uint32_t i = 0; i < s->n; i++) {
        if (!set_has(s, s->keys[i])) {
            if (k == 0) return (int) i;
            k--;
        }
    }
    return -1;
}

static int next_unplayed_after(const nmstate *s, uint32_t from) {
    for (uint32_t step = 0; step < s->n; step++) {
        uint32_t i = (from + step) % s->n;
        if (!set_has(s, s->keys[i])) return (int) i;
    }
    return -1;
}

static void push_hist(nmstate *s, uint64_t k) {
    if (!s->history) return;
    if (s->hist_len && s->history[s->hist_len - 1] == k) return;
    if (s->hist_len == MAX_HIST) {
        memmove(s->history, s->history + 1, (MAX_HIST - 1) * 8);
        s->hist_len--;
    }
    s->history[s->hist_len++] = k;
}

static void push_fwd(nmstate *s, uint64_t k) {
    if (!s->fwd || k == 0) return;
    if (s->fwd_len && s->fwd[s->fwd_len - 1] == k) return;
    if (s->fwd_len == MAX_FWD) {
        memmove(s->fwd, s->fwd + 1, (MAX_FWD - 1) * 8);
        s->fwd_len--;
    }
    s->fwd[s->fwd_len++] = k;
}

static void archive_round(nmstate *s) {
    if (s->n > PAST_MAX_N) return; /* big queues keep only the live cycle */
    uint32_t count = s->played_count;
    uint64_t *keys = (uint64_t *) malloc((size_t) (count ? count : 1) * 8);
    if (!keys) return;
    uint32_t w = 0;
    for (uint32_t i = 0; i < s->set_cap && w < count; i++) {
        if (s->set[i]) keys[w++] = s->set[i];
    }
    uint32_t len = w;
    if (s->past_len == MAX_PAST) {
        free(s->past_keys[0]);
        for (uint32_t i = 1; i < MAX_PAST; i++) {
            s->past_keys[i - 1] = s->past_keys[i];
            s->past_round[i - 1] = s->past_round[i];
            s->past_count[i - 1] = s->past_count[i];
        }
        s->past_len--;
    }
    s->past_keys = (uint64_t **) realloc(s->past_keys, sizeof(uint64_t *) * (s->past_len + 1));
    s->past_round = (uint32_t *) realloc(s->past_round, 4 * (s->past_len + 1));
    s->past_count = (uint32_t *) realloc(s->past_count, 4 * (s->past_len + 1));
    if (!s->past_keys || !s->past_round || !s->past_count) {
        free(keys);
        return;
    }
    s->past_keys[s->past_len] = keys;
    s->past_round[s->past_len] = s->round;
    s->past_count[s->past_len] = len;
    s->past_len++;
}

/* ------------------------------------------------------------------ core API */

static nmstate *core_create(const char *path) {
    nmstate *s = (nmstate *) calloc(1, sizeof(nmstate));
    if (!s) return NULL;
    if (path) snprintf(s->path, sizeof(s->path), "%s", path);
    s->index = -1;
    s->round = 1;
    s->rng = ((uint32_t) time(NULL) ^ ((uint32_t) getpid() << 16)) | 1u;
    s->history = (uint64_t *) calloc(MAX_HIST, 8);
    s->fwd = (uint64_t *) calloc(MAX_FWD, 8);
    if (!s->history || !s->fwd) {
        free(s->history);
        free(s->fwd);
        free(s);
        return NULL;
    }
    load(s);
    return s;
}

/** Takes ownership of {@code keys} (malloc'd) so the queue order is never copied twice. */
static void core_bind(nmstate *s, const char *scope, uint64_t *keys, uint32_t n, int index) {
    if (!s || n > MAX_N) {
        free(keys);
        return;
    }
    const char *want = scope ? scope : "";
    int same = s->n == n && strcmp(want, s->scope ? s->scope : "") == 0;
    if (!same) {
        /* A different playlist (or a different size) starts a new cycle. */
        free(s->scope);
        s->scope = strdup(want);
        set_clear(s);
        s->round = 1;
        s->hist_len = 0;
        s->fwd_len = 0;
    }
    free(s->keys);
    s->keys = keys;
    s->n = n;
    if (!s->set_cap && set_init(s, n ? n : 16) != 0) return;
    s->index = index;
    save(s);
}

static void core_reindex(nmstate *s, uint64_t *keys, uint32_t n, int index) {
    if (!s || n > MAX_N) {
        free(keys);
        return;
    }
    /* Played keys are keyed by song, so a rescan keeps the cycle intact; songs that
     * vanished from the library drop out of the played set instead of inflating it. */
    uint64_t *played = NULL;
    uint32_t played_n = 0;
    if (s->played_count) played = (uint64_t *) malloc(sizeof(uint64_t) * s->played_count);
    for (uint32_t i = 0; s->set_cap && i < s->set_cap && played; i++) {
        if (s->set[i]) played[played_n++] = s->set[i];
    }
    free(s->keys);
    s->keys = keys;
    s->n = n;
    s->index = index;
    if (!s->set_cap && set_init(s, n ? n : 16) != 0) {
        free(played);
        return;
    }
    if (played) {
        set_clear(s);
        for (uint32_t i = 0; i < played_n; i++) {
            if (find_key(s, played[i]) >= 0) set_add(s, played[i]);
        }
        free(played);
    }
    save(s);
}

/** Next unplayed position; -1 untracked, -2 cycle complete (call core_start_round). */
static int core_next(nmstate *s, int current) {
    if (!s || s->n == 0) return -1;
    if (s->n == 1) return 0;
    uint32_t unplayed = s->n - s->played_count;
    if (unplayed == 0) return -2;
    uint32_t k = next_rand(s) % unplayed;
    int idx = kth_unplayed(s, k);
    if (idx < 0) return -2;
    if (idx != current) return idx;
    int alt = next_unplayed_after(s, (uint32_t) ((current + 1) % (int) s->n));
    return (alt >= 0 && alt != current) ? alt : idx;
}

static int core_start_round(nmstate *s, int current) {
    if (!s || s->n == 0) return -1;
    archive_round(s);
    s->round++;
    set_clear(s);
    if (s->n == 1) {
        set_add(s, s->keys[0]);
        s->index = 0;
        save(s);
        return 0;
    }
    int pick = (int) (next_rand(s) % s->n);
    if (pick == current) pick = (int) ((pick + 1) % s->n);
    set_add(s, s->keys[pick]);
    s->index = pick;
    save(s);
    return pick;
}

/**
 * Previous track: walk the history backwards (skipping missing/duplicate entries) and push the
 * track we leave onto the forward stack. With no usable history the queue slot before the
 * current one is used, still pushing the old track so next() can return to it.
 */
static int core_prev(nmstate *s, int in_cycle) {
    if (!s || s->n == 0) return -1;
    if (s->n == 1) {
        s->index = 0;
        return 0;
    }
    int cur_idx = s->index;
    int cur_valid = cur_idx >= 0 && (uint32_t) cur_idx < s->n;
    uint64_t cur_key = cur_valid ? s->keys[cur_idx] : 0;
    if (s->hist_len > 0 && (!cur_key || s->history[s->hist_len - 1] == cur_key)) {
        if (!cur_key) cur_key = s->history[s->hist_len - 1];
        s->hist_len--;
        if (!cur_valid) cur_valid = 1;
    }
    int target = -1;
    uint64_t target_key = 0;
    while (s->hist_len > 0) {
        uint64_t k = s->history[s->hist_len - 1];
        int idx = find_key(s, k);
        if (idx < 0 || (cur_valid && idx == cur_idx) || (cur_key && k == cur_key)) {
            s->hist_len--;
            continue;
        }
        s->hist_len--;
        target = idx;
        target_key = k;
        break;
    }
    if (target >= 0) {
        s->history[s->hist_len++] = target_key;
        if (cur_key) push_fwd(s, cur_key);
        if (in_cycle) set_add(s, target_key);
        s->index = target;
        return target;
    }
    int base = cur_valid ? cur_idx : (int) (s->n - 1);
    int fb = base <= 0 ? (int) (s->n - 1) : base - 1;
    if (fb < 0) fb = 0;
    if (cur_valid && fb == cur_idx) return -1;
    uint64_t fb_key = s->keys[fb];
    if (cur_key) push_fwd(s, cur_key);
    if (in_cycle) set_add(s, fb_key);
    if (s->hist_len == 0 || s->history[s->hist_len - 1] != fb_key) push_hist(s, fb_key);
    s->index = fb;
    return fb;
}

/**
 * Forward track: consume the stack filled by prev(). Returns -1 when there is nothing ahead,
 * in which case the caller should shuffle a fresh track. A freshly shuffled track clears the
 * forward stack in core_mark(), so stale branches are never replayed.
 */
static int core_forward(nmstate *s, int in_cycle) {
    if (!s || s->n == 0) return -1;
    int cur_idx = s->index;
    int cur_valid = cur_idx >= 0 && (uint32_t) cur_idx < s->n;
    uint64_t cur_key = cur_valid ? s->keys[cur_idx] : 0;
    while (s->fwd_len > 0) {
        uint64_t k = s->fwd[--s->fwd_len];
        int idx = find_key(s, k);
        if (idx < 0 || (cur_valid && idx == cur_idx) || (cur_key && k == cur_key)) continue;
        if (cur_key && (s->hist_len == 0 || s->history[s->hist_len - 1] != cur_key)) {
            push_hist(s, cur_key);
        }
        if (s->hist_len == 0 || s->history[s->hist_len - 1] != k) push_hist(s, k);
        if (in_cycle) set_add(s, k);
        s->index = idx;
        return idx;
    }
    return -1;
}

static void core_mark(nmstate *s, int i, int in_cycle) {
    if (!s || i < 0 || (uint32_t) i >= s->n) return;
    uint64_t k = s->keys[i];
    if (in_cycle && set_add(s, k) != 0) LOGI("played set overflow");
    /* The history tail is the current track. A fresh start appends the new one and drops the
     * forward branch; restarting the same track keeps the forward stack intact. */
    if (s->hist_len == 0 || s->history[s->hist_len - 1] != k) {
        push_hist(s, k);
        s->fwd_len = 0;
    }
    s->index = i;
}

/**
 * Records the currently displayed track without treating it as a brand-new play through the
 * shuffle path. Used for the paused first track on launch and for queue refreshes:
 *   - it joins the navigation history (tail = current) the first time, so prev() after next()
 *     returns to the track the home screen opened with;
 *   - a history extension invalidates the forward branch;
 *   - while shuffle is active it is added to the played set so the cycle cannot repeat it.
 * Subsequent refreshes find the tail already equal and only bump index/save, preserving forward.
 */
static void core_set_index(nmstate *s, int i, int in_cycle) {
    if (!s || i < -1 || (uint32_t) i >= s->n) return;
    s->index = i;
    if (i >= 0) {
        uint64_t k = s->keys[i];
        if (s->hist_len == 0 || s->history[s->hist_len - 1] != k) {
            push_hist(s, k);
            s->fwd_len = 0;
        }
        if (in_cycle && set_add(s, k) != 0) LOGI("played set overflow");
    }
    save(s);
}

static void core_forget(nmstate *s, uint64_t key) {
    if (!s) return;
    set_del(s, key);
    uint32_t w = 0;
    for (uint32_t i = 0; i < s->hist_len; i++) {
        if (s->history[i] != key) s->history[w++] = s->history[i];
    }
    s->hist_len = w;
    w = 0;
    for (uint32_t i = 0; i < s->fwd_len; i++) {
        if (s->fwd[i] != key) s->fwd[w++] = s->fwd[i];
    }
    s->fwd_len = w;
}

static int core_index(const nmstate *s) { return s ? s->index : -1; }

static int core_played_count(const nmstate *s) { return s ? (int) s->played_count : 0; }

static void core_clear(nmstate *s) {
    if (!s) return;
    free_fields(s);
    save(s);
}

static void core_close(nmstate *s) {
    if (!s) return;
    free_fields(s);
    free(s);
}

#ifndef NMSTATE_HOST_TEST

/* ------------------------------------------------------------------ JNI */

static nmstate *handle(jlong h) { return (nmstate *) (intptr_t) h; }

JNIEXPORT jlong JNICALL
Java_chenxi_netmusic_app_NativeState_create(JNIEnv *env, jclass cls, jstring path) {
    (void) cls;
    if (!path) return 0;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return 0;
    nmstate *s = core_create(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (jlong) (intptr_t) s;
}

static uint64_t *keys_from_java(JNIEnv *env, jlongArray keys, uint32_t *n_out) {
    jsize n = keys ? (*env)->GetArrayLength(env, keys) : 0;
    *n_out = 0;
    if (n <= 0 || n > (jsize) MAX_N) return NULL;
    jlong *src = (*env)->GetLongArrayElements(env, keys, NULL);
    if (!src) return NULL;
    uint64_t *buf = (uint64_t *) malloc((size_t) n * 8);
    if (buf) {
        for (jsize i = 0; i < n; i++) buf[i] = (uint64_t) src[i];
        *n_out = (uint32_t) n;
    }
    (*env)->ReleaseLongArrayElements(env, keys, src, JNI_ABORT);
    return buf;
}

JNIEXPORT void JNICALL
Java_chenxi_netmusic_app_NativeState_bind(JNIEnv *env, jclass cls, jlong h, jstring scope,
                                          jlongArray keys, jint index) {
    (void) cls;
    nmstate *s = handle(h);
    uint32_t n;
    uint64_t *buf = keys_from_java(env, keys, &n);
    const char *sc = scope ? (*env)->GetStringUTFChars(env, scope, NULL) : NULL;
    core_bind(s, sc, buf, n, index);
    if (sc) (*env)->ReleaseStringUTFChars(env, scope, sc);
}

JNIEXPORT void JNICALL
Java_chenxi_netmusic_app_NativeState_reindex(JNIEnv *env, jclass cls, jlong h, jlongArray keys,
                                             jint index) {
    (void) cls;
    uint32_t n;
    uint64_t *buf = keys_from_java(env, keys, &n);
    if (!buf && n == 0) return;
    core_reindex(handle(h), buf, n, index);
}

JNIEXPORT jint JNICALL
Java_chenxi_netmusic_app_NativeState_next(JNIEnv *env, jclass cls, jlong h, jint current) {
    (void) env;
    (void) cls;
    return core_next(handle(h), current);
}

JNIEXPORT jint JNICALL
Java_chenxi_netmusic_app_NativeState_startRound(JNIEnv *env, jclass cls, jlong h, jint current) {
    (void) env;
    (void) cls;
    return core_start_round(handle(h), current);
}

JNIEXPORT jint JNICALL
Java_chenxi_netmusic_app_NativeState_prev(JNIEnv *env, jclass cls, jlong h,
                                           jboolean in_cycle) {
    (void) env;
    (void) cls;
    return core_prev(handle(h), in_cycle ? 1 : 0);
}

JNIEXPORT jint JNICALL
Java_chenxi_netmusic_app_NativeState_forward(JNIEnv *env, jclass cls, jlong h,
                                              jboolean in_cycle) {
    (void) env;
    (void) cls;
    return core_forward(handle(h), in_cycle ? 1 : 0);
}

JNIEXPORT jlongArray JNICALL
Java_chenxi_netmusic_app_NativeState_keys(JNIEnv *env, jclass cls, jlong h) {
    (void) cls;
    nmstate *s = handle(h);
    if (!s) return NULL;
    jlongArray a = (*env)->NewLongArray(env, (jsize) s->n);
    if (!a) return NULL;
    if (s->n) {
        jlong stack[64];
        jlong *v = s->n <= 64 ? stack : (jlong *) malloc(sizeof(jlong) * s->n);
        if (!v) return a;
        for (uint32_t i = 0; i < s->n; i++) v[i] = (jlong) s->keys[i];
        (*env)->SetLongArrayRegion(env, a, 0, (jsize) s->n, v);
        if (v != stack) free(v);
    }
    return a;
}

JNIEXPORT jstring JNICALL
Java_chenxi_netmusic_app_NativeState_scope(JNIEnv *env, jclass cls, jlong h) {
    (void) cls;
    nmstate *s = handle(h);
    return (*env)->NewStringUTF(env, s && s->scope ? s->scope : "");
}

JNIEXPORT void JNICALL
Java_chenxi_netmusic_app_NativeState_mark(JNIEnv *env, jclass cls, jlong h, jint i,
                                          jboolean in_cycle) {
    (void) env;
    (void) cls;
    core_mark(handle(h), i, in_cycle ? 1 : 0);
}

JNIEXPORT void JNICALL
Java_chenxi_netmusic_app_NativeState_setIndex(JNIEnv *env, jclass cls, jlong h, jint i,
                                               jboolean in_cycle) {
    (void) env;
    (void) cls;
    core_set_index(handle(h), i, in_cycle ? 1 : 0);
}

JNIEXPORT void JNICALL
Java_chenxi_netmusic_app_NativeState_forget(JNIEnv *env, jclass cls, jlong h, jlong key) {
    (void) env;
    (void) cls;
    core_forget(handle(h), (uint64_t) key);
}

JNIEXPORT jint JNICALL
Java_chenxi_netmusic_app_NativeState_index(JNIEnv *env, jclass cls, jlong h) {
    (void) env;
    (void) cls;
    return core_index(handle(h));
}

JNIEXPORT jint JNICALL
Java_chenxi_netmusic_app_NativeState_playedCount(JNIEnv *env, jclass cls, jlong h) {
    (void) env;
    (void) cls;
    return core_played_count(handle(h));
}

JNIEXPORT void JNICALL
Java_chenxi_netmusic_app_NativeState_save(JNIEnv *env, jclass cls, jlong h) {
    (void) env;
    (void) cls;
    nmstate *s = handle(h);
    if (s) save(s);
}

JNIEXPORT void JNICALL
Java_chenxi_netmusic_app_NativeState_clear(JNIEnv *env, jclass cls, jlong h) {
    (void) env;
    (void) cls;
    core_clear(handle(h));
}

JNIEXPORT void JNICALL
Java_chenxi_netmusic_app_NativeState_close(JNIEnv *env, jclass cls, jlong h) {
    (void) env;
    (void) cls;
    core_close(handle(h));
}

#endif /* NMSTATE_HOST_TEST */