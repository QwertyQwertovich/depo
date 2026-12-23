package de.telemetry

import java.util.Locale

/** Русский для русскоязычных телефонов, английский для всех остальных. */
val RU_UI: Boolean get() = Locale.getDefault().language in setOf("ru", "be", "uk", "kk")
val UI_LOCALE: Locale get() = if (RU_UI) Locale("ru") else Locale.ENGLISH

fun tr(ru: String, en: String): String = if (RU_UI) ru else en
