// Сетевой адаптер macOS.
//
// Ядро OpenVPN 3 Core разбирает push-опции сервера (адреса, маршруты, DNS,
// MTU) и передаёт результат приложению обратными вызовами TunBuilderBase.
// Адаптер применяет эти настройки к операционной системе:
//
//  * интерфейс utun, адреса и маршруты — штатной реализацией upstream
//    (openvpn/tun/mac/client/tunsetup.hpp);
//  * DNS — через конфигурацию primary-сетевого сервиса. Штатный механизм
//    ядра пишет адреса в динамическое хранилище (Setup:/Network/Service/...),
//    а macOS 27 такую запись откатывает.
//
// Адаптер реализует интерфейс TunProvider, поэтому подключается к сессии
// тем же способом, что и провайдер дескриптора на Android.

#pragma once

#include <memory>
#include <string>

#include "zae/core/mac_kill_switch.hpp"
#include "zae/core/tun_provider.hpp"

namespace zae::core {

/// Применяет конфигурацию туннеля к операционной системе macOS.
class MacTunAdapter final : public TunProvider {
  public:
    MacTunAdapter();
    ~MacTunAdapter() override;

    MacTunAdapter(const MacTunAdapter&) = delete;
    MacTunAdapter& operator=(const MacTunAdapter&) = delete;

    /// Применяет конфигурацию, вычисленную ядром, и создаёт utun.
    ///
    /// Возвращает дескриптор интерфейса или -1 при ошибке; в error
    /// записывается описание причины.
    ///
    /// Маршруты, полученные от сервера в push-опциях, сверяются с
    /// маршрутами других туннелей: занятые чужие маршруты не применяются,
    /// а конфликт описывается в platformState().routeWarnings.
    int establishConfig(openvpn::TunBuilderCapture& capture, std::string* error) override;

    /// Запоминает идентификатор сессии.
    ///
    /// Идентификатор нужен, чтобы отличать собственные маршруты сессии от
    /// чужих при сверке push-маршрутов.
    void setSessionId(const std::string& sessionId) override;

    /// Разрешает IPv6 в туннеле.
    ///
    /// Разрешение даёт только пользователь и только явно: без него IPv6
    /// блокируется (см. decideIpv6Policy).
    void setIpv6OptIn(bool allowed);

    /// Сообщает, что профиль требует блокировки IPv6.
    ///
    /// Соответствует директиве `block-ipv6` в конфигурации профиля.
    void setIpv6BlockRequested(bool requested);

    /// Задаёт контроллер kill switch.
    ///
    /// Адаптер сообщает контроллеру, нужно ли блокировать исходящий
    /// IPv6-трафик: без этого IPv6 ушёл бы в обход туннеля.
    void setKillSwitch(std::shared_ptr<macpf::KillSwitch> killSwitch);

    /// Убирает маршруты и адреса, восстанавливает исходные настройки DNS.
    void teardown() noexcept override;

    /// Описание применённых настроек (для журналов и диагностики).
    std::string describe() const;

    /// Сведения о настройках, применённых к системе.
    ///
    /// Содержат имя созданного интерфейса, состояние системного DNS и
    /// адреса DNS туннеля. По ним проверки и диагностика отличают туннель
    /// ZAE от других туннелей, поднятых на той же машине.
    PlatformTunnelState platformState() const override;

  private:
    struct Impl;
    Impl* impl_;
};

} // namespace zae::core
