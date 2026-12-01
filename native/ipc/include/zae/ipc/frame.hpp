// Кадры протокола версии 1: кодирование и разбор.

#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <vector>

#include "zae/ipc/protocol.hpp"

namespace zae::ipc {

/// Одно поле тела кадра.
struct Field {
    /// Идентификатор поля.
    FieldId id = FieldId::Message;

    /// Значение: сырые байты (строка UTF-8 или число в сетевом порядке).
    std::vector<std::uint8_t> value;
};

/// Кадр протокола.
struct Frame {
    /// Тип кадра.
    FrameType type = FrameType::Hello;

    /// Версия протокола, объявленная отправителем.
    std::uint16_t version = kProtocolVersion;

    /// Порядковый номер кадра в соединении (начинается с 1).
    std::uint32_t sequence = 0;

    /// Поля тела.
    std::vector<Field> fields;
};

/// Кодирует кадр в байты.
///
/// Возвращает false, если тело больше предельного размера либо превышен
/// предел размера одного поля.
bool encodeFrame(const Frame& frame, std::vector<std::uint8_t>& out, std::string& error);

/// Кодирует кадр в байты без проверки предельных размеров.
///
/// Используется только проверочными сценариями: так можно отправить
/// заведомо большой кадр и убедиться, что помощник закрывает соединение.
bool encodeFrameUnchecked(const Frame& frame, std::vector<std::uint8_t>& out, std::string& error);

/// Разбирает кадр из байтов.
///
/// Проверяются магическое число, версия и длина тела. При несовпадении
/// версии возвращается false с кодом ошибки VersionMismatch, при
/// превышении предельной длины — MessageTooLarge.
bool decodeFrame(const std::uint8_t* data, std::size_t size, Frame& out,
                 ErrorCode& code, std::string& error);

/// Добавляет строковое поле в кадр.
void setString(Frame& frame, FieldId id, const std::string& value);

/// Добавляет 32-битное числовое поле в кадр.
void setUint32(Frame& frame, FieldId id, std::uint32_t value);

/// Добавляет 64-битное числовое поле в кадр.
void setUint64(Frame& frame, FieldId id, std::uint64_t value);

/// Возвращает строковое поле кадра либо пустую строку.
std::string getString(const Frame& frame, FieldId id);

/// Возвращает 32-битное поле кадра либо значение по умолчанию.
std::uint32_t getUint32(const Frame& frame, FieldId id, std::uint32_t fallback = 0);

/// Возвращает 64-битное поле кадра либо значение по умолчанию.
std::uint64_t getUint64(const Frame& frame, FieldId id, std::uint64_t fallback = 0);

/// Ищет поле кадра по идентификатору.
const Field* findField(const Frame& frame, FieldId id);

} // namespace zae::ipc
