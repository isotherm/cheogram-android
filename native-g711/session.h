#pragma once
#include <atomic>
#include <deque>
#include <mutex>
#include <vector>
struct Session {
    std::atomic<int> refs{1};
    std::atomic<bool> closed{false},muted{false};
    void retain(){++refs;}
    void release(){if(--refs==0)delete this;}
    std::mutex mutex;
    std::deque<std::vector<uint8_t>> tx,rx;
    std::atomic<int> encoders{0},decoders{0},encoded{0},received{0},decoded{0},ticks{0};
    std::atomic<int> law{0};
};
