package com.example.data

import com.example.ui.i18n.AppLanguage

enum class OccupationCategory {
    CIVIL_MASONRY,
    FINISHING_INTERIORS,
    HEAVY_EQUIPMENT,
    TECHNICAL_TRADES,
    GENERAL_UTILITY;

    fun localizedLabel(lang: AppLanguage): String = when (this) {
        CIVIL_MASONRY -> when (lang) {
            AppLanguage.EN -> "Civil & Masonry"
            AppLanguage.HI -> "सिविल और राजमिस्त्री"
            AppLanguage.TA -> "கட்டுமானம் மற்றும் மேசன்"
            AppLanguage.TE -> "సివిల్ & మేసన్"
            AppLanguage.ML -> "സിവിൽ & മേസൺ"
            AppLanguage.KN -> "ಸಿವಿಲ್ ಮತ್ತು ಮೇಸನ್"
        }
        FINISHING_INTERIORS -> when (lang) {
            AppLanguage.EN -> "Finishing & Interiors"
            AppLanguage.HI -> "फिनिशिंग और इंटीरियर"
            AppLanguage.TA -> "பினிஷிங் மற்றும் இன்டீரியர்"
            AppLanguage.TE -> "ఫినిషింగ్ & ఇంటీరియర్స్"
            AppLanguage.ML -> "ഫിനിഷിംഗ് & ഇന്റീരിയർ"
            AppLanguage.KN -> "ಫಿನಿಶಿಂಗ್ ಮತ್ತು ಇಂಟೀರಿಯರ್"
        }
        HEAVY_EQUIPMENT -> when (lang) {
            AppLanguage.EN -> "Heavy Equipment & Operators"
            AppLanguage.HI -> "भारी मशीनें और ऑपरेटर"
            AppLanguage.TA -> "கனரக இயந்திர ஆபரேட்டர்கள்"
            AppLanguage.TE -> "హెవీ మెషీన్ ఆపరేటర్లు"
            AppLanguage.ML -> "ഹെവി മെഷീൻ ഓപ്പറേറ്റർമാർ"
            AppLanguage.KN -> "ಭಾರೀ ಯಂತ್ರ ಆಪರೇಟರ್‌ಗಳು"
        }
        TECHNICAL_TRADES -> when (lang) {
            AppLanguage.EN -> "Technical & Trades"
            AppLanguage.HI -> "तकनीकी और कारीगर"
            AppLanguage.TA -> "தொழில்நுட்பம் மற்றும் கைவினை"
            AppLanguage.TE -> "టెక్నికల్ & ట్రేడ్స్"
            AppLanguage.ML -> "ടെക്നിക്കൽ & ട്രേഡുകൾ"
            AppLanguage.KN -> "ತಾಂತ್ರಿಕ ಮತ್ತು ವೃತ್ತಿಗಳು"
        }
        GENERAL_UTILITY -> when (lang) {
            AppLanguage.EN -> "General & Utility"
            AppLanguage.HI -> "सामान्य और सहायक"
            AppLanguage.TA -> "பொது மற்றும் உதவியாளர்"
            AppLanguage.TE -> "సాధారణ & సహాయకులు"
            AppLanguage.ML -> "പൊതുവായതും സഹായികളും"
            AppLanguage.KN -> "ಸಾಮಾನ್ಯ ಮತ್ತು ಸಹಾಯಕರು"
        }
    }
}

enum class SkillLevel(val storageValue: String) {
    UNSKILLED("UNSKILLED"),
    SKILLED("SKILLED"),
    UNSPECIFIED("");

    fun localizedLabel(lang: AppLanguage): String = when (this) {
        UNSKILLED -> when (lang) {
            AppLanguage.EN -> "Unskilled"
            AppLanguage.HI -> "अकुशल"
            AppLanguage.TA -> "திறன் சாரா"
            AppLanguage.TE -> "నైపుణ్యం లేని"
            AppLanguage.ML -> "അവിദഗ്ദ്ധൻ"
            AppLanguage.KN -> "ಕೌಶಲ್ಯರಹಿತ"
        }
        SKILLED -> when (lang) {
            AppLanguage.EN -> "Skilled"
            AppLanguage.HI -> "कुशल"
            AppLanguage.TA -> "திறன் பெற்ற"
            AppLanguage.TE -> "నైపుణ్యం గల"
            AppLanguage.ML -> "വിദഗ്ദ്ധൻ"
            AppLanguage.KN -> "ಕೌಶಲ್ಯವುಳ್ಳ"
        }
        UNSPECIFIED -> when (lang) {
            AppLanguage.EN -> "Select Skill Level"
            AppLanguage.HI -> "कौशल स्तर चुनें"
            AppLanguage.TA -> "திறன் நிலையைத் தேர்வுசெய்"
            AppLanguage.TE -> "నైపుణ్య స్థాయిని ఎంచుకోండి"
            AppLanguage.ML -> "നൈപുണ്യ നില തിരഞ്ഞെടുക്കുക"
            AppLanguage.KN -> "ಕೌಶಲ್ಯ ಮಟ್ಟವನ್ನು ಆಯ್ಕೆಮಾಡಿ"
        }
    }

    companion object {
        fun fromStorage(raw: String?): SkillLevel = when (raw?.trim()?.uppercase()) {
            "SKILLED" -> SKILLED
            "UNSKILLED" -> UNSKILLED
            else -> UNSPECIFIED
        }

        val SELECTABLE: List<SkillLevel> = listOf(UNSKILLED, SKILLED)
    }
}

data class OccupationItem(
    val canonicalName: String,
    val category: OccupationCategory,
    val translations: Map<AppLanguage, String>,
    val aliases: List<String> = emptyList()
) {
    fun localizedName(lang: AppLanguage): String =
        translations[lang]?.takeIf { it.isNotBlank() } ?: canonicalName
}

/**
 * Single deduplicated, categorized, searchable, and 6-language localized catalog
 * of all existing and newly requested construction occupations.
 */
object OccupationCatalog {

    val items: List<OccupationItem> = listOf(
        // --- CIVIL & MASONRY ---
        OccupationItem(
            canonicalName = "Mason",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Mason",
                AppLanguage.HI to "राजमिस्त्री",
                AppLanguage.TA to "மேசன்",
                AppLanguage.TE to "మేసన్",
                AppLanguage.ML to "മേസൺ",
                AppLanguage.KN to "ಮೇಸನ್"
            ),
            aliases = listOf("Brick Mason", "Rajmistri")
        ),
        OccupationItem(
            canonicalName = "Foundation worker",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Foundation worker",
                AppLanguage.HI to "नींव कारीगर",
                AppLanguage.TA to "அடித்தளத் தொழிலாளர்",
                AppLanguage.TE to "ఫౌండేషన్ కార్మికుడు",
                AppLanguage.ML to "ഫൗണ്ടേഷൻ തൊഴിലാളി",
                AppLanguage.KN to "ಫೌಂಡೇಶನ್ ಕಾರ್ಮಿಕ"
            )
        ),
        OccupationItem(
            canonicalName = "Pillar box fixer",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Pillar box fixer",
                AppLanguage.HI to "पिलर बॉक्स फिक्सर",
                AppLanguage.TA to "தூண் பெட்டி பொருத்துநர்",
                AppLanguage.TE to "పిల్లర్ బాక్స్ ఫిక్సర్",
                AppLanguage.ML to "പില്ലർ ബോക്സ് ഫിക്സർ",
                AppLanguage.KN to "ಪಿಲ್ಲರ್ ಬಾಕ್ಸ್ ಫಿಕ್ಸರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Centring worker",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Centring worker",
                AppLanguage.HI to "सेंटरिंग कारीगर",
                AppLanguage.TA to "சென்டரிங் தொழிலாளர்",
                AppLanguage.TE to "సెంటరింగ్ కార్మికుడు",
                AppLanguage.ML to "സെന്ററിംഗ് തൊഴിലാളി",
                AppLanguage.KN to "ಸೆಂಟರಿಂಗ್ ಕಾರ್ಮಿಕ"
            ),
            aliases = listOf("Centering worker", "Shuttering carpenter", "Shuttering worker")
        ),
        OccupationItem(
            canonicalName = "RCC worker",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "RCC worker",
                AppLanguage.HI to "आरसीसी कारीगर",
                AppLanguage.TA to "ஆர்.சி.சி தொழிலாளர்",
                AppLanguage.TE to "ఆర్‌సిసి కార్మికుడు",
                AppLanguage.ML to "ആർ.സി.സി തൊഴിലാളി",
                AppLanguage.KN to "ಆರ್‌ಸಿಸಿ ಕಾರ್ಮಿಕ"
            )
        ),
        OccupationItem(
            canonicalName = "Plastering worker",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Plastering worker",
                AppLanguage.HI to "प्लास्टर कारीगर",
                AppLanguage.TA to "பூச்சுத் தொழிலாளர்",
                AppLanguage.TE to "ప్లాస్టరింగ్ కార్మికుడు",
                AppLanguage.ML to "പ്ലാസ്റ്ററിംഗ് തൊഴിലാളി",
                AppLanguage.KN to "ಪ್ಲಾಸ್ಟರಿಂಗ್ ಕಾರ್ಮಿಕ"
            ),
            aliases = listOf("Plasterer", "Plaster worker")
        ),
        OccupationItem(
            canonicalName = "Patch worker",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Patch worker",
                AppLanguage.HI to "पैच वर्क कारीगर",
                AppLanguage.TA to "பேட்ச் வேலைத் தொழிலாளர்",
                AppLanguage.TE to "ప్యాచ్ వర్క్ కార్మికుడు",
                AppLanguage.ML to "പാച്ച് വർക്ക് തൊഴിലാളി",
                AppLanguage.KN to "ಪ್ಯಾಚ್ ವರ್ಕ್ ಕಾರ್ಮಿಕ"
            )
        ),
        OccupationItem(
            canonicalName = "Bar Bender",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Bar Bender",
                AppLanguage.HI to "सरिया मिस्त्री",
                AppLanguage.TA to "கம்பி கட்டுநர்",
                AppLanguage.TE to "బార్ బెండర్",
                AppLanguage.ML to "കമ്പി പണിക്കാരൻ",
                AppLanguage.KN to "ಬಾರ್ ಬೆಂಡರ್"
            ),
            aliases = listOf("Steel Fixer", "Bar Bender / Steel Fixer")
        ),
        OccupationItem(
            canonicalName = "Bar cutting operator",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Bar cutting operator",
                AppLanguage.HI to "सरिया कटिंग ऑपरेटर",
                AppLanguage.TA to "கம்பி வெட்டும் ஆபரேட்டர்",
                AppLanguage.TE to "బార్ కటింగ్ ఆపరేటర్",
                AppLanguage.ML to "കമ്പി കട്ടിംഗ് ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ಬಾರ್ ಕಟಿಂಗ್ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Scaffolding worker",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Scaffolding worker",
                AppLanguage.HI to "मचान कारीगर",
                AppLanguage.TA to "சாரம் கட்டுநர்",
                AppLanguage.TE to "స్కాఫోల్డింగ్ కార్మికుడు",
                AppLanguage.ML to "സ്കാഫോൾഡിംഗ് തൊഴിലാളി",
                AppLanguage.KN to "ಸ್ಕ್ಯಾಫೋಲ್ಡಿಂಗ್ ಕಾರ್ಮಿಕ"
            )
        ),
        OccupationItem(
            canonicalName = "Granite mason",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Granite mason",
                AppLanguage.HI to "ग्रेनाइट मिस्त्री",
                AppLanguage.TA to "கிரானைட் மேசன்",
                AppLanguage.TE to "గ్రానైట్ మేసన్",
                AppLanguage.ML to "ഗ്രാനൈറ്റ് മേസൺ",
                AppLanguage.KN to "ಗ್ರಾನೈಟ್ ಮೇಸನ್"
            ),
            aliases = listOf("Stone Mason", "Marble / Granite Fitter")
        ),
        OccupationItem(
            canonicalName = "Waterproofing worker",
            category = OccupationCategory.CIVIL_MASONRY,
            translations = mapOf(
                AppLanguage.EN to "Waterproofing worker",
                AppLanguage.HI to "वॉटरप्रूफिंग कारीगर",
                AppLanguage.TA to "நீர்ப்புகா தொழிலாளர்",
                AppLanguage.TE to "వాటర్‌ప్రూఫింగ్ కార్మికుడు",
                AppLanguage.ML to "വാട്ടർപ്രൂഫിംഗ് തൊഴിലാളി",
                AppLanguage.KN to "ವಾಟರ್‌ಪ್ರೂಫಿಂಗ್ ಕಾರ್ಮಿಕ"
            )
        ),

        // --- FINISHING & INTERIORS ---
        OccupationItem(
            canonicalName = "Putty/Painter worker",
            category = OccupationCategory.FINISHING_INTERIORS,
            translations = mapOf(
                AppLanguage.EN to "Putty/Painter worker",
                AppLanguage.HI to "पुट्टी / पेंटर कारीगर",
                AppLanguage.TA to "புட்டி / பெயிண்டர்",
                AppLanguage.TE to "పుట్టీ / పెయింటర్",
                AppLanguage.ML to "പുട്ടി / പെയിന്റർ",
                AppLanguage.KN to "ಪುಟ್ಟಿ / ಪೇಂಟರ್"
            ),
            aliases = listOf("Painter", "Putty worker")
        ),
        OccupationItem(
            canonicalName = "POP worker",
            category = OccupationCategory.FINISHING_INTERIORS,
            translations = mapOf(
                AppLanguage.EN to "POP worker",
                AppLanguage.HI to "पीओपी कारीगर",
                AppLanguage.TA to "பி.ஓ.பி தொழிலாளர்",
                AppLanguage.TE to "పిఒపి కార్మికుడు",
                AppLanguage.ML to "പി.ഒ.പി തൊഴിലാളി",
                AppLanguage.KN to "ಪಿಒಪಿ ಕಾರ್ಮಿಕ"
            )
        ),
        OccupationItem(
            canonicalName = "Tile Fixer",
            category = OccupationCategory.FINISHING_INTERIORS,
            translations = mapOf(
                AppLanguage.EN to "Tile Fixer",
                AppLanguage.HI to "टाइल मिस्त्री",
                AppLanguage.TA to "டைல் பொருத்துநர்",
                AppLanguage.TE to "టైల్స్ ఫిక్సర్",
                AppLanguage.ML to "ടൈൽ ഫിക്സർ",
                AppLanguage.KN to "ಟೈಲ್ ಫಿಕ್ಸರ್"
            ),
            aliases = listOf("Tile Fitter")
        ),
        OccupationItem(
            canonicalName = "Glass fitter",
            category = OccupationCategory.FINISHING_INTERIORS,
            translations = mapOf(
                AppLanguage.EN to "Glass fitter",
                AppLanguage.HI to "ग्लास फिटर",
                AppLanguage.TA to "கண்ணாடி பொருத்துநர்",
                AppLanguage.TE to "గ్లాస్ ఫిట్టర్",
                AppLanguage.ML to "ഗ്ലാസ് ഫിറ്റർ",
                AppLanguage.KN to "ಗ್ಲಾಸ್ ಫಿಟ್ಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Floor polishing / grinding operator",
            category = OccupationCategory.FINISHING_INTERIORS,
            translations = mapOf(
                AppLanguage.EN to "Floor polishing / grinding operator",
                AppLanguage.HI to "फ़्लोर पॉलिशिंग / ग्राइंडिंग ऑपरेटर",
                AppLanguage.TA to "தரை பாலிஷ் / கிரைண்டிங் ஆபரேட்டர்",
                AppLanguage.TE to "ఫ్లోర్ పాలిషింగ్ / గ్రైండింగ్ ఆపరేటర్",
                AppLanguage.ML to "ഫ്ലോർ പോളിഷിംഗ് / ഗ്രൈൻഡിംഗ് ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ಫ್ಲೋರ್ ಪಾಲಿಶಿಂಗ್ / ಗ್ರೈಂಡಿಂಗ್ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Wall chasing operator",
            category = OccupationCategory.FINISHING_INTERIORS,
            translations = mapOf(
                AppLanguage.EN to "Wall chasing operator",
                AppLanguage.HI to "दीवार कटिंग ऑपरेटर",
                AppLanguage.TA to "சுவர் வெட்டும் ஆபரேட்டர்",
                AppLanguage.TE to "వాల్ చేజింగ్ ఆపరేటర్",
                AppLanguage.ML to "ഭിത്തി കട്ടിംഗ് ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ವಾಲ್ ಚೇಸಿಂಗ್ ಆಪರೇಟರ್"
            )
        ),

        // --- TECHNICAL & TRADES ---
        OccupationItem(
            canonicalName = "Carpenter",
            category = OccupationCategory.TECHNICAL_TRADES,
            translations = mapOf(
                AppLanguage.EN to "Carpenter",
                AppLanguage.HI to "बढ़ई",
                AppLanguage.TA to "தச்சர்",
                AppLanguage.TE to "వడ్రంగి",
                AppLanguage.ML to "ആശാരി",
                AppLanguage.KN to "ಬಡಗಿ"
            )
        ),
        OccupationItem(
            canonicalName = "Electrician",
            category = OccupationCategory.TECHNICAL_TRADES,
            translations = mapOf(
                AppLanguage.EN to "Electrician",
                AppLanguage.HI to "इलेक्ट्रीशियन",
                AppLanguage.TA to "எலக்ட்ரீஷியன்",
                AppLanguage.TE to "ఎలక్ట్రీషియన్",
                AppLanguage.ML to "ഇലക്ട്രീഷ്യൻ",
                AppLanguage.KN to "ಎಲೆಕ್ಟ್ರಿಷಿಯನ್"
            )
        ),
        OccupationItem(
            canonicalName = "Plumber",
            category = OccupationCategory.TECHNICAL_TRADES,
            translations = mapOf(
                AppLanguage.EN to "Plumber",
                AppLanguage.HI to "प्लंबर",
                AppLanguage.TA to "பிளம்பர்",
                AppLanguage.TE to "ప్లంబర్",
                AppLanguage.ML to "പ്ലംബർ",
                AppLanguage.KN to "ಪ್ಲಂಬರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Welder",
            category = OccupationCategory.TECHNICAL_TRADES,
            translations = mapOf(
                AppLanguage.EN to "Welder",
                AppLanguage.HI to "वेल्डर",
                AppLanguage.TA to "வெல்டர்",
                AppLanguage.TE to "వెల్డర్",
                AppLanguage.ML to "വെൽഡർ",
                AppLanguage.KN to "ವೆಲ್ಡರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Borewell worker",
            category = OccupationCategory.TECHNICAL_TRADES,
            translations = mapOf(
                AppLanguage.EN to "Borewell worker",
                AppLanguage.HI to "बोरवेल कारीगर",
                AppLanguage.TA to "ஆழ்துளை கிணறு தொழிலாளர்",
                AppLanguage.TE to "బోర్‌వెల్ కార్మికుడు",
                AppLanguage.ML to "ബോർവെൽ തൊഴിലാളി",
                AppLanguage.KN to "ಬೋರ್‌ವೆಲ್ ಕಾರ್ಮಿಕ"
            )
        ),

        // --- HEAVY EQUIPMENT & OPERATORS ---
        OccupationItem(
            canonicalName = "Road roller operator",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "Road roller operator",
                AppLanguage.HI to "रोड रोलर ऑपरेटर",
                AppLanguage.TA to "சாலை ரோலர் ஆபரேட்டர்",
                AppLanguage.TE to "రోడ్ రోలర్ ఆపరేటర్",
                AppLanguage.ML to "റോഡ് റോളർ ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ರೋಡ್ ರೋಲರ್ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Borewell truck operator",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "Borewell truck operator",
                AppLanguage.HI to "बोरवेल ट्रक ऑपरेटर",
                AppLanguage.TA to "போர்வெல் லாரி ஆபரேட்டர்",
                AppLanguage.TE to "బోర్‌వెల్ ట్రక్ ఆపరేటర్",
                AppLanguage.ML to "ബോർവെൽ ട്രക്ക് ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ಬೋರ್‌ವೆಲ್ ಟ್ರಕ್ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Crane operator",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "Crane operator",
                AppLanguage.HI to "क्रेन ऑपरेटर",
                AppLanguage.TA to "கிரேன் ஆபரேட்டர்",
                AppLanguage.TE to "క్రేన్ ఆపరేటర్",
                AppLanguage.ML to "ക്രെയ്ൻ ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ಕ್ರೇನ್ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Concrete boom pump operator",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "Concrete boom pump operator",
                AppLanguage.HI to "कंक्रीट बूम पंप ऑपरेटर",
                AppLanguage.TA to "கான்கிரீட் பூம் பம்ப் ஆபரேட்டர்",
                AppLanguage.TE to "కాంక్రీట్ బూమ్ పంప్ ఆపరేటర్",
                AppLanguage.ML to "കോൺക്രീറ്റ് ബൂം പമ്പ് ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ಕಾಂಕ್ರೀಟ್ ಬೂಮ್ ಪಂಪ್ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "RMC mixer truck operator",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "RMC mixer truck operator",
                AppLanguage.HI to "आरएमसी मिक्सर ट्रक ऑपरेटर",
                AppLanguage.TA to "ஆர்.எம்.சி மிக்சர் லாரி ஆபரேட்டர்",
                AppLanguage.TE to "ఆర్‌ఎంసి మిక్సర్ ట్రక్ ఆపరేటర్",
                AppLanguage.ML to "ആർ.എം.സി മിക്സർ ട്രക്ക് ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ಆರ್‌ಎಂಸಿ ಮಿಕ್ಸರ್ ಟ್ರಕ್ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Truck driver",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "Truck driver",
                AppLanguage.HI to "ट्रक ड्राइवर",
                AppLanguage.TA to "லாரி ஓட்டுநர்",
                AppLanguage.TE to "ట్రక్ డ్రైవర్",
                AppLanguage.ML to "ട്രക്ക് ഡ്രൈവർ",
                AppLanguage.KN to "ಟ್ರಕ್ ಚಾಲಕ"
            )
        ),
        OccupationItem(
            canonicalName = "Bulldozer operator",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "Bulldozer operator",
                AppLanguage.HI to "बुलडोज़र ऑपरेटर",
                AppLanguage.TA to "புல்டோசர் ஆபரேட்டர்",
                AppLanguage.TE to "బుల్డోజర్ ఆపరేటర్",
                AppLanguage.ML to "ബുൾഡോസർ ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ಬುಲ್ಡೋಜರ್ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Excavator operator",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "Excavator operator",
                AppLanguage.HI to "एक्स्कवेटर ऑपरेटर",
                AppLanguage.TA to "எக்ஸ்கவேட்டர் ஆபரேட்டர்",
                AppLanguage.TE to "ఎక్స్‌కవేటర్ ఆపరేటర్",
                AppLanguage.ML to "എക്സ്കവേറ്റർ ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ಎಕ್ಸ್‌ಕವೇಟರ್ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "JCB operator",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "JCB operator",
                AppLanguage.HI to "जेसीबी ऑपरेटर",
                AppLanguage.TA to "ஜேசிபி ஆபரேட்டர்",
                AppLanguage.TE to "జెసిబి ఆపరేటర్",
                AppLanguage.ML to "ജെ.സി.ബി ഓപ്പറേറ്റർ",
                AppLanguage.KN to "ಜೆಸಿಬಿ ಆಪರೇಟರ್"
            )
        ),
        OccupationItem(
            canonicalName = "Driver",
            category = OccupationCategory.HEAVY_EQUIPMENT,
            translations = mapOf(
                AppLanguage.EN to "Driver",
                AppLanguage.HI to "ड्राइवर",
                AppLanguage.TA to "ஓட்டுநர்",
                AppLanguage.TE to "డ్రైవర్",
                AppLanguage.ML to "ഡ്രൈവർ",
                AppLanguage.KN to "ಚಾಲಕ"
            )
        ),

        // --- GENERAL & UTILITY ---
        OccupationItem(
            canonicalName = "Labour",
            category = OccupationCategory.GENERAL_UTILITY,
            translations = mapOf(
                AppLanguage.EN to "Labour",
                AppLanguage.HI to "मज़दूर",
                AppLanguage.TA to "தொழிலாளர்",
                AppLanguage.TE to "కార్మికుడు",
                AppLanguage.ML to "തൊഴിലാളി",
                AppLanguage.KN to "ಕಾರ್ಮಿಕ"
            )
        ),
        OccupationItem(
            canonicalName = "Helper",
            category = OccupationCategory.GENERAL_UTILITY,
            translations = mapOf(
                AppLanguage.EN to "Helper",
                AppLanguage.HI to "हेल्पर / सहायक",
                AppLanguage.TA to "உதவியாளர்",
                AppLanguage.TE to "సహాయకుడు",
                AppLanguage.ML to "സഹായി",
                AppLanguage.KN to "ಸಹಾಯಕ"
            )
        ),
        OccupationItem(
            canonicalName = "Other",
            category = OccupationCategory.GENERAL_UTILITY,
            translations = mapOf(
                AppLanguage.EN to "Other",
                AppLanguage.HI to "अन्य",
                AppLanguage.TA to "மற்றவை",
                AppLanguage.TE to "ఇతర",
                AppLanguage.ML to "മറ്റുള്ളവ",
                AppLanguage.KN to "ಇತರೆ"
            )
        )
    )

    val allCanonicalNames: List<String> = items.map { it.canonicalName }

    private val lookupByKey: Map<String, OccupationItem> = buildMap {
        items.forEach { item ->
            put(item.canonicalName.lowercase(), item)
            item.aliases.forEach { alias -> put(alias.lowercase(), item) }
            item.translations.values.forEach { translated -> put(translated.lowercase(), item) }
        }
    }

    fun canonicalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return lookupByKey[trimmed.lowercase()]?.canonicalName ?: trimmed
    }

    fun findByName(raw: String): OccupationItem? =
        lookupByKey[raw.trim().lowercase()]

    fun localizedLabel(raw: String, lang: AppLanguage): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return findByName(trimmed)?.localizedName(lang) ?: trimmed
    }

    fun localizedLabels(occupations: List<String>, fallbackSingle: String, lang: AppLanguage): List<String> {
        val effective = occupations.ifEmpty { listOfNotNull(fallbackSingle.takeIf { it.isNotBlank() }) }
        return effective.map { localizedLabel(it, lang) }.distinct()
    }

    fun search(
        query: String,
        lang: AppLanguage,
        category: OccupationCategory? = null
    ): List<OccupationItem> {
        val norm = query.trim().lowercase()
        return items.filter { item ->
            val catOk = category == null || item.category == category
            if (!catOk) return@filter false
            if (norm.isBlank()) return@filter true
            item.canonicalName.lowercase().contains(norm) ||
                item.localizedName(lang).lowercase().contains(norm) ||
                item.aliases.any { it.lowercase().contains(norm) } ||
                item.translations.values.any { it.lowercase().contains(norm) }
        }
    }

    /**
     * Checks whether a worker's occupation(s) match any selected filter occupations
     * or a free-text query in either English or the active app language.
     */
    fun matchesWorkerOccupations(
        primaryOccupation: String,
        occupationsList: List<String>,
        query: String,
        lang: AppLanguage
    ): Boolean {
        val norm = query.trim().lowercase()
        if (norm.isBlank()) return true
        val allWorkerOccs = (occupationsList + primaryOccupation)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        return allWorkerOccs.any { raw ->
            val canonical = canonicalize(raw)
            val item = findByName(raw)
            raw.lowercase().contains(norm) ||
                canonical.lowercase().contains(norm) ||
                (item?.localizedName(lang)?.lowercase()?.contains(norm) == true) ||
                (item?.translations?.values?.any { it.lowercase().contains(norm) } == true)
        }
    }
}
