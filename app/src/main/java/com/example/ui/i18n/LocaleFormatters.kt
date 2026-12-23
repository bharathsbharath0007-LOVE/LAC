package com.example.ui.i18n

import java.text.NumberFormat
import java.util.Locale

/**
 * Locale-aware formatting for numbers, INR currency, months, and dates across all 6 languages.
 */
object LocaleFormatters {

    fun localeFor(lang: AppLanguage): Locale = when (lang) {
        AppLanguage.EN -> Locale("en", "IN")
        AppLanguage.HI -> Locale("hi", "IN")
        AppLanguage.TA -> Locale("ta", "IN")
        AppLanguage.TE -> Locale("te", "IN")
        AppLanguage.ML -> Locale("ml", "IN")
        AppLanguage.KN -> Locale("kn", "IN")
    }

    fun formatInr(amount: Int, lang: AppLanguage): String {
        val nf = NumberFormat.getNumberInstance(Locale("en", "IN"))
        return "₹${nf.format(amount)}"
    }

    fun monthNames(lang: AppLanguage): List<String> = when (lang) {
        AppLanguage.EN -> listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        AppLanguage.HI -> listOf(
            "जनवरी", "फ़रवरी", "मार्च", "अप्रैल", "मई", "जून",
            "जुलाई", "अगस्त", "सितंबर", "अक्टूबर", "नवंबर", "दिसंबर"
        )
        AppLanguage.TA -> listOf(
            "ஜனவரி", "பிப்ரவரி", "மார்ச்", "ஏப்ரல்", "மே", "ஜூன்",
            "ஜூலை", "ஆகஸ்ட்", "செப்டம்பர்", "அக்டோபர்", "நவம்பர்", "டிசம்பர்"
        )
        AppLanguage.TE -> listOf(
            "జనవరి", "ఫిబ్రవరి", "మార్చి", "ఏప్రిల్", "మే", "జూన్",
            "జులై", "ఆగస్టు", "సెప్టెంబర్", "అక్టోబర్", "నవంబర్", "డిసెంబర్"
        )
        AppLanguage.ML -> listOf(
            "ജനുവരി", "ഫെബ്രുവരി", "മാർച്ച്", "ഏപ്രിൽ", "മേയ്", "ജൂൺ",
            "ജൂലൈ", "ഓഗസ്റ്റ്", "സെപ്റ്റംബർ", "ഒക്ടോബർ", "നവംബർ", "ഡിസംബർ"
        )
        AppLanguage.KN -> listOf(
            "ಜನವರಿ", "ಫೆಬ್ರವರಿ", "ಮಾರ್ಚ್", "ಏಪ್ರಿಲ್", "ಮೇ", "ಜೂನ್",
            "ಜುಲೈ", "ಆಗಸ್ಟ್", "ಸೆಪ್ಟೆಂಬರ್", "ಅಕ್ಟೋಬರ್", "ನವೆಂಬರ್", "ಡಿಸೆಂಬರ್"
        )
    }

    fun formatMonthLabel(yearMonth: String, lang: AppLanguage): String {
        val parts = yearMonth.split("-")
        if (parts.size != 2) return yearMonth
        val year = parts[0]
        val monthIdx = (parts[1].toIntOrNull() ?: return yearMonth) - 1
        val names = monthNames(lang)
        val monthName = names.getOrNull(monthIdx) ?: parts[1]
        return "$monthName $year"
    }

    fun shortWeekdays(lang: AppLanguage): List<String> = when (lang) {
        AppLanguage.EN -> listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        AppLanguage.HI -> listOf("रवि", "सोम", "मंगल", "बुध", "गुरु", "शुक्र", "शनि")
        AppLanguage.TA -> listOf("ஞாயி", "திங்", "செவ்", "புத", "வியா", "வெள்", "சனி")
        AppLanguage.TE -> listOf("ఆది", "సోమ", "మంగళ", "బుధ", "గురు", "శుక్ర", "శని")
        AppLanguage.ML -> listOf("ഞായർ", "തിങ്കൾ", "ചൊവ്വ", "ബുധൻ", "വ്യാഴം", "വെള്ളി", "ശനി")
        AppLanguage.KN -> listOf("ಭಾನು", "ಸೋಮ", "ಮಂಗಳ", "ಬುಧ", "ಗುರು", "ಶುಕ್ರ", "ಶನಿ")
    }
}
