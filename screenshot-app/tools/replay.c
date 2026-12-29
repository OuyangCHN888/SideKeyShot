#include <fcntl.h>
#include <linux/input.h>
#include <stdio.h>
#include <time.h>
#include <unistd.h>

static int emit(int fd, const struct input_event* packet, size_t count) {
    return write(fd, packet, sizeof(*packet) * count) == (ssize_t)(sizeof(*packet) * count);
}

int main(void) {
    int fd = open("/dev/input/event6", O_WRONLY | O_CLOEXEC);
    if (fd < 0) return 1;
    // Ace 6 竖屏 EV_ABS 坐标以像素的 1/16 为单位。
    const struct input_event down[] = {
        {.type = EV_ABS, .code = ABS_MT_SLOT, .value = 0},
        {.type = EV_ABS, .code = ABS_MT_TRACKING_ID, .value = 41001},
        {.type = EV_ABS, .code = ABS_MT_POSITION_X, .value = 170 * 16},
        {.type = EV_ABS, .code = ABS_MT_POSITION_Y, .value = 1800 * 16},
        {.type = EV_SYN, .code = SYN_REPORT}
    };
    if (!emit(fd, down, 5)) return 2;

    struct timespec deadline;
    clock_gettime(CLOCK_MONOTONIC, &deadline);
    for (int i = 1; i <= 220; ++i) {
        const int distance = i <= 110 ? i : 220 - i;
        deadline.tv_nsec += 7500000;
        if (deadline.tv_nsec >= 1000000000) {
            ++deadline.tv_sec;
            deadline.tv_nsec -= 1000000000;
        }
        clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &deadline, NULL);
        const struct input_event motion[] = {
            {.type = EV_ABS, .code = ABS_MT_POSITION_X, .value = (170 + distance * 4) * 16},
            {.type = EV_ABS, .code = ABS_MT_POSITION_Y, .value = (1800 + distance * 2) * 16},
            {.type = EV_SYN, .code = SYN_REPORT}
        };
        if (!emit(fd, motion, 3)) return 3;
    }

    const struct input_event up[] = {
        {.type = EV_ABS, .code = ABS_MT_TRACKING_ID, .value = -1},
        {.type = EV_SYN, .code = SYN_REPORT}
    };
    if (!emit(fd, up, 2)) return 4;
    close(fd);
    puts("220 SYN_REPORT motion frames at 7.5 ms");
}