// Защищённый IPC-протокол версии 1 между приложением и помощником.
//
// Протокол построен поверх unix-сокета и состоит из двух этапов:
//   1. Рукопожатие: клиент объявляет версию протокола, помощник отвечает
//      подтверждением либо ошибкой несовместимости.
//   2. Обмен кадрами: каждый кадр содержит тип, номер и тело.
//
// Кадр — бинарный, с фиксированным заголовком (16 байт) и телом из
// полей «идентификатор + длина + значение». Такой формат строго
// разбирается и не требует общего синтаксического анализатора, а
// ограничение длины проверяется по заголовку до чтения тела.

#pragma once

#include <cstddef>
#include <cstdint>

namespace zae::ipc {

/// Магическое число кадра: "ZAEF" (ZAE Frame) в сетевом порядке.
inline constexpr std::uint32_t kFrameMagic = 0x5A414546u;

/// Версия протокола, которую реализует этот код.
inline constexpr std::uint16_t kProtocolVersion = 1;

/// Размер заголовка кадра в байтах: magic(4) + version(2) + type(2) +
/// length(4) + sequence(4).
inline constexpr std::size_t kFrameHeaderSize = 16;

/// Предельный размер тела одного кадра (1 МиБ).
///
/// Кадр большего размера приводит к закрытию соединения: тело не
/// читается, состояние системы не изменяется.
inline constexpr std::size_t kMaxFrameBodySize = 1024u * 1024u;

/// Предельный размер конфигурации, передаваемой в одном кадре (256 КиБ).
inline constexpr std::size_t kMaxConfigBytes = 256u * 1024u;

/// Предельный размер одного поля тела кадра (512 КиБ).
inline constexpr std::size_t kMaxFieldValueSize = 512u * 1024u;

/// Предельная длина строки внутри поля (64 КиБ).
inline constexpr std::size_t kMaxFieldStringSize = 64u * 1024u;

/// Таймаут рукопожатия по умолчанию, миллисекунды.
inline constexpr int kDefaultHandshakeTimeoutMs = 5000;

/// Таймаут ожидания ответа на команду по умолчанию, миллисекунды.
inline constexpr int kDefaultRequestTimeoutMs = 5000;

/// Сколько подключений разрешено за окно частоты (по умолчанию 120).
///
/// Ограничение защищает от зацикливания клиента, а не от посторонних:
/// посторонние отсекаются проверкой владельца сокета. Легитимный клиент
/// опрашивает состояние сессии, поэтому нескольких подключений в минуту
/// ему недостаточно: бюджет рассчитан на устойчивый опрос (2 подключения
/// в секунду) с запасом на команды подключения и диагностики.
inline constexpr int kDefaultMaxConnectionsPerWindow = 120;

/// Окно ограничения частоты подключений, миллисекунды (по умолчанию 60 с).
inline constexpr int kDefaultConnectionWindowMs = 60000;

/// Сколько команд в секунду допускается на одном соединении.
inline constexpr int kDefaultMaxCommandsPerSecond = 30;

/// Путь сокета помощника по умолчанию.
inline constexpr const char* kDefaultSocketPath = "/var/run/zae/helper.sock";

/// Путь обычного журнала помощника по умолчанию.
inline constexpr const char* kDefaultLogPath = "/var/log/zae-helper.log";

/// Путь аудит-журнала привилегированных операций по умолчанию.
inline constexpr const char* kDefaultAuditLogPath = "/var/log/zae-audit.log";

/// Типы кадров.
enum class FrameType : std::uint16_t {
    /// Рукопожатие клиента: объявление версии протокола.
    Hello = 0x0001,
    /// Подтверждение рукопожатия помощником.
    HelloAck = 0x0002,
    /// Ошибка: код в поле ErrorCode, описание в поле Message.
    Error = 0x0003,
    /// Запрос клиента: команда в поле CommandId.
    Request = 0x0010,
    /// Ответ помощника на запрос.
    Response = 0x0011,
    /// Событие помощника (уведомление об изменении состояния).
    Event = 0x0012,
};

/// Коды ошибок протокола.
enum class ErrorCode : std::uint32_t {
    /// Ошибки нет.
    None = 0,
    /// Внутренняя ошибка помощника.
    Internal = 1,
    /// Версия протокола клиента не поддерживается.
    VersionMismatch = 2,
    /// Размер сообщения превышает предел.
    MessageTooLarge = 3,
    /// Рукопожатие не получено за отведённое время.
    HandshakeTimeout = 4,
    /// Подключившийся процесс не авторизован.
    Unauthorized = 5,
    /// Превышен предел частоты подключений или команд.
    RateLimited = 6,
    /// Команда не распознана.
    UnknownCommand = 7,
    /// Кадр повреждён или нарушает порядок обмена.
    InvalidFrame = 8,
    /// Конфигурация отклонена проверкой безопасности.
    ConfigRejected = 9,
    /// Конфигурация больше предельного размера.
    ConfigTooLarge = 10,
    /// Сессия с указанным идентификатором не найдена.
    UnknownSession = 11,
    /// Сокет помощника недоступен.
    SocketUnavailable = 12,
    /// Команда не поддерживается этой версией помощника.
    UnsupportedCommand = 13,
};

/// Команды клиента.
enum class CommandId : std::uint32_t {
    /// Список активных сессий.
    ListSessions = 1,
    /// Подключение по конфигурации.
    Connect = 2,
    /// Отключение сессии.
    Disconnect = 3,
    /// Состояние конкретной сессии.
    SessionState = 4,
    /// Проверка живости соединения.
    Ping = 5,
};

/// Идентификаторы полей тела кадра.
///
/// Числовые поля кодируются четырьмя байтами в сетевом порядке,
/// 64-битные — восемью. Строковые поля содержат UTF-8 без нулевого
/// завершающего байта.
enum class FieldId : std::uint16_t {
    /// Имя клиента (строка).
    ClientName = 1,
    /// Имя помощника (строка).
    ServerName = 2,
    /// Версия протокола (uint32).
    ProtocolVersion = 3,
    /// Код ошибки (uint32).
    ErrorCode = 4,
    /// Текст описания (строка).
    Message = 5,
    /// Идентификатор команды (uint32).
    CommandId = 6,
    /// Статус ответа: 0 — успех, иначе код ошибки (uint32).
    Status = 7,
    /// Идентификатор профиля (строка).
    ProfileId = 8,
    /// Конфигурация .ovpn (строка).
    Config = 9,
    /// Имя пользователя (строка).
    Username = 10,
    /// Пароль (строка, секрет).
    Password = 11,
    /// Ответ на challenge (строка, секрет).
    ChallengeResponse = 12,
    /// Идентификатор сессии (строка).
    SessionId = 13,
    /// Состояние сессии (uint32).
    SessionState = 14,
    /// Идентификатор профиля сессии (строка).
    SessionProfileId = 15,
    /// Принято байт (uint64).
    BytesIn = 16,
    /// Отправлено байт (uint64).
    BytesOut = 17,
    /// Имя интерфейса туннеля (строка).
    TunnelInterface = 18,
    /// Состояние системного DNS: applied, conflict, split или none (строка).
    TunnelDnsState = 19,
    /// Адреса DNS туннеля через запятую (строка).
    TunnelDnsServers = 20,
    /// Адреса тун-интерфейса через запятую (строка).
    TunnelAddresses = 21,
    /// Маршруты туннеля через запятую (строка).
    TunnelRoutes = 22,
    /// MTU тун-интерфейса (uint32).
    TunnelMtu = 23,
};

/// Состояния сессии в протоколе.
///
/// Значения совпадают с порядком состояний в zae::core::SessionState,
/// чтобы адаптер не переупорядочивал значения при преобразовании.
enum class SessionStateKind : std::uint32_t {
    Disconnected = 0,
    Connecting = 1,
    Connected = 2,
    Disconnecting = 3,
    Error = 4,
};

/// Возвращает текстовое имя типа кадра.
const char* toString(FrameType type);

/// Возвращает текстовое имя кода ошибки.
const char* toString(ErrorCode code);

/// Возвращает текстовое имя команды.
const char* toString(CommandId command);

/// Возвращает текстовое имя состояния сессии.
const char* toString(SessionStateKind state);

} // namespace zae::ipc
