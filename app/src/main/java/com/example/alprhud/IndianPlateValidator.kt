package com.example.alprhud

object IndianPlateValidator {
    private val STD_REGEX = Regex("^[A-Z]{2}[0-9]{1,2}[A-HJ-NP-Z]{1,3}[0-9]{4}$")
    private val BH_REGEX = Regex("^[0-9]{2}BH[0-9]{4}[A-HJ-NP-Z]{1,2}$")

    private val STATE_NAMES = mapOf(
        "AN" to "Andaman & Nicobar", "AP" to "Andhra Pradesh", "AR" to "Arunachal Pradesh",
        "AS" to "Assam", "BR" to "Bihar", "CG" to "Chhattisgarh", "CH" to "Chandigarh",
        "DD" to "Dadra & Nagar Haveli", "DL" to "Delhi", "GA" to "Goa", "GJ" to "Gujarat",
        "HP" to "Himachal Pradesh", "HR" to "Haryana", "JH" to "Jharkhand", "JK" to "Jammu & Kashmir",
        "KA" to "Karnataka", "KL" to "Kerala", "LA" to "Ladakh", "LD" to "Lakshadweep",
        "MH" to "Maharashtra", "ML" to "Meghalaya", "MN" to "Manipur", "MP" to "Madhya Pradesh",
        "MZ" to "Mizoram", "NL" to "Nagaland", "OD" to "Odisha", "OR" to "Odisha",
        "PB" to "Punjab", "PY" to "Puducherry", "RJ" to "Rajasthan", "SK" to "Sikkim",
        "TN" to "Tamil Nadu", "TR" to "Tripura", "TS" to "Telangana", "TG" to "Telangana",
        "UK" to "Uttarakhand", "UP" to "Uttar Pradesh", "WB" to "West Bengal"
    )

    private val MAJOR_RTOS = mapOf(
        "MP04" to "Bhopal, MP", "MP05" to "Narmadapuram, MP", "MP07" to "Gwalior, MP",
        "MP09" to "Indore, MP", "MP13" to "Ujjain, MP", "MP20" to "Jabalpur, MP",
        "MP28" to "Chhindwara, MP", "MP37" to "Sehore, MP", "MP38" to "Raisen, MP",
        "MP41" to "Dewas, MP", "MP47" to "Harda, MP", "MP48" to "Betul, MP",
        "MH01" to "Mumbai South, MH", "MH02" to "Mumbai West, MH", "MH04" to "Thane, MH",
        "MH12" to "Pune, MH", "MH14" to "Pimpri-Chinchwad, MH", "MH31" to "Nagpur, MH",
        "DL01" to "Delhi North", "DL02" to "New Delhi", "DL03" to "Delhi South",
        "DL04" to "Delhi West", "DL08" to "Delhi NW", "DL10" to "Delhi West",
        "UP14" to "Ghaziabad, UP", "UP16" to "Noida, UP", "UP32" to "Lucknow, UP",
        "UP70" to "Prayagraj, UP", "UP78" to "Kanpur, UP", "UP80" to "Agra, UP",
        "RJ14" to "Jaipur, RJ", "RJ19" to "Jodhpur, RJ", "RJ27" to "Udaipur, RJ",
        "GJ01" to "Ahmedabad, GJ", "GJ05" to "Surat, GJ", "GJ06" to "Vadodara, GJ",
        "KA01" to "Bengaluru Central, KA", "KA03" to "Bengaluru East, KA", "KA05" to "Bengaluru South, KA",
        "HR26" to "Gurugram, HR", "HR51" to "Faridabad, HR", "PB10" to "Ludhiana, PB",
        "TN01" to "Chennai, TN", "TS09" to "Hyderabad, TS", "WB02" to "Kolkata, WB",
        "BR01" to "Patna, BR", "CG04" to "Raipur, CG"
    )

    fun extractValidPlate(rawBlockText: String): String? {
        val cleaned = rawBlockText.uppercase()
            .replace("IND", "")
            .replace(Regex("[^A-Z0-9]"), "")

        if (cleaned.length !in 8..10) return null
        if (BH_REGEX.matches(cleaned)) return cleaned

        val fixed = fixStandardPlateErrors(cleaned)
        return if (STD_REGEX.matches(fixed)) fixed else null
    }

    fun isBhSeries(plate: String): Boolean = BH_REGEX.matches(plate)

    fun getRtoInfo(plate: String): String {
        if (BH_REGEX.matches(plate)) return "BH Series (All-India)"
        if (plate.length < 4) return "India"
        val rtoKey = plate.substring(0, 4)
        MAJOR_RTOS[rtoKey]?.let { return it }
        val stateCode = plate.substring(0, 2)
        val stateName = STATE_NAMES[stateCode] ?: "Unknown State"
        return "$rtoKey - $stateName"
    }

    private fun fixStandardPlateErrors(text: String): String {
        val chars = text.toCharArray()
        for (i in 0..1) {
            chars[i] = when (chars[i]) {
                '0' -> 'O'; '1' -> 'I'; '5' -> 'S'; '8' -> 'B'
                else -> chars[i]
            }
        }
        for (i in (chars.size - 4) until chars.size) {
            chars[i] = when (chars[i]) {
                'O', 'D', 'Q' -> '0'
                'I', 'L' -> '1'
                'Z' -> '2'
                'S' -> '5'
                'B' -> '8'
                else -> chars[i]
            }
        }
        return String(chars)
    }
}
