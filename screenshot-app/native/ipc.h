#pragma once

#include <functional>
#include <string>

class Ipc {
public:
    explicit Ipc(std::string socketPath);
    ~Ipc();
    bool start();
    int parentDescriptor() const { return parentOpen ? 0 : -1; }
    int listenerDescriptor() const { return peer < 0 ? server : -1; }
    int peerDescriptor() const { return peer; }
    bool readLines(short parentEvents, short listenerEvents, short peerEvents,
                   const std::function<void(const std::string&)>& onLine);
    bool send(const char* event, int x = 0, int y = 0);

private:
    std::string path;
    std::string parentInput;
    std::string peerInput;
    int server = -1;
    int peer = -1;
    bool parentOpen = true;
    bool discardParentLine = false;
    bool discardPeerLine = false;
};


