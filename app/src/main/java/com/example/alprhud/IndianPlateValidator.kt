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

    private val ALL_INDIA_RTOS = mapOf(
        // Complete Madhya Pradesh RTOs (MP01 - MP70)
        "MP01" to "State Governor, MP", "MP02" to "MP Govt Vehicles", "MP03" to "MP Police Vehicles",
        "MP04" to "Bhopal, MP", "MP05" to "Narmadapuram (Hoshangabad), MP", "MP06" to "Morena, MP",
        "MP07" to "Gwalior, MP", "MP08" to "Guna, MP", "MP09" to "Indore, MP",
        "MP10" to "Khargone, MP", "MP11" to "Dhar, MP", "MP12" to "Khandwa, MP",
        "MP13" to "Ujjain, MP", "MP14" to "Mandsaur, MP", "MP15" to "Sagar, MP",
        "MP16" to "Chhatarpur, MP", "MP17" to "Rewa, MP", "MP18" to "Shahdol, MP",
        "MP19" to "Satna, MP", "MP20" to "Jabalpur, MP", "MP21" to "Katni, MP",
        "MP22" to "Seoni, MP", "MP23" to "Raipur (Old MP)", "MP24" to "Durg (Old MP)",
        "MP28" to "Chhindwara, MP", "MP30" to "Bhind, MP", "MP31" to "Sheopur, MP",
        "MP32" to "Datia, MP", "MP33" to "Shivpuri, MP", "MP34" to "Damoh, MP",
        "MP35" to "Panna, MP", "MP36" to "Tikamgarh, MP", "MP37" to "Sehore, MP",
        "MP38" to "Raisen, MP", "MP39" to "Rajgarh, MP", "MP40" to "Vidisha, MP",
        "MP41" to "Dewas, MP", "MP42" to "Shajapur, MP", "MP43" to "Ratlam, MP",
        "MP44" to "Neemuch, MP", "MP45" to "Jhabua, MP", "MP46" to "Barwani, MP",
        "MP47" to "Harda, MP", "MP48" to "Betul, MP", "MP49" to "Narsinghpur, MP",
        "MP50" to "Balaghat, MP", "MP51" to "Mandla, MP", "MP52" to "Dindori, MP",
        "MP53" to "Sidhi, MP", "MP54" to "Umaria, MP", "MP65" to "Anuppur, MP",
        "MP66" to "Singrauli, MP", "MP67" to "Ashoknagar, MP", "MP68" to "Burhanpur, MP",
        "MP69" to "Alirajpur, MP", "MP70" to "Agar Malwa, MP",

        // Maharashtra
        "MH01" to "Mumbai South, MH", "MH02" to "Mumbai West, MH", "MH03" to "Mumbai East, MH",
        "MH04" to "Thane, MH", "MH05" to "Kalyan, MH", "MH06" to "Raigad, MH",
        "MH09" to "Kolhapur, MH", "MH11" to "Satara, MH", "MH12" to "Pune, MH",
        "MH13" to "Solapur, MH", "MH14" to "Pimpri-Chinchwad, MH", "MH15" to "Nashik, MH",
        "MH19" to "Jalgaon, MH", "MH20" to "Chhatrapati Sambhajinagar, MH", "MH27" to "Amravati, MH",
        "MH31" to "Nagpur, MH", "MH40" to "Nagpur Rural, MH", "MH43" to "Navi Mumbai, MH",
        "MH46" to "Panvel, MH", "MH47" to "Mumbai North, MH", "MH48" to "Vasai-Virar, MH",

        // Delhi NCR
        "DL01" to "Delhi North", "DL02" to "New Delhi", "DL03" to "Delhi South",
        "DL04" to "Delhi West", "DL05" to "Delhi North East", "DL06" to "Delhi Central",
        "DL07" to "Delhi East", "DL08" to "Delhi North West", "DL09" to "Delhi South West",
        "DL10" to "Delhi West", "DL11" to "Rohini, Delhi", "DL12" to "Vasant Vihar, Delhi",

        // Uttar Pradesh
        "UP14" to "Ghaziabad, UP", "UP15" to "Meerut, UP", "UP16" to "Noida, UP",
        "UP21" to "Moradabad, UP", "UP25" to "Bareilly, UP", "UP32" to "Lucknow, UP",
        "UP42" to "Ayodhya, UP", "UP53" to "Gorakhpur, UP", "UP65" to "Varanasi, UP",
        "UP70" to "Prayagraj, UP", "UP78" to "Kanpur, UP", "UP80" to "Agra, UP",
        "UP81" to "Aligarh, UP", "UP85" to "Mathura, UP", "UP93" to "Jhansi, UP",

        // Rajasthan
        "RJ01" to "Ajmer, RJ", "RJ02" to "Alwar, RJ", "RJ06" to "Bhilwara, RJ",
        "RJ07" to "Bikaner, RJ", "RJ14" to "Jaipur, RJ", "RJ19" to "Jodhpur, RJ",
        "RJ20" to "Kota, RJ", "RJ27" to "Udaipur, RJ", "RJ45" to "Jaipur North, RJ",

        // Gujarat
        "GJ01" to "Ahmedabad, GJ", "GJ03" to "Rajkot, GJ", "GJ05" to "Surat, GJ",
        "GJ06" to "Vadodara, GJ", "GJ18" to "Gandhinagar, GJ", "GJ27" to "Ahmedabad East, GJ",

        // Karnataka, Haryana, Punjab, Chhattisgarh, Bihar, TN, TS, WB, KL
        "KA01" to "Bengaluru Central, KA", "KA02" to "Bengaluru West, KA", "KA03" to "Bengaluru East, KA",
        "KA04" to "Bengaluru North, KA", "KA05" to "Bengaluru South, KA", "KA09" to "Mysuru, KA",
        "KA51" to "Electronic City, KA", "KA53" to "KR Puram, KA",
        "HR01" to "Ambala, HR", "HR05" to "Karnal, HR", "HR26" to "Gurugram, HR",
        "HR29" to "Ballabgarh, HR", "HR51" to "Faridabad, HR", "HR55" to "Gurugram Commercial, HR",
        "PB02" to "Amritsar, PB", "PB08" to "Jalandhar, PB", "PB10" to "Ludhiana, PB",
        "PB11" to "Patiala, PB", "PB65" to "Mohali, PB", "CH01" to "Chandigarh",
        "CG04" to "Raipur, CG", "CG07" to "Durg, CG", "CG10" to "Bilaspur, CG",
        "BR01" to "Patna, BR", "BR06" to "Muzaffarpur, BR", "JH01" to "Ranchi, JH",
        "TN01" to "Chennai Central, TN", "TN07" to "Chennai South, TN", "TN37" to "Coimbatore, TN",
        "TS07" to "Ranga Reddy, TS", "TS09" to "Hyderabad Central, TS", "TS10" to "Secunderabad, TS",
        "WB02" to "Kolkata, WB", "WB06" to "Kolkata South, WB", "KL01" to "Thiruvananthapuram, KL",
        "KL07" to "Ernakulam (Kochi), KL", "OD02" to "Bhubaneswar, OD", "UK07" to "Dehradun, UK",
        "GA01" to "Panaji, GA", "AS01" to "Guwahati, AS", "HP01" to "Shimla, HP"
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
        ALL_INDIA_RTOS[rtoKey]?.let { return it }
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
