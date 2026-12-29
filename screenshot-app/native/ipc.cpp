#include "ipc.h"

#include <cerrno>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/stat.h>
#include <unistd.h>

namespace {
bool consume(int fd, std::string& pending, bool& discard, const std::function<void(const std::string&)>& onLine) {
    constexpr size_t maxLine = 1024 * 1024;
    char buffer[4096];
    // 限制单次读取量，避免 IPC 一直有数据时延误下一批触摸。
    for (int round = 0; round < 16; ++round) {
        const ssize_t count = read(fd, buffer, sizeof(buffer));
        if (count <= 0) return count < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR);
        const char* cursor = buffer;
        const char* limit = buffer + count;
        while (cursor < limit) {
            const auto* newline = static_cast<const char*>(std::memchr(cursor, '\n', limit - cursor));
            const auto* end = newline ? newline : limit;
            if (pending.size() + static_cast<size_t>(end - cursor) > maxLine) discard = true;
            if (!discard) pending.append(cursor, end - cursor);
            if (newline) {
                if (!discard) onLine(pending);
                pending.clear();
                discard = false;
            }
            cursor = newline ? newline + 1 : limit;
        }
    }
    return true;
}
}

Ipc::Ipc(std::string socketPath) : path(std::move(socketPath)) { }

Ipc::~Ipc() {
    if (peer >= 0) close(peer);
    if (server >= 0) {
        close(server);
        unlink(path.c_str());
    }
}

bool Ipc::start() {
    fcntl(STDIN_FILENO, F_SETFL, fcntl(STDIN_FILENO, F_GETFL) | O_NONBLOCK);
    // APK 在后台冻结时，已满的事件管道不能阻塞原生图层与按键循环。
    fcntl(STDOUT_FILENO, F_SETFL, fcntl(STDOUT_FILENO, F_GETFL) | O_NONBLOCK);
    if (path.empty()) return true;
    sockaddr_un address{};
    if (path.size() >= sizeof(address.sun_path)) return false;
    address.sun_family = AF_UNIX;
    std::memcpy(address.sun_path, path.c_str(), path.size() + 1);
    server = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC | SOCK_NONBLOCK, 0);
    if (server < 0) return false;
    if (bind(server, reinterpret_cast<sockaddr*>(&address), sizeof(address)) != 0) {
        close(server);
        server = -1;
        return false;
    }
    if (chmod(path.c_str(), S_IRUSR | S_IWUSR) != 0 || listen(server, 1) != 0) return false;
    return true;
}

bool Ipc::readLines(short parentEvents, short listenerEvents, short peerEvents,
                    const std::function<void(const std::string&)>& onLine) {
    if (parentOpen && parentEvents && !consume(STDIN_FILENO, parentInput, discardParentLine, onLine)) parentOpen = false;
    if (server >= 0 && peer < 0 && listenerEvents) {
        const int client = accept4(server, nullptr, nullptr, SOCK_CLOEXEC | SOCK_NONBLOCK);
        if (client >= 0) {
            ucred credentials{};
            socklen_t size = sizeof(credentials);
            if (getsockopt(client, SOL_SOCKET, SO_PEERCRED, &credentials, &size) == 0 && credentials.uid == 0) {
                peer = client;
            } else close(client);
        }
    }
    if (peer >= 0 && peerEvents && !consume(peer, peerInput, discardPeerLine, onLine)) {
        close(peer);
        peer = -1;
        peerInput.clear();
        discardPeerLine = false;
    }
    return parentOpen;
}

bool Ipc::send(const char* event, int x, int y) {
    char line[112];
    const int size = std::snprintf(line, sizeof(line), "{\"event\":\"%s\",\"x\":%d,\"y\":%d}\n", event, x, y);
    if (size <= 0 || static_cast<size_t>(size) >= sizeof(line)) return false;
    if (peer >= 0) (void)::send(peer, line, size, MSG_NOSIGNAL);
    return write(STDOUT_FILENO, line, size) == size;
}
