package com.example.alprhud

object IndianPlateValidator {
    private val STD_REGEX = Regex("^[A-Z]{2}[0-9]{1,2}[A-HJ-NP-Z]{1,3}[0-9]{4}$")
    private val BH_REGEX = Regex("^[0-9]{2}BH[0-9]{4}[A-HJ-NP-Z]{1,2}$")

    fun extractValidPlate(rawBlockText: String): String? {
        val cleaned = rawBlockText.uppercase()
            .replace("IND", "")
            .replace(Regex("[^A-Z0-9]"), "")

        if (cleaned.length !in 8..10) return null

        if (BH_REGEX.matches(cleaned)) return cleaned

        val fixed = fixStandardPlateErrors(cleaned)
        return if (STD_REGEX.matches(fixed)) fixed else null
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
