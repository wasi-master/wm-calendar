package com.wasimaster.wmcalendar.shared.ui.calendars

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.wasimaster.wmsuite.platform.localeTag

/** Google's public holiday calendars by country, for those whose id is not the country code. */
private val GOOGLE_IDS = mapOf(
    "US" to "usa", "GB" to "uk", "IN" to "indian", "DE" to "german", "FR" to "french", "JP" to "japanese", "CN" to "china",
    "AU" to "australian", "CA" to "canadian", "BR" to "brazilian", "IT" to "italian", "ES" to "spain", "NL" to "dutch", "IE" to "irish",
    "MX" to "mexican", "RU" to "russian", "SA" to "saudiarabian", "ID" to "indonesian", "SG" to "singapore", "MY" to "malaysia",
    "PH" to "philippines", "KR" to "south_korea", "TR" to "turkish", "SE" to "swedish", "NO" to "norwegian", "DK" to "danish",
    "FI" to "finnish", "PL" to "polish", "PT" to "portuguese", "AT" to "austrian", "NZ" to "new_zealand", "ZA" to "sa",
    "VN" to "vietnamese", "HK" to "hong_kong", "TW" to "taiwan", "IL" to "jewish", "GR" to "greek",
)

/** Every ISO 3166 country with its English name: common code has no locale tables to ask. */
private val COUNTRIES: List<Pair<String, String>> = listOf(
    "AD" to "Andorra", "AE" to "United Arab Emirates", "AF" to "Afghanistan", "AG" to "Antigua & Barbuda", "AI" to "Anguilla",
    "AL" to "Albania", "AM" to "Armenia", "AO" to "Angola", "AQ" to "Antarctica", "AR" to "Argentina",
    "AS" to "American Samoa", "AT" to "Austria", "AU" to "Australia", "AW" to "Aruba", "AX" to "Åland Islands",
    "AZ" to "Azerbaijan", "BA" to "Bosnia & Herzegovina", "BB" to "Barbados", "BD" to "Bangladesh", "BE" to "Belgium",
    "BF" to "Burkina Faso", "BG" to "Bulgaria", "BH" to "Bahrain", "BI" to "Burundi", "BJ" to "Benin",
    "BL" to "St. Barthélemy", "BM" to "Bermuda", "BN" to "Brunei", "BO" to "Bolivia", "BQ" to "Caribbean Netherlands",
    "BR" to "Brazil", "BS" to "Bahamas", "BT" to "Bhutan", "BV" to "Bouvet Island", "BW" to "Botswana",
    "BY" to "Belarus", "BZ" to "Belize", "CA" to "Canada", "CC" to "Cocos (Keeling) Islands", "CD" to "Congo - Kinshasa",
    "CF" to "Central African Republic", "CG" to "Congo - Brazzaville", "CH" to "Switzerland", "CI" to "Côte d’Ivoire", "CK" to "Cook Islands",
    "CL" to "Chile", "CM" to "Cameroon", "CN" to "China", "CO" to "Colombia", "CR" to "Costa Rica",
    "CU" to "Cuba", "CV" to "Cape Verde", "CW" to "Curaçao", "CX" to "Christmas Island", "CY" to "Cyprus",
    "CZ" to "Czechia", "DE" to "Germany", "DJ" to "Djibouti", "DK" to "Denmark", "DM" to "Dominica",
    "DO" to "Dominican Republic", "DZ" to "Algeria", "EC" to "Ecuador", "EE" to "Estonia", "EG" to "Egypt",
    "EH" to "Western Sahara", "ER" to "Eritrea", "ES" to "Spain", "ET" to "Ethiopia", "FI" to "Finland",
    "FJ" to "Fiji", "FK" to "Falkland Islands", "FM" to "Micronesia", "FO" to "Faroe Islands", "FR" to "France",
    "GA" to "Gabon", "GB" to "United Kingdom", "GD" to "Grenada", "GE" to "Georgia", "GF" to "French Guiana",
    "GG" to "Guernsey", "GH" to "Ghana", "GI" to "Gibraltar", "GL" to "Greenland", "GM" to "Gambia",
    "GN" to "Guinea", "GP" to "Guadeloupe", "GQ" to "Equatorial Guinea", "GR" to "Greece", "GS" to "South Georgia & South Sandwich Islands",
    "GT" to "Guatemala", "GU" to "Guam", "GW" to "Guinea-Bissau", "GY" to "Guyana", "HK" to "Hong Kong SAR China",
    "HM" to "Heard & McDonald Islands", "HN" to "Honduras", "HR" to "Croatia", "HT" to "Haiti", "HU" to "Hungary",
    "ID" to "Indonesia", "IE" to "Ireland", "IL" to "Israel", "IM" to "Isle of Man", "IN" to "India",
    "IO" to "British Indian Ocean Territory", "IQ" to "Iraq", "IR" to "Iran", "IS" to "Iceland", "IT" to "Italy",
    "JE" to "Jersey", "JM" to "Jamaica", "JO" to "Jordan", "JP" to "Japan", "KE" to "Kenya",
    "KG" to "Kyrgyzstan", "KH" to "Cambodia", "KI" to "Kiribati", "KM" to "Comoros", "KN" to "St. Kitts & Nevis",
    "KP" to "North Korea", "KR" to "South Korea", "KW" to "Kuwait", "KY" to "Cayman Islands", "KZ" to "Kazakhstan",
    "LA" to "Laos", "LB" to "Lebanon", "LC" to "St. Lucia", "LI" to "Liechtenstein", "LK" to "Sri Lanka",
    "LR" to "Liberia", "LS" to "Lesotho", "LT" to "Lithuania", "LU" to "Luxembourg", "LV" to "Latvia",
    "LY" to "Libya", "MA" to "Morocco", "MC" to "Monaco", "MD" to "Moldova", "ME" to "Montenegro",
    "MF" to "St. Martin", "MG" to "Madagascar", "MH" to "Marshall Islands", "MK" to "North Macedonia", "ML" to "Mali",
    "MM" to "Myanmar (Burma)", "MN" to "Mongolia", "MO" to "Macao SAR China", "MP" to "Northern Mariana Islands", "MQ" to "Martinique",
    "MR" to "Mauritania", "MS" to "Montserrat", "MT" to "Malta", "MU" to "Mauritius", "MV" to "Maldives",
    "MW" to "Malawi", "MX" to "Mexico", "MY" to "Malaysia", "MZ" to "Mozambique", "NA" to "Namibia",
    "NC" to "New Caledonia", "NE" to "Niger", "NF" to "Norfolk Island", "NG" to "Nigeria", "NI" to "Nicaragua",
    "NL" to "Netherlands", "NO" to "Norway", "NP" to "Nepal", "NR" to "Nauru", "NU" to "Niue",
    "NZ" to "New Zealand", "OM" to "Oman", "PA" to "Panama", "PE" to "Peru", "PF" to "French Polynesia",
    "PG" to "Papua New Guinea", "PH" to "Philippines", "PK" to "Pakistan", "PL" to "Poland", "PM" to "St. Pierre & Miquelon",
    "PN" to "Pitcairn Islands", "PR" to "Puerto Rico", "PS" to "Palestinian Territories", "PT" to "Portugal", "PW" to "Palau",
    "PY" to "Paraguay", "QA" to "Qatar", "RE" to "Réunion", "RO" to "Romania", "RS" to "Serbia",
    "RU" to "Russia", "RW" to "Rwanda", "SA" to "Saudi Arabia", "SB" to "Solomon Islands", "SC" to "Seychelles",
    "SD" to "Sudan", "SE" to "Sweden", "SG" to "Singapore", "SH" to "St. Helena", "SI" to "Slovenia",
    "SJ" to "Svalbard & Jan Mayen", "SK" to "Slovakia", "SL" to "Sierra Leone", "SM" to "San Marino", "SN" to "Senegal",
    "SO" to "Somalia", "SR" to "Suriname", "SS" to "South Sudan", "ST" to "São Tomé & Príncipe", "SV" to "El Salvador",
    "SX" to "Sint Maarten", "SY" to "Syria", "SZ" to "Eswatini", "TC" to "Turks & Caicos Islands", "TD" to "Chad",
    "TF" to "French Southern Territories", "TG" to "Togo", "TH" to "Thailand", "TJ" to "Tajikistan", "TK" to "Tokelau",
    "TL" to "Timor-Leste", "TM" to "Turkmenistan", "TN" to "Tunisia", "TO" to "Tonga", "TR" to "Türkiye",
    "TT" to "Trinidad & Tobago", "TV" to "Tuvalu", "TW" to "Taiwan", "TZ" to "Tanzania", "UA" to "Ukraine",
    "UG" to "Uganda", "UM" to "U.S. Outlying Islands", "US" to "United States", "UY" to "Uruguay", "UZ" to "Uzbekistan",
    "VA" to "Vatican City", "VC" to "St. Vincent & Grenadines", "VE" to "Venezuela", "VG" to "British Virgin Islands", "VI" to "U.S. Virgin Islands",
    "VN" to "Vietnam", "VU" to "Vanuatu", "WF" to "Wallis & Futuna", "WS" to "Samoa", "YE" to "Yemen",
    "YT" to "Mayotte", "ZA" to "South Africa", "ZM" to "Zambia", "ZW" to "Zimbabwe",
)

/** The public holiday calendar of [country], as a webcal address. */
fun holidayUrl(country: String): String {
    val id = "en." + (GOOGLE_IDS[country] ?: country.lowercase()) + "#holiday@group.v.calendar.google.com"
    return "webcal://calendar.google.com/calendar/ical/" + formEncode(id) + "/public/basic.ics"
}

/** [s] as URLEncoder writes it for a form: letters, digits and "-._*" as they are, a space as "+", the rest as UTF-8 escapes. */
internal fun formEncode(s: String): String {
    val out = StringBuilder()
    for (b in s.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        val ch = c.toChar()
        when {
            ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "-._*" -> out.append(ch)
            ch == ' ' -> out.append('+')
            else -> out.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
    }
    return out.toString()
}

/** The region of the person's language tag ("GB" from "en-GB"), or null when it has none. */
private fun ownRegion(): String? = localeTag().split('-', '_').drop(1).lastOrNull { it.length == 2 && it.all { c -> c.isLetter() } }?.uppercase()

/** Every country by name, the person's own first. Type to narrow, Enter takes the first. */
@Composable
fun HolidayCountries(onDone: (String?) -> Unit) {
    var q by remember { mutableStateOf("") }
    val countries = remember {
        val mine = ownRegion()
        COUNTRIES.sortedWith(compareBy({ it.first != mine }, { it.second }))
    }
    val shown = countries.filter { q.isBlank() || it.second.contains(q.trim(), ignoreCase = true) || it.first.equals(q.trim(), ignoreCase = true) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text("Public holidays") },
        text = {
            Column {
                OutlinedTextField(
                    q, { q = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                    placeholder = { Text("Country") },
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { shown.firstOrNull()?.let { onDone(holidayUrl(it.first)) } }),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                )
                LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 8.dp)) {
                    items(shown, key = { it.first }) { (code, name) ->
                        Text(name, Modifier.fillMaxWidth().clickable { onDone(holidayUrl(code)) }.padding(horizontal = 4.dp, vertical = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}
