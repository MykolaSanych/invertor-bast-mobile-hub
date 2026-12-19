# Вкладка «Роутер» v3 — MikroTik hEX S через REST API

Замінює керування OpenWrt (Koren) по SSH. Старий код — `Budynok/_snapshots/router_tab_openwrt_ssh_2026-12-12/`.
Код: `composeapp/.../data/RouterOsClient.kt`, `RouterRepository.kt`, `RouterModels.kt`, `ui/RouterViewModel.kt`, `ui/screens/RouterScreen.kt`.
Збірка 12 грудня 2026 р. — успішна, на телефон не встановлено; на живому RouterOS не перевірялось (MikroTik вимкнений).

## Що вміє

| Блок | Джерело RouterOS (REST) |
|---|---|
| Огляд: модель, версія, аптайм, CPU %, RAM, температура, напруга живлення, WAN (PPPoE) і його IP, LAN IP | `/system/resource`, `/system/health`, `/interface`, `/ip/address`, `/interface/pppoe-client` |
| Трафік у реальному часі (Інтернет / Локальна / Контейнери / Tailscale / ZeroTier) | лічильники `rx-byte/tx-byte` з `/interface`, швидкість — з дельт кожні 3 с |
| Пристрої: IP, ім'я, псевдонім, онлайн, закріплений IP, заблокований | `/ip/dhcp-server/lease` + `/ip/arp` |
| Псевдонім | `comment` DHCP-ліза |
| Закріпити IP / зняти | `make-static` + `address` (або новий статичний ліз) / видалення статичного ліза |
| Блокувати пристрій | `/ip/firewall/raw` prerouting `drop src-mac-address=…`, коментар `HOMEHUB_BLOCK` |
| Тест швидкості інтернету | роутер сам завантажує 25 МБ (`/tool/fetch output=none`), телефон міряє час |
| Пінг із роутера | `/ping count=4` |
| Сервіси: контейнери (mosquitto, telemetry) + сервер Budynok (MQTT, хто офлайн) | `/container`, `http://10.27.72.1:8080/api/health` |
| Журнал роутера: помилки/попередження, PPPoE, контейнери, DHCP (20 останніх) | `/log` (раз на 30 с) |
| Налаштування: ім'я (identity), закріплений сертифікат, перезавантаження | `/system/identity/set`, `/system/reboot` |

Не перенесено з OpenWrt: Wi-Fi (у hEX S його немає — мережу роздає Koren), облік трафіку по клієнтах (nlbwmon), локальний тест телефон↔роутер.

## Безпека

- Окремий користувач `homehub` (не admin), група без `sensitive`/`policy`/`password`/`ssh`/`winbox`.
- HTTPS (www-ssl), сертифікат самопідписаний → **закріплення відбитка SHA-256 при першому з'єднанні** (TOFU). Зміна сертифіката = помилка з'єднання, доки в налаштуваннях вкладки не натиснути «Забути сертифікат».
- www-ssl доступний лише з LAN і Tailscale.
- Усі значення йдуть у REST JSON-ом (жодного shell), MAC/IP перевіряються регулярними виразами.

## Налаштування RouterOS (виконати на MikroTik)

```
# 1) Сертифікат для www-ssl
/certificate add name=homehub-ca common-name=homehub-ca key-usage=key-cert-sign,crl-sign days-valid=3650
/certificate sign homehub-ca
/certificate add name=router-www common-name=10.27.72.1 subject-alt-name=IP:10.27.72.1 days-valid=3650
/certificate sign router-www ca=homehub-ca
/ip service set www-ssl certificate=router-www disabled=no address=10.27.72.0/24,100.64.0.0/10

# 2) Група й користувач застосунку
/user group add name=homehub policy=read,write,test,reboot,rest-api,!local,!telnet,!ssh,!ftp,!winbox,!web,!sniff,!sensitive,!api,!romon,!password,!policy
/user add name=homehub group=homehub password=<довгий випадковий пароль> comment="HomeHub app (REST)"
```

**Не перевірено на живому RouterOS 7.25** (роутер вимкнений): точний набір політик, якого вимагає REST. Перший запит після налаштування покаже:
- якщо RouterOS не приймає політику `rest-api` у команді — прибрати її і додати `api` (у частині версій 7.x REST авторизується політикою `api`);
- якщо дія повертає «Користувачу роутера бракує прав» — RouterOS назве політику в тексті помилки; додати її до групи `homehub` (ймовірний кандидат — `ftp` для `/tool/fetch`).

Порти 1883/8080 для застосунку — dst-nat з `10.27.72.1` (див. `Budynok/server/README.md`).

## Налаштування в застосунку

«Налаштування» → «Роутер (MikroTik, REST API)»: адреса `10.27.72.1`, порт `443`, користувач `homehub`, пароль, HTTPS увімкнено.
Старі значення OpenWrt (192.168.1.1:22, root) скидаються автоматично при першому запуску нової версії.
