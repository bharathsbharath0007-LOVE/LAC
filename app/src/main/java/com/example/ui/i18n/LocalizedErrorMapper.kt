package com.example.ui.i18n

import com.example.util.AppErrorCode
import com.example.util.ResilientActionExecutor

/**
 * Maps every backend, network, wage-payment, and domain error code to calm,
 * localized messages across all 6 supported languages. Never exposes raw errors or prompts
 * asking the user to "retry", "please login again", or "sign in again".
 */
object LocalizedErrorMapper {

    fun messageFor(code: AppErrorCode, language: AppLanguage): String = when (language) {
        AppLanguage.EN -> when (code) {
            AppErrorCode.NETWORK_OFFLINE ->
                "You are offline right now. Your action is saved and will sync automatically when connected."
            AppErrorCode.TEMPORARY_UNAVAILABLE ->
                "Unable to reach the server right now. Please wait a moment and try again shortly."
            AppErrorCode.PERMISSION_DENIED ->
                "Refreshing your connection automatically. Please wait a moment."
            AppErrorCode.WORKER_ALREADY_BUSY ->
                "This worker is currently busy on another job. Their contractor has been notified."
            AppErrorCode.PHONE_NOT_AVAILABLE ->
                "This worker has not added a phone number yet."
            AppErrorCode.CONTACT_REVEAL_NOT_AUTHORIZED ->
                "Contact number becomes visible after the worker accepts your hire request or enables sharing."
            AppErrorCode.HIRE_ALREADY_RESPONDED ->
                "This hire request has already been updated."
            AppErrorCode.VALIDATION_ERROR ->
                "Please check the highlighted details before saving."
            AppErrorCode.RATE_LIMITED ->
                "Too many requests right now. Please wait a short moment."
            AppErrorCode.PAYMENT_PENDING ->
                "Payment is being verified with your bank. Status updates automatically once confirmed."
            AppErrorCode.PAYMENT_NO_INTERNET ->
                "No internet connection. Please connect to the internet before starting a payment."
            AppErrorCode.SERVICE_ENDPOINT_MISSING ->
                "This service is currently being updated on the server. Please check back shortly."
            AppErrorCode.UNKNOWN ->
                "Unable to complete that right now. Please wait a moment."
        }
        AppLanguage.HI -> when (code) {
            AppErrorCode.NETWORK_OFFLINE ->
                "अभी इंटरनेट उपलब्ध नहीं है। आपका अनुरोध सहेजा गया है और नेटवर्क आते ही अपने आप भेज दिया जाएगा।"
            AppErrorCode.TEMPORARY_UNAVAILABLE ->
                "अभी सर्वर से संपर्क नहीं हो पा रहा है। कृपया कुछ पल इंतज़ार करें।"
            AppErrorCode.PERMISSION_DENIED ->
                "आपका कनेक्शन अपने आप ताज़ा किया जा रहा है। कृपया थोड़ा इंतज़ार करें।"
            AppErrorCode.WORKER_ALREADY_BUSY ->
                "यह मज़दूर अभी दूसरे काम में व्यस्त हैं। उनके ठेकेदार को सूचना भेज दी गई है।"
            AppErrorCode.PHONE_NOT_AVAILABLE ->
                "इस मज़दूर ने अभी फ़ोन नंबर नहीं जोड़ा है।"
            AppErrorCode.CONTACT_REVEAL_NOT_AUTHORIZED ->
                "मज़दूर के काम स्वीकार करने या सहमति देने के बाद फ़ोन नंबर दिखाई देगा।"
            AppErrorCode.HIRE_ALREADY_RESPONDED ->
                "इस काम के अनुरोध का उत्तर पहले ही दिया जा चुका है।"
            AppErrorCode.VALIDATION_ERROR ->
                "कृपया सेव करने से पहले सभी ज़रूरी जानकारी जांचें।"
            AppErrorCode.RATE_LIMITED ->
                "अभी बहुत अधिक अनुरोध हैं। कृपया कुछ पल इंतज़ार करें।"
            AppErrorCode.PAYMENT_PENDING ->
                "बैंक से भुगतान की पुष्टि हो रही है। पुष्टि होते ही स्थिति अपने आप अपडेट हो जाएगी।"
            AppErrorCode.PAYMENT_NO_INTERNET ->
                "इंटरनेट कनेक्शन नहीं है। भुगतान करने से पहले कृपया इंटरनेट चालू करें।"
            AppErrorCode.SERVICE_ENDPOINT_MISSING ->
                "यह सेवा अभी सर्वर पर अपडेट हो रही है। कृपया थोड़ी देर बाद देखें।"
            AppErrorCode.UNKNOWN ->
                "अभी यह कार्य पूरा नहीं हो सका। कृपया कुछ पल इंतज़ार करें।"
        }
        AppLanguage.TA -> when (code) {
            AppErrorCode.NETWORK_OFFLINE ->
                "இப்போது இணையம் இல்லை. உங்கள் செயல் சேமிக்கப்பட்டது, இணைப்பு வந்ததும் தானாக புதுப்பிக்கப்படும்."
            AppErrorCode.TEMPORARY_UNAVAILABLE ->
                "தற்போது சேவையகத்தை அணுக முடியவில்லை. சிறிது நேரம் காத்திருக்கவும்."
            AppErrorCode.PERMISSION_DENIED ->
                "உங்கள் இணைப்பு தானாக புதுப்பிக்கப்படுகிறது. சிறிது நேரம் காத்திருக்கவும்."
            AppErrorCode.WORKER_ALREADY_BUSY ->
                "இந்தத் தொழிலாளர் தற்போது வேறு வேலையில் பிஸியாக உள்ளார். அவரது ஒப்பந்ததாரருக்கு தகவல் அனுப்பப்பட்டது."
            AppErrorCode.PHONE_NOT_AVAILABLE ->
                "இந்தத் தொழிலாளர் இன்னும் தொலைபேசி எண்ணைச் சேர்க்கவில்லை."
            AppErrorCode.CONTACT_REVEAL_NOT_AUTHORIZED ->
                "தொழிலாளர் உங்கள் கோரிக்கையை ஏற்ற பிறகோ பகிர்வு அனுமதி அளித்த பிறகோ எண் தெரியும்."
            AppErrorCode.HIRE_ALREADY_RESPONDED ->
                "இந்த வேலைக் கோரிக்கை ஏற்கனவே புதுப்பிக்கப்பட்டுவிட்டது."
            AppErrorCode.VALIDATION_ERROR ->
                "சேமிக்கும் முன் தேவையான விவரங்களைச் சரிபார்க்கவும்."
            AppErrorCode.RATE_LIMITED ->
                "தற்போது அதிக கோரிக்கைகள் உள்ளன. சிறிது நேரம் காத்திருக்கவும்."
            AppErrorCode.PAYMENT_PENDING ->
                "வங்கியில் கட்டணம் உறுதிப்படுத்தப்படுகிறது. உறுதி ஆனவுடன் நிலை தானாக புதுப்பிக்கப்படும்."
            AppErrorCode.PAYMENT_NO_INTERNET ->
                "இணைய இணைப்பு இல்லை. கட்டணம் செலுத்தும் முன் இணையத்தை இணைக்கவும்."
            AppErrorCode.SERVICE_ENDPOINT_MISSING ->
                "இந்த சேவை தற்போது சேவையகத்தில் புதுப்பிக்கப்படுகிறது. சிறிது நேரம் கழித்து பார்க்கவும்."
            AppErrorCode.UNKNOWN ->
                "தற்போது இதை முடிக்க முடியவில்லை. சிறிது நேரம் காத்திருக்கவும்."
        }
        AppLanguage.TE -> when (code) {
            AppErrorCode.NETWORK_OFFLINE ->
                "ప్రస్తుతం ఇంటర్నెట్ లేదు. మీ అభ్యర్థన సేవ్ చేయబడింది, కనెక్షన్ వచ్చిన వెంటనే స్వయంగా పంపబడుతుంది."
            AppErrorCode.TEMPORARY_UNAVAILABLE ->
                "ప్రస్తుతం సర్వర్‌ను చేరుకోలేకపోతున్నాము. దయచేసి కొద్దిసేపు వేచి ఉండండి."
            AppErrorCode.PERMISSION_DENIED ->
                "మీ కనెక్షన్ స్వయంగా రిఫ్రెష్ అవుతోంది. దయచేసి కొద్దిసేపు వేచి ఉండండి."
            AppErrorCode.WORKER_ALREADY_BUSY ->
                "ఈ కార్మికుడు ప్రస్తుతం మరొక పనిలో బిజీగా ఉన్నారు. వారి కాంట్రాక్టర్‌కు తెలియజేయబడింది."
            AppErrorCode.PHONE_NOT_AVAILABLE ->
                "ఈ కార్మికుడు ఇంకా ఫోన్ నంబర్ జోడించలేదు."
            AppErrorCode.CONTACT_REVEAL_NOT_AUTHORIZED ->
                "కార్మికుడు మీ అభ్యర్థనను అంగీకరించిన తర్వాత లేదా అనుమతి ఇచ్చిన తర్వాత నంబర్ కనిపిస్తుంది."
            AppErrorCode.HIRE_ALREADY_RESPONDED ->
                "ఈ పని అభ్యర్థన ఇప్పటికే అప్‌డేట్ చేయబడింది."
            AppErrorCode.VALIDATION_ERROR ->
                "సేవ్ చేసే ముందు అవసరమైన వివరాలను తనిఖీ చేయండి."
            AppErrorCode.RATE_LIMITED ->
                "ప్రస్తుతం ఎక్కువ అభ్యర్థనలు ఉన్నాయి. దయచేసి కాసేపు వేచి ఉండండి."
            AppErrorCode.PAYMENT_PENDING ->
                "బ్యాంక్‌తో చెల్లింపు ధృవీకరించబడుతోంది. నిర్ధారణ అయిన వెంటనే స్థితి అప్‌డేట్ అవుతుంది."
            AppErrorCode.PAYMENT_NO_INTERNET ->
                "ఇంటర్నెట్ కనెక్షన్ లేదు. చెల్లింపు ప్రారంభించే ముందు దయచేసి ఇంటర్నెట్‌కు కనెక్ట్ అవ్వండి."
            AppErrorCode.SERVICE_ENDPOINT_MISSING ->
                "ఈ సేవ ప్రస్తుతం సర్వర్‌లో అప్‌డేట్ అవుతోంది. దయచేసి కొద్దిసేపటి తర్వాత చూడండి."
            AppErrorCode.UNKNOWN ->
                "ప్రస్తుతం పూర్తి కాలేదు. దయచేసి కొద్దిసేపు వేచి ఉండండి."
        }
        AppLanguage.ML -> when (code) {
            AppErrorCode.NETWORK_OFFLINE ->
                "ഇപ്പോൾ ഇന്റർനെറ്റ് ഇല്ല. നിങ്ങളുടെ അഭ്യർത്ഥന സംരക്ഷിച്ചു, നെറ്റ്‌വർക്ക് വരുമ്പോൾ സ്വയം അയയ്ക്കും."
            AppErrorCode.TEMPORARY_UNAVAILABLE ->
                "ഇപ്പോൾ സെർവറുമായി ബന്ധപ്പെടാനാകുന്നില്ല. ദയവായി അൽപസമയം കാത്തിരിക്കുക."
            AppErrorCode.PERMISSION_DENIED ->
                "നിങ്ങളുടെ കണക്ഷൻ സ്വയം പുതുക്കുകയാണ്. ദയവായി ഒരു നിമിഷം കാത്തിരിക്കുക."
            AppErrorCode.WORKER_ALREADY_BUSY ->
                "ഈ തൊഴിലാളി ഇപ്പോൾ മറ്റൊരു ജോലിയിൽ തിരക്കിലാണ്. അവരുടെ കോൺട്രാക്ടറെ അറിയിച്ചിട്ടുണ്ട്."
            AppErrorCode.PHONE_NOT_AVAILABLE ->
                "ഈ തൊഴിലാളി ഇതുവരെ ഫോൺ നമ്പർ ചേർത്തിട്ടില്ല."
            AppErrorCode.CONTACT_REVEAL_NOT_AUTHORIZED ->
                "തൊഴിലാളി നിങ്ങളുടെ അഭ്യർത്ഥന സ്വീകരിക്കുകയോ അനുമതി നൽകുകയോ ചെയ്ത ശേഷമേ നമ്പർ കാണാനാകൂ."
            AppErrorCode.HIRE_ALREADY_RESPONDED ->
                "ഈ ജോലി അഭ്യർത്ഥന ഇതിനകം അപ്‌ഡേറ്റ് ചെയ്തിട്ടുണ്ട്."
            AppErrorCode.VALIDATION_ERROR ->
                "സേവ് ചെയ്യുന്നതിന് മുമ്പ് ആവശ്യമായ വിവരങ്ങൾ പരിശോധിക്കുക."
            AppErrorCode.RATE_LIMITED ->
                "ഇപ്പോൾ കൂടുതൽ അഭ്യർത്ഥനകളുണ്ട്. ദയവായി അൽപസമയം കാത്തിരിക്കുക."
            AppErrorCode.PAYMENT_PENDING ->
                "ബാങ്കുമായി പേയ്‌മെന്റ് സ്ഥിരീകരിക്കുന്നു. സ്ഥിരീകരിച്ചാലുടൻ നില പുതുക്കും."
            AppErrorCode.PAYMENT_NO_INTERNET ->
                "ഇന്റർനെറ്റ് കണക്ഷൻ ഇല്ല. പേയ്‌മെന്റ് തുടങ്ങുന്നതിന് മുമ്പ് ഇന്റർനെറ്റിലേക്ക് കണക്റ്റ് ചെയ്യുക."
            AppErrorCode.SERVICE_ENDPOINT_MISSING ->
                "ഈ സേവനം ഇപ്പോൾ സെർവറിൽ അപ്‌ഡേറ്റ് ചെയ്യുകയാണ്. ദയവായി കുറച്ച് കഴിഞ്ഞ് നോക്കുക."
            AppErrorCode.UNKNOWN ->
                "ഇപ്പോൾ പൂർത്തിയാക്കാനായില്ല. ദയവായി അൽപസമയം കാത്തിരിക്കുക."
        }
        AppLanguage.KN -> when (code) {
            AppErrorCode.NETWORK_OFFLINE ->
                "ಈಗ ಇಂಟರ್ನೆಟ್ ಇಲ್ಲ. ನಿಮ್ಮ ವಿನಂತಿಯನ್ನು ಉಳಿಸಲಾಗಿದೆ, ನೆಟ್‌ವರ್ಕ್ ಬಂದ ತಕ್ಷಣ ಸ್ವಯಂಚಾಲಿತವಾಗಿ ಕಳುಹಿಸಲಾಗುತ್ತದೆ."
            AppErrorCode.TEMPORARY_UNAVAILABLE ->
                "ಪ್ರಸ್ತುತ ಸರ್ವರ್ ಸಂಪರ್ಕಿಸಲು ಸಾಧ್ಯವಾಗುತ್ತಿಲ್ಲ. ದಯವಿಟ್ಟು ಸ್ವಲ್ಪ ಸಮಯ ಕಾಯಿರಿ."
            AppErrorCode.PERMISSION_DENIED ->
                "ನಿಮ್ಮ ಸಂಪರ್ಕವನ್ನು ಸ್ವಯಂಚಾಲಿತವಾಗಿ ರಿಫ್ರೆಶ್ ಮಾಡಲಾಗುತ್ತಿದೆ. ದಯವಿಟ್ಟು ಸ್ವಲ್ಪ ಕಾಯಿರಿ."
            AppErrorCode.WORKER_ALREADY_BUSY ->
                "ಈ ಕಾರ್ಮಿಕರು ಪ್ರಸ್ತುತ ಬೇರೆ ಕೆಲಸದಲ್ಲಿ ಬಿಜಿಯಾಗಿದ್ದಾರೆ. ಅವರ ಗುತ್ತಿಗೆದಾರರಿಗೆ ಮಾಹಿತಿ ನೀಡಲಾಗಿದೆ."
            AppErrorCode.PHONE_NOT_AVAILABLE ->
                "ಈ ಕಾರ್ಮಿಕರು ಇನ್ನೂ ಫೋನ್ ಸಂಖ್ಯೆಯನ್ನು ಸೇರಿಸಿಲ್ಲ."
            AppErrorCode.CONTACT_REVEAL_NOT_AUTHORIZED ->
                "ಕಾರ್ಮಿಕರು ನಿಮ್ಮ ವಿನಂತಿಯನ್ನು ಒಪ್ಪಿಕೊಂಡ ನಂತರ ಅಥವಾ ಅನುಮತಿ ನೀಡಿದ ನಂತರ ಸಂಖ್ಯೆ ಕಾಣಿಸುತ್ತದೆ."
            AppErrorCode.HIRE_ALREADY_RESPONDED ->
                "ಈ ಕೆಲಸದ ವಿನಂತಿಯನ್ನು ಈಗಾಗಲೇ ನವೀಕರಿಸಲಾಗಿದೆ."
            AppErrorCode.VALIDATION_ERROR ->
                "ಉಳಿಸುವ ಮೊದಲು ಅಗತ್ಯವಿರುವ ವಿವರಗಳನ್ನು ಪರಿಶೀಲಿಸಿ."
            AppErrorCode.RATE_LIMITED ->
                "ಈಗ ಹಲವು ವಿನಂತಿಗಳಿವೆ. ದಯವಿಟ್ಟು ಸ್ವಲ್ಪ ಸಮಯ ಕಾಯಿರಿ."
            AppErrorCode.PAYMENT_PENDING ->
                "ಬ್ಯಾಂಕ್‌ನೊಂದಿಗೆ ಪಾವತಿ ದೃಢೀಕರಿಸಲಾಗುತ್ತಿದೆ. ದೃಢೀಕರಣವಾದ ತಕ್ಷಣ ಸ್ಥಿತಿ ನವೀಕರಿಸಲ್ಪಡುತ್ತದೆ."
            AppErrorCode.PAYMENT_NO_INTERNET ->
                "ಇಂಟರ್ನೆಟ್ ಸಂಪರ್ಕವಿಲ್ಲ. ಪಾವತಿ ಆರಂಭಿಸುವ ಮೊದಲು ದಯವಿಟ್ಟು ಇಂಟರ್ನೆಟ್ ಸಂಪರ್ಕಿಸಿ."
            AppErrorCode.SERVICE_ENDPOINT_MISSING ->
                "ಈ ಸೇವೆಯನ್ನು ಪ್ರಸ್ತುತ ಸರ್ವರ್‌ನಲ್ಲಿ ನವೀಕರಿಸಲಾಗುತ್ತಿದೆ. ದಯವಿಟ್ಟು ಸ್ವಲ್ಪ ಸಮಯದ ನಂತರ ಪರಿಶೀಲಿಸಿ."
            AppErrorCode.UNKNOWN ->
                "ಈಗ ಪೂರ್ಣಗೊಳಿಸಲು ಸಾಧ್ಯವಾಗಲಿಲ್ಲ. ದಯವಿಟ್ಟು ಸ್ವಲ್ಪ ಸಮಯ ಕಾಯಿರಿ."
        }
    }

    fun fromThrowable(error: Throwable?, language: AppLanguage): String {
        val code = ResilientActionExecutor.classifyError(error)
        return messageFor(code, language)
    }
}
