/* Compile and link against raven-ffi-c. Pass an absolute scratch folder
 * when testing the SQLite build. This program uses no JVM or wire codecs. */
#include "raven_core.h"
#include <assert.h>
#include <string.h>

static RavenText text(const char *s) {
    return (RavenText){(const uint8_t *)s, strlen(s)};
}

static void queues(void) {
    RavenAdmission a, b;
    RavenWakeup wake;
    assert(raven_schedule_enter(0, 1, NULL) == RAVEN_INVALID_ARG);
    assert(raven_schedule_enter(0, 1, &a) == RAVEN_OK && a.admitted);
    assert(raven_schedule_enter(a.queue, 1, &b) == RAVEN_OK && !b.admitted);
    assert(raven_schedule_leave(a.queue, a.ticket, &wake) == RAVEN_OK);
    assert(!wake.idle && wake.ticket == b.ticket);
    assert(raven_schedule_leave(b.queue, b.ticket, &wake) == RAVEN_OK && wake.idle);
    assert(raven_schedule_leave(b.queue, b.ticket, &wake) == RAVEN_EMPTY);

    RavenFileTicket first, second, low, high;
    int64_t next;
    assert(raven_schedule_reserve_file(0, 1, &first) == RAVEN_OK && first.admitted);
    assert(raven_schedule_reserve_file(0, 2, &second) == RAVEN_OK && second.admitted);
    assert(raven_schedule_reserve_file(0, 3, &low) == RAVEN_OK && !low.admitted);
    assert(raven_schedule_reserve_file(1, 4, &high) == RAVEN_OK && !high.admitted);
    assert(raven_schedule_return_file(first.ticket, &next) == RAVEN_OK && next == high.ticket);
    assert(raven_schedule_return_file(low.ticket, &next) == RAVEN_OK && !next);
    assert(raven_schedule_return_file(second.ticket, &next) == RAVEN_OK && !next);
    assert(raven_schedule_return_file(high.ticket, &next) == RAVEN_OK && !next);

    uint8_t ready;
    assert(raven_schedule_acquire_file(1, &first) == RAVEN_OK);
    assert(raven_schedule_file_ready(first.ticket, &ready) == RAVEN_OK && ready);
    assert(raven_schedule_release_file(first.ticket, &ready) == RAVEN_OK && ready);
}

static void paging(void) {
    RavenEpochs epochs = {3, 12, 40};
    RavenScopedWindow window;
    RavenPageStep step;
    RavenOptionalInt same = {1, 1};
    uint8_t flag;
    assert(raven_schedule_begin_scoped(epochs, 0, same, 3, text("A"), &window) == RAVEN_OK);
    assert(window.requested == 1);
    int32_t id = window.handle;
    /* A rejected ABI argument must not consume the request. */
    assert(raven_schedule_accept_scoped(id, epochs, 1, window.ticket, same, 2, 1,
                                         text("B"), 0, &step) == RAVEN_INVALID_ARG);
    assert(raven_schedule_accept_scoped(id, epochs, 1, window.ticket, same, 1, 1,
                                         text("\xff"), 0, &step) == RAVEN_INVALID_ARG);
    assert(raven_schedule_accept_scoped(id, epochs, 1, window.ticket, same, 1, 1,
                                         text("B"), 0, &step) == RAVEN_OK);
    assert(step.accepted && step.continuing && step.page == 1 && step.cursor_retained);
    int32_t next = step.ticket;
    assert(raven_schedule_accept_scoped(id, epochs, 1, window.ticket, same, 1, 1,
                                         text("C"), 0, &step) == RAVEN_OK && !step.accepted);
    assert(raven_schedule_accept_scoped(id, epochs, 1, next, same, 1, 1,
                                         text("A"), 0, &step) == RAVEN_OK);
    assert(step.accepted && !step.more && !step.continuing);
    assert(raven_schedule_close(id, &flag) == RAVEN_OK && flag);
    assert(raven_schedule_begin_scoped(epochs, 0, same, 1, text(""), &window) == RAVEN_OK);
    ++epochs.route;
    assert(raven_schedule_accept_scoped(window.handle, epochs, 1, window.ticket, same,
                                         1, 1, text("B"), 0, &step) == RAVEN_OK && !step.accepted);
    assert(raven_schedule_close(window.handle, &flag) == RAVEN_OK && flag);
    RavenOptionalLong due = {1, 100};
    assert(raven_schedule_subscription(1, 0, 0, 99, due, text(""), &flag) == RAVEN_OK && flag);
    assert(raven_schedule_subscription(1, 0, 1, 99, due, text(""), &flag) == RAVEN_OK && !flag);
}

#ifdef RAVEN_SQLITE
static void files(const char *folder) {
    int64_t job;
    RavenFileStep step;
    RavenOptionalLong unknown = {0, 0};
    assert(raven_schedule_start_file(text("fixture"), text("AUDIO"), 1, text(folder),
                                     text("PRIVATE"), 1, unknown, &job) == RAVEN_OK && job);
    RavenFileUnit unit = {text("../bad"), -1};
    RavenFileUnits units = {&unit, 1};
    assert(raven_schedule_probe_file(job, 1, units, &step) == RAVEN_EMPTY);
    unit.name = text("absent-fixture.mp3");
    assert(raven_schedule_probe_file(job, 1, units, &step) == RAVEN_OK);
    assert(step.action == 0 && step.done == 0);
    uint8_t saved;
    assert(raven_schedule_save_file(job, -1, 2, &saved) == RAVEN_EMPTY);
    assert(raven_schedule_close_file(job, &saved) == RAVEN_OK && saved);
}
#endif

int main(int argc, char **argv) {
    queues();
    paging();
#ifdef RAVEN_SQLITE
    assert(argc == 2);
    files(argv[1]);
#else
    (void)argc;
    (void)argv;
#endif
    return 0;
}
