package com.kingzcheung.xime.ui.keyboard

/** 固定在空格左侧的逗号；跟随当前标点宽度。 */
internal fun spaceComma(fullWidth: Boolean, english: Boolean = false, japanese: Boolean = false): String =
    if (english || !fullWidth) "," else if (japanese) "、" else "，"

/**
 * 字母键帽这次显示大写吗（只管显示，送出的字母不变）：「字母键显示大写」一律大写；
 * 「中文键盘字母显示大写」只在中文（非英文模式）时大写，英文照 Shift，一看键帽就知道是中文还是英文。
 */
internal fun letterLabelsUppercase(prefs: KeyboardInputPreferences, ascii: Boolean, profile: com.kingzcheung.xime.settings.InputProfile): Boolean =
    prefs.uppercaseKeyLabels || prefs.chineseUppercaseKeyLabels && !ascii &&
        profile.language == com.kingzcheung.xime.settings.InputLanguage.CHINESE
