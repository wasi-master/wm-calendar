package com.wasimaster.wmcalendar.ui.calendars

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import java.util.Locale

/** Google's public holiday calendars by country, for those whose id is not the country code. */
private val GOOGLE_IDS = mapOf(
    "US" to "usa", "GB" to "uk", "IN" to "indian", "DE" to "german", "FR" to "french", "JP" to "japanese", "CN" to "china",
    "AU" to "australian", "CA" to "canadian", "BR" to "brazilian", "IT" to "italian", "ES" to "spain", "NL" to "dutch", "IE" to "irish",
    "MX" to "mexican", "RU" to "russian", "SA" to "saudiarabian", "ID" to "indonesian", "SG" to "singapore", "MY" to "malaysia",
    "PH" to "philippines", "KR" to "south_korea", "TR" to "turkish", "SE" to "swedish", "NO" to "norwegian", "DK" to "danish",
    "FI" to "finnish", "PL" to "polish", "PT" to "portuguese", "AT" to "austrian", "NZ" to "new_zealand", "ZA" to "sa",
    "VN" to "vietnamese", "HK" to "hong_kong", "TW" to "taiwan", "IL" to "jewish", "GR" to "greek",
)

/** The public holiday calendar of [country], as a webcal address. */
fun holidayUrl(country: String): String {
    val id = "en." + (GOOGLE_IDS[country] ?: country.lowercase()) + "#holiday@group.v.calendar.google.com"
    return "webcal://calendar.google.com/calendar/ical/" + java.net.URLEncoder.encode(id, "UTF-8") + "/public/basic.ics"
}

/** Every country by name, the phone's own first. */
@Composable
fun HolidayCountries(onDone: (String?) -> Unit) {
    var q by remember { mutableStateOf("") }
    val mine = Locale.getDefault().country
    val countries = remember {
        Locale.getISOCountries().map { it to Locale("", it).getDisplayCountry(Locale.getDefault()) }.sortedWith(compareBy({ it.first != mine }, { it.second }))
    }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(stringResource(R.string.holidays_add)) },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(stringResource(R.string.holidays_country)) })
                LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 8.dp)) {
                    items(countries.filter { q.isBlank() || it.second.contains(q.trim(), ignoreCase = true) }) { (code, name) ->
                        Text(name, Modifier.fillMaxWidth().clickable { onDone(holidayUrl(code)) }.padding(vertical = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(null) }) { Text(stringResource(R.string.cancel)) } },
    )
}
