package com.chapay.homehub.compose.data

/**
 * Вкладки головного пейджера. Порядок і видимість - у налаштуваннях
 * (AppConfig.tabOrder / hiddenTabs, рядки id через кому), тож нова вкладка в
 * майбутньому сама з'явиться в кінці, нічого не ламаючи в збережених налаштуваннях.
 */
enum class MainTab(val id: String, val title: String) {
    JOURNAL("journal", "Журнал"),
    SCHEME("scheme", "Схема"),
    DASHBOARD("dashboard", "Дім"),
    ROUTER("router", "Роутер"),
    CAMERAS("cameras", "Камери"),
    // "Графік" - повернутий на 90° екран, крізь який свайп пейджера не проходить,
    // тож типово він крайній правий (звідти - лише тапом по крапочках).
    ENERGY("energy", "Графік"),
    ;

    companion object {
        /** "Дім" приховати не можна: лише з нього відкриваються налаштування. */
        val ALWAYS_VISIBLE = DASHBOARD

        val DEFAULT_ORDER: List<MainTab> = entries.toList()

        fun byId(id: String): MainTab? = entries.firstOrNull { it.id == id.trim() }

        /** Повний порядок усіх вкладок: збережений + відсутні (нові) у кінці. */
        fun order(saved: String): List<MainTab> {
            val parsed = saved.split(',').mapNotNull { byId(it) }.distinct()
            return parsed + entries.filter { it !in parsed }
        }

        fun hidden(saved: String): Set<MainTab> =
            saved.split(',').mapNotNull { byId(it) }.filter { it != ALWAYS_VISIBLE }.toSet()

        /** Вкладки, що реально показуються, у потрібному порядку (завжди містить "Дім"). */
        fun visible(order: String, hidden: String): List<MainTab> {
            val h = hidden(hidden)
            return order(order).filter { it !in h }
        }

        fun encode(tabs: Iterable<MainTab>): String = tabs.joinToString(",") { it.id }
    }
}
