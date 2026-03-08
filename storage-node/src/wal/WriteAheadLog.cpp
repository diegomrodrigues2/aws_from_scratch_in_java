#include "wal/WriteAheadLog.h"

#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#include <zlib.h>

#include <array>
#include <cerrno>
#include <cstring>
#include <stdexcept>

// ---------------------------------------------------------------------------
// Little-endian helpers
// ---------------------------------------------------------------------------

namespace {

/// Encodes a uint32_t as 4 bytes in little-endian order.
std::array<uint8_t, 4> encodeLE32(uint32_t value) {
    return {
        static_cast<uint8_t>(value & 0xFF),
        static_cast<uint8_t>((value >> 8) & 0xFF),
        static_cast<uint8_t>((value >> 16) & 0xFF),
        static_cast<uint8_t>((value >> 24) & 0xFF)
    };
}

/// Decodes 4 bytes in little-endian order to a uint32_t.
uint32_t decodeLE32(const uint8_t* bytes) {
    return static_cast<uint32_t>(bytes[0])
         | (static_cast<uint32_t>(bytes[1]) << 8)
         | (static_cast<uint32_t>(bytes[2]) << 16)
         | (static_cast<uint32_t>(bytes[3]) << 24);
}

/// Writes exactly `count` bytes to `fd`, retrying on EINTR.
/// @throws std::runtime_error on write failure.
void writeAll(int fd, const void* buf, size_t count) {
    const auto* ptr = static_cast<const uint8_t*>(buf);
    size_t remaining = count;
    while (remaining > 0) {
        ssize_t written = ::write(fd, ptr, remaining);
        if (written < 0) {
            if (errno == EINTR) continue;
            throw std::runtime_error(
                std::string("WAL write failed: ") + std::strerror(errno));
        }
        ptr += written;
        remaining -= static_cast<size_t>(written);
    }
}

/// Reads exactly `count` bytes from `fd` at `offset`, retrying on EINTR.
/// @throws std::runtime_error on read failure or unexpected EOF.
void preadAll(int fd, void* buf, size_t count, off_t offset) {
    auto* ptr = static_cast<uint8_t*>(buf);
    size_t remaining = count;
    off_t pos = offset;
    while (remaining > 0) {
        ssize_t bytesRead = ::pread(fd, ptr, remaining, pos);
        if (bytesRead < 0) {
            if (errno == EINTR) continue;
            throw std::runtime_error(
                std::string("WAL read failed: ") + std::strerror(errno));
        }
        if (bytesRead == 0) {
            throw std::runtime_error("WAL read: unexpected EOF");
        }
        ptr += bytesRead;
        pos += bytesRead;
        remaining -= static_cast<size_t>(bytesRead);
    }
}

} // anonymous namespace

// ---------------------------------------------------------------------------
// Constructor / Destructor
// ---------------------------------------------------------------------------

WriteAheadLog::WriteAheadLog(const std::string& dataDir,
                             std::shared_ptr<EncryptionManager> crypto)
    : walFilePath_(dataDir + "/wal.log")
    , crypto_(std::move(crypto))
    , nextLsn_(1)
    , fd_(-1)
{
    openFile();
}

WriteAheadLog::~WriteAheadLog() {
    closeFile();
}

// ---------------------------------------------------------------------------
// Public API
// ---------------------------------------------------------------------------

int64_t WriteAheadLog::append(const WalEntry& entry) {
    std::lock_guard<std::mutex> lock(mutex_);

    // Assign LSN
    WalEntry e = entry;
    e.lsn = nextLsn_;

    // Serialize → encrypt → CRC32
    std::vector<uint8_t> payload = WalSerializer::serialize(e);
    payload = crypto_->encrypt(payload);
    const uint32_t crc = computeCrc32(payload);

    // Record byte offset before writing
    const off_t offset = ::lseek(fd_, 0, SEEK_END);
    if (offset < 0) {
        throw std::runtime_error(
            std::string("WAL lseek failed: ") + std::strerror(errno));
    }

    // Write [4-byte size LE][payload][4-byte CRC32 LE]
    const auto sizeBytes = encodeLE32(static_cast<uint32_t>(payload.size()));
    const auto crcBytes  = encodeLE32(crc);

    writeAll(fd_, sizeBytes.data(), 4);
    writeAll(fd_, payload.data(), payload.size());
    writeAll(fd_, crcBytes.data(), 4);

    // Durability guarantee
    if (::fsync(fd_) != 0) {
        throw std::runtime_error(
            std::string("WAL fsync failed: ") + std::strerror(errno));
    }

    // Update in-memory index and advance LSN
    offsetIndex_.push_back(offset);
    const int64_t assignedLsn = nextLsn_++;

    return assignedLsn;
}

WalEntry WriteAheadLog::read(int64_t lsn) const {
    std::lock_guard<std::mutex> lock(mutex_);

    const int64_t latest = nextLsn_ - 1;
    if (lsn < 1 || lsn > latest) {
        throw std::out_of_range(
            "WAL read: invalid LSN " + std::to_string(lsn) +
            " (valid range: 1.." + std::to_string(latest) + ")");
    }

    const off_t offset = offsetIndex_[static_cast<size_t>(lsn - 1)];

    // Read 4-byte size
    uint8_t sizeBuf[4];
    preadAll(fd_, sizeBuf, 4, offset);
    const uint32_t payloadSize = decodeLE32(sizeBuf);

    // Read payload
    std::vector<uint8_t> payload(payloadSize);
    preadAll(fd_, payload.data(), payloadSize, offset + 4);

    // Read 4-byte CRC32
    uint8_t crcBuf[4];
    preadAll(fd_, crcBuf, 4, offset + 4 + payloadSize);
    const uint32_t storedCrc = decodeLE32(crcBuf);

    // Verify CRC32
    if (computeCrc32(payload) != storedCrc) {
        throw std::runtime_error(
            "DATA_LOSS: WAL entry corrupted at LSN: " + std::to_string(lsn));
    }

    // Decrypt → deserialize
    const std::vector<uint8_t> plaintext = crypto_->decrypt(payload);
    return WalSerializer::deserialize(plaintext);
}

void WriteAheadLog::truncatePrefix(int64_t prefixLsn) {
    std::lock_guard<std::mutex> lock(mutex_);

    const int64_t latest = nextLsn_ - 1;

    // Clamp prefixLsn to valid range: entries with LSN >= max(1, prefixLsn) are kept
    const int64_t effectivePrefixLsn = (prefixLsn < 1) ? 1 : prefixLsn;

    // Collect entries to keep (LSN >= effectivePrefixLsn)
    std::vector<WalEntry> toKeep;
    for (int64_t lsn = effectivePrefixLsn; lsn <= latest; ++lsn) {
        const off_t offset = offsetIndex_[static_cast<size_t>(lsn - 1)];

        uint8_t sizeBuf[4];
        preadAll(fd_, sizeBuf, 4, offset);
        const uint32_t payloadSize = decodeLE32(sizeBuf);

        std::vector<uint8_t> payload(payloadSize);
        preadAll(fd_, payload.data(), payloadSize, offset + 4);

        uint8_t crcBuf[4];
        preadAll(fd_, crcBuf, 4, offset + 4 + payloadSize);
        const uint32_t storedCrc = decodeLE32(crcBuf);

        if (computeCrc32(payload) != storedCrc) {
            throw std::runtime_error(
                "DATA_LOSS: WAL entry corrupted at LSN: " + std::to_string(lsn));
        }

        const std::vector<uint8_t> plaintext = crypto_->decrypt(payload);
        toKeep.push_back(WalSerializer::deserialize(plaintext));
    }

    // Rewrite file: truncate to zero then re-append kept entries
    closeFile();

    // Truncate file to zero
    {
        int truncFd = ::open(walFilePath_.c_str(), O_WRONLY | O_TRUNC, 0644);
        if (truncFd < 0) {
            throw std::runtime_error(
                std::string("WAL truncatePrefix: failed to open for truncation: ") +
                std::strerror(errno));
        }
        ::close(truncFd);
    }

    openFile();

    // Reset index and LSN counter
    offsetIndex_.clear();
    nextLsn_ = 1;

    // Re-append kept entries (preserving original LSNs via re-assignment)
    for (auto& e : toKeep) {
        e.lsn = nextLsn_;  // will be overwritten by append logic

        std::vector<uint8_t> payload = WalSerializer::serialize(e);
        payload = crypto_->encrypt(payload);
        const uint32_t crc = computeCrc32(payload);

        const off_t offset = ::lseek(fd_, 0, SEEK_END);
        if (offset < 0) {
            throw std::runtime_error(
                std::string("WAL lseek failed during truncatePrefix: ") +
                std::strerror(errno));
        }

        const auto sizeBytes = encodeLE32(static_cast<uint32_t>(payload.size()));
        const auto crcBytes  = encodeLE32(crc);

        writeAll(fd_, sizeBytes.data(), 4);
        writeAll(fd_, payload.data(), payload.size());
        writeAll(fd_, crcBytes.data(), 4);

        offsetIndex_.push_back(offset);
        ++nextLsn_;
    }

    if (::fsync(fd_) != 0) {
        throw std::runtime_error(
            std::string("WAL fsync failed after truncatePrefix: ") +
            std::strerror(errno));
    }
}

int64_t WriteAheadLog::latestLsn() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return nextLsn_ - 1;
}

int64_t WriteAheadLog::sizeBytes() const {
    std::lock_guard<std::mutex> lock(mutex_);

    struct stat st{};
    if (::fstat(fd_, &st) != 0) {
        return 0;
    }
    return static_cast<int64_t>(st.st_size);
}

void WriteAheadLog::loadIndex() {
    std::lock_guard<std::mutex> lock(mutex_);

    offsetIndex_.clear();
    nextLsn_ = 1;

    off_t pos = 0;

    while (true) {
        // Try to read 4-byte size header
        uint8_t sizeBuf[4];
        ssize_t bytesRead = ::pread(fd_, sizeBuf, 4, pos);
        if (bytesRead == 0) {
            break;  // EOF — done
        }
        if (bytesRead < 0) {
            if (errno == EINTR) continue;
            throw std::runtime_error(
                std::string("WAL loadIndex: read error: ") + std::strerror(errno));
        }
        if (bytesRead < 4) {
            // Partial header — file is truncated/corrupt; stop here
            break;
        }

        const uint32_t payloadSize = decodeLE32(sizeBuf);

        // Record offset for this entry
        offsetIndex_.push_back(pos);

        // Advance past [size][payload][crc]
        pos += 4 + static_cast<off_t>(payloadSize) + 4;
        ++nextLsn_;
    }
}

std::vector<WalEntry> WriteAheadLog::readFrom(int64_t startLsn) const {
    std::lock_guard<std::mutex> lock(mutex_);

    std::vector<WalEntry> result;
    const int64_t latest = nextLsn_ - 1;

    for (int64_t lsn = startLsn; lsn <= latest; ++lsn) {
        if (lsn < 1) continue;

        const off_t offset = offsetIndex_[static_cast<size_t>(lsn - 1)];

        uint8_t sizeBuf[4];
        preadAll(fd_, sizeBuf, 4, offset);
        const uint32_t payloadSize = decodeLE32(sizeBuf);

        std::vector<uint8_t> payload(payloadSize);
        preadAll(fd_, payload.data(), payloadSize, offset + 4);

        uint8_t crcBuf[4];
        preadAll(fd_, crcBuf, 4, offset + 4 + payloadSize);
        const uint32_t storedCrc = decodeLE32(crcBuf);

        if (computeCrc32(payload) != storedCrc) {
            throw std::runtime_error(
                "DATA_LOSS: WAL entry corrupted at LSN: " + std::to_string(lsn));
        }

        const std::vector<uint8_t> plaintext = crypto_->decrypt(payload);
        result.push_back(WalSerializer::deserialize(plaintext));
    }

    return result;
}

// ---------------------------------------------------------------------------
// Private helpers
// ---------------------------------------------------------------------------

void WriteAheadLog::openFile() {
    fd_ = ::open(walFilePath_.c_str(), O_RDWR | O_CREAT | O_APPEND, 0644);
    if (fd_ < 0) {
        throw std::runtime_error(
            "WriteAheadLog: failed to open WAL file '" + walFilePath_ +
            "': " + std::strerror(errno));
    }
}

void WriteAheadLog::closeFile() {
    if (fd_ >= 0) {
        ::close(fd_);
        fd_ = -1;
    }
}

uint32_t WriteAheadLog::computeCrc32(const std::vector<uint8_t>& data) {
    uLong crc = ::crc32(0L, Z_NULL, 0);
    crc = ::crc32(crc, data.data(), static_cast<uInt>(data.size()));
    return static_cast<uint32_t>(crc);
}
