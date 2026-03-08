#pragma once

#include <cstdint>
#include <string>
#include <vector>

/**
 * @file EncryptionManager.h
 * @brief Gerenciador de criptografia AES-256-GCM para dados em repouso.
 */

/**
 * @brief Gerencia criptografia AES-256-GCM para dados em repouso.
 *
 * Recebe a chave de criptografia como string hexadecimal de 64 caracteres
 * (representando 32 bytes para AES-256). Se a chave estiver ausente, vazia
 * ou inválida, opera em modo passthrough (dados inalterados) e registra
 * um aviso no stderr.
 *
 * O formato criptografado é:
 * @code
 * [12 bytes IV/nonce][N bytes ciphertext][16 bytes GCM tag]
 * @endcode
 *
 * Utiliza RAII para gerenciar contextos OpenSSL via `std::unique_ptr` com
 * deleter customizado (`EVP_CIPHER_CTX_free`), garantindo cleanup em caso
 * de exceção.
 *
 * Espelha o componente de criptografia descrito no design do Storage Engine.
 */
class EncryptionManager {
public:
    /**
     * @brief Inicializa o gerenciador com a chave fornecida em hexadecimal.
     *
     * A chave deve ser uma string hexadecimal de exatamente 64 caracteres
     * (representando 32 bytes para AES-256). Se a chave for inválida, o
     * gerenciador opera em modo passthrough e registra um aviso no stderr.
     *
     * @param keyHex Chave de criptografia codificada em hexadecimal (64 chars).
     *               String vazia desabilita a criptografia silenciosamente.
     */
    explicit EncryptionManager(const std::string& keyHex);

    /**
     * @brief Indica se a criptografia está habilitada.
     * @return true se a chave é válida e a criptografia está ativa;
     *         false se operando em modo passthrough.
     */
    bool isEnabled() const;

    /**
     * @brief Criptografa os dados fornecidos usando AES-256-GCM.
     *
     * Se a criptografia estiver desabilitada (modo passthrough), retorna
     * os dados inalterados. Caso contrário, gera um IV aleatório via
     * `RAND_bytes` e retorna:
     * @code
     * [12 bytes IV][N bytes ciphertext][16 bytes GCM tag]
     * @endcode
     *
     * @param plaintext Dados a serem criptografados.
     * @return Dados criptografados no formato [IV][ciphertext][tag],
     *         ou os dados originais se criptografia estiver desabilitada.
     * @throws std::runtime_error Se a operação de criptografia falhar.
     */
    std::vector<uint8_t> encrypt(const std::vector<uint8_t>& plaintext) const;

    /**
     * @brief Descriptografa os dados fornecidos usando AES-256-GCM.
     *
     * Se a criptografia estiver desabilitada (modo passthrough), retorna
     * os dados inalterados. Caso contrário, extrai o IV dos primeiros
     * 12 bytes, descriptografa o ciphertext e verifica o GCM tag.
     *
     * @param ciphertext Dados criptografados no formato [IV][ciphertext][tag].
     * @return Dados descriptografados (plaintext original).
     * @throws std::runtime_error Se a autenticação GCM falhar ou os dados
     *         estiverem corrompidos.
     */
    std::vector<uint8_t> decrypt(const std::vector<uint8_t>& ciphertext) const;

private:
    bool enabled_;               ///< true se criptografia está ativa
    std::vector<uint8_t> key_;   ///< Chave AES-256 (32 bytes)

    static constexpr int kIvSize  = 12; ///< Tamanho do IV/nonce para GCM (bytes)
    static constexpr int kTagSize = 16; ///< Tamanho do GCM authentication tag (bytes)

    /**
     * @brief Decodifica uma string hexadecimal em bytes.
     *
     * @param hex String hexadecimal (deve ter comprimento par).
     * @return Vetor de bytes decodificados.
     * @throws std::invalid_argument Se a string contiver caracteres inválidos
     *         ou tiver comprimento ímpar.
     */
    static std::vector<uint8_t> hexDecode(const std::string& hex);
};
