#include "file_events.h"

#include <cstring>
#include <sys/inotify.h>
#include <unistd.h>

FileEvents::FileEvents(const std::string& panelDirectory, const std::string& diagnosticDirectory) {
    fd = inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
    if (fd < 0) return;
    const uint32_t changes = IN_CLOSE_WRITE | IN_MOVED_TO;
    panel = inotify_add_watch(fd, panelDirectory.c_str(), changes);
    diagnostics = inotify_add_watch(fd, diagnosticDirectory.c_str(), changes);
    if (panel < 0 && diagnostics < 0) {
        close(fd);
        fd = -1;
    }
}

FileEvents::~FileEvents() {
    if (fd >= 0) close(fd);
}

unsigned FileEvents::drain() const {
    unsigned result = 0;
    alignas(inotify_event) char events[4096];
    for (ssize_t size; (size = read(fd, events, sizeof(events))) > 0;) {
        for (ssize_t offset = 0; offset < size;) {
            const auto& event = *reinterpret_cast<const inotify_event*>(events + offset);
            if (event.mask & IN_Q_OVERFLOW) result |= Position | Visibility | Diagnostic;
            if (event.len != 0 && event.wd == panel) {
                if (std::strcmp(event.name, "move.txt") == 0) result |= Position;
                else if (std::strcmp(event.name, "visible.txt") == 0) result |= Visibility;
            }
            if (event.len != 0 && event.wd == diagnostics && std::strcmp(event.name, "visible") == 0) {
                result |= Diagnostic;
            }
            offset += sizeof(inotify_event) + event.len;
        }
    }
    return result;
}
