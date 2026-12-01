// Бенчмарк крипто-бэкендов OpenVPN 3 Core.
//
// Измеряет пропускную способность AEAD-шифрования и расшифрования в
// дата-канале: для каждого пакета выполняется encrypt + decrypt, то есть
// ровно тот объём криптографической работы, который ядро делает на каждом
// переданном пакете тун-интерфейса.
//
// Инструмент собирается дважды: с USE_MBEDTLS и с USE_OPENSSL. Значения
// сравниваются между сборками, поэтому вывод должен быть машиночитаемым.
//
// Использование:
//   zae_crypto_bench [--packets <N>] [--size <байт>]
//
// Вывод — строки CSV в stdout:
//   backend,cipher,packet_size,packets,bytes,encrypt_mbps,decrypt_mbps,total_mbps,cpu_seconds

#include <algorithm>
#include <chrono>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <iomanip>
#include <iostream>
#include <string>
#include <vector>

#include <openvpn/common/platform.hpp>
#include <openvpn/io/io.hpp>

#include <openvpn/crypto/cryptoalgs.hpp>
#include <openvpn/crypto/cryptochoose.hpp>

namespace {

using Clock = std::chrono::steady_clock;

/// Контекст шифра для выбранного бэкенда.
using AeadContext = openvpn::SSLLib::CryptoAPI::CipherContextAEAD;

/// Размер пакета по умолчанию — как у тун-интерфейса с MTU 1500.
constexpr size_t kDefaultPacketSize = 1500;

/// Число пакетов по умолчанию.
constexpr size_t kDefaultPackets = 200000;

const char *backendName()
{
#ifdef USE_OPENSSL
    return "OpenSSL";
#else
    return "MbedTLS";
#endif
}

/// Создаёт ключ нужной длины из детерминированного буфера.
std::vector<unsigned char> makeKey(size_t length)
{
    std::vector<unsigned char> key(length);
    for (size_t i = 0; i < length; ++i) {
        key[i] = static_cast<unsigned char>((i * 131 + 17) & 0xFF);
    }
    return key;
}

struct CipherSpec
{
    openvpn::CryptoAlgs::Type type;
    const char *name;
    size_t key_length;
};

const CipherSpec kCiphers[] = {
    {openvpn::CryptoAlgs::AES_128_GCM, "AES-128-GCM", 16},
    {openvpn::CryptoAlgs::AES_256_GCM, "AES-256-GCM", 32},
    {openvpn::CryptoAlgs::CHACHA20_POLY1305, "CHACHA20-POLY1305", 32},
};

/// Замеряет скорость шифрования и расшифрования для одного шифра.
///
/// Возвращает false, если бэкенд не поддерживает этот шифр.
bool benchmarkCipher(const CipherSpec &spec, size_t packetSize, size_t packets, double &encryptMbps,
                     double &decryptMbps)
{
    const auto key = makeKey(spec.key_length);
    const auto iv = makeKey(12);
    const auto ad = makeKey(16);

    std::vector<unsigned char> plain(packetSize);
    std::vector<unsigned char> cipher(packetSize + 16);
    std::vector<unsigned char> decrypted(packetSize);

    for (size_t i = 0; i < packetSize; ++i) {
        plain[i] = static_cast<unsigned char>(i & 0xFF);
    }

    AeadContext encCtx;
    AeadContext decCtx;
    try {
        encCtx.init(nullptr, spec.type, key.data(), static_cast<unsigned int>(key.size()),
                    AeadContext::ENCRYPT);
        decCtx.init(nullptr, spec.type, key.data(), static_cast<unsigned int>(key.size()),
                    AeadContext::DECRYPT);
    } catch (const std::exception &) {
        return false;
    }

    // Прогрев: первый вызов может подтянуть ленивые инициализации.
    unsigned char tag[16] = {0};
    encCtx.encrypt(plain.data(), cipher.data(), plain.size(), iv.data(), tag, ad.data(), ad.size());

    const auto encryptStart = Clock::now();
    for (size_t i = 0; i < packets; ++i) {
        encCtx.encrypt(plain.data(), cipher.data(), plain.size(), iv.data(), tag, ad.data(), ad.size());
    }
    const auto encryptEnd = Clock::now();

    const auto decryptStart = Clock::now();
    for (size_t i = 0; i < packets; ++i) {
        // В mbedTLS тег лежит в конце буфера, в OpenSSL передаётся отдельно,
        // поэтому длина на входе различается.
#ifdef USE_OPENSSL
        decCtx.decrypt(cipher.data(), decrypted.data(), cipher.size() - 16, iv.data(), tag, ad.data(),
                       ad.size());
#else
        decCtx.decrypt(cipher.data(), decrypted.data(), cipher.size(), iv.data(), nullptr, ad.data(),
                       ad.size());
#endif
    }
    const auto decryptEnd = Clock::now();

    if (std::memcmp(plain.data(), decrypted.data(), packetSize) != 0) {
        std::cerr << "Ошибка: расшифрованные данные не совпали с исходными (" << spec.name << ")\n";
        return false;
    }

    const double bytes = static_cast<double>(packets) * static_cast<double>(packetSize);
    const double encryptSeconds = std::chrono::duration<double>(encryptEnd - encryptStart).count();
    const double decryptSeconds = std::chrono::duration<double>(decryptEnd - decryptStart).count();

    encryptMbps = (bytes / 1024.0 / 1024.0) / encryptSeconds * 8.0;
    decryptMbps = (bytes / 1024.0 / 1024.0) / decryptSeconds * 8.0;
    return true;
}

} // namespace

int main(int argc, char **argv)
{
    size_t packetSize = kDefaultPacketSize;
    size_t packets = kDefaultPackets;

    for (int i = 1; i < argc; ++i) {
        const std::string arg = argv[i];
        if (arg == "--packets" && i + 1 < argc) {
            packets = static_cast<size_t>(std::strtoull(argv[++i], nullptr, 10));
        } else if (arg == "--size" && i + 1 < argc) {
            packetSize = static_cast<size_t>(std::strtoull(argv[++i], nullptr, 10));
        } else if (arg == "--help" || arg == "-h") {
            std::cout << "Использование: zae_crypto_bench [--packets <N>] [--size <байт>]\n";
            return 0;
        } else {
            std::cerr << "Неизвестный аргумент: " << arg << '\n';
            return 2;
        }
    }

    if (packetSize == 0 || packets == 0) {
        std::cerr << "Размер пакета и число пакетов должны быть больше нуля\n";
        return 2;
    }

    std::cout << "backend,cipher,packet_size,packets,bytes,encrypt_mbps,decrypt_mbps,total_mbps,"
                 "cpu_seconds\n";

    const auto wallStart = Clock::now();

    for (const auto &spec : kCiphers) {
        double encryptMbps = 0.0;
        double decryptMbps = 0.0;
        if (!benchmarkCipher(spec, packetSize, packets, encryptMbps, decryptMbps)) {
            std::cerr << "Пропущен шифр, не поддерживаемый бэкендом: " << spec.name << '\n';
            continue;
        }
        const double total = encryptMbps + decryptMbps;
        std::cout << backendName() << ',' << spec.name << ',' << packetSize << ',' << packets << ','
                  << (packets * packetSize) << ',' << std::fixed << std::setprecision(2)
                  << encryptMbps << ',' << decryptMbps << ',' << total << ','
                  << std::chrono::duration<double>(Clock::now() - wallStart).count() << '\n';
    }

    return 0;
}
