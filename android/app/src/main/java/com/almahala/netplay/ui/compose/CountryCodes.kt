package com.almahala.netplay.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.almahala.netplay.AppSettingsManager

data class CountryDialCode(
    val iso: String,
    val dialCode: String,
    val nameAr: String,
    val nameEn: String
) {
    val flag: String get() = countryCodeToFlagEmoji(iso)
}

fun countryCodeToFlagEmoji(iso2: String): String {
    val clean = iso2.trim().uppercase()
    if (clean.length != 2 || !clean[0].isLetter() || !clean[1].isLetter()) return "🌍"
    val base = 0x1F1E6
    val first = base + (clean[0].code - 'A'.code)
    val second = base + (clean[1].code - 'A'.code)
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

fun normalizeAsciiDigits(raw: String): String {
    val sb = StringBuilder(raw.length)
    for (ch in raw) {
        when (ch) {
            in '0'..'9' -> sb.append(ch)
            in '٠'..'٩' -> sb.append(('0'.code + (ch - '٠')).toChar())
            in '۰'..'۹' -> sb.append(('0'.code + (ch - '۰')).toChar())
        }
    }
    return sb.toString()
}

fun stripLeadingZeros(raw: String): String {
    return normalizeAsciiDigits(raw).trimStart('0')
}

fun normalizePhoneTail(raw: String): String {
    val digits = normalizeAsciiDigits(raw)
    return when {
        digits.length >= 10 -> digits.takeLast(10)
        digits.length >= 7 -> digits
        else -> digits
    }
}

val ALL_COUNTRY_DIAL_CODES: List<CountryDialCode> = listOf(
    // Arab Countries first (Iraq default)
    CountryDialCode("IQ", "+964", "العراق", "Iraq"),
    CountryDialCode("SA", "+966", "السعودية", "Saudi Arabia"),
    CountryDialCode("AE", "+971", "الإمارات", "United Arab Emirates"),
    CountryDialCode("EG", "+20", "مصر", "Egypt"),
    CountryDialCode("JO", "+962", "الأردن", "Jordan"),
    CountryDialCode("KW", "+965", "الكويت", "Kuwait"),
    CountryDialCode("QA", "+974", "قطر", "Qatar"),
    CountryDialCode("BH", "+973", "البحرين", "Bahrain"),
    CountryDialCode("OM", "+968", "عُمان", "Oman"),
    CountryDialCode("LB", "+961", "لبنان", "Lebanon"),
    CountryDialCode("SY", "+963", "سوريا", "Syria"),
    CountryDialCode("PS", "+970", "فلسطين", "Palestine"),
    CountryDialCode("YE", "+967", "اليمن", "Yemen"),
    CountryDialCode("LY", "+218", "ليبيا", "Libya"),
    CountryDialCode("TN", "+216", "تونس", "Tunisia"),
    CountryDialCode("DZ", "+213", "الجزائر", "Algeria"),
    CountryDialCode("MA", "+212", "المغرب", "Morocco"),
    CountryDialCode("SD", "+249", "السودان", "Sudan"),
    CountryDialCode("MR", "+222", "موريتانيا", "Mauritania"),
    CountryDialCode("SO", "+252", "الصومال", "Somalia"),
    CountryDialCode("DJ", "+253", "جيبوتي", "Djibouti"),
    CountryDialCode("KM", "+269", "جزر القمر", "Comoros"),
    // Regional & Worldwide
    CountryDialCode("TR", "+90", "تركيا", "Turkey"),
    CountryDialCode("IR", "+98", "إيران", "Iran"),
    CountryDialCode("US", "+1", "الولايات المتحدة", "United States"),
    CountryDialCode("CA", "+1", "كندا", "Canada"),
    CountryDialCode("GB", "+44", "المملكة المتحدة", "United Kingdom"),
    CountryDialCode("DE", "+49", "ألمانيا", "Germany"),
    CountryDialCode("FR", "+33", "فرنسا", "France"),
    CountryDialCode("IT", "+39", "إيطاليا", "Italy"),
    CountryDialCode("ES", "+34", "إسبانيا", "Spain"),
    CountryDialCode("NL", "+31", "هولندا", "Netherlands"),
    CountryDialCode("BE", "+32", "بلجيكا", "Belgium"),
    CountryDialCode("SE", "+46", "السويد", "Sweden"),
    CountryDialCode("NO", "+47", "النرويج", "Norway"),
    CountryDialCode("DK", "+45", "الدنمارك", "Denmark"),
    CountryDialCode("FI", "+358", "فنلندا", "Finland"),
    CountryDialCode("CH", "+41", "سويسرا", "Switzerland"),
    CountryDialCode("AT", "+43", "النمسا", "Austria"),
    CountryDialCode("PL", "+48", "بولندا", "Poland"),
    CountryDialCode("CZ", "+420", "التشيك", "Czechia"),
    CountryDialCode("GR", "+30", "اليونان", "Greece"),
    CountryDialCode("PT", "+351", "البرتغال", "Portugal"),
    CountryDialCode("IE", "+353", "أيرلندا", "Ireland"),
    CountryDialCode("RU", "+7", "روسيا", "Russia"),
    CountryDialCode("UA", "+380", "أوكرانيا", "Ukraine"),
    CountryDialCode("RO", "+40", "رومانيا", "Romania"),
    CountryDialCode("BG", "+359", "بلغاريا", "Bulgaria"),
    CountryDialCode("HU", "+36", "المجر", "Hungary"),
    CountryDialCode("SK", "+421", "سلوفاكيا", "Slovakia"),
    CountryDialCode("HR", "+385", "كرواتيا", "Croatia"),
    CountryDialCode("RS", "+381", "صربيا", "Serbia"),
    CountryDialCode("BA", "+387", "البوسنة والهرسك", "Bosnia"),
    CountryDialCode("AL", "+355", "ألبانيا", "Albania"),
    CountryDialCode("BY", "+375", "بيلاروسيا", "Belarus"),
    CountryDialCode("GE", "+995", "جورجيا", "Georgia"),
    CountryDialCode("AM", "+374", "أرمينيا", "Armenia"),
    CountryDialCode("AZ", "+994", "أذربيجان", "Azerbaijan"),
    CountryDialCode("CY", "+357", "قبرص", "Cyprus"),
    CountryDialCode("MT", "+356", "مالطا", "Malta"),
    CountryDialCode("IS", "+354", "آيسلندا", "Iceland"),
    CountryDialCode("LU", "+352", "لوكسمبورغ", "Luxembourg"),
    CountryDialCode("CN", "+86", "الصين", "China"),
    CountryDialCode("JP", "+81", "اليابان", "Japan"),
    CountryDialCode("KR", "+82", "كوريا الجنوبية", "South Korea"),
    CountryDialCode("IN", "+91", "الهند", "India"),
    CountryDialCode("PK", "+92", "باكستان", "Pakistan"),
    CountryDialCode("AF", "+93", "أفغانستان", "Afghanistan"),
    CountryDialCode("BD", "+880", "بنغلاديش", "Bangladesh"),
    CountryDialCode("ID", "+62", "إندونيسيا", "Indonesia"),
    CountryDialCode("MY", "+60", "ماليزيا", "Malaysia"),
    CountryDialCode("SG", "+65", "سنغافورة", "Singapore"),
    CountryDialCode("TH", "+66", "تايلاند", "Thailand"),
    CountryDialCode("VN", "+84", "فيتنام", "Vietnam"),
    CountryDialCode("PH", "+63", "الفلبين", "Philippines"),
    CountryDialCode("LK", "+94", "سريلانكا", "Sri Lanka"),
    CountryDialCode("NP", "+977", "نيبال", "Nepal"),
    CountryDialCode("KZ", "+7", "كازاخستان", "Kazakhstan"),
    CountryDialCode("UZ", "+998", "أوزبكستان", "Uzbekistan"),
    CountryDialCode("TM", "+993", "تركمانستان", "Turkmenistan"),
    CountryDialCode("TJ", "+992", "طاجيكستان", "Tajikistan"),
    CountryDialCode("KG", "+996", "قيرغيزستان", "Kyrgyzstan"),
    CountryDialCode("MN", "+976", "منغوليا", "Mongolia"),
    CountryDialCode("HK", "+852", "هونغ كونغ", "Hong Kong"),
    CountryDialCode("TW", "+886", "تايوان", "Taiwan"),
    CountryDialCode("AU", "+61", "أستراليا", "Australia"),
    CountryDialCode("NZ", "+64", "نيوزيلندا", "New Zealand"),
    CountryDialCode("BR", "+55", "البرازيل", "Brazil"),
    CountryDialCode("AR", "+54", "الأرجنتين", "Argentina"),
    CountryDialCode("MX", "+52", "المكسيك", "Mexico"),
    CountryDialCode("CO", "+57", "كولومبيا", "Colombia"),
    CountryDialCode("CL", "+56", "تشيلي", "Chile"),
    CountryDialCode("PE", "+51", "بيرو", "Peru"),
    CountryDialCode("VE", "+58", "فنزويلا", "Venezuela"),
    CountryDialCode("EC", "+593", "الإكوادور", "Ecuador"),
    CountryDialCode("BO", "+591", "بوليفيا", "Bolivia"),
    CountryDialCode("UY", "+598", "أوروغواي", "Uruguay"),
    CountryDialCode("PY", "+595", "باراغواي", "Paraguay"),
    CountryDialCode("CU", "+53", "كوبا", "Cuba"),
    CountryDialCode("ZA", "+27", "جنوب أفريقيا", "South Africa"),
    CountryDialCode("NG", "+234", "نيجيريا", "Nigeria"),
    CountryDialCode("KE", "+254", "كينيا", "Kenya"),
    CountryDialCode("ET", "+251", "إثيوبيا", "Ethiopia"),
    CountryDialCode("GH", "+233", "غانا", "Ghana"),
    CountryDialCode("TZ", "+255", "تنزانيا", "Tanzania"),
    CountryDialCode("UG", "+256", "أوغندا", "Uganda"),
    CountryDialCode("SN", "+221", "السنغال", "Senegal"),
    CountryDialCode("CM", "+237", "الكاميرون", "Cameroon"),
    CountryDialCode("CI", "+225", "ساحل العاج", "Ivory Coast"),
    CountryDialCode("AO", "+244", "أنغولا", "Angola"),
    CountryDialCode("MZ", "+258", "موزمبيق", "Mozambique"),
    CountryDialCode("ZW", "+263", "زيمبابوي", "Zimbabwe"),
    CountryDialCode("CD", "+243", "الكونغو الديمقراطية", "DR Congo"),
    CountryDialCode("TD", "+235", "تشاد", "Chad"),
    CountryDialCode("ML", "+223", "مالي", "Mali"),
    CountryDialCode("NE", "+227", "النيجر", "Niger"),
    CountryDialCode("BF", "+226", "بوركينا فاسو", "Burkina Faso"),
    CountryDialCode("GN", "+224", "غينيا", "Guinea"),
    CountryDialCode("RW", "+250", "رواندا", "Rwanda"),
    CountryDialCode("ER", "+291", "إريتريا", "Eritrea"),
    CountryDialCode("SS", "+211", "جنوب السودان", "South Sudan"),
    CountryDialCode("MG", "+261", "مدغشقر", "Madagascar")
)

fun defaultCountryDialCode(): CountryDialCode = ALL_COUNTRY_DIAL_CODES.first()

fun findCountryByDialCode(dialCode: String): CountryDialCode {
    val clean = if (dialCode.startsWith("+")) dialCode.trim() else "+${dialCode.trim()}"
    return ALL_COUNTRY_DIAL_CODES.firstOrNull { it.dialCode == clean } ?: defaultCountryDialCode()
}

fun findCountryByIso(iso: String): CountryDialCode? {
    val clean = iso.trim().uppercase()
    return ALL_COUNTRY_DIAL_CODES.firstOrNull { it.iso == clean }
}

/**
 * Splits a raw phone string into (CountryDialCode, localNumberWithoutLeadingZero).
 * Safely returns empty local digits if the raw string is an email address or handle.
 */
fun parsePhoneWithCountry(raw: String, fallbackIso: String = "IQ"): Pair<CountryDialCode, String> {
    val fallback = findCountryByIso(fallbackIso) ?: defaultCountryDialCode()
    val trimmed = raw.trim()
    if (trimmed.isBlank() || trimmed.contains("@") || trimmed.contains("محلي")) {
        return fallback to ""
    }
    val cleaned = trimmed
        .replace(Regex("[\\s\\-()]+"), "")
        .let { s ->
            val hasPlus = s.startsWith("+")
            val digits = normalizeAsciiDigits(s)
            if (hasPlus) "+$digits" else if (digits.startsWith("00")) "+${digits.drop(2)}" else digits
        }

    if (cleaned.startsWith("+")) {
        val sortedCodes = ALL_COUNTRY_DIAL_CODES.sortedByDescending { it.dialCode.length }
        for (country in sortedCodes) {
            if (cleaned.startsWith(country.dialCode)) {
                val rest = stripLeadingZeros(cleaned.removePrefix(country.dialCode))
                return country to rest
            }
        }
    }
    return fallback to stripLeadingZeros(cleaned)
}

@Composable
fun CountryCodePickerDialog(
    selectedCountry: CountryDialCode,
    onSelect: (CountryDialCode) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = appTokens()
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) ALL_COUNTRY_DIAL_CODES
        else ALL_COUNTRY_DIAL_CODES.filter {
            it.nameAr.contains(q) ||
                it.nameEn.lowercase().contains(q) ||
                it.dialCode.contains(q) ||
                it.iso.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
        containerColor = tokens.dialogContainer,
        shape = RoundedCornerShape(22.dp),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "اختر مفتاح الدولة",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = tokens.textPrimary
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = tokens.textSecondary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("ابحث باسم الدولة أو الكود (+964)...", fontFamily = TajawalFontFamily, fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = tokens.primary) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 330.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filtered, key = { "${it.iso}_${it.dialCode}" }) { country ->
                        val isSelected = country.iso == selectedCountry.iso && country.dialCode == selectedCountry.dialCode
                        Surface(
                            onClick = { onSelect(country) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) tokens.primarySoft else Color.Transparent,
                            border = if (isSelected) BorderStroke(1.dp, tokens.primary.copy(alpha = 0.5f)) else null,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(text = country.flag, fontSize = 22.sp)
                                    Column {
                                        Text(
                                            text = country.nameAr,
                                            fontFamily = TajawalFontFamily,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 14.sp,
                                            color = tokens.textPrimary
                                        )
                                        Text(
                                            text = country.nameEn,
                                            fontSize = 11.sp,
                                            color = tokens.textSecondary
                                        )
                                    }
                                }
                                Text(
                                    text = country.dialCode,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    color = tokens.primaryDark
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
            }
        }
    )
}
