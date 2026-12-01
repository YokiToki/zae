/* Пользовательская конфигурация mbedTLS, добавляемая поверх штатной
 * mbedtls_config.h (через MBEDTLS_USER_CONFIG_FILE).
 *
 * Начиная с mbedTLS 3.6 (и свежих 2.x) клиент TLS, настроенный на
 * MBEDTLS_SSL_VERIFY_REQUIRED, обязан передать имя сервера через
 * mbedtls_ssl_set_hostname(). Иначе handshake падает с
 * MBEDTLS_ERR_SSL_CERTIFICATE_VERIFICATION_WITHOUT_HOSTNAME.
 *
 * OpenVPN 3 Core проверяет сертификат сервера самостоятельно (цепочка CA,
 * verify-x509-name, peer-fingerprint) и проверку имени хоста на уровне TLS
 * не выполняет. Upstream решает это тем же способом: коммит ee481a02
 * («mbedTLS: Always call mbedtls_ssl_set_hostname») явно передаёт nullptr,
 * что для mbedTLS равносильно отключению проверки имени хоста.
 *
 * Включаем опцию, чтобы не патчить подмодуль OpenVPN 3 Core.
 */

#ifndef ZAE_MBEDTLS_USER_CONFIG_H
#define ZAE_MBEDTLS_USER_CONFIG_H

/* Разрешить проверку сертификата без имени хоста: идентификация сервера
 * выполняется средствами OpenVPN (CA chain, verify-x509-name). */
#define MBEDTLS_SSL_CLI_ALLOW_WEAK_CERTIFICATE_VERIFICATION_WITHOUT_HOSTNAME

#endif /* ZAE_MBEDTLS_USER_CONFIG_H */
