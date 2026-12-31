/*
 * Copyright (C) 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#include "PipelineCache.h"

#include <SkData.h>
#include <SkRefCnt.h>
#include <SkString.h>
#include <android-base/unique_fd.h>
#include <errno.h>
#include <fcntl.h>
#include <log/log.h>
#include <stdio.h>
#include <sys/file.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/uio.h>
#include <unistd.h>
#include <utils/Trace.h>
#include <zlib.h>

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <mutex>
#include <string>
#include <utility>
#include <vector>

namespace {

using key_size_t = uint32_t;

// File layout: FileHeader, key size, key, data. The checksum covers everything after the header.
struct FileHeader {
    uint32_t magic;
    uint32_t checksum;
};

constexpr uint32_t kFileMagic = 0x31435050;  // "PPC1"

uint32_t computeChecksum(const SkData& key, const SkData& data) {
    const auto keySize = static_cast<key_size_t>(key.size());
    uLong crc = crc32(0L, Z_NULL, 0);
    crc = crc32(crc, reinterpret_cast<const Bytef*>(&keySize), sizeof(keySize));
    // crc32() resets to the initial value when it is passed a null buffer.
    if (key.size() > 0) {
        crc = crc32(crc, static_cast<const Bytef*>(key.data()), static_cast<uInt>(key.size()));
    }
    if (data.size() > 0) {
        crc = crc32(crc, static_cast<const Bytef*>(data.data()), static_cast<uInt>(data.size()));
    }
    return static_cast<uint32_t>(crc);
}

void releaseProc(const void* /* ptr */, void* context) {
    auto* memory = static_cast<Memory*>(context);
    release(*memory);
    delete memory;
}

struct PipelineCacheData {
    uint32_t checksum;
    key_size_t keySize;
    sk_sp<SkData> key;
    sk_sp<SkData> data;

    struct LoadResult {
        enum Outcome {
            Success,
            CouldNotAcquire,
            ZeroSize,
            BadHeader,
            NoKeySize,
            NoKey,
        };
        Outcome outcome;
        AcquireResult acquireResult;
    };

    static LoadResult load(const std::string& path, PipelineCacheData& cache) {
        Memory memory;
        auto result = acquire(path, memory);
        if (result.outcome != AcquireResult::Success) {
            return LoadResult{.outcome = LoadResult::CouldNotAcquire, .acquireResult = result};
        }

        if (memory.size == 0) {
            release(memory);
            return LoadResult{.outcome = LoadResult::ZeroSize};
        }

        FileHeader header;
        if (memory.size < sizeof(header)) {
            release(memory);
            return LoadResult{.outcome = LoadResult::BadHeader};
        }
        memcpy(&header, memory.data, sizeof(header));
        if (header.magic != kFileMagic) {
            release(memory);
            return LoadResult{.outcome = LoadResult::BadHeader};
        }
        cache.checksum = header.checksum;

        const auto* payload = static_cast<const uint8_t*>(memory.data) + sizeof(header);
        const size_t payloadSize = memory.size - sizeof(header);

        if (payloadSize < sizeof(key_size_t)) {
            release(memory);
            return LoadResult{.outcome = LoadResult::NoKeySize};
        }
        memcpy(&cache.keySize, payload, sizeof(key_size_t));

        if (payloadSize - sizeof(key_size_t) < cache.keySize) {
            release(memory);
            return LoadResult{.outcome = LoadResult::NoKey};
        }
        cache.key = SkData::MakeWithCopy(payload + sizeof(key_size_t), cache.keySize);

        // The data is not at the start of the mapping, so it needs the base address to unmap it.
        const size_t dataSize = payloadSize - sizeof(key_size_t) - cache.keySize;
        cache.data = SkData::MakeWithProc(payload + sizeof(key_size_t) + cache.keySize, dataSize,
                                          releaseProc, new Memory(memory));

        return LoadResult{.outcome = LoadResult::Success};
    }
};

void logLoadWarning(PipelineCacheData::LoadResult result, const char* message) {
    if (result.outcome == PipelineCacheData::LoadResult::CouldNotAcquire) {
        // Missing file is a normal case (cache was never written - there is no failure)
        if ((result.acquireResult.outcome == AcquireResult::OpenFailed) &&
            (result.acquireResult.errnoValue == ENOENT)) {
            return;
        }

        ALOGW("%s; acquire outcome=%d, errnoValue=%d", message, result.acquireResult.outcome,
              result.acquireResult.errnoValue);
        return;
    }

    ALOGW("%s; outcome=%d", message, result.outcome);
}

// Takes an exclusive lock on the temporary file. Fails if another process holds it, or renamed the
// file between open() and flock().
bool lockTempFile(int fd, const std::string& path) {
    if (flock(fd, LOCK_EX | LOCK_NB) == -1) {
        return false;
    }

    struct stat openedFile;
    struct stat currentFile;
    return fstat(fd, &openedFile) == 0 && stat(path.c_str(), &currentFile) == 0 &&
           openedFile.st_dev == currentFile.st_dev && openedFile.st_ino == currentFile.st_ino;
}

}  // namespace

AcquireResult acquire(const std::string& path, Memory& memory) {
    android::base::unique_fd fd(open(path.c_str(), O_RDONLY));
    if (fd.get() == -1) {
        return AcquireResult{.outcome = AcquireResult::OpenFailed, .errnoValue = errno};
    }

    struct stat stat;
    auto result = fstat(fd.get(), &stat);
    if (result == -1) {
        return AcquireResult{.outcome = AcquireResult::FstatFailed, .errnoValue = errno};
    }
    if (stat.st_size == 0) {
        return AcquireResult{.outcome = AcquireResult::CannotMmapZeroSizeFile};
    }

    auto data = mmap(nullptr, stat.st_size, PROT_READ, MAP_SHARED, fd.get(), 0);
    if (data == reinterpret_cast<void*>(-1)) {
        return AcquireResult{.outcome = AcquireResult::MmapFailed, .errnoValue = errno};
    }

    memory.data = data;
    memory.size = stat.st_size;

    return AcquireResult{.outcome = AcquireResult::Success};
}

ReleaseResult release(Memory memory) {
    auto result = munmap(memory.data, memory.size);
    if (result == -1) {
        return ReleaseResult{.outcome = ReleaseResult::MunmapFailed, .errnoValue = errno};
    }

    return ReleaseResult{.outcome = ReleaseResult::Success};
}

PipelineCacheStore::PipelineCacheStore(useconds_t writeThrottleInterval)
        : mWriteThrottleInterval(writeThrottleInterval)
        , mMutex()
        , mConditionVariable()
        , mStoreRequest()
        , mLastSizeBytes(0)
        , mFileOpenAndTruncateFailedCount(0)
        , mFileWriteFailedCount(0)
        , mZeroByteWriteCount(0)
        , mPartialWriteCount(0)
        , mExit(false)
        , mThread(&PipelineCacheStore::runThread, this) {}

PipelineCacheStore::~PipelineCacheStore() {
    {
        std::lock_guard<std::mutex> lock(mMutex);
        mExit = true;
    }
    mConditionVariable.notify_one();
    mThread.join();
}

void PipelineCacheStore::runThread() {
    while (true) {
        {
            std::unique_lock<std::mutex> lock(mMutex);

            while (true) {
                if (mExit) {
                    return;
                }

                if (mStoreRequest.has_value()) {
                    break;
                }

                mConditionVariable.wait(lock);
            }
        }

        {
            ATRACE_NAME("PipelineCacheStore::runThread (delay to throttle cache requests)");
            // Frequent sequential cache writes will be written at most once per interval to reduce
            // I/O activity.
            usleep(mWriteThrottleInterval);
        }

        StoreRequest storeRequest;
        {
            std::lock_guard<std::mutex> lock(mMutex);

            storeRequest = std::move(mStoreRequest.value());
            mStoreRequest.reset();
        }

        {
            ATRACE_NAME("PipelineCacheStore::runThread (write to file cache)");

            // Write to a temporary file and rename it over the cache. Other processes of the app
            // may have the current file mapped, and truncating it would crash them.
            const std::string tempPath = storeRequest.path + ".tmp";
            android::base::unique_fd fd(open(tempPath.c_str(), O_WRONLY | O_CREAT | O_CLOEXEC,
                                             S_IRUSR | S_IWUSR));
            if (fd.get() != -1 && !lockTempFile(fd.get(), tempPath)) {
                ALOGW("PipelineCacheStore::runThread: another process is writing the cache");
                continue;
            }
            if (fd.get() == -1 || ftruncate(fd.get(), 0) == -1) {
                mFileOpenAndTruncateFailedCount.fetch_add(1, std::memory_order_relaxed);
                ALOGE("PipelineCacheStore::runThread: could not open pipeline cache file (errno = "
                      "%d)",
                      errno);
                continue;
            }

            const SkData& key = *storeRequest.key;
            const SkData& data = *storeRequest.data;
            auto keySize = static_cast<key_size_t>(key.size());
            FileHeader header{.magic = kFileMagic, .checksum = computeChecksum(key, data)};

            iovec ioVector[] = {
                    {.iov_base = &header, .iov_len = sizeof(header)},
                    {.iov_base = &keySize, .iov_len = sizeof(keySize)},
                    {.iov_base = const_cast<void*>(key.data()), .iov_len = key.size()},
                    {.iov_base = const_cast<void*>(data.data()), .iov_len = data.size()},
            };
            auto expectedBytes = sizeof(header) + sizeof(keySize) + key.size() + data.size();

            auto writtenBytes = writev(fd.get(), ioVector, sizeof(ioVector) / sizeof(iovec));
            if (writtenBytes == -1) {
                mFileWriteFailedCount.fetch_add(1, std::memory_order_relaxed);
                ALOGE("PipelineCacheStore::runThread: could not write to pipeline cache file "
                      "(errno = %d)",
                      errno);
                unlink(tempPath.c_str());
                continue;
            } else if (writtenBytes < expectedBytes) {
                if (writtenBytes == 0) {
                    mZeroByteWriteCount.fetch_add(1, std::memory_order_relaxed);
                } else {
                    mPartialWriteCount.fetch_add(1, std::memory_order_relaxed);
                }
                ALOGE("PipelineCacheStore::runThread: wrote %zu / %zu bytes to pipeline cache file",
                      writtenBytes, expectedBytes);
                unlink(tempPath.c_str());
                continue;
            }

            if (rename(tempPath.c_str(), storeRequest.path.c_str()) == -1) {
                mFileWriteFailedCount.fetch_add(1, std::memory_order_relaxed);
                ALOGE("PipelineCacheStore::runThread: could not replace pipeline cache file "
                      "(errno = %d)",
                      errno);
                unlink(tempPath.c_str());
                continue;
            }

            mLastSizeBytes.store(static_cast<size_t>(writtenBytes), std::memory_order_relaxed);

            ATRACE_INT64("HWUI pipeline cache size", writtenBytes);
        }
    }
}

void PipelineCacheStore::store(std::string path, sk_sp<SkData> key, sk_sp<SkData> data) {
    ATRACE_NAME("PipelineCacheStore::store (lock mutex and notify condition)");

    {
        std::lock_guard<std::mutex> lock(mMutex);
        mStoreRequest = StoreRequest{
                .path = std::move(path),
                .key = std::move(key),
                .data = std::move(data),
        };
    }

    mConditionVariable.notify_one();
}

void PipelineCacheStore::fillStats(PipelineCacheStats& stats) const {
    stats.sizeBytes = mLastSizeBytes.load(std::memory_order_relaxed);
    stats.fileOpenAndTruncateFailedCount =
            mFileOpenAndTruncateFailedCount.load(std::memory_order_relaxed);
    stats.fileWriteFailedCount = mFileWriteFailedCount.load(std::memory_order_relaxed);
    stats.zeroByteWriteCount = mZeroByteWriteCount.load(std::memory_order_relaxed);
    stats.partialWriteCount = mPartialWriteCount.load(std::memory_order_relaxed);
}

PipelineCache::PipelineCache(std::string storePath, useconds_t writeThrottleInterval)
        : mStorePath(std::move(storePath))
        , mPipelineCacheStore(writeThrottleInterval)
        , mKey(SkData::MakeEmpty())
        , mData(nullptr) {
    PipelineCacheData cache;
    auto result = PipelineCacheData::load(mStorePath, cache);
    if (result.outcome != PipelineCacheData::LoadResult::Success) {
        logLoadWarning(
                result,
                "PipelineCache::PipelineCache: could not load cache key (cache will be dropped)");
        return;
    }

    mKey = cache.key;
    mData = cache.data;
    mUnverifiedChecksum = cache.checksum;
}

sk_sp<SkData> PipelineCache::tryLoad(const SkData& key) {
    ATRACE_NAME("PipelineCache::tryLoad");

    if (!key.equals(mKey.get())) {
        return nullptr;
    }

    // Verify on first use rather than in the constructor, which runs on the UI thread at startup.
    if (mUnverifiedChecksum.has_value()) {
        if (mData != nullptr && computeChecksum(*mKey, *mData) != *mUnverifiedChecksum) {
            ALOGW("PipelineCache::tryLoad: checksum mismatch (cache will be dropped)");
            mData = nullptr;
        }
        mUnverifiedChecksum.reset();
    }

    return mData;
}

bool PipelineCache::canStore(const SkString& description) const {
    return description == SkString("VkPipelineCache");
}

void PipelineCache::store(const SkData& key, const SkData& data) {
    ATRACE_NAME("PipelineCache::store");

    mKey = SkData::MakeWithCopy(key.data(), key.size());
    mData = SkData::MakeWithCopy(data.data(), data.size());
    mUnverifiedChecksum.reset();

    mPipelineCacheStore.store(mStorePath, mKey, mData);
}

void PipelineCache::fillStats(PipelineCacheStats& stats) const {
    mPipelineCacheStore.fillStats(stats);
}
