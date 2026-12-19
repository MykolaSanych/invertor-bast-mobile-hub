package com.chapay.homehub.otaflasher

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Properties

/**
 * Відкриття портів адміністрування роутера (OpenWRT) для ZeroTier-підмережі.
 *
 * Логіка: телефон у домашній мережі 192.168.1.x заходить по SSH на роутер
 * (root/admin) і додає firewall-правило, яке пускає TCP 22/80/443 з ZeroTier-
 * підмережі 192.168.192.0/24. Після цього роутер можна адмініструвати віддалено
 * через ZeroTier (повертальний маршрут уже працює - через хаб HomeHub, як і до
 * решти LAN-вузлів).
 *
 * Правило додається в КОЖНУ зону фаєрвола (ztadm_<zone>) - так воно спрацює
 * незалежно від того, якою зоною (wan/lan/custom) трафік ZeroTier заходить на
 * роутер. Усі правила жорстко обмежені src_ip = ZeroTier-підмережі, тож назовні
 * (в інтернет) нічого не відкривається. Запуск ідемпотентний: попередні
 * ztadm_*-правила спершу прибираються.
 */
object RouterAdmin {

    const val HOST = "192.168.1.1"
    const val USER = "root"
    const val PASSWORD = "admin"
    const val ZT_SUBNET = "192.168.192.0/24"
    const val ADMIN_PORTS = "22 80 443"

    sealed class Result {
        data class Success(val exitStatus: Int) : Result()
        data class Failure(val message: String) : Result()
    }

    // Віддалений sh-скрипт. Без set -e: 'uci delete' неіснуючого - нормальна
    // ситуація і не має вважатись помилкою.
    private val remoteScript = """
        ZT="$ZT_SUBNET"
        PORTS="$ADMIN_PORTS"
        echo "[*] Роутер: ${'$'}(. /etc/openwrt_release 2>/dev/null; echo "${'$'}DISTRIB_DESCRIPTION")"
        if ! command -v uci >/dev/null 2>&1; then
            echo "[ERR] uci не знайдено - це не схоже на OpenWRT. Нічого не змінено."
            exit 20
        fi
        zones=${'$'}(uci show firewall 2>/dev/null | awk -F'[.=]' '/=zone${'$'}/{print ${'$'}2}')
        if [ -z "${'$'}zones" ]; then
            echo "[ERR] Не знайдено жодної зони фаєрвола. Нічого не змінено."
            exit 21
        fi
        echo "[*] Зони фаєрвола:"
        for z in ${'$'}zones; do
            zn=${'$'}(uci -q get firewall.${'$'}z.name); [ -z "${'$'}zn" ] && zn=${'$'}z
            echo "    - ${'$'}zn (networks: ${'$'}(uci -q get firewall.${'$'}z.network))"
        done
        # Ідемпотентно прибрати попередні наші правила
        for z in ${'$'}zones; do
            zn=${'$'}(uci -q get firewall.${'$'}z.name); [ -z "${'$'}zn" ] && zn=${'$'}z
            uci -q delete firewall.ztadm_${'$'}zn 2>/dev/null
        done
        uci -q delete firewall.zt_admin 2>/dev/null
        # Додати ACCEPT-правило для ZeroTier у кожну зону
        added=0
        for z in ${'$'}zones; do
            zn=${'$'}(uci -q get firewall.${'$'}z.name); [ -z "${'$'}zn" ] && zn=${'$'}z
            sid="ztadm_${'$'}zn"
            uci set firewall.${'$'}sid="rule"
            uci set firewall.${'$'}sid.name="Allow-ZeroTier-Admin-${'$'}zn"
            uci set firewall.${'$'}sid.src="${'$'}zn"
            uci set firewall.${'$'}sid.src_ip="${'$'}ZT"
            uci set firewall.${'$'}sid.proto="tcp"
            uci set firewall.${'$'}sid.dest_port="${'$'}PORTS"
            uci set firewall.${'$'}sid.target="ACCEPT"
            uci set firewall.${'$'}sid.enabled="1"
            added=${'$'}((added+1))
        done
        uci commit firewall
        /etc/init.d/firewall reload >/dev/null 2>&1
        echo "[OK] Додано ${'$'}added правил(о) Allow-ZeroTier-Admin: TCP ${'$'}PORTS з ${'$'}ZT"
        echo "[OK] Firewall перезавантажено. Тепер роутер ${'$'}(uci -q get network.lan.ipaddr) можна відкрити через ZeroTier."
    """.trimIndent()

    /**
     * Повертальний скрипт для відкату (прибирає всі наші ztadm_*-правила).
     */
    private val revertScript = """
        zones=${'$'}(uci show firewall 2>/dev/null | awk -F'[.=]' '/=zone${'$'}/{print ${'$'}2}')
        n=0
        for z in ${'$'}zones; do
            zn=${'$'}(uci -q get firewall.${'$'}z.name); [ -z "${'$'}zn" ] && zn=${'$'}z
            if uci -q get firewall.ztadm_${'$'}zn >/dev/null 2>&1; then
                uci -q delete firewall.ztadm_${'$'}zn; n=${'$'}((n+1))
            fi
        done
        uci -q delete firewall.zt_admin 2>/dev/null
        uci commit firewall
        /etc/init.d/firewall reload >/dev/null 2>&1
        echo "[OK] Прибрано ${'$'}n правил(о) Allow-ZeroTier-Admin. Доступ з ZeroTier закрито."
    """.trimIndent()

    /** Відкрити порти адміністрування. */
    suspend fun openAdminPorts(onLog: (String) -> Unit): Result =
        runScript(remoteScript, onLog)

    /** Прибрати відкриті порти (відкат). */
    suspend fun revertAdminPorts(onLog: (String) -> Unit): Result =
        runScript(revertScript, onLog)

    private suspend fun runScript(script: String, onLog: (String) -> Unit): Result =
        withContext(Dispatchers.IO) {
            var session: Session? = null
            var channel: ChannelExec? = null
            try {
                onLog("[*] Підключення SSH до $USER@$HOST ...")
                val jsch = JSch()
                session = jsch.getSession(USER, HOST, 22).apply {
                    setPassword(PASSWORD)
                    // Домашній роутер у довіреній LAN - без перевірки host-key.
                    val cfg = Properties()
                    cfg["StrictHostKeyChecking"] = "no"
                    // OpenWRT/dropbear - сумісність зі старими алгоритмами.
                    cfg["PreferredAuthentications"] = "password,keyboard-interactive"
                    setConfig(cfg)
                    connect(8000)
                }
                onLog("[*] З'єднання встановлено. Виконую команди на роутері...")

                channel = (session.openChannel("exec") as ChannelExec).apply {
                    setCommand(script)
                    setPty(false)
                }
                val stdout = channel.inputStream
                val stderr = channel.errStream
                channel.connect()

                val out = ByteArrayOutputStream()
                val err = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (true) {
                    while (stdout.available() > 0) {
                        val n = stdout.read(buf); if (n < 0) break; out.write(buf, 0, n)
                    }
                    while (stderr.available() > 0) {
                        val n = stderr.read(buf); if (n < 0) break; err.write(buf, 0, n)
                    }
                    if (channel.isClosed && stdout.available() == 0 && stderr.available() == 0) break
                    Thread.sleep(60)
                }
                // Віддати накопичений вивід рядками.
                out.toString("UTF-8").lineSequence().forEach { if (it.isNotBlank()) onLog(it) }
                err.toString("UTF-8").lineSequence().forEach { if (it.isNotBlank()) onLog("stderr: $it") }

                val code = channel.exitStatus
                if (code == 0) Result.Success(code)
                else Result.Failure("роутер повернув код $code")
            } catch (e: Exception) {
                Result.Failure(e.message ?: e.javaClass.simpleName)
            } finally {
                runCatching { channel?.disconnect() }
                runCatching { session?.disconnect() }
            }
        }
}
