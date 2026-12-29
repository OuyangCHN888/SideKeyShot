#include "keepalive.h"

#include <fcntl.h>
#include <unistd.h>
#include <string_view>

namespace {
constexpr char kApkProcess[] = "local.sidekeyshot.standard";

std::string readProcFile(int processDir, const char* name) {
    const int fd = openat(processDir, name, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return {};
    char buffer[512];
    const ssize_t count = read(fd, buffer, sizeof(buffer));
    close(fd);
    return count > 0 ? std::string(buffer, static_cast<size_t>(count)) : std::string();
}
}

ApkKeepalive::ApkKeepalive(int pid, int uid) {
    if (pid <= 1 || uid < 10000) return;
    const std::string path = "/proc/" + std::to_string(pid);
    // 固定到 APK 的进程目录，如果原进程退出，后续不会跟随复用的 PID。
    processDir = open(path.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW);
    group = "/apps/uid_" + std::to_string(uid) + "/pid_" + std::to_string(pid);
}

ApkKeepalive::~ApkKeepalive() {
    if (processDir >= 0) close(processDir);
}

void ApkKeepalive::poll(bool urgent) {
    if (processDir < 0) return;
    const auto now = std::chrono::steady_clock::now();
    if (!urgent && now < nextCheck) return;
    nextCheck = now + std::chrono::seconds(2);

    const std::string commandLine = readProcFile(processDir, "cmdline");
    const std::string_view name(commandLine);
    if (name.substr(0, name.find('\0')) != kApkProcess) return;
    const std::string membership = "\n" + readProcFile(processDir, "cgroup");
    if (membership.find("\n0::" + group + "\n") == std::string::npos) return;

    // 只恢复本进程的专属 freezer 节点。不改父级 cgroup 或系统全局策略。
    const std::string path = "/sys/fs/cgroup" + group + "/cgroup.freeze";
    const int fd = open(path.c_str(), O_RDWR | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return;
    char frozen;
    if (read(fd, &frozen, 1) == 1 && frozen == '1' && lseek(fd, 0, SEEK_SET) == 0) {
        (void)write(fd, "0", 1);
    }
    close(fd);
}
