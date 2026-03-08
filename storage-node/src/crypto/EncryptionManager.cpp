#include "EncryptionManager.h"

#include <openssl/evp.h>
#include <openssl/rand.h>

#include <iostream>
#include <memory>
#include <stdexcept>

// ---------------------------------------------------------------------------
// RAII wrapper for EVP_CIPHER_CTX
// ---------------------------------------------------------------------------

namespace {

/// Deleter for OpenSSL EVP_CIPHER_CTX — ensures EVP_CIPHER_CTX_free is called.
struct EvpCipherCtxDeleter {
    void operator()(EVP_CIPHER_CTX* ctx) const noexcept {
        EVP_CIPHER_CTX_free(ctx);
    }
};

using EvpCipherCtxPtr = std::unique_ptr<EVP_CIPHER_CTX, EvpCipherCtxDeleter>;

/// Creates a new EVP_CIPHER_CTX wrapped in a unique_ptr.
EvpCipherCtxPtr makeCtx() {
    EVP_CIPHER_CTX* raw = EVP_CIPHER_CTX_new();
    if (!raw) {
        throw std::runtime_error("Failed to allocate EVP_CIPHER_CTX");
    }
    return EvpCipherCtxPtr(raw);
}

} // anonymous namespace

// ---------------------------------------------------------------------------
// EncryptionManager implementation
// ---------------------------------------------------------------------------

EncryptionManager::EncryptionManager(const std::string& keyHex)
    : enabled_(false) {

    if (keyHex.empty()) {
        std::cerr << "[EncryptionManager] WARNING: No encryption key provided. "
                     "Operating in passthrough mode (data will NOT be encrypted).\n";
        return;
    }

    // Validate: hex string must be exactly 64 characters (32 bytes for AES-256)
    if (keyHex.size() != 64) {
        std::cerr << "[EncryptionManager] WARNING: Invalid encryption key length ("
                  << keyHex.size() << " chars). Expected 64 hex characters (32 bytes). "
                     "Operating in passthrough mode.\n";
        return;
    }

    try {
        key_ = hexDecode(keyHex);
    } catch (const std::invalid_argument& e) {
        std::cerr << "[EncryptionManager] WARNING: Invalid hex characters in encryption key: "
                  << e.what() << ". Operating in passthrough mode.\n";
        return;
    }

    enabled_ = true;
}

bool EncryptionManager::isEnabled() const {
    return enabled_;
}

std::vector<uint8_t> EncryptionManager::encrypt(const std::vector<uint8_t>& plaintext) const {
    if (!enabled_) {
        return plaintext;
    }

    // Generate random IV
    std::vector<uint8_t> iv(kIvSize);
    if (RAND_bytes(iv.data(), kIvSize) != 1) {
        throw std::runtime_error("Failed to generate random IV via RAND_bytes");
    }

    // Allocate output buffer: ciphertext is same size as plaintext for GCM
    std::vector<uint8_t> ciphertext(plaintext.size());
    std::vector<uint8_t> tag(kTagSize);

    auto ctx = makeCtx();

    // Initialize encryption: AES-256-GCM
    if (EVP_EncryptInit_ex(ctx.get(), EVP_aes_256_gcm(), nullptr, nullptr, nullptr) != 1) {
        throw std::runtime_error("EVP_EncryptInit_ex (cipher) failed");
    }

    // Set IV length (12 bytes is the recommended GCM nonce size)
    if (EVP_CIPHER_CTX_ctrl(ctx.get(), EVP_CTRL_GCM_SET_IVLEN, kIvSize, nullptr) != 1) {
        throw std::runtime_error("EVP_CIPHER_CTX_ctrl (set IV len) failed");
    }

    // Set key and IV
    if (EVP_EncryptInit_ex(ctx.get(), nullptr, nullptr, key_.data(), iv.data()) != 1) {
        throw std::runtime_error("EVP_EncryptInit_ex (key+IV) failed");
    }

    // Encrypt plaintext
    int outLen = 0;
    if (!plaintext.empty()) {
        if (EVP_EncryptUpdate(ctx.get(), ciphertext.data(), &outLen,
                              plaintext.data(), static_cast<int>(plaintext.size())) != 1) {
            throw std::runtime_error("EVP_EncryptUpdate failed");
        }
    }

    // Finalize (GCM produces no additional output bytes here)
    int finalLen = 0;
    if (EVP_EncryptFinal_ex(ctx.get(), ciphertext.data() + outLen, &finalLen) != 1) {
        throw std::runtime_error("EVP_EncryptFinal_ex failed");
    }

    // Retrieve GCM authentication tag
    if (EVP_CIPHER_CTX_ctrl(ctx.get(), EVP_CTRL_GCM_GET_TAG, kTagSize, tag.data()) != 1) {
        throw std::runtime_error("EVP_CIPHER_CTX_ctrl (get tag) failed");
    }

    // Assemble output: [IV][ciphertext][tag]
    std::vector<uint8_t> output;
    output.reserve(kIvSize + plaintext.size() + kTagSize);
    output.insert(output.end(), iv.begin(), iv.end());
    output.insert(output.end(), ciphertext.begin(), ciphertext.begin() + outLen + finalLen);
    output.insert(output.end(), tag.begin(), tag.end());

    return output;
}

std::vector<uint8_t> EncryptionManager::decrypt(const std::vector<uint8_t>& ciphertext) const {
    if (!enabled_) {
        return ciphertext;
    }

    // Minimum size: IV (12) + tag (16) = 28 bytes; ciphertext portion may be empty
    const size_t minSize = static_cast<size_t>(kIvSize + kTagSize);
    if (ciphertext.size() < minSize) {
        throw std::runtime_error(
            "Ciphertext too short to contain IV and GCM tag (got " +
            std::to_string(ciphertext.size()) + " bytes, need at least " +
            std::to_string(minSize) + ")");
    }

    // Extract IV, ciphertext body, and tag
    const uint8_t* ivPtr         = ciphertext.data();
    const uint8_t* bodyPtr       = ciphertext.data() + kIvSize;
    const size_t   bodyLen       = ciphertext.size() - kIvSize - kTagSize;
    const uint8_t* tagPtr        = ciphertext.data() + kIvSize + bodyLen;

    std::vector<uint8_t> plaintext(bodyLen);

    auto ctx = makeCtx();

    // Initialize decryption: AES-256-GCM
    if (EVP_DecryptInit_ex(ctx.get(), EVP_aes_256_gcm(), nullptr, nullptr, nullptr) != 1) {
        throw std::runtime_error("EVP_DecryptInit_ex (cipher) failed");
    }

    // Set IV length
    if (EVP_CIPHER_CTX_ctrl(ctx.get(), EVP_CTRL_GCM_SET_IVLEN, kIvSize, nullptr) != 1) {
        throw std::runtime_error("EVP_CIPHER_CTX_ctrl (set IV len) failed");
    }

    // Set key and IV
    if (EVP_DecryptInit_ex(ctx.get(), nullptr, nullptr, key_.data(), ivPtr) != 1) {
        throw std::runtime_error("EVP_DecryptInit_ex (key+IV) failed");
    }

    // Decrypt body
    int outLen = 0;
    if (bodyLen > 0) {
        if (EVP_DecryptUpdate(ctx.get(), plaintext.data(), &outLen,
                              bodyPtr, static_cast<int>(bodyLen)) != 1) {
            throw std::runtime_error("EVP_DecryptUpdate failed");
        }
    }

    // Set expected GCM tag before finalizing
    // const_cast is required by the OpenSSL API (tag buffer is read-only here)
    if (EVP_CIPHER_CTX_ctrl(ctx.get(), EVP_CTRL_GCM_SET_TAG, kTagSize,
                             const_cast<uint8_t*>(tagPtr)) != 1) {
        throw std::runtime_error("EVP_CIPHER_CTX_ctrl (set tag) failed");
    }

    // Finalize and verify GCM tag — returns <= 0 on authentication failure
    int finalLen = 0;
    if (EVP_DecryptFinal_ex(ctx.get(), plaintext.data() + outLen, &finalLen) <= 0) {
        throw std::runtime_error(
            "AES-256-GCM authentication failed: data may be corrupted or key is wrong");
    }

    plaintext.resize(outLen + finalLen);
    return plaintext;
}

// ---------------------------------------------------------------------------
// Private helpers
// ---------------------------------------------------------------------------

std::vector<uint8_t> EncryptionManager::hexDecode(const std::string& hex) {
    if (hex.size() % 2 != 0) {
        throw std::invalid_argument("Hex string has odd length: " + std::to_string(hex.size()));
    }

    std::vector<uint8_t> bytes;
    bytes.reserve(hex.size() / 2);

    for (size_t i = 0; i < hex.size(); i += 2) {
        auto hexNibble = [](char c) -> uint8_t {
            if (c >= '0' && c <= '9') return static_cast<uint8_t>(c - '0');
            if (c >= 'a' && c <= 'f') return static_cast<uint8_t>(c - 'a' + 10);
            if (c >= 'A' && c <= 'F') return static_cast<uint8_t>(c - 'A' + 10);
            throw std::invalid_argument(std::string("Invalid hex character: ") + c);
        };

        uint8_t byte = static_cast<uint8_t>((hexNibble(hex[i]) << 4) | hexNibble(hex[i + 1]));
        bytes.push_back(byte);
    }

    return bytes;
}
