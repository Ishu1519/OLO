package com.qux.olo.core.oled

/**
 * Classic 5x7 fixed bitmap font (ASCII 32..126).
 * Glyph table derived from the BSD-licensed Adafruit GFX classic font.
 * Each Long packs seven 5-bit rows, low bits first; bit 0 of a row is the left-most pixel.
 */
internal object Font5x7Data {
    const val WIDTH = 5
    const val HEIGHT = 7
    const val FIRST = 32
    const val COUNT = 95

    val PACKED = longArrayOf(
        0x0L, // 32 'space'
        0x100421084L, // 33 '!'
        0x294AL, // 34 '"'
        0x295F57D4AL, // 35 '#'
        0x11F4717C4L, // 36 '$'
        0x632222263L, // 37 '%'
        0x5935114A2L, // 38 '&'
        0x1118CL, // 39 'apostrophe'
        0x208210888L, // 40 '('
        0x88842082L, // 41 ')'
        0x12AEFBAA4L, // 42 '*'
        0x84F9080L, // 43 '+'
        0x118C00000L, // 44 ','
        0xF8000L, // 45 '-'
        0x318000000L, // 46 '.'
        0x2222200L, // 47 '/'
        0x3A33AE62EL, // 48 '0'
        0x3884210C4L, // 49 '1'
        0x7C217422EL, // 50 '2'
        0x3A306221FL, // 51 '3'
        0x211F4A988L, // 52 '4'
        0x3A3083C3FL, // 53 '5'
        0x3A317845CL, // 54 '6'
        0x4444421FL, // 55 '7'
        0x3A317462EL, // 56 '8'
        0x1D10F462EL, // 57 '9'
        0x401000L, // 58 ':'
        0x88401000L, // 59 ';'
        0x410411110L, // 60 '<'
        0x1F07C00L, // 61 '='
        0x88882082L, // 62 '>'
        0x10046422EL, // 63 '?'
        0x782DED62EL, // 64 '@'
        0x463F8C544L, // 65 'A'
        0x3E317C62FL, // 66 'B'
        0x3A210862EL, // 67 'C'
        0x3E318C62FL, // 68 'D'
        0x7C217843FL, // 69 'E'
        0x4217843FL, // 70 'F'
        0x7A390863EL, // 71 'G'
        0x4631FC631L, // 72 'H'
        0x38842108EL, // 73 'I'
        0x19284211CL, // 74 'J'
        0x452519531L, // 75 'K'
        0x7C2108421L, // 76 'L'
        0x4635AD771L, // 77 'M'
        0x4639ACE31L, // 78 'N'
        0x3A318C62EL, // 79 'O'
        0x4217C62FL, // 80 'P'
        0x59358C62EL, // 81 'Q'
        0x45257C62FL, // 82 'R'
        0x3A307062EL, // 83 'S'
        0x1084212BFL, // 84 'T'
        0x3A318C631L, // 85 'U'
        0x11518C631L, // 86 'V'
        0x2AB5AC631L, // 87 'W'
        0x462A22A31L, // 88 'X'
        0x108422A31L, // 89 'Y'
        0x7C227221FL, // 90 'Z'
        0x78421085EL, // 91 '['
        0x20820820L, // 92 'backslash'
        0x7A108421EL, // 93 ']'
        0x4544L, // 94 '^'
        0x7C0000000L, // 95 '_'
        0x410C6L, // 96 '`'
        0x792E41800L, // 97 'a'
        0x36719B421L, // 98 'b'
        0x3A218B800L, // 99 'c'
        0x5B31CDA10L, // 100 'd'
        0x383F8B800L, // 101 'e'
        0x108471288L, // 102 'f'
        0x42D9CB800L, // 103 'g'
        0x46319B421L, // 104 'h'
        0x388421804L, // 105 'i'
        0x192842008L, // 106 'j'
        0x24A32A421L, // 107 'k'
        0x388421086L, // 108 'l'
        0x56B5AAC00L, // 109 'm'
        0x46319B400L, // 110 'n'
        0x3A318B800L, // 111 'o'
        0x5B39B400L, // 112 'p'
        0x42D9CD800L, // 113 'q'
        0x4219B400L, // 114 'r'
        0x3E0E0F800L, // 115 's'
        0x228427C84L, // 116 't'
        0x5B318C400L, // 117 'u'
        0x11518C400L, // 118 'v'
        0x2AB58C400L, // 119 'w'
        0x454454400L, // 120 'x'
        0x461E8C400L, // 121 'y'
        0x7C4447C00L, // 122 'z'
        0x208411088L, // 123 '{'
        0x108401084L, // 124 '|'
        0x88441082L, // 125 '}'
        0x22A2L, // 126 '~'
    )

    fun rowsFor(c: Char): IntArray? {
        val index = c.code - FIRST
        if (index !in 0 until COUNT) return null
        val packed = PACKED[index]
        return IntArray(HEIGHT) { ((packed ushr (it * WIDTH)) and 0x1FL).toInt() }
    }
}
