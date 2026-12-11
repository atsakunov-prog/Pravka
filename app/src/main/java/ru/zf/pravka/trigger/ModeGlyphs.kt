package ru.zf.pravka.trigger

import ru.zf.pravka.R

// Тумблер «иконки вместо букв» на плавающих кнопках: буквы «П/З/Д/Т» хозяину
// «иногда непонятно» — тогда те же пиктограммы, что в нижней ленте: перо,
// часы, галочка, гантеля. Значение кэширует служба из настроек и просит
// кнопки перечитать глиф — переключается вживую, без перезапуска.
object ModeGlyphs {
    @Volatile var icons = false

    // На кнопках — уменьшенные (_btn, 52%) версии: во всю ширину кружка
    // пиктограммы выглядели ужасно, буквы-глифы держат такой же отступ.
    // У Правки семьи (11.12.2026) на кнопке всегда перо: буква «П» родным ничего не говорит.
    fun pravka() = if (icons || ru.zf.pravka.BuildConfig.FAMILY) R.drawable.ic_mode_pravka_btn else R.drawable.ic_fab_glyph
    fun zasechka() = if (icons) R.drawable.ic_mode_zasechka_btn else R.drawable.ic_zfab_glyph
    fun raznoska() = if (icons) R.drawable.ic_mode_delo_btn else R.drawable.ic_razn_glyph

    // Зелёная кнопка теперь ЕДА (владелец: «кнопка спорта не нужна, спорт
    // наговариваю во вкладке») — буква «Е», в режиме иконок — тарелка.
    fun body() = if (icons) R.drawable.ic_mode_food_btn else R.drawable.ic_efab_glyph

    // Деньги (23.09.2026): брусковый «₽», в режиме иконок — тот же рубль штрихом.
    fun money() = if (icons) R.drawable.ic_mode_money_btn else R.drawable.ic_money_glyph
}
