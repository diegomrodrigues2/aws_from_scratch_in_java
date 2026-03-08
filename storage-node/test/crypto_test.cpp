#include <gtest/gtest.h>
#include <rapidcheck.h>
#include <rapidcheck/gtest.h>

#include "crypto/EncryptionManager.h"

#include <cstdint>
#include <string>
#include <vector>

// Valid 64-char hex key (32 bytes of 0xAB repeated)
static const std::string kValidKeyHex(64, 'a'); // "aaaa...aaaa" = 32 x 0xAA

// ---------------------------------------------------------------------------
// Property 12: Round-trip de criptografia (encrypt → decrypt)
// Valida: Requisitos 5.3
// ---------------------------------------------------------------------------

/**
 * @brief Para qualquer sequência de bytes, decrypt(encrypt(data)) deve
 *        produzir dados idênticos ao original.
 *
 * Validates: Requirements 5.3
 */
RC_GTEST_PROP(CryptoPropertyTest, EncryptDecryptRoundTrip, ()) {
    // Generate arbitrary byte vector (including empty)
    const auto data = *rc::gen::arbitrary<std::vector<uint8_t>>();

    EncryptionManager crypto(kValidKeyHex);
    RC_ASSERT(crypto.isEnabled());

    const auto encrypted = crypto.encrypt(data);
    const auto decrypted = crypto.decrypt(encrypted);

    RC_ASSERT(decrypted == data);
}

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine
// Property 11: Criptografia em repouso (dados no disco não contêm plaintext)
// Valida: Requisitos 5.1, 5.2
// ---------------------------------------------------------------------------

/**
 * @brief Para qualquer plaintext não-vazio (>= 4 bytes), o output criptografado
 *        NÃO deve conter o plaintext como subsequência contígua de bytes.
 *
 * Garante que dados persistidos em disco (entradas WAL, snapshots de checkpoint)
 * não sejam armazenados em plaintext quando a criptografia está habilitada.
 *
 * Inputs menores que 4 bytes são ignorados via rc::pre() para evitar falsos
 * positivos por coincidência de bytes.
 *
 * Validates: Requirements 5.1, 5.2
 */
RC_GTEST_PROP(CryptoPropertyTest, EncryptedDataDoesNotContainPlaintext, ()) {
    const auto plaintext = *rc::gen::arbitrary<std::vector<uint8_t>>();

    // Skip trivially short inputs where coincidental byte matches are likely
    RC_PRE(plaintext.size() >= 4u);

    EncryptionManager crypto(kValidKeyHex);
    RC_ASSERT(crypto.isEnabled());

    const auto encrypted = crypto.encrypt(plaintext);

    // The encrypted output must NOT contain the plaintext as a contiguous subsequence
    const auto found = std::search(
        encrypted.begin(), encrypted.end(),
        plaintext.begin(), plaintext.end()
    );

    RC_ASSERT(found == encrypted.end());
}

// ---------------------------------------------------------------------------
// Unit tests for EncryptionManager
// Requirements: 5.1, 5.3, 5.5
// ---------------------------------------------------------------------------

// Test 1: Encrypt/decrypt of known data
// Validates: Requirements 5.3
TEST(CryptoUnitTest, EncryptDecryptKnownData) {
    EncryptionManager crypto(kValidKeyHex);
    ASSERT_TRUE(crypto.isEnabled());

    const std::vector<uint8_t> original = {0x48, 0x65, 0x6C, 0x6C, 0x6F, // "Hello"
                                           0x2C, 0x20, 0x57, 0x6F, 0x72,  // ", Wor"
                                           0x6C, 0x64, 0x21};              // "ld!"

    const auto encrypted = crypto.encrypt(original);
    EXPECT_NE(encrypted, original);

    const auto decrypted = crypto.decrypt(encrypted);
    EXPECT_EQ(decrypted, original);
}

// Test 2: Passthrough mode when key not configured
// Validates: Requirements 5.1, 5.5
TEST(CryptoUnitTest, PassthroughWhenKeyEmpty) {
    EncryptionManager crypto("");
    EXPECT_FALSE(crypto.isEnabled());

    const std::vector<uint8_t> data = {0x01, 0x02, 0x03, 0x04};

    EXPECT_EQ(crypto.encrypt(data), data);
    EXPECT_EQ(crypto.decrypt(data), data);
}

// Test 3: Invalid key (wrong length) → passthrough mode with warning
// Validates: Requirements 5.5
TEST(CryptoUnitTest, PassthroughOnInvalidKeyLength) {
    // 10-char hex string is too short (need 64 chars for 32 bytes)
    EncryptionManager crypto("deadbeef10");
    EXPECT_FALSE(crypto.isEnabled());

    const std::vector<uint8_t> data = {0xAA, 0xBB, 0xCC};

    EXPECT_EQ(crypto.encrypt(data), data);
    EXPECT_EQ(crypto.decrypt(data), data);
}
