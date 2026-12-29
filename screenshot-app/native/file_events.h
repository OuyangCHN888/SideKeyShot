#pragma once

#include <string>

class FileEvents {
public:
    enum Change { Position = 1, Visibility = 2, Diagnostic = 4 };
    FileEvents(const std::string& panelDirectory, const std::string& diagnosticDirectory);
    ~FileEvents();
    int descriptor() const { return fd; }
    unsigned drain() const;

private:
    int fd = -1;
    int panel = -1;
    int diagnostics = -1;
};
