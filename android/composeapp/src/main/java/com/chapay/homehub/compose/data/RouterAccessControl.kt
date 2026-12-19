package com.chapay.homehub.compose.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Хмара камер і батьківський контроль на RouterOS 7 (REST).
 *
 * Схема на роутері (усе з коментарями, щоб застосунок знаходив своє):
 *  - filter forward `cameras-cloud-block`: drop src-address-list=cameras -> WAN.
 *    Відкрити хмару = вимкнути правило; авто-закриття - scheduler `hh-cloud-close`.
 *  - mangle prerouting `HHS|<MAC>|mark`: мітка з'єднань дитячого пристрою hhk-<MAC>;
 *    mangle forward `HHS|<MAC>|ul` / `|dl`: лічильники трафіку до/з інтернету
 *    (обнуляє щоночі scheduler `hh-daily-reset`).
 *  - defconf fasttrack отримує connection-mark=no-mark: позначені з'єднання
 *    (діти, камери) не обходять filter, тож розклад рве навіть уже відкриті сесії.
 *  - filter forward перед fasttrack:
 *      `HHS|<MAC>|bonus` accept  /  `HHS|<MAC>|pause` reject   (ручні, найвище)
 *      `HHS|<MAC>|acc` accept time=<вікно>  ×N
 *      `HHS|<MAC>|rej` reject                                   (решта часу)
 *    Пауза/бонус на час - scheduler `hh-pause-<mac>` / `hh-bonus-<mac>`, що прибирає
 *    правило й себе. Розклад живе в параметрі time правил (час роутера, NTP).
 * Тексти значень - лише перевірені MAC/IP і числа, тож у скрипти scheduler не
 * потрапляє нічого довільного.
 */
class RouterAccessControl(private val c: RouterOsClient) {

    // ---- Читання -------------------------------------------------------------

    fun fetch(nowMs: Long = System.currentTimeMillis()): RouterAccessState {
        val filter = c.getArray("/ip/firewall/filter").objects()
        val mangle = c.getArray("/ip/firewall/mangle").objects()
        val sched = runCatching { c.getArray("/system/scheduler").objects() }.getOrDefault(emptyList())
        val lists = c.getArray("/ip/firewall/address-list").objects()
        val clockObj = runCatching { c.getObject("/system/clock") }.getOrNull()

        val schedUntil = sched.associate { it.optString("name") to parseUntil(it.optString("comment")) }

        val cloudRule = filter.firstOrNull { it.optString("comment") == CLOUD_RULE }
        val cameraIps = lists.filter { it.optString("list") == CAMERAS_LIST && it.optString("disabled") != "true" }
            .map { it.optString("address") }.toSet()
        val cloud = CameraCloudState(
            ruleExists = cloudRule != null,
            open = cloudRule?.optString("disabled") == "true",
            untilSec = if (cloudRule?.optString("disabled") == "true") schedUntil[CLOUD_SCHED] else null,
            cameraIps = cameraIps,
        )

        // Батьківський контроль: керований = має mangle-мітку.
        val devices = linkedMapOf<String, ParentalDevice>()
        mangle.forEach { r ->
            val (mac, kind) = hhs(r.optString("comment")) ?: return@forEach
            val cur = devices[mac] ?: ParentalDevice(mac)
            val bytes = r.optString("bytes").toLongOrNull() ?: 0L
            devices[mac] = when (kind) {
                "ul" -> cur.copy(upBytes = bytes)
                "dl" -> cur.copy(downBytes = bytes)
                else -> cur
            }
        }
        filter.forEach { r ->
            val (mac, kind) = hhs(r.optString("comment")) ?: return@forEach
            if (r.optString("disabled") == "true") return@forEach
            val cur = devices[mac] ?: ParentalDevice(mac)
            val tag = mac.replace(":", "").lowercase()
            devices[mac] = when (kind) {
                "acc" -> AccessSchedule.fromRosTime(r.optString("time"))?.let { cur.copy(windows = cur.windows + it) } ?: cur
                "rej" -> cur.copy(restricted = true)
                "pause" -> cur.copy(paused = true, pauseUntilSec = schedUntil["$PAUSE_SCHED$tag"])
                "bonus" -> cur.copy(bonus = true, bonusUntilSec = schedUntil["$BONUS_SCHED$tag"])
                else -> cur
            }
        }

        val clock = clockObj?.let { o ->
            AccessSchedule.parseClock(o.optString("date"), o.optString("time"))
                ?.let { RouterClock(it, nowMs, o.optString("time-zone-name")) }
        }
        return RouterAccessState(
            loaded = true,
            cloud = cloud,
            parental = devices.filterKeys { it != CAMERAS_KEY },
            kidsDnsIps = lists.filter { it.optString("list") == KIDS_LIST && it.optString("disabled") != "true" }
                .map { it.optString("address") }.toSet(),
            clock = clock,
            fetchedAtMs = nowMs,
        )
    }

    // ---- Хмара камер -----------------------------------------------------------

    fun setCloud(open: Boolean, minutes: Int?) {
        ensureInfra()
        ensureCamerasMark()
        val rule = ensureCloudRule()
        removeScheduler(CLOUD_SCHED)
        if (open) {
            c.patch("/ip/firewall/filter/$rule", JSONObject().put("disabled", "true"))
            if (minutes != null && minutes > 0) {
                addOneShot(
                    CLOUD_SCHED, minutes,
                    "/ip firewall filter enable [find comment=\"$CLOUD_RULE\"]; " +
                        ":foreach i in=[/ip firewall address-list find list=$CAMERAS_LIST] do={" +
                        ":local a [/ip firewall address-list get \$i address]; " +
                        "/ip firewall connection remove [find where src-address~(\"^\" . \$a . \":\")]}; " +
                        "/system scheduler remove [find name=\"$CLOUD_SCHED\"]",
                )
            }
        } else {
            c.patch("/ip/firewall/filter/$rule", JSONObject().put("disabled", "false"))
            val ips = c.getArray("/ip/firewall/address-list", mapOf("list" to CAMERAS_LIST)).objects()
                .map { it.optString("address") }
            killConnections(ips)
        }
    }

    fun setCamera(mac: String, ip: String, name: String, isCamera: Boolean) {
        setListMember(CAMERAS_LIST, mac, ip, name, isCamera)
        if (isCamera) {
            ensureInfra()
            ensureCamerasMark()
            ensureCloudRule()
        }
    }

    fun setKidsDns(mac: String, ip: String, name: String, on: Boolean) =
        setListMember(KIDS_LIST, mac, ip, name, on)

    // ---- Батьківський контроль -----------------------------------------------

    /** windows == null - без розкладу (лише керування паузою/бонусом). */
    fun setSchedule(mac: String, windows: List<AccessWindow>?) {
        val fresh = ensureManaged(mac)
        removeFilter(mac, "acc")
        removeFilter(mac, "rej")
        if (windows != null) {
            windows.filter { it.days.isNotEmpty() && it.toMin > it.fromMin }.forEach { w ->
                addFilterBeforeFasttrack(
                    JSONObject()
                        .put("chain", "forward")
                        .put("action", "accept")
                        .put("src-mac-address", mac)
                        .put("out-interface-list", "WAN")
                        .put("time", AccessSchedule.toRosTime(w))
                        .put("comment", "$HHS$mac|acc"),
                )
            }
            addFilterBeforeFasttrack(rejectRule(mac, "rej"))
        }
        // Щойно взятий під контроль: старі з'єднання ще без мітки (могли піти у
        // fasttrack повз розклад) - рвемо, пристрій одразу перепідключиться.
        if (fresh) killConnections(listOfNotNull(leaseIp(mac)))
    }

    fun pause(mac: String, minutes: Int?) {
        ensureManaged(mac)
        clearManual(mac)
        addFilterTop(rejectRule(mac, "pause"))
        if (minutes != null && minutes > 0) {
            val name = PAUSE_SCHED + tag(mac)
            addOneShot(name, minutes, removeScript(mac, "pause", name))
        }
        killConnections(listOfNotNull(leaseIp(mac)))
    }

    fun bonus(mac: String, minutes: Int) {
        ensureManaged(mac)
        clearManual(mac)
        addFilterTop(
            JSONObject()
                .put("chain", "forward")
                .put("action", "accept")
                .put("src-mac-address", mac)
                .put("out-interface-list", "WAN")
                .put("comment", "$HHS$mac|bonus"),
        )
        val name = BONUS_SCHED + tag(mac)
        // Коли бонус спливає - рвемо сесії, інакше вже відкрите відео йшло б далі.
        addOneShot(name, minutes, removeScript(mac, "bonus", name) + killScript(leaseIp(mac)))
    }

    /** Зняти паузу або бонус - повернутися до розкладу. */
    fun clearManual(mac: String) {
        removeFilter(mac, "pause")
        removeFilter(mac, "bonus")
        removeScheduler(PAUSE_SCHED + tag(mac))
        removeScheduler(BONUS_SCHED + tag(mac))
    }

    /** Повністю прибрати пристрій із батьківського контролю. */
    fun unmanage(mac: String) {
        clearManual(mac)
        c.getArray("/ip/firewall/filter").objects()
            .filter { hhs(it.optString("comment"))?.first == mac }
            .forEach { c.delete("/ip/firewall/filter/${it.getString(".id")}") }
        c.getArray("/ip/firewall/mangle").objects()
            .filter { hhs(it.optString("comment"))?.first == mac }
            .forEach { c.delete("/ip/firewall/mangle/${it.getString(".id")}") }
    }

    // ---- Інфраструктура ------------------------------------------------------

    /** fasttrack лише для неміченого трафіку + нічне обнулення лічильників. */
    private fun ensureInfra() {
        c.getArray("/ip/firewall/filter").objects()
            .filter { it.optString("action") == "fasttrack-connection" && it.optString("chain") == "forward" }
            .filter { it.optString("connection-mark").isBlank() }
            .forEach { c.patch("/ip/firewall/filter/${it.getString(".id")}", JSONObject().put("connection-mark", "no-mark")) }
        val hasReset = c.getArray("/system/scheduler", mapOf("name" to DAILY_RESET)).length() > 0
        if (!hasReset) {
            c.put(
                "/system/scheduler",
                JSONObject()
                    .put("name", DAILY_RESET)
                    .put("start-time", "00:00:00")
                    .put("interval", "1d")
                    .put("policy", "read,write,test")
                    .put("on-event", "/ip firewall mangle reset-counters [find comment~\"^HHS\"]")
                    .put("comment", "HomeHub: обнулення лічильників батьківського контролю"),
            )
        }
    }

    /** true - мітку створено щойно (пристрій тільки-но взято під контроль). */
    private fun ensureManaged(mac: String): Boolean {
        ensureInfra()
        val existing = c.getArray("/ip/firewall/mangle").objects().mapNotNull { hhs(it.optString("comment")) }
            .filter { it.first == mac }.map { it.second }.toSet()
        val mark = MARK_PREFIX + tag(mac)
        if ("mark" !in existing) {
            c.put(
                "/ip/firewall/mangle",
                JSONObject()
                    .put("chain", "prerouting")
                    .put("src-mac-address", mac)
                    .put("connection-state", "new")
                    .put("action", "mark-connection")
                    .put("new-connection-mark", mark)
                    .put("passthrough", "yes")
                    .put("comment", "$HHS$mac|mark"),
            )
        }
        if ("ul" !in existing) {
            c.put(
                "/ip/firewall/mangle",
                JSONObject().put("chain", "forward").put("connection-mark", mark)
                    .put("out-interface-list", "WAN").put("action", "passthrough").put("comment", "$HHS$mac|ul"),
            )
        }
        if ("dl" !in existing) {
            c.put(
                "/ip/firewall/mangle",
                JSONObject().put("chain", "forward").put("connection-mark", mark)
                    .put("in-interface-list", "WAN").put("action", "passthrough").put("comment", "$HHS$mac|dl"),
            )
        }
        return "mark" !in existing
    }

    /** Мітка для камер - щоб закриття хмари рвало й уже fasttrack-нуті з'єднання. */
    private fun ensureCamerasMark() {
        val exists = c.getArray("/ip/firewall/mangle", mapOf("comment" to "$HHS$CAMERAS_KEY|mark")).length() > 0
        if (!exists) {
            c.put(
                "/ip/firewall/mangle",
                JSONObject()
                    .put("chain", "prerouting")
                    .put("src-address-list", CAMERAS_LIST)
                    .put("connection-state", "new")
                    .put("action", "mark-connection")
                    .put("new-connection-mark", "hh-cam")
                    .put("passthrough", "yes")
                    .put("comment", "$HHS$CAMERAS_KEY|mark"),
            )
        }
    }

    private fun ensureCloudRule(): String {
        c.getArray("/ip/firewall/filter", mapOf("comment" to CLOUD_RULE)).objects().firstOrNull()
            ?.let { return it.getString(".id") }
        return addFilterBeforeFasttrack(
            JSONObject()
                .put("chain", "forward")
                .put("action", "drop")
                .put("src-address-list", CAMERAS_LIST)
                .put("out-interface-list", "WAN")
                .put("comment", CLOUD_RULE),
        )
    }

    // ---- Допоміжне -------------------------------------------------------------

    private fun rejectRule(mac: String, kind: String) = JSONObject()
        .put("chain", "forward")
        .put("action", "reject")
        .put("reject-with", "icmp-admin-prohibited")
        .put("src-mac-address", mac)
        .put("out-interface-list", "WAN")
        .put("comment", "$HHS$mac|$kind")

    /** Додає правило перед defconf fasttrack (кінець «нашого» блоку). */
    private fun addFilterBeforeFasttrack(body: JSONObject): String {
        val anchor = c.getArray("/ip/firewall/filter").objects()
            .firstOrNull { it.optString("chain") == "forward" && it.optString("action") == "fasttrack-connection" }
            ?.optString(".id")
        return addFilter(body, anchor)
    }

    /** Ручні правила (пауза/бонус) - перед першим правилом розкладу, інакше перед fasttrack. */
    private fun addFilterTop(body: JSONObject): String {
        val all = c.getArray("/ip/firewall/filter").objects().filter { it.optString("chain") == "forward" }
        val anchor = (
            all.firstOrNull { hhs(it.optString("comment"))?.second in setOf("acc", "rej") }
                ?: all.firstOrNull { it.optString("action") == "fasttrack-connection" }
            )?.optString(".id")
        return addFilter(body, anchor)
    }

    private fun addFilter(body: JSONObject, before: String?): String {
        if (before.isNullOrBlank()) return idOf(c.put("/ip/firewall/filter", body))
        // place-before у REST PUT підтримується не всіма збірками - тоді add + move.
        return runCatching { idOf(c.put("/ip/firewall/filter", JSONObject(body.toString()).put("place-before", before))) }
            .getOrElse {
                val id = idOf(c.put("/ip/firewall/filter", body))
                runCatching { c.post("/ip/firewall/filter/move", JSONObject().put("numbers", id).put("destination", before)) }
                id
            }
    }

    private fun idOf(res: Any?): String = when (res) {
        is JSONObject -> res.optString(".id").ifBlank { res.optString("ret") }
        is JSONArray -> res.optJSONObject(0)?.optString(".id").orEmpty()
        else -> ""
    }.ifBlank { throw RouterOsException("Роутер не повернув id нового правила") }

    private fun removeFilter(mac: String, kind: String) {
        c.getArray("/ip/firewall/filter", mapOf("comment" to "$HHS$mac|$kind")).objects()
            .forEach { c.delete("/ip/firewall/filter/${it.getString(".id")}") }
    }

    private fun removeScheduler(name: String) {
        c.getArray("/system/scheduler", mapOf("name" to name)).objects()
            .forEach { c.delete("/system/scheduler/${it.getString(".id")}") }
    }

    /**
     * Одноразове завдання через [minutes] хвилин. Без start-time RouterOS бере
     * поточний час, тож спрацює через interval незалежно від правильності годинника.
     * У коментарі - очікуваний момент (Unix-секунди) для відліку в застосунку.
     */
    private fun addOneShot(name: String, minutes: Int, script: String) {
        val until = System.currentTimeMillis() / 1000 + minutes * 60L
        c.put(
            "/system/scheduler",
            JSONObject()
                .put("name", name)
                .put("interval", "${minutes}m")
                .put("policy", "read,write,test")
                .put("on-event", script)
                .put("comment", "HH|until=$until"),
        )
    }

    private fun removeScript(mac: String, kind: String, schedName: String) =
        "/ip firewall filter remove [find comment=\"$HHS$mac|$kind\"]; /system scheduler remove [find name=\"$schedName\"]; "

    private fun killScript(ip: String?) =
        if (ip == null) "" else "/ip firewall connection remove [find where src-address~\"^$ip:\"]; "

    /** Рве відкриті з'єднання пристроїв (інакше fasttrack-нуті сесії живуть далі). */
    private fun killConnections(ips: List<String>) {
        val script = ips.filter { IPV4.matches(it) }.joinToString("") { killScript(it) }
        if (script.isBlank()) return
        runCatching { c.post("/execute", JSONObject().put("script", script)) }
    }

    private fun leaseIp(mac: String): String? =
        c.getArray("/ip/dhcp-server/lease", mapOf("mac-address" to mac)).objects()
            .map { it.optString("active-address").ifBlank { it.optString("address") } }
            .firstOrNull { IPV4.matches(it) }

    /** Додає/прибирає IP пристрою в address-list; IP закріплюється за MAC. */
    private fun setListMember(list: String, mac: String, ip: String, name: String, member: Boolean) {
        if (!IPV4.matches(ip)) throw RouterOsException("У пристрою нема IPv4-адреси")
        val existing = c.getArray("/ip/firewall/address-list", mapOf("list" to list)).objects()
            .filter { it.optString("address") == ip }
        if (!member) {
            existing.forEach { c.delete("/ip/firewall/address-list/${it.getString(".id")}") }
            return
        }
        // Список за IP - отже адреса має бути постійною: закріплюємо DHCP-ліз.
        c.getArray("/ip/dhcp-server/lease", mapOf("mac-address" to mac)).objects()
            .firstOrNull { it.optString("dynamic") == "true" }
            ?.let { c.post("/ip/dhcp-server/lease/make-static", JSONObject().put(".id", it.getString(".id"))) }
        if (existing.isEmpty()) {
            c.put(
                "/ip/firewall/address-list",
                JSONObject().put("list", list).put("address", ip).put("comment", name.take(40).ifBlank { mac }),
            )
        }
    }

    companion object {
        const val CLOUD_RULE = "cameras-cloud-block"
        const val CAMERAS_LIST = "cameras"
        const val KIDS_LIST = "kids"
        private const val CAMERAS_KEY = "cameras"
        private const val HHS = "HHS|"
        private const val CLOUD_SCHED = "hh-cloud-close"
        private const val PAUSE_SCHED = "hh-pause-"
        private const val BONUS_SCHED = "hh-bonus-"
        private const val DAILY_RESET = "hh-daily-reset"
        private const val MARK_PREFIX = "hhk-"
        private val IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$")

        private fun tag(mac: String) = mac.replace(":", "").lowercase()

        /** "HHS|AA:BB:..|kind" -> (MAC, kind); "HHS|cameras|mark" -> ("cameras", "mark"). */
        fun hhs(comment: String): Pair<String, String>? {
            if (!comment.startsWith(HHS)) return null
            val p = comment.split('|')
            if (p.size != 3) return null
            val key = if (p[1] == CAMERAS_KEY) CAMERAS_KEY else RouterRepository.normMac(p[1]) ?: return null
            return key to p[2]
        }

        fun parseUntil(comment: String): Long? =
            Regex("until=(\\d+)").find(comment)?.groupValues?.get(1)?.toLongOrNull()
    }
}

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
